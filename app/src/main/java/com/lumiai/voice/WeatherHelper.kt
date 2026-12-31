package com.lumiai.voice

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class WeatherReport(
    val temperatureC: Double,
    val weatherCode: Int,
    val isRaining: Boolean,
    val isSnowing: Boolean,
    val descriptionTh: String,
    val spokenMessage: String
)

object WeatherHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @SuppressLint("MissingPermission")
    fun getBestLastLocation(context: Context): Location? {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (p in providers) {
                val loc = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null }
                if (loc != null && (best == null || loc.accuracy < best.accuracy)) {
                    best = loc
                }
            }
            best
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchCurrentWeather(lat: Double, lon: Double): Result<WeatherReport> =
        withContext(Dispatchers.IO) {
            try {
                val url =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,precipitation,rain,snowfall,weather_code&timezone=auto"
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) {
                        return@withContext Result.failure(Exception("HTTP ${res.code}"))
                    }
                    val root = JSONObject(res.body?.string().orEmpty())
                    val cur = root.getJSONObject("current")
                    val temp = cur.optDouble("temperature_2m", 0.0)
                    val rain = cur.optDouble("rain", 0.0)
                    val snow = cur.optDouble("snowfall", 0.0)
                    val code = cur.optInt("weather_code", 0)

                    val isSnowing = snow > 0.0 || code in 71..77 || code in 85..86
                    val isRaining = !isSnowing && (rain > 0.0 || code in 51..67 || code in 80..82 || code in 95..99)
                    val desc = mapWmoCodeToThai(code)
                    val tempStr = String.format("%.1f", temp)

                    val spoken = when {
                        isSnowing -> "แจ้งเตือนค่ะ ตอนนี้แถวนี้มีหิมะตก ($desc) อุณหภูมิ $tempStr องศา อย่าลืมใส่เสื้อกันหนาวอุ่นๆ นะคะ"
                        isRaining -> "แจ้งเตือนค่ะ ตอนนี้แถวนี้มีฝนตก ($desc) อุณหภูมิ $tempStr องศา อย่าลืมพกร่มด้วยนะคะ"
                        else -> "ตอนนี้อากาศ $desc อุณหภูมิ $tempStr องศา ยังไม่มีฝนหรือหิมะตกค่ะ"
                    }

                    Result.success(
                        WeatherReport(
                            temperatureC = temp,
                            weatherCode = code,
                            isRaining = isRaining,
                            isSnowing = isSnowing,
                            descriptionTh = desc,
                            spokenMessage = spoken
                        )
                    )
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun mapWmoCodeToThai(code: Int): String = when (code) {
        0 -> "ท้องฟ้าแจ่มใส"
        1, 2 -> "มีเมฆบางส่วน"
        3 -> "มีเมฆมาก"
        45, 48 -> "มีหมอกลง"
        51, 53, 55 -> "ฝนปรอยๆ"
        56, 57 -> "ฝนน้ำแข็งปรอยๆ"
        61 -> "ฝนตกเล็กน้อย"
        63 -> "ฝนตกปานกลาง"
        65 -> "ฝนตกหนัก"
        66, 67 -> "ฝนน้ำแข็ง"
        71 -> "หิมะตกเล็กน้อย"
        73 -> "หิมะตกปานกลาง"
        75 -> "หิมะตกหนัก"
        77 -> "เกล็ดหิมะตก"
        80, 81, 82 -> "ฝนตกเป็นหย่อมๆ"
        85, 86 -> "หิมะตกเป็นช่วงๆ"
        95, 96, 99 -> "พายุฝนฟ้าคะนอง"
        else -> "สภาพอากาศปกติ"
    }
}
