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
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin

/** Leitura do Health Connect, usada pelo app aberto (Health) e pela sincronização de fundo (BgWorker). */
object HcRead {
    /** Gordura corporal: [{t, d, v, src}] */
    suspend fun fat(client: HealthConnectClient, g: Set<String>, from: Instant, zone: ZoneId): JSONArray {
        val out = JSONArray()
        if (!g.contains(HealthPermission.getReadPermission(BodyFatRecord::class))) return out
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(BodyFatRecord::class, TimeRangeFilter.after(from), pageToken = token))
            for (x in r.records) {
                val z = x.time.atZone(x.zoneOffset ?: zone.rules.getOffset(x.time))
                out.put(JSONObject().put("t", x.time.toEpochMilli()).put("d", z.toLocalDate().toString())
                    .put("v", x.percentage.value).put("src", x.metadata.dataOrigin.packageName))
            }
            token = r.pageToken
        } while (token != null)
        return out
    }

    /** Metabolismo basal: [{t, d, v, src}] */
    suspend fun bmr(client: HealthConnectClient, g: Set<String>, from: Instant, zone: ZoneId): JSONArray {
        val out = JSONArray()
        if (!g.contains(HealthPermission.getReadPermission(BasalMetabolicRateRecord::class))) return out
        var token: String? = null
        do {
            val r = client.readRecords(ReadRecordsRequest(BasalMetabolicRateRecord::class, TimeRangeFilter.after(from), pageToken = token))
            for (x in r.records) {
                val z = x.time.atZone(x.zoneOffset ?: zone.rules.getOffset(x.time))
                out.put(JSONObject().put("t", x.time.toEpochMilli()).put("d", z.toLocalDate().toString())
                    .put("v", x.basalMetabolicRate.inKilocaloriesPerDay).put("src", x.metadata.dataOrigin.packageName))
            }
            token = r.pageToken
        } while (token != null)
        return out
    }

    /** Apps que gravaram esse tipo de dado no período (lê no máximo algumas páginas). */
    private suspend fun originsOf(client: HealthConnectClient, c: kotlin.reflect.KClass<out Record>, f: TimeRangeFilter): Set<String> {
        val out = mutableSetOf<String>(); var token: String? = null; var pages = 0
        do {
            val r = client.readRecords(ReadRecordsRequest(c, f, pageSize = 1000, pageToken = token))
            r.records.forEach { out += it.metadata.dataOrigin.packageName }
            token = r.pageToken; pages++
        } while (token != null && pages < 10)
        return out
    }

    fun has(g: Set<String>, c: kotlin.reflect.KClass<out Record>) =
        g.contains(HealthPermission.getReadPermission(c))

    fun exName(t: Int): String = when (t) {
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
    fun exLabel(x: ExerciseSessionRecord): String {
        val n = exName(x.exerciseType)
        if (n.isNotEmpty()) return n
        val t = x.title?.trim().orEmpty()
        if (t.isNotEmpty()) return t.replaceFirstChar { it.uppercase() }
        // "outro treino": o detectado sozinho pelo relógio é outro exercício; o iniciado no relógio é o treino da academia
        return if (x.metadata.recordingMethod == androidx.health.connect.client.records.metadata.Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED) "Outro exercício" else "Musculação"
    }

    /** Totais por dia (passos, kcal ativas, FC em repouso e mínima), VO2 máx. e treinos, desde `from`. */
    suspend fun activity(client: HealthConnectClient, g: Set<String>, from: Instant, zone: ZoneId): JSONArray {
        val days = sortedMapOf<String, JSONObject>()
        fun day(d: String) = days.getOrPut(d) { JSONObject().put("d", d) }
        val start = LocalDateTime.ofInstant(from, zone).toLocalDate().atStartOfDay()
        val end = LocalDate.now(zone).plusDays(1).atStartOfDay()
        val metrics = mutableSetOf<AggregateMetric<*>>()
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
                    r.result[HeartRateRecord.BPM_MIN]?.let { o.put("hrmin", it) }
                    r.result[RestingHeartRateRecord.BPM_AVG]?.let { o.put("rhr", it) }
                    if (o.length() > 0) { val dd = day(r.startTime.toLocalDate().toString()); o.keys().forEach { k -> dd.put(k, o.get(k)) } }
                }
                a = b
            }
        }
        // Passos e calorias: o total da Conexão Saúde soma todos os apps que gravaram (celular, relógio, outros apps)
        // e conta em dobro. Soma cada app separado e fica, em cada dia, com o que tiver mais.
        val sm = mutableSetOf<AggregateMetric<*>>()
        if (has(g, StepsRecord::class)) sm += StepsRecord.COUNT_TOTAL
        if (has(g, ActiveCaloriesBurnedRecord::class)) sm += ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL
        if (sm.isNotEmpty()) {
            val origins = mutableSetOf<String>()
            val recent = TimeRangeFilter.after(Instant.now().minus(java.time.Duration.ofDays(30)).coerceAtLeast(from))
            if (has(g, StepsRecord::class)) origins += originsOf(client, StepsRecord::class, recent)
            if (has(g, ActiveCaloriesBurnedRecord::class)) origins += originsOf(client, ActiveCaloriesBurnedRecord::class, recent)
            for (pkg in origins) {
                var a = start
                while (a.isBefore(end)) {
                    val b = minOf(a.plusDays(90), end)
                    val res = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(sm, TimeRangeFilter.between(a, b), Period.ofDays(1),
                        dataOriginFilter = setOf(DataOrigin(pkg))))
                    for (r in res) {
                        val d = r.startTime.toLocalDate().toString()
                        r.result[StepsRecord.COUNT_TOTAL]?.let { if (it > 0) { val dd = day(d); if (it > dd.optLong("steps", 0)) { dd.put("steps", it); dd.put("src", pkg) } } }
                        r.result[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { val k = Math.round(it.inKilocalories)
                            if (k > 0) { val dd = day(d); if (k > dd.optLong("kcal", 0)) dd.put("kcal", k) } }
                    }
                    a = b
                }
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
                    arr.put(JSONObject().put("t", exLabel(x)).put("type", x.exerciseType).put("rm", x.metadata.recordingMethod).put("min", min).put("h", x.startTime.atZone(zone).toLocalTime().toString().substring(0, 5)))
                }
                token = r.pageToken
            } while (token != null)
        }
        return JSONArray(days.values.toList())
    }
}
