package br.marcelo.academia

import android.app.Activity
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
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
    )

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
            } catch (e: Exception) {
                out.put("ok", false).put("error", e.message ?: e.toString())
            }
            reply("onHealthData", out)
        }
    }
}
