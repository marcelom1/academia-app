package br.marcelo.academia

import android.app.Activity
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.Period
import java.time.ZoneId

/**
 * Ponte com o Health Connect (onde o Samsung Health guarda os dados do relógio).
 * Lê gordura corporal e metabolismo basal; grava as pesagens do Academia como peso.
 * As respostas voltam para a página por JavaScript (onHealth / onHealthData).
 */
class Health(private val act: Activity, private val js: (String) -> Unit) {
    companion object {
        const val REQ = 7301
        const val ORIGIN_PREFIX = "academia_"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client by lazy { HealthConnectClient.getOrCreate(act) }
    private val contract = PermissionController.createRequestPermissionResultContract()

    private val basePerms = setOf(
        HealthPermission.getReadPermission(BodyFatRecord::class),
        HealthPermission.getReadPermission(BasalMetabolicRateRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        // atividade: passos, calorias, coração e treinos do relógio
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(Vo2MaxRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
    )
    private val activityPerms = listOf(StepsRecord::class, ActiveCaloriesBurnedRecord::class, HeartRateRecord::class,
        RestingHeartRateRecord::class, Vo2MaxRecord::class, ExerciseSessionRecord::class).map { HealthPermission.getReadPermission(it) }

    /** "ok", "update" (precisa instalar/atualizar o Health Connect) ou "none" (aparelho sem suporte) */
    fun status(): String = when (HealthConnectClient.getSdkStatus(act)) {
        HealthConnectClient.SDK_AVAILABLE -> "ok"
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "update"
        else -> "none"
    }

    private suspend fun allPerms(): Set<String> {
        val hist = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        return if (hist) basePerms + HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY else basePerms
    }

    private fun reply(fn: String, o: JSONObject) = js("window.$fn && $fn(${JSONObject.quote(o.toString())})")

    private suspend fun grantedJson(): JSONObject {
        val g = client.permissionController.getGrantedPermissions()
        return JSONObject()
            .put("status", "ok")
            .put("fat", g.contains(HealthPermission.getReadPermission(BodyFatRecord::class)))
            .put("bmr", g.contains(HealthPermission.getReadPermission(BasalMetabolicRateRecord::class)))
            .put("write", g.contains(HealthPermission.getWritePermission(WeightRecord::class)))
            .put("history", g.contains(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY))
            .put("steps", g.contains(HealthPermission.getReadPermission(StepsRecord::class)))
            .put("act", activityPerms.any { g.contains(it) })
            .put("actAll", activityPerms.all { g.contains(it) })
    }

    /** Diz à página o que já foi permitido. */
    fun granted() {
        if (status() != "ok") { reply("onHealth", JSONObject().put("status", status())); return }
        scope.launch {
            try { reply("onHealth", grantedJson()) }
            catch (e: Exception) { reply("onHealth", JSONObject().put("status", "error").put("error", e.message ?: e.toString())) }
        }
    }

    /** Abre a tela do Android para permitir o acesso (ou a loja, se o Health Connect precisar ser instalado). */
    fun connect() {
        when (status()) {
            "update" -> {
                val i = Intent(Intent.ACTION_VIEW).setData(android.net.Uri.parse(
                    "market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"))
                try { act.startActivity(i) } catch (e: Exception) { }
                reply("onHealth", JSONObject().put("status", "update"))
            }
            "none" -> reply("onHealth", JSONObject().put("status", "none"))
            else -> scope.launch {
                try { act.startActivityForResult(contract.createIntent(act, allPerms()), REQ); reply("onHealth", JSONObject().put("status", "opening")) }
                catch (e: Exception) { reply("onHealth", JSONObject().put("status", "error").put("error", e.message ?: e.toString())) }
            }
        }
    }

    private fun has(g: Set<String>, c: kotlin.reflect.KClass<out androidx.health.connect.client.records.Record>) =
        g.contains(HealthPermission.getReadPermission(c))

    private fun exName(t: Int): String = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Musculação"
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "Calistenia"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING -> "Corrida"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Esteira"
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Caminhada"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING -> "Bicicleta"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Bike ergométrica"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elíptico"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "Remo"
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "Escada"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "Natação"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "Pilates"
        else -> ""   // "outro treino" ou tipo sem nome: decide em exLabel
    }

    /** Nome do treino: o tipo conhecido; senão o título dado no Samsung Health; senão musculação (o treino da academia). */
    private fun exLabel(x: ExerciseSessionRecord): String {
        val n = exName(x.exerciseType)
        if (n.isNotEmpty()) return n
        val t = x.title?.trim().orEmpty()
        return if (t.isNotEmpty()) t.replaceFirstChar { it.uppercase() } else "Musculação"
    }

    /** Totais por dia (passos, kcal ativas, FC em repouso e mínima), VO2 máx. e treinos, desde `from`. */
    private suspend fun readActivity(g: Set<String>, from: Instant, zone: ZoneId): JSONArray {
        val days = sortedMapOf<String, JSONObject>()
        fun day(d: String) = days.getOrPut(d) { JSONObject().put("d", d) }
        val start = LocalDateTime.ofInstant(from, zone).toLocalDate().atStartOfDay()
        val end = LocalDate.now(zone).plusDays(1).atStartOfDay()
        val metrics = mutableSetOf<AggregateMetric<*>>()
        if (has(g, StepsRecord::class)) metrics += StepsRecord.COUNT_TOTAL
        if (has(g, ActiveCaloriesBurnedRecord::class)) metrics += ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL
        if (has(g, HeartRateRecord::class)) metrics += HeartRateRecord.BPM_MIN
        if (has(g, RestingHeartRateRecord::class)) metrics += RestingHeartRateRecord.BPM_AVG
        if (metrics.isNotEmpty()) {
            // em blocos de 90 dias para não pedir períodos grandes demais de uma vez
            var a = start
            while (a.isBefore(end)) {
                val b = minOf(a.plusDays(90), end)
                val res = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(metrics, TimeRangeFilter.between(a, b), Period.ofDays(1)))
                for (r in res) {
                    val o = JSONObject()
                    r.result[StepsRecord.COUNT_TOTAL]?.let { if (it > 0) o.put("steps", it) }
                    r.result[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { if (it.inKilocalories > 0) o.put("kcal", Math.round(it.inKilocalories)) }
                    r.result[HeartRateRecord.BPM_MIN]?.let { o.put("hrmin", it) }
                    r.result[RestingHeartRateRecord.BPM_AVG]?.let { o.put("rhr", it) }
                    if (o.length() > 0) { val dd = day(r.startTime.toLocalDate().toString()); o.keys().forEach { k -> dd.put(k, o.get(k)) } }
                }
                a = b
            }
        }
        if (has(g, Vo2MaxRecord::class)) {
            var token: String? = null
            do {
                val r = client.readRecords(ReadRecordsRequest(Vo2MaxRecord::class, TimeRangeFilter.after(from), pageToken = token))
                for (x in r.records) {
                    val d = x.time.atZone(x.zoneOffset ?: zone.rules.getOffset(x.time)).toLocalDate().toString()
                    day(d).put("vo2", Math.round(x.vo2MillilitersPerMinuteKilogram * 10) / 10.0)
                }
                token = r.pageToken
            } while (token != null)
        }
        if (has(g, ExerciseSessionRecord::class)) {
            var token: String? = null
            do {
                val r = client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.after(from), pageToken = token))
                for (x in r.records) {
                    val d = x.startTime.atZone(x.startZoneOffset ?: zone.rules.getOffset(x.startTime)).toLocalDate().toString()
                    val min = java.time.Duration.between(x.startTime, x.endTime).toMinutes()
                    if (min < 5) continue
                    val dd = day(d)
                    val arr = dd.optJSONArray("ex") ?: JSONArray().also { dd.put("ex", it) }
                    arr.put(JSONObject().put("t", exLabel(x)).put("type", x.exerciseType).put("min", min).put("h", x.startTime.atZone(zone).toLocalTime().toString().substring(0, 5)))
                }
                token = r.pageToken
            } while (token != null)
        }
        return JSONArray(days.values.toList())
    }

    fun onResult() {
        if (status() != "ok") { reply("onHealth", JSONObject().put("status", status())); return }
        scope.launch {
            try { reply("onHealth", grantedJson().put("asked", true)) }
            catch (e: Exception) { reply("onHealth", JSONObject().put("status", "error").put("error", e.message ?: e.toString())) }
        }
    }

    /** Abre a Conexão Saúde (Health Connect) na página de permissões do Academia, para permitir manualmente. */
    fun openSettings() {
        val pkg = act.packageName
        val tries = mutableListOf<Intent>()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            tries += Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
        }
        tries += Intent("androidx.health.ACTION_MANAGE_HEALTH_PERMISSIONS").setPackage("com.google.android.apps.healthdata")
            .putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)
        tries += Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
        for (i in tries) {
            try { act.startActivity(i); return } catch (e: Exception) { }
        }
        reply("onHealth", JSONObject().put("status", "error").put("error", "não consegui abrir a Conexão Saúde"))
    }

    /**
     * Sincroniza: grava/atualiza as pesagens [{id,d,hora?,kg,v}], apaga as de ids removidos,
     * e lê gordura e metabolismo basal desde `since` (ms). Responde em onHealthData.
     */
    fun sync(writeJson: String, deleteJson: String, since: Long) {
        scope.launch {
            val out = JSONObject()
            try {
                val g = client.permissionController.getGrantedPermissions()
                val zone = ZoneId.systemDefault()
                // grava
                var written = 0
                if (g.contains(HealthPermission.getWritePermission(WeightRecord::class))) {
                    val arr = JSONArray(writeJson)
                    val recs = (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        val date = LocalDate.parse(o.getString("d"))
                        val hora = o.optString("hora", "")
                        val time = if (hora.matches(Regex("\\d{2}:\\d{2}"))) LocalTime.parse(hora) else LocalTime.of(12, 0)
                        val zdt = date.atTime(time).atZone(zone)
                        WeightRecord(
                            time = zdt.toInstant(),
                            zoneOffset = zdt.offset,
                            weight = Mass.kilograms(o.getDouble("kg")),
                            metadata = Metadata.manualEntry(
                                clientRecordId = ORIGIN_PREFIX + o.getString("id"),
                                clientRecordVersion = o.optLong("v", 0L),
                            ),
                        )
                    }
                    recs.chunked(500).forEach { client.insertRecords(it); written += it.size }
                    val del = JSONArray(deleteJson)
                    val ids = (0 until del.length()).map { ORIGIN_PREFIX + del.getString(it) }
                    if (ids.isNotEmpty()) client.deleteRecords(WeightRecord::class, emptyList(), ids)
                }
                out.put("written", written)
                // lê
                val from = Instant.ofEpochMilli(maxOf(0L, since))
                val fat = JSONArray()
                if (g.contains(HealthPermission.getReadPermission(BodyFatRecord::class))) {
                    var token: String? = null
                    do {
                        val r = client.readRecords(ReadRecordsRequest(BodyFatRecord::class, TimeRangeFilter.after(from), pageToken = token))
                        for (x in r.records) {
                            val z = x.time.atZone(x.zoneOffset ?: zone.rules.getOffset(x.time))
                            fat.put(JSONObject().put("t", x.time.toEpochMilli()).put("d", z.toLocalDate().toString())
                                .put("v", x.percentage.value).put("src", x.metadata.dataOrigin.packageName))
                        }
                        token = r.pageToken
                    } while (token != null)
                }
                val bmr = JSONArray()
                if (g.contains(HealthPermission.getReadPermission(BasalMetabolicRateRecord::class))) {
                    var token: String? = null
                    do {
                        val r = client.readRecords(ReadRecordsRequest(BasalMetabolicRateRecord::class, TimeRangeFilter.after(from), pageToken = token))
                        for (x in r.records) {
                            val z = x.time.atZone(x.zoneOffset ?: zone.rules.getOffset(x.time))
                            bmr.put(JSONObject().put("t", x.time.toEpochMilli()).put("d", z.toLocalDate().toString())
                                .put("v", x.basalMetabolicRate.inKilocaloriesPerDay).put("src", x.metadata.dataOrigin.packageName))
                        }
                        token = r.pageToken
                    } while (token != null)
                }
                out.put("ok", true).put("fat", fat).put("bmr", bmr)
                try { out.put("act", readActivity(g, maxOf(from, Instant.now().minus(java.time.Duration.ofDays(400))), zone)) } catch (e: Exception) { out.put("actError", e.message ?: e.toString()) }
            } catch (e: Exception) {
                out.put("ok", false).put("error", e.message ?: e.toString())
            }
            reply("onHealthData", out)
        }
    }
}
