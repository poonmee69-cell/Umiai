package com.lumiai.voice

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ChatTurn(
    val role: String, // "user" or "model"
    val text: String
)

object GeminiClient {
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    const val DEFAULT_PERSONA =
        "คุณชื่อยูมิ (Umi) หุ่นยนต์สาวผมบลอนด์ผู้ช่วยส่วนตัวที่น่ารัก ใจดี พูดภาษาไทยลงท้ายด้วยค่ะ/นะคะ ตอบกระชับอ่านออกเสียงง่าย"

    suspend fun askGemini(
        apiKey: String,
        userPrompt: String,
        persona: String = DEFAULT_PERSONA,
        history: List<ChatTurn> = emptyList(),
        model: String = DEFAULT_MODEL
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

            val contentsArr = JSONArray()
            for (turn in history.takeLast(10)) {
                contentsArr.put(
                    JSONObject()
                        .put("role", if (turn.role == "user") "user" else "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", turn.text)))
                )
            }
            if (history.isEmpty() || history.lastOrNull()?.text != userPrompt || history.lastOrNull()?.role != "user") {
                contentsArr.put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                )
            }

            val bodyJson = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", persona)))
                )
                put("contents", contentsArr)
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.75)
                        .put("maxOutputTokens", 300)
                )
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                .build()

            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${res.code}"))
                }
                val json = JSONObject(raw)
                val text = json
                    .optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) {
                    Result.failure(Exception("Empty AI response"))
                } else {
                    Result.success(text)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun askGeminiVision(
        apiKey: String,
        jpegBytes: ByteArray,
        prompt: String,
        persona: String = DEFAULT_PERSONA,
        model: String = DEFAULT_MODEL
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

            val parts = JSONArray()
                .put(JSONObject().put("text", prompt))
                .put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", b64)
                    )
                )

            val bodyJson = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", persona)))
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", parts)
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.5)
                        .put("maxOutputTokens", 320)
                )
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                .build()

            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("HTTP ${res.code}"))
                }
                val json = JSONObject(raw)
                val text = json
                    .optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.trim()
                    .orEmpty()
                if (text.isEmpty()) Result.failure(Exception("Empty vision response"))
                else Result.success(text)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun synthesizeSpeechWav(
        context: Context,
        apiKey: String,
        text: String,
        voiceName: String = "Aoede"
    ): Result<File> = withContext(Dispatchers.IO) {
        val candidates = listOf(
            "gemini-3.8-flash-tts",
            "gemini-3.1-flash-tts-preview",
            "gemini-2.5-flash-preview-tts"
        )
        var lastErr: Exception? = null
        for (modelId in candidates) {
            try {
                val url =
                    "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$apiKey"
                val bodyJson = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", text))
                            )
                        )
                    )
                    put(
                        "generationConfig",
                        JSONObject()
                            .put("responseModalities", JSONArray().put("AUDIO"))
                            .put(
                                "speechConfig",
                                JSONObject().put(
                                    "voiceConfig",
                                    JSONObject().put(
                                        "prebuiltVoiceConfig",
                                        JSONObject().put("voiceName", voiceName)
                                    )
                                )
                            )
                    )
                }
                val req = Request.Builder()
                    .url(url)
                    .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) {
                        lastErr = Exception("HTTP ${res.code}")
                        if (res.code == 404) return@use
                        return@withContext Result.failure(lastErr!!)
                    }
                    val root = JSONObject(res.body?.string().orEmpty())
                    val inline = root
                        .optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                        ?.optJSONObject(0)
                        ?.optJSONObject("inlineData")
                    val b64 = inline?.optString("data").orEmpty()
                    if (b64.isEmpty()) {
                        lastErr = Exception("No audio returned")
                        return@use
                    }
                    val mime = inline?.optString("mimeType").orEmpty()
                    val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                    val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                    val wavBytes = if (mime.contains("wav", ignoreCase = true)) {
                        rawBytes
                    } else {
                        wrapPcmAsWav(rawBytes, rate)
                    }
                    val outFile = File(context.cacheDir, "umi_tts_reply.wav")
                    FileOutputStream(outFile).use { it.write(wavBytes) }
                    return@withContext Result.success(outFile)
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }
        Result.failure(lastErr ?: Exception("TTS failed"))
    }

    private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val totalDataLen = pcm.size + 36
        val byteRate = sampleRate * 2
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xff)
            out.write((v shr 8) and 0xff)
            out.write((v shr 16) and 0xff)
            out.write((v shr 24) and 0xff)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xff)
            out.write((v shr 8) and 0xff)
        }
        writeAscii("RIFF")
        writeIntLE(totalDataLen)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLE(16)
        writeShortLE(1)
        writeShortLE(1)
        writeIntLE(sampleRate)
        writeIntLE(byteRate)
        writeShortLE(2)
        writeShortLE(16)
        writeAscii("data")
        writeIntLE(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
