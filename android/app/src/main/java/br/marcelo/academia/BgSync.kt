package br.marcelo.academia

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Sincronização automática com o app fechado: a cada ~3 horas lê o relógio (Health Connect)
 * e grava no Firestore pela API REST, com o login que a página passou (bgSetup).
 * Grava só o que mudou: gordura/metabolismo nas pesagens e a atividade do dia.
 */
object BgSync {
    const val PREFS = "bgsync"
    private const val WORK = "academia-sync"

    fun setup(ctx: Context, json: String) {
        val o = JSONObject(json)
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.edit().putString("key", o.getString("key")).putString("project", o.getString("project"))
            .putString("refresh", o.getString("refresh")).putString("profile", o.getString("profile"))
            .putBoolean("on", true).apply()
        val req = PeriodicWorkRequestBuilder<BgWorker>(3, TimeUnit.HOURS, 1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun stop(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    fun status(ctx: Context): String {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return JSONObject().put("on", p.getBoolean("on", false)).put("last", p.getLong("last", 0L))
            .put("result", p.getString("result", "")).toString()
    }
}

class BgWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val prefs = ctx.getSharedPreferences(BgSync.PREFS, Context.MODE_PRIVATE)

    override suspend fun doWork(): Result {
        if (!prefs.getBoolean("on", false)) return Result.success()
        return try {
            val msg = run()
            prefs.edit().putLong("last", System.currentTimeMillis()).putString("result", msg).apply()
            Result.success()
        } catch (e: IOException) {
            prefs.edit().putLong("last", System.currentTimeMillis()).putString("result", "sem conexão: " + (e.message ?: "")).apply()
            Result.retry()
        } catch (e: Exception) {
            prefs.edit().putLong("last", System.currentTimeMillis()).putString("result", "erro: " + (e.message ?: e.toString())).apply()
            Result.success()
        }
    }

    private suspend fun run(): String {
        if (HealthConnectClient.getSdkStatus(applicationContext) != HealthConnectClient.SDK_AVAILABLE) return "sem Health Connect"
        val client = HealthConnectClient.getOrCreate(applicationContext)
        val g = client.permissionController.getGrantedPermissions()
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val fromMs = maxOf(prefs.getLong("readAt", now - 7 * 86_400_000L) - 3 * 86_400_000L, now - 30 * 86_400_000L)
        val from = Instant.ofEpochMilli(fromMs)

        val fat = HcRead.fat(client, g, from, zone)
        val bmr = HcRead.bmr(client, g, from, zone)
        val act = try { HcRead.activity(client, g, maxOf(from, Instant.now().minus(Duration.ofDays(400))), zone) } catch (e: SecurityException) { JSONArray() }

        val token = idToken()
        val profile = prefs.getString("profile", "")!!
        var nf = 0; var na = 0

        // gordura e metabolismo: a última medição de cada dia, gravada na pesagem do dia
        val day = sortedMapOf<String, JSONObject>()
        for (i in 0 until fat.length()) { val x = fat.getJSONObject(i); val d = x.getString("d")
            val o = day.getOrPut(d) { JSONObject() }
            if (o.optLong("t", -1) < x.getLong("t")) { o.put("t", x.getLong("t")); o.put("gord", Math.round(x.getDouble("v") * 10) / 10.0) } }
        for (i in 0 until bmr.length()) { val x = bmr.getJSONObject(i); val d = x.getString("d")
            val o = day[d] ?: continue   // metabolismo sozinho não cria um dia novo
            if (o.optLong("bt", -1) < x.getLong("t")) { o.put("bt", x.getLong("t")); o.put("tmb", Math.round(x.getDouble("v"))) } }
        for ((d, o) in day) {
            val id = profile + "_" + d
            val old = get(token, "pesagens", id)
            val gord = o.getDouble("gord"); val tmb = if (o.has("tmb")) o.getLong("tmb") else null
            if (old != null && same(old.opt("gord"), gord) && (tmb == null || same(old.opt("tmb"), tmb))) continue
            val f = JSONObject().put("p", profile).put("d", d).put("gord", gord).put("at", System.currentTimeMillis())
            val mask = mutableListOf("p", "d", "gord", "at")
            if (tmb != null) { f.put("tmb", tmb); mask += "tmb" }
            if (old == null) { f.put("por", "Samsung Health"); mask += "por" }
            patch(token, "pesagens", id, f, mask); nf++
        }

        // atividade: um documento por dia, trocado inteiro quando muda
        val fields = listOf("steps", "kcal", "rhr", "hrmin", "vo2", "ex")
        for (i in 0 until act.length()) {
            val x = act.getJSONObject(i); val d = x.getString("d"); val id = profile + "_" + d
            val old = get(token, "atividade", id)
            if (old != null && fields.all { same(old.opt(it), x.opt(it)) }) continue
            val f = JSONObject().put("p", profile).put("d", d).put("at", System.currentTimeMillis())
            for (k in fields) if (x.has(k)) f.put(k, x.get(k))
            patch(token, "atividade", id, f, null); na++
        }
        prefs.edit().putLong("readAt", now).apply()
        return "ok: $nf medição(ões) de gordura, $na dia(s) de atividade"
    }

    // ---- login: troca o refresh token do Firebase por um ID token (e guarda o refresh novo)
    private suspend fun idToken(): String {
        val key = prefs.getString("key", "")!!
        val body = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(prefs.getString("refresh", ""), "UTF-8")
        val r = http("POST", "https://securetoken.googleapis.com/v1/token?key=$key", null, body, "application/x-www-form-urlencoded")
        val o = JSONObject(r)
        o.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("refresh", it).apply() }
        return o.getString("id_token")
    }

    // ---- Firestore REST
    private fun base() = "https://firestore.googleapis.com/v1/projects/${prefs.getString("project", "")}/databases/(default)/documents/"

    private suspend fun get(token: String, col: String, id: String): JSONObject? {
        val r = try { http("GET", base() + "$col/" + URLEncoder.encode(id, "UTF-8"), token, null, null) }
            catch (e: NotFound) { return null }
        val f = JSONObject(r).optJSONObject("fields") ?: return JSONObject()
        val out = JSONObject(); for (k in f.keys()) out.put(k, dec(f.getJSONObject(k)))
        return out
    }

    private suspend fun patch(token: String, col: String, id: String, f: JSONObject, mask: List<String>?) {
        val q = mask?.joinToString("&", "?") { "updateMask.fieldPaths=" + URLEncoder.encode(it, "UTF-8") } ?: ""
        val fields = JSONObject(); for (k in f.keys()) fields.put(k, enc(f.get(k)))
        http("PATCH", base() + "$col/" + URLEncoder.encode(id, "UTF-8") + q, token, JSONObject().put("fields", fields).toString(), "application/json")
    }

    private fun enc(v: Any?): JSONObject = when (v) {
        null, JSONObject.NULL -> JSONObject().put("nullValue", JSONObject.NULL)
        is Boolean -> JSONObject().put("booleanValue", v)
        is Int, is Long -> JSONObject().put("integerValue", v.toString())
        is Number -> { val d = v.toDouble(); if (d == Math.rint(d) && Math.abs(d) < 1e15) JSONObject().put("integerValue", d.toLong().toString()) else JSONObject().put("doubleValue", d) }
        is JSONArray -> JSONObject().put("arrayValue", JSONObject().put("values", JSONArray().also { a -> for (i in 0 until v.length()) a.put(enc(v.get(i))) }))
        is JSONObject -> JSONObject().put("mapValue", JSONObject().put("fields", JSONObject().also { m -> for (k in v.keys()) m.put(k, enc(v.get(k))) }))
        else -> JSONObject().put("stringValue", v.toString())
    }

    private fun dec(v: JSONObject): Any? = when {
        v.has("integerValue") -> v.getString("integerValue").toLong()
        v.has("doubleValue") -> v.getDouble("doubleValue")
        v.has("stringValue") -> v.getString("stringValue")
        v.has("booleanValue") -> v.getBoolean("booleanValue")
        v.has("arrayValue") -> JSONArray().also { a -> v.getJSONObject("arrayValue").optJSONArray("values")?.let { for (i in 0 until it.length()) a.put(dec(it.getJSONObject(i))) } }
        v.has("mapValue") -> JSONObject().also { m -> v.getJSONObject("mapValue").optJSONObject("fields")?.let { f -> for (k in f.keys()) m.put(k, dec(f.getJSONObject(k))) } }
        else -> null
    }

    /** Compara valores vindos do Firestore e do relógio (números como double, listas e mapas por conteúdo). */
    private fun norm(x: Any?): Any? = when (x) {
        null, JSONObject.NULL -> null
        is Number -> x.toDouble()
        is JSONArray -> (0 until x.length()).map { norm(x.get(it)) }
        is JSONObject -> x.keys().asSequence().toSortedSet().associateWith { norm(x.get(it)) }
        else -> x
    }
    private fun same(a: Any?, b: Any?) = norm(a) == norm(b)

    private class NotFound : Exception()

    private suspend fun http(method: String, url: String, token: String?, body: String?, type: String?): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        if (method == "PATCH") { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") } else c.requestMethod = method
        c.connectTimeout = 20_000; c.readTimeout = 30_000
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code == 404) throw NotFound()
        if (code !in 200..299) throw Exception("HTTP $code ${text.take(200)}")
        text
    }
}
