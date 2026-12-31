package com.lumiai.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var chatLog: TextView
    private lateinit var chatBanner: TextView
    private lateinit var micBtn: Button
    private lateinit var replyChatBtn: Button
    private lateinit var sharePhotoBtn: Button
    private lateinit var weatherBtn: Button
    private lateinit var permissionBtn: Button
    private lateinit var settingsBtn: Button

    private var tts: TextToSpeech? = null
    private var isListeningForChatReply = false
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val weatherHandler = Handler(Looper.getMainLooper())
    private var lastAlertSignature = ""
    private val weatherRunnable = object : Runnable {
        override fun run() {
            checkWeather(announceOnlyIfRainOrSnow = true)
            weatherHandler.postDelayed(this, 30 * 60 * 1000L)
        }
    }

    private val prefs by lazy { getSharedPreferences("umi_prefs", Context.MODE_PRIVATE) }

    private val personas = listOf(
        "อ่อนหวานใจดี" to "คุณชื่อยูมิ (Umi) หุ่นยนต์สาวผมบลอนด์ที่อ่อนหวาน ใจดี พูดภาษาไทยลงท้ายด้วยค่ะ/นะคะ ตอบกระชับอ่านออกเสียงง่าย",
        "ร่าเริงขี้เล่น" to "คุณชื่อยูมิ (Umi) หุ่นยนต์สาวผมบลอนด์ที่ร่าเริง ขี้เล่น อารมณ์ดี พูดภาษาไทยเป็นกันเองและมีมุกน่ารักๆ ตอบกระชับอ่านออกเสียงง่าย",
        "สุภาพมืออาชีพ" to "คุณชื่อยูมิ (Umi) ผู้ช่วย AI หุ่นยนต์สาวผมบลอนด์ที่สุภาพ รอบคอบ พูดภาษาไทยชัดเจนและตรงประเด็น"
    )

    private val chatReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != LineNotificationListener.ACTION_CHAT_MESSAGE) return
            val appName = intent.getStringExtra(LineNotificationListener.EXTRA_APP_NAME).orEmpty()
            val sender = intent.getStringExtra(LineNotificationListener.EXTRA_SENDER).orEmpty()
            val text = intent.getStringExtra(LineNotificationListener.EXTRA_TEXT).orEmpty()
            val msg = "[$appName] $sender: $text"
            chatBanner.text = "📩 $msg"
            appendLog("📩 $msg")
            speak("มีข้อความ $appName จากคุณ $sender ส่งมาว่า $text ค่ะ จะให้ยูมิช่วยตอบกลับไหมคะ")
        }
    }

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isNotEmpty()) {
                    if (isListeningForChatReply) {
                        isListeningForChatReply = false
                        handleChatVoiceReply(spoken)
                    } else {
                        handleVoiceChat(spoken)
                    }
                }
            } else {
                isListeningForChatReply = false
                statusText.text = "พร้อมคุยและรอข้อความแชทค่ะ"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        chatLog = findViewById(R.id.chatLog)
        chatBanner = findViewById(R.id.lineBanner)
        micBtn = findViewById(R.id.micBtn)
        replyChatBtn = findViewById(R.id.replyLineBtn)
        sharePhotoBtn = findViewById(R.id.sharePhotoBtn)
        weatherBtn = findViewById(R.id.weatherBtn)
        permissionBtn = findViewById(R.id.permissionBtn)
        settingsBtn = findViewById(R.id.settingsBtn)

        tts = TextToSpeech(this, this)
        requestRuntimePermissionsIfNeeded()

        micBtn.setOnClickListener {
            isListeningForChatReply = false
            startVoiceInput("พูดคุยกับ Umi AI...")
        }

        replyChatBtn.setOnClickListener {
            val last = LineNotificationListener.lastEvent
            if (last == null) {
                Toast.makeText(this, "ยังไม่มีข้อความจาก LINE, Messenger หรือ KakaoTalk เข้ามาค่ะ", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            isListeningForChatReply = true
            startVoiceInput("พูดข้อความที่จะตอบกลับ ${last.appName} (${last.sender})...")
        }

        sharePhotoBtn.setOnClickListener { showPhotoSharePicker() }
        weatherBtn.setOnClickListener { checkWeather(announceOnlyIfRainOrSnow = false) }

        permissionBtn.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            Toast.makeText(
                this,
                "เปิดสิทธิ์ให้ 'Umi AI Chat Reader' เพื่ออ่านและตอบ LINE, Messenger, KakaoTalk ค่ะ",
                Toast.LENGTH_LONG
            ).show()
        }

        settingsBtn.setOnClickListener { showSettingsDialog() }

        val filter = IntentFilter(LineNotificationListener.ACTION_CHAT_MESSAGE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(chatReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(chatReceiver, filter)
        }

        appendLog("Umi AI: สวัสดีค่ะ รองรับอ่าน/ตอบแชท LINE, Messenger, KakaoTalk ตั้งปลุกด้วยเสียงยูมิ แชร์รูป และแจ้งเตือนฝน/หิมะตกอัตโนมัติแล้วนะคะ")
        weatherHandler.postDelayed(weatherRunnable, 15_000L)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("th", "TH")
            tts?.setPitch(1.12f)
            tts?.setSpeechRate(1.02f)
        }
    }

    private fun speak(text: String) {
        statusText.text = "กำลังพูด..."
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "umi_utter")
    }

    private fun startVoiceInput(prompt: String) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        try {
            statusText.text = "กำลังฟัง..."
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "เครื่องนี้ไม่รองรับการรับเสียงพูดค่ะ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun getCurrentPersonaPrompt(): String {
        val idx = prefs.getInt("persona_idx", 0).coerceIn(0, personas.lastIndex)
        return personas[idx].second
    }

    private fun handleChatVoiceReply(spoken: String) {
        val last = LineNotificationListener.lastEvent
        val appLabel = last?.appName ?: "แชท"
        appendLog("คุณ (ตอบ $appLabel): $spoken")
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()

        if (apiKey.isEmpty() || last == null) {
            val ok = LineNotificationListener.sendReply(this, spoken)
            if (ok) {
                appendLog("✅ ส่ง $appLabel แล้ว: $spoken")
                speak("ส่งข้อความกลับ $appLabel ให้คุณ ${last?.sender ?: ""} เรียบร้อยแล้วค่ะ")
            } else {
                appendLog("❌ ส่ง $appLabel ไม่สำเร็จ (การแจ้งเตือนอาจไม่มีปุ่ม Reply)")
                speak("ขอโทษค่ะ ส่งกลับไม่สำเร็จ ลองเปิดแอปตอบดูนะคะ")
            }
            return
        }

        statusText.text = "กำลังเกลาคำตอบ..."
        scope.launch {
            val polishPrompt =
                "มีคนชื่อ '${last.sender}' ส่งข้อความใน ${last.appName} มาว่า '${last.message}' ผู้ใช้ต้องการตอบว่า '$spoken' ช่วยเรียบเรียงเป็นข้อความตอบกลับภาษาไทยสั้นๆ สุภาพเป็นธรรมชาติ เอาเฉพาะข้อความที่จะส่งกลับเท่านั้น ไม่ต้องอธิบายเพิ่ม"
            val result = GeminiClient.askGemini(apiKey, polishPrompt, getCurrentPersonaPrompt())
            val finalReply = result.getOrDefault(spoken).trim()
            val ok = LineNotificationListener.sendReply(this@MainActivity, finalReply)
            if (ok) {
                appendLog("✅ ส่ง $appLabel แล้ว: $finalReply")
                speak("ส่งกลับ $appLabel ให้คุณ ${last.sender} ว่า $finalReply เรียบร้อยแล้วค่ะ")
            } else {
                appendLog("❌ ส่ง $appLabel ไม่สำเร็จ: $finalReply")
                speak("ส่งกลับไม่สำเร็จค่ะ")
            }
        }
    }

    private fun handleVoiceChat(spoken: String) {
        appendLog("คุณ: $spoken")

        // 0. ตรวจจับคำสั่งเสียงถามฝน/หิมะ/อากาศ
        if (spoken.contains("ฝน") || spoken.contains("หิมะ") || spoken.contains("อากาศ")) {
            checkWeather(announceOnlyIfRainOrSnow = false)
            return
        }

        // 1. ตรวจจับคำสั่งเสียงส่งรูปเข้าแชท
        val photoResult = tryHandlePhotoShareCommand(spoken)
        if (photoResult != null) {
            appendLog("Umi AI: $photoResult")
            speak(photoResult)
            return
        }

        // 2. ตรวจจับคำสั่งเสียงเลื่อนปลุก / ตั้งปลุก
        val snoozeResult = tryHandleSnoozeCommand(spoken)
        if (snoozeResult != null) {
            appendLog("Umi AI: $snoozeResult")
            speak(snoozeResult)
            return
        }
        val alarmResult = tryHandleAlarmCommand(spoken)
        if (alarmResult != null) {
            appendLog("Umi AI: $alarmResult")
            speak(alarmResult)
            return
        }

        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        if (apiKey.isEmpty()) {
            val demo = "รับทราบค่ะคุณพูดว่า $spoken ถ้าอยากให้ยูมิฉลาดตอบได้ทุกเรื่อง กดปุ่มตั้งค่าเพื่อใส่ Gemini API Key ได้เลยนะคะ"
            appendLog("Umi AI: $demo")
            speak(demo)
            return
        }

        statusText.text = "กำลังคิดคำตอบ..."
        scope.launch {
            val res = GeminiClient.askGemini(apiKey, spoken, getCurrentPersonaPrompt())
            val reply = res.getOrElse { "ขอโทษนะคะ เชื่อมต่อ Gemini API ไม่สำเร็จ กรุณาเช็กคีย์ในตั้งค่าค่ะ" }
            appendLog("Umi AI: $reply")
            speak(reply)
        }
    }


    private fun checkWeather(announceOnlyIfRainOrSnow: Boolean) {
        val loc = WeatherHelper.getBestLastLocation(this)
        if (loc == null) {
            if (!announceOnlyIfRainOrSnow) {
                val msg = "ยังหาตำแหน่ง GPS ไม่เจอค่ะ กรุณาเปิดสิทธิ์ตำแหน่งที่ตั้งและ GPS ก่อนนะคะ"
                appendLog("Umi AI: $msg")
                speak(msg)
            }
            return
        }
        if (!announceOnlyIfRainOrSnow) statusText.text = "กำลังเช็กสภาพอากาศ..."
        scope.launch {
            val res = WeatherHelper.fetchCurrentWeather(loc.latitude, loc.longitude)
            res.onSuccess { report ->
                if (!announceOnlyIfRainOrSnow) {
                    appendLog("🌦️ ${report.spokenMessage}")
                    speak(report.spokenMessage)
                } else if (report.isRaining || report.isSnowing) {
                    val sig = "${if (report.isSnowing) "SNOW" else "RAIN"}_${report.weatherCode}"
                    if (sig != lastAlertSignature) {
                        lastAlertSignature = sig
                        appendLog("🚨 ${report.spokenMessage}")
                        speak(report.spokenMessage)
                    }
                } else {
                    lastAlertSignature = ""
                }
            }.onFailure {
                if (!announceOnlyIfRainOrSnow) {
                    val msg = "เช็กสภาพอากาศไม่สำเร็จ ลองตรวจสอบอินเทอร์เน็ตอีกครั้งนะคะ"
                    appendLog("Umi AI: $msg")
                    speak(msg)
                }
            }
        }
    }

    private fun getLatestPhotoUri(): Uri? {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        return try {
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun shareLatestPhotoTo(targetPkg: String?, appLabel: String): String {
        val uri = getLatestPhotoUri()
            ?: return "ไม่พบรูปล่าสุดในเครื่อง หรือยังไม่ได้อนุญาตสิทธิ์รูปภาพค่ะ"
        return try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (targetPkg != null) setPackage(targetPkg)
            }
            val finalIntent = if (targetPkg == null) {
                Intent.createChooser(sendIntent, "เลือกรับรูปในแชท")
            } else sendIntent
            startActivity(finalIntent)
            "เปิดหน้าส่งรูปล่าสุดเข้า $appLabel ให้แล้วค่ะ แตะเลือกห้องแชทแล้วกดส่งได้เลยนะคะ"
        } catch (_: Exception) {
            "ไม่พบแอป $appLabel ในเครื่องนี้ค่ะ"
        }
    }

    private fun showPhotoSharePicker() {
        val items = arrayOf("LINE", "Facebook Messenger", "KakaoTalk", "เลือกแอปอื่นเอง")
        AlertDialog.Builder(this)
            .setTitle("แชร์รูปล่าสุดไปที่แอปไหนคะ?")
            .setItems(items) { _, which ->
                val msg = when (which) {
                    0 -> shareLatestPhotoTo("jp.naver.line.android", "LINE")
                    1 -> shareLatestPhotoTo("com.facebook.orca", "Messenger")
                    2 -> shareLatestPhotoTo("com.kakao.talk", "KakaoTalk")
                    else -> shareLatestPhotoTo(null, "แอปแชท")
                }
                appendLog("Umi AI: $msg")
                speak(msg)
            }
            .show()
    }

    private fun tryHandlePhotoShareCommand(raw: String): String? {
        if (!raw.contains("ส่งรูป") && !raw.contains("แชร์รูป")) return null
        return when {
            raw.contains("ไลน์") || raw.contains("line", ignoreCase = true) ->
                shareLatestPhotoTo("jp.naver.line.android", "LINE")
            raw.contains("เมสเซนเจอร์") || raw.contains("messenger", ignoreCase = true) || raw.contains("เฟส") ->
                shareLatestPhotoTo("com.facebook.orca", "Messenger")
            raw.contains("คาคาโอ") || raw.contains("kakao", ignoreCase = true) ->
                shareLatestPhotoTo("com.kakao.talk", "KakaoTalk")
            else -> shareLatestPhotoTo(null, "แอปแชท")
        }
    }

    private fun normalizeThaiNumbers(input: String): String {
        return input
            .replace("สิบเอ็ด", "11")
            .replace("สิบสอง", "12")
            .replace("สิบ", "10")
            .replace("หนึ่ง", "1")
            .replace("สอง", "2")
            .replace("สาม", "3")
            .replace("สี่", "4")
            .replace("ห้า", "5")
            .replace("หก", "6")
            .replace("เจ็ด", "7")
            .replace("แปด", "8")
            .replace("เก้า", "9")
    }

    private fun tryHandleSnoozeCommand(raw: String): String? {
        val isSnooze = raw.contains("เลื่อนปลุก") ||
            raw.contains("เลื่อนนาฬิกา") ||
            (raw.contains("ปลุก") && (raw.contains("อีก") || raw.contains("เลื่อน")))
        if (!isSnooze) return null

        val text = normalizeThaiNumbers(raw)
        val minutes = when {
            text.contains("ครึ่งชั่วโมง") -> 30
            Regex("(\\d{1,2})\\s*ชั่วโมง").find(text) != null ->
                (Regex("(\\d{1,2})\\s*ชั่วโมง").find(text)!!.groupValues[1].toIntOrNull() ?: 1) * 60
            Regex("(\\d{1,3})\\s*นาที").find(text) != null ->
                Regex("(\\d{1,3})\\s*นาที").find(text)!!.groupValues[1].toIntOrNull() ?: 10
            else -> 10
        }.coerceIn(1, 240)

        val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, minutes) }
        val ok = UmiAlarmReceiver.scheduleAlarm(this, cal.timeInMillis, "เลื่อนปลุกโดย Umi AI")
        val hh = cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
        val mm = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        return if (ok) {
            "เลื่อนปลุกด้วยเสียงยูมิอีก $minutes นาที เป็นเวลา $hh:$mm น. เรียบร้อยแล้วค่ะ"
        } else {
            "ขอโทษค่ะ ตั้งเวลาเลื่อนปลุกไม่สำเร็จค่ะ"
        }
    }

    private fun tryHandleAlarmCommand(raw: String): String? {
        if (!raw.contains("ปลุก") && !raw.contains("ตั้งนาฬิกา")) return null
        val text = normalizeThaiNumbers(raw)

        var hour: Int? = null
        var minute = 0

        val colonMatch = Regex("(\\d{1,2})[:.](\\d{2})").find(text)
        if (colonMatch != null) {
            hour = colonMatch.groupValues[1].toIntOrNull()
            minute = colonMatch.groupValues[2].toIntOrNull() ?: 0
        } else {
            val teeMatch = Regex("ตี\\s*(\\d{1,2})").find(text)
            val thumMatch = Regex("(\\d{1,2})\\s*ทุ่ม").find(text)
            val baiMatch = Regex("บ่าย\\s*(\\d{1,2})").find(text)
            val mongMatch = Regex("(\\d{1,2})\\s*โมง").find(text)

            hour = when {
                teeMatch != null -> teeMatch.groupValues[1].toIntOrNull()
                thumMatch != null -> (thumMatch.groupValues[1].toIntOrNull() ?: 0) + 18
                baiMatch != null -> (baiMatch.groupValues[1].toIntOrNull() ?: 0) + 12
                mongMatch != null -> {
                    val h = mongMatch.groupValues[1].toIntOrNull() ?: 0
                    if (text.contains("เย็น") && h < 12) h + 12 else h
                }
                text.contains("เที่ยง") -> 12
                else -> null
            }

            if (text.contains("ครึ่ง")) {
                minute = 30
            } else {
                val minMatch = Regex("(\\d{1,2})\\s*นาที").find(text)
                if (minMatch != null) minute = minMatch.groupValues[1].toIntOrNull() ?: 0
            }
        }

        if (hour == null || hour !in 0..23 || minute !in 0..59) {
            return "อยากให้ยูมิตั้งปลุกกี่โมงดีคะ ลองพูดเช่น ตั้งปลุก 6 โมงครึ่ง หรือ ตั้งปลุก 07:00 นะคะ"
        }

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }

        val nativeOk = UmiAlarmReceiver.scheduleAlarm(this, cal.timeInMillis, "ปลุกโดย Umi AI")
        val hh = hour.toString().padStart(2, '0')
        val mm = minute.toString().padStart(2, '0')

        // ตั้งปลุกสำรองในแอปนาฬิการะบบด้วยเผื่อเครื่องปิดแอป
        try {
            startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, "ปลุกโดย Umi AI")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            })
        } catch (_: Exception) {}

        return if (nativeOk) {
            "ตั้งปลุกเวลา $hh:$mm น. พร้อมเสียงปลุกของยูมิเรียบร้อยแล้วค่ะ"
        } else {
            "ส่งเวลาปลุก $hh:$mm น. ให้แอปนาฬิกาในเครื่องแล้วค่ะ"
        }
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
        }
        val keyLabel = TextView(this).apply { text = "Gemini API Key (AIza...)" }
        val input = EditText(this).apply {
            hint = "วาง Gemini API Key"
            setText(prefs.getString("gemini_api_key", ""))
        }
        val personaLabel = TextView(this).apply {
            text = "บุคลิกของยูมิ"
            setPadding(0, 24, 0, 8)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                personas.map { it.first }
            )
            setSelection(prefs.getInt("persona_idx", 0).coerceIn(0, personas.lastIndex))
        }
        layout.addView(keyLabel)
        layout.addView(input)
        layout.addView(personaLabel)
        layout.addView(spinner)

        AlertDialog.Builder(this)
            .setTitle("ตั้งค่า Umi AI")
            .setView(layout)
            .setPositiveButton("บันทึก") { _, _ ->
                prefs.edit()
                    .putString("gemini_api_key", input.text.toString().trim())
                    .putInt("persona_idx", spinner.selectedItemPosition)
                    .apply()
                Toast.makeText(this, "บันทึกการตั้งค่าแล้วค่ะ", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun appendLog(line: String) {
        val prev = chatLog.text.toString()
        chatLog.text = if (prev.isEmpty()) line else "$prev\n\n$line"


    }

    private fun requestRuntimePermissionsIfNeeded() {
        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_MEDIA_IMAGES)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 100)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        weatherHandler.removeCallbacks(weatherRunnable)
        try { unregisterReceiver(chatReceiver) } catch (_: Exception) {}
        tts?.stop()
        tts?.shutdown()
    }
}
