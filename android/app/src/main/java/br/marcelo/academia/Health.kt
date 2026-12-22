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
        val bg = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        var p = basePerms
        if (hist) p = p + HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY
        if (bg) p = p + HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        return p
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
            .put("bg", g.contains(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND))
            .put("bgAvail", client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                HealthConnectFeatures.FEATURE_STATUS_AVAILABLE)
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
                val fat = HcRead.fat(client, g, from, zone)
                val bmr = HcRead.bmr(client, g, from, zone)
                out.put("ok", true).put("fat", fat).put("bmr", bmr)
                try { out.put("act", HcRead.activity(client, g, maxOf(from, Instant.now().minus(java.time.Duration.ofDays(400))), zone)) } catch (e: Exception) { out.put("actError", e.message ?: e.toString()) }
            } catch (e: Exception) {
                out.put("ok", false).put("error", e.message ?: e.toString())
            }
            reply("onHealthData", out)
        }
    }
}
