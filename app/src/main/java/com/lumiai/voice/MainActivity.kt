package com.lumiai.voice

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.widget.FrameLayout
import android.widget.ImageView
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var modelBadge: TextView
    private lateinit var chatLog: TextView
    private lateinit var chatScroll: ScrollView
    private lateinit var chatBanner: TextView
    private lateinit var micBtn: Button
    private lateinit var sendTextBtn: Button
    private lateinit var replyChatBtn: Button
    private var pendingTextShareTarget: Pair<String?, String>? = null
    private lateinit var visionBtn: Button
    private lateinit var sharePhotoBtn: Button
    private lateinit var bossTranslateBtn: Button
    private lateinit var weatherBtn: Button
    private lateinit var permissionBtn: Button
    private var isListeningForWakeCommand = false
    private var isSpeakingNow = false
    private var pendingBossMode: String? = null // "ko_to_th" or "th_to_ko"
    private val wakeRestartRunnable = Runnable {
        if (prefs.getBoolean("wake_word_enabled", false) && !isSpeakingNow && !isListeningForChatReply && pendingBossMode == null) {
            startWakeWordListen()
        }
    }
    private lateinit var settingsBtn: Button
    private lateinit var avatarRig: FrameLayout
    private lateinit var imgIdle: ImageView
    private lateinit var imgBlink: ImageView
    private lateinit var imgTalk: ImageView
    private lateinit var weatherBackdrop: WeatherBackdropView
    private var cachedKrwToThb: Double = 0.025
    private var lastSearchUrl: String? = null
    private var lastSearchQuery: String? = null
    private var activeImageDialog: AlertDialog? = null
    private var isAnimatingTalk = false
    private var breathAnimY: ObjectAnimator? = null
    private var breathAnimScale: ObjectAnimator? = null
    private val blinkRunnable = object : Runnable {
        override fun run() {
            if (!isAnimatingTalk) {
                imgBlink.alpha = 1f
                imgTalk.alpha = 0f
                mainHandler.postDelayed({
                    if (!isAnimatingTalk) imgBlink.alpha = 0f
                }, 150L)
            }
            val nextDelay = 2800L + (Math.random() * 2600L).toLong()
            mainHandler.postDelayed(this, nextDelay)
        }
    }
    private var mouthOpen = false
    private val mouthRunnable = object : Runnable {
        override fun run() {
            if (!isAnimatingTalk) return
            mouthOpen = !mouthOpen
            imgBlink.alpha = 0f
            imgTalk.alpha = if (mouthOpen) 1f else 0f
            mainHandler.postDelayed(this, 145L + (Math.random() * 55L).toLong())
        }
    }

    private var tts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningForChatReply = false
    private var afterSpeakAction: (() -> Unit)? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastAlertSignature = ""
    private val chatHistory = mutableListOf<ChatTurn>()

    private val prefs by lazy { getSharedPreferences("umi_prefs", Context.MODE_PRIVATE) }

    private val personas = listOf(
        "อ่อนหวานใจดี" to "คุณชื่อยูมิ (Umi) หุ่นยนต์สาวผมบลอนด์ที่อ่อนหวาน ใจดี พูดภาษาไทยลงท้ายด้วยค่ะ/นะคะ ตอบกระชับอ่านออกเสียงง่าย",
        "ร่าเริงขี้เล่น" to "คุณชื่อยูมิ (Umi) หุ่นยนต์สาวผมบลอนด์ที่ร่าเริง ขี้เล่น อารมณ์ดี พูดภาษาไทยเป็นกันเองและมีมุกน่ารักๆ ตอบกระชับอ่านออกเสียงง่าย",
        "สุภาพมืออาชีพ" to "คุณชื่อยูมิ (Umi) ผู้ช่วย AI หุ่นยนต์สาวผมบลอนด์ที่สุภาพ รอบคอบ พูดภาษาไทยชัดเจนและตรงประเด็น"
    )

    private val geminiVoices = listOf("Aoede", "Kore", "Leda", "Zephyr")

    private val weatherRunnable = object : Runnable {
        override fun run() {
            checkWeather(announceOnlyIfRainOrSnow = true)
            mainHandler.postDelayed(this, 30 * 60 * 1000L)
        }
    }

    private val chatReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != LineNotificationListener.ACTION_CHAT_MESSAGE) return
            val appName = intent.getStringExtra(LineNotificationListener.EXTRA_APP_NAME).orEmpty()
            val sender = intent.getStringExtra(LineNotificationListener.EXTRA_SENDER).orEmpty()
            val text = intent.getStringExtra(LineNotificationListener.EXTRA_TEXT).orEmpty()
            val msg = "[$appName] $sender: $text"
            chatBanner.text = "📩 $msg"
            appendLog("📩 $msg")

            val handsFree = prefs.getBoolean("hands_free_reply", true)
            if (handsFree) {
                speak(
                    "มีข้อความ $appName จากคุณ $sender ส่งมาว่า $text ค่ะ พูดคำตอบได้เลยนะคะ หรือพูดว่ายกเลิกถ้าไม่ต้องการตอบค่ะ"
                ) {
                    // พูดจบแล้วเปิดไมค์ฟังอัตโนมัติโดยไม่ต้องกดปุ่ม!
                    startHandsFreeChatReplyListen()
                }
            } else {
                speak("มีข้อความ $appName จากคุณ $sender ส่งมาว่า $text ค่ะ กดปุ่มตอบแชทเพื่อพูดตอบได้นะคะ")
            }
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
                    val shareTarget = pendingTextShareTarget
                    if (shareTarget != null) {
                        pendingTextShareTarget = null
                        val reply = openTextShareTo(shareTarget.first, shareTarget.second, spoken)
                        appendLog("Umi AI: $reply")
                        speak(reply)
                        return@registerForActivityResult
                    }
                    val bossMode = pendingBossMode
                    if (bossMode != null) {
                        pendingBossMode = null
                        handleBossTranslation(spoken, bossMode)
                        return@registerForActivityResult
                    }
                    if (isListeningForChatReply) {
                        isListeningForChatReply = false
                        handleChatVoiceReply(spoken)
                    } else {
                        handleVoiceChat(spoken)
                    }
                }
            } else {
                isListeningForChatReply = false
                statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
            }
        }

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap: Bitmap? ->
            if (bitmap != null) {
                analyzeCameraBitmap(bitmap)
            } else {
                statusText.text = "ยกเลิกการถ่ายรูปค่ะ"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        modelBadge = findViewById(R.id.modelBadge)
        chatLog = findViewById(R.id.chatLog)
        chatScroll = findViewById(R.id.chatScroll)
        chatBanner = findViewById(R.id.lineBanner)
        micBtn = findViewById(R.id.micBtn)
        sendTextBtn = findViewById(R.id.sendTextBtn)
        replyChatBtn = findViewById(R.id.replyLineBtn)
        visionBtn = findViewById(R.id.visionBtn)
        sharePhotoBtn = findViewById(R.id.sharePhotoBtn)
        bossTranslateBtn = findViewById(R.id.bossTranslateBtn)
        weatherBtn = findViewById(R.id.weatherBtn)
        permissionBtn = findViewById(R.id.permissionBtn)
        settingsBtn = findViewById(R.id.settingsBtn)
        avatarRig = findViewById(R.id.avatarRig)
        imgIdle = findViewById(R.id.imgIdle)
        imgBlink = findViewById(R.id.imgBlink)
        imgTalk = findViewById(R.id.imgTalk)
        weatherBackdrop = findViewById(R.id.weatherBackdrop)
        applyBackdropMode()
        applySelectedOutfit()
        refreshKrwToThbRate()
        startLivingAnimations()

        updateModelBadge()
        tts = TextToSpeech(this, this)
        setupInAppSpeechRecognizer()
        requestRuntimePermissionsIfNeeded()
        loadChatHistory()

        micBtn.setOnClickListener {
            stopSpeaking()
            isListeningForChatReply = false
            startVoiceInput("พูดคุยกับ Umi AI...")
        }

        replyChatBtn.setOnClickListener {
            stopSpeaking()
            val last = LineNotificationListener.lastEvent
            if (last == null) {
                Toast.makeText(this, "ยังไม่มีข้อความแชทเข้ามาค่ะ", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            isListeningForChatReply = true
            startVoiceInput("พูดคำตอบสำหรับ ${last.appName} (${last.sender})...")
        }

        visionBtn.setOnClickListener {
            stopSpeaking()
            launchCameraVision()
        }

        sendTextBtn.setOnClickListener { showTextSharePicker() }
        sharePhotoBtn.setOnClickListener { showPhotoSharePicker() }
        bossTranslateBtn.setOnClickListener { showBossTranslatorDialog() }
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

        if (prefs.getBoolean("bg_listen_mode", true) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            UmiForegroundService.start(this)
        }

        if (chatHistory.isEmpty()) {
            appendLog("Umi AI v4.0: สวัสดีค่ะ อัปเกรดโฉม 3D CGI ใหม่, ล่ามแปลเกาหลี⇄ไทยคุยบอส, เรียกชื่อ 'ยูมิ' ไร้ปุ่ม และคุม YouTube/TikTok/Facebook (เลื่อนจอ/กดดู/เพิ่มลดเสียง/หยุดเล่น) พร้อมแล้วนะคะ ✨")
        }
        if (prefs.getBoolean("wake_word_enabled", false) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            mainHandler.postDelayed(wakeRestartRunnable, 2000L)
        }
        mainHandler.postDelayed(weatherRunnable, 15_000L)
    }

    private val outfitNames = listOf(
        "ชุดเกราะ 3D ไซไฟ (เดิม)",
        "ชุดหน้าหนาวเกาหลี (ไหมพรมครีม)",
        "ชุดฮูดดี้สบาย ๆ (ขาว-ฟ้า)"
    )

    private val backdropModes = listOf(
        "auto" to "อัตโนมัติตามเวลา/อากาศจริง",
        "morning" to "เช้าแดดอ่อน (แสงทอง)",
        "noon" to "เที่ยงแดดแรง (ฟ้าสดใส)",
        "night" to "กลางคืนดาวระยิบ",
        "rain" to "สายฝนตก",
        "snow" to "หิมะโปรย",
        "off" to "ปิดเอฟเฟกต์"
    )

    private fun applyBackdropMode() {
        val mode = prefs.getString("backdrop_mode", "auto") ?: "auto"
        weatherBackdrop.setBackdropMode(mode)
    }

    private fun refreshKrwToThbRate() {
        scope.launch(Dispatchers.IO) {
            try {
                val client = okhttp3.OkHttpClient()
                val req = okhttp3.Request.Builder()
                    .url("https://api.frankfurter.app/latest?from=KRW&to=THB")
                    .build()
                client.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val json = JSONObject(res.body?.string().orEmpty())
                        val rate = json.optJSONObject("rates")?.optDouble("THB", 0.0) ?: 0.0
                        if (rate > 0.001) {
                            cachedKrwToThb = rate
                            prefs.edit().putString("krw_thb_rate", rate.toString()).apply()
                        }
                    }
                }
            } catch (_: Exception) {
                val saved = prefs.getString("krw_thb_rate", null)?.toDoubleOrNull()
                if (saved != null && saved > 0.001) cachedKrwToThb = saved
            }
        }
    }

    private fun applySelectedOutfit() {
        val idx = prefs.getInt("outfit_idx", 0).coerceIn(0, outfitNames.lastIndex)
        val (idleRes, blinkRes, talkRes) = when (idx) {
            1 -> Triple(R.drawable.outfit_winter_idle, R.drawable.outfit_winter_blink, R.drawable.outfit_winter_talk)
            2 -> Triple(R.drawable.outfit_hoodie_idle, R.drawable.outfit_hoodie_blink, R.drawable.outfit_hoodie_talk)
            else -> Triple(R.drawable.umi_idle, R.drawable.umi_blink, R.drawable.umi_talk)
        }
        imgIdle.setImageResource(idleRes)
        imgBlink.setImageResource(blinkRes)
        imgTalk.setImageResource(talkRes)
    }

    private fun updateModelBadge() {
        val handsFree = prefs.getBoolean("hands_free_reply", true)
        val cloudVoice = prefs.getBoolean("use_cloud_tts", true)
        val modeTag = if (handsFree) "ไร้ปุ่ม" else "กดปุ่ม"
        val voiceTag = if (cloudVoice) "เสียง AI" else "เสียงเครื่อง"
        val bgTag = if (prefs.getBoolean("bg_listen_mode", true)) " • พับจอ" else ""
        val wakeTag = if (prefs.getBoolean("wake_word_enabled", false)) " • เรียกชื่อ" else ""
        modelBadge.text = "v5.2 • 3D • $modeTag • $voiceTag$bgTag$wakeTag"
    }

    private fun setupInAppSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    statusText.text = "🎙️ กำลังฟังคำตอบแชท... พูดได้เลยค่ะ"
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    statusText.text = "กำลังประมวลผลคำพูด..."
                }
                override fun onError(error: Int) {
                    val wasChat = isListeningForChatReply
                    isListeningForChatReply = false
                    isListeningForWakeCommand = false
                    statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                    if (!wasChat && prefs.getBoolean("wake_word_enabled", false) && !isSpeakingNow && pendingBossMode == null) {
                        mainHandler.removeCallbacks(wakeRestartRunnable)
                        mainHandler.postDelayed(wakeRestartRunnable, 1200L)
                    }
                }
                override fun onResults(results: Bundle?) {
                    val wasChat = isListeningForChatReply
                    isListeningForChatReply = false
                    isListeningForWakeCommand = false
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (spoken.isEmpty()) {
                        statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                        if (!wasChat && prefs.getBoolean("wake_word_enabled", false)) {
                            mainHandler.postDelayed(wakeRestartRunnable, 900L)
                        }
                        return
                    }
                    if (wasChat) {
                        if (spoken.contains("ยกเลิก") || spoken.contains("ไม่ต้องตอบ") || spoken == "ข้าม") {
                            appendLog("Umi AI: ยกเลิกการตอบแชทค่ะ")
                            speak("รับทราบค่ะ ยกเลิกการตอบแชทแล้วนะคะ")
                        } else {
                            handleChatVoiceReply(spoken)
                        }
                        return
                    }
                    // Wake word mode: จับคำว่า "ยูมิ" / "umi"
                    val lower = spoken.lowercase(Locale.ROOT)
                    if (lower.contains("ยูมิ") || lower.contains("umi")) {
                        val stripped = spoken
                            .replace(Regex("(?i)(ยูมิ|umi)"), "")
                            .trim(' ', ',', '.')
                            .removeSuffix("ค่ะ").removeSuffix("ครับ").removeSuffix("คะ").trim()
                        if (stripped.isEmpty()) {
                            speak("ว่าไงคะ") {
                                startVoiceInput("พูดคำสั่งได้เลยค่ะ...")
                            }
                        } else {
                            handleVoiceChat(stripped)
                        }
                    } else if (prefs.getBoolean("wake_word_enabled", false)) {
                        mainHandler.postDelayed(wakeRestartRunnable, 900L)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startHandsFreeChatReplyListen() {
        mainHandler.post {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                statusText.text = "ยังไม่ได้อนุญาตไมโครโฟนค่ะ"
                return@post
            }
            if (speechRecognizer == null) {
                isListeningForChatReply = true
                startVoiceInput("พูดคำตอบแชท...")
                return@post
            }
            try {
                isListeningForChatReply = true
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                speechRecognizer?.startListening(i)
            } catch (_: Exception) {
                isListeningForChatReply = false
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("th", "TH")
            tts?.setPitch(1.12f)
            tts?.setSpeechRate(1.02f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        stopMouthAnimation()
                        isSpeakingNow = false
                        statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                        val cb = afterSpeakAction
                        afterSpeakAction = null
                        if (cb != null) {
                            cb.invoke()
                        } else if (prefs.getBoolean("wake_word_enabled", false)) {
                            mainHandler.postDelayed(wakeRestartRunnable, 900L)
                        }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        stopMouthAnimation()
                        isSpeakingNow = false
                        statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                        afterSpeakAction = null
                        if (prefs.getBoolean("wake_word_enabled", false)) {
                            mainHandler.postDelayed(wakeRestartRunnable, 900L)
                        }
                    }
                }
            })
        }
    }


    private fun startLivingAnimations() {
        avatarRig.pivotY = resources.displayMetrics.heightPixels.toFloat()
        breathAnimY = ObjectAnimator.ofFloat(avatarRig, "translationY", 0f, -10f, 0f).apply {
            duration = 4200L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        breathAnimScale = ObjectAnimator.ofFloat(avatarRig, "scaleY", 1f, 1.012f, 1f).apply {
            duration = 4200L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        mainHandler.postDelayed(blinkRunnable, 2200L)
    }

    private fun startMouthAnimation() {
        isAnimatingTalk = true
        mainHandler.removeCallbacks(mouthRunnable)
        mainHandler.post(mouthRunnable)
    }

    private fun stopMouthAnimation() {
        isAnimatingTalk = false
        mainHandler.removeCallbacks(mouthRunnable)
        imgTalk.alpha = 0f
        imgBlink.alpha = 0f
    }

    private fun stopSpeaking() {
        afterSpeakAction = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
        tts?.stop()
        stopMouthAnimation()
        isSpeakingNow = false
    }

    private fun speak(text: String, onComplete: (() -> Unit)? = null) {
        stopSpeaking()
        isSpeakingNow = true
        mainHandler.removeCallbacks(wakeRestartRunnable)
        afterSpeakAction = onComplete
        statusText.text = "กำลังพูด..."
        startMouthAnimation()

        val useCloud = prefs.getBoolean("use_cloud_tts", true)
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        val voiceName = prefs.getString("gemini_voice", "Aoede") ?: "Aoede"

        if (useCloud && apiKey.isNotEmpty()) {
            scope.launch {
                val res = GeminiClient.synthesizeSpeechWav(this@MainActivity, apiKey, text, voiceName)
                res.onSuccess { wavFile ->
                    try {
                        val mp = MediaPlayer().apply {
                            setDataSource(wavFile.absolutePath)
                            setOnCompletionListener {
                                it.release()
                                if (mediaPlayer === it) mediaPlayer = null
                                stopMouthAnimation()
                                isSpeakingNow = false
                                statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                                val cb = afterSpeakAction
                                afterSpeakAction = null
                                if (cb != null) {
                                    cb.invoke()
                                } else if (prefs.getBoolean("wake_word_enabled", false)) {
                                    mainHandler.postDelayed(wakeRestartRunnable, 900L)
                                }
                            }
                            setOnErrorListener { player, _, _ ->
                                player.release()
                                if (mediaPlayer === player) mediaPlayer = null
                                speakWithLocalTts(text)
                                true
                            }
                            prepare()
                            start()
                        }
                        mediaPlayer = mp
                    } catch (_: Exception) {
                        speakWithLocalTts(text)
                    }
                }.onFailure {
                    speakWithLocalTts(text)
                }
            }
        } else {
            speakWithLocalTts(text)
        }
    }

    private fun speakWithLocalTts(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "umi_utter_${System.currentTimeMillis()}")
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

    private fun launchCameraVision() {
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        if (apiKey.isEmpty()) {
            val msg = "กรุณาใส่ Gemini API Key ในปุ่มตั้งค่าก่อนใช้กล้องช่วยแปลนะคะ"
            appendLog("Umi AI: $msg")
            speak(msg)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 101)
            Toast.makeText(this, "กรุณาอนุญาตใช้กล้องแล้วแตะปุ่มกล้องแปลอีกครั้งค่ะ", Toast.LENGTH_SHORT).show()
            return
        }
        cameraLauncher.launch(null)
    }

    private fun analyzeCameraBitmap(bitmap: Bitmap) {
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        statusText.text = "📸 ยูมิกำลังดูรูปและแปลให้ค่ะ..."
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        val bytes = baos.toByteArray()

        scope.launch {
            val prompt = "ช่วยดูรูปนี้แล้วอธิบายหรือแปลข้อความในรูปเป็นภาษาไทยสั้นๆ เข้าใจง่าย เหมาะสำหรับอ่านออกเสียงให้ฟังค่ะ"
            val res = GeminiClient.askGeminiVision(apiKey, bytes, prompt, getCurrentPersonaPrompt())
            val reply = res.getOrElse { "ขอโทษค่ะ วิเคราะห์รูปไม่สำเร็จ (${it.message})" }
            addMemoryTurn("user", "[ส่งรูปจากกล้องให้ช่วยดู/แปล]")
            addMemoryTurn("model", reply)
            appendLog("📸 Umi AI: $reply")
            speak(reply)
        }
    }

    private fun getCurrentPersonaPrompt(): String {
        val idx = prefs.getInt("persona_idx", 0).coerceIn(0, personas.lastIndex)
        val thLocale = Locale("th", "TH")
        val nowText = java.text.SimpleDateFormat("EEEEที่ d MMMM yyyy เวลา HH:mm น.", thLocale)
            .format(Calendar.getInstance().time)
        return "${personas[idx].second} (ข้อมูลเวลาปัจจุบันจากเครื่องผู้ใช้: $nowText ให้ตอบวัน/วันที่/เวลาตามข้อมูลนี้เสมอ)"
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

        if (spoken.contains("ดูรูป") || spoken.contains("แปลป้าย") || spoken.contains("อ่านป้าย") || spoken.contains("ถ่ายรูปแปล")) {
            launchCameraVision()
            return
        }
        if (spoken.contains("ฝน") || spoken.contains("หิมะ") || spoken.contains("อากาศ")) {
            checkWeather(announceOnlyIfRainOrSnow = false)
            return
        }
        val photoResult = tryHandlePhotoShareCommand(spoken)
        if (photoResult != null) {
            appendLog("Umi AI: $photoResult")
            speak(photoResult)
            return
        }
        val snoozeResult = tryHandleSnoozeCommand(spoken)
        if (snoozeResult != null) {
            appendLog("Umi AI: $snoozeResult")
            speak(snoozeResult)
            return
        }
        val searchResult = tryHandleWebOrImageSearch(spoken)
        if (searchResult != null) {
            appendLog("Umi AI: $searchResult")
            speak(searchResult)
            return
        }
        val financeResult = tryHandleFinanceCommand(spoken)
        if (financeResult != null) {
            appendLog("Umi AI: $financeResult")
            speak(financeResult)
            return
        }
        val reminderResult = tryHandleReminderCommand(spoken)
        if (reminderResult != null) {
            appendLog("Umi AI: $reminderResult")
            speak(reminderResult)
            return
        }
        val alarmResult = tryHandleAlarmCommand(spoken)
        if (alarmResult != null) {
            appendLog("Umi AI: $alarmResult")
            speak(alarmResult)
            return
        }
        if (spoken.contains("แปลเกาหลี") || spoken.contains("แปลให้บอส") || spoken.contains("แปลคุยบอส")) {
            showBossTranslatorDialog()
            return
        }
        val controlResult = tryHandleControlCommand(spoken)
        if (controlResult != null) {
            appendLog("Umi AI: $controlResult")
            speak(controlResult)
            return
        }
        val friendResult = tryHandleSendFriendMessage(spoken)
        if (friendResult != null) {
            appendLog("Umi AI: $friendResult")
            speak(friendResult)
            return
        }
        val appLaunchResult = tryHandleAppLaunchCommand(spoken)
        if (appLaunchResult != null) {
            appendLog("Umi AI: $appLaunchResult")
            speak(appLaunchResult)
            return
        }

        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        if (apiKey.isEmpty()) {
            val demo = "รับทราบค่ะคุณพูดว่า $spoken ถ้าอยากให้ยูมิฉลาดตอบได้ทุกเรื่องและใช้เสียง AI ธรรมชาติ กดปุ่มตั้งค่าเพื่อใส่ Gemini API Key ได้เลยนะคะ"
            appendLog("Umi AI: $demo")
            speak(demo)
            return
        }

        statusText.text = "กำลังคิดคำตอบ..."
        addMemoryTurn("user", spoken)
        scope.launch {
            val res = GeminiClient.askGemini(apiKey, spoken, getCurrentPersonaPrompt(), chatHistory)
            val reply = res.getOrElse { "ขอโทษนะคะ เชื่อมต่อ Gemini API ไม่สำเร็จ (${it.message})" }
            if (res.isSuccess) addMemoryTurn("model", reply)
            appendLog("Umi AI: $reply")
            speak(reply)
        }
    }

    private fun addMemoryTurn(role: String, text: String) {
        chatHistory.add(ChatTurn(role, text))
        while (chatHistory.size > 16) chatHistory.removeAt(0)
        saveChatHistory()
    }

    private fun saveChatHistory() {
        val arr = JSONArray()
        for (t in chatHistory) {
            arr.put(JSONObject().put("role", t.role).put("text", t.text))
        }
        prefs.edit().putString("chat_history_json", arr.toString()).apply()
    }

    private fun loadChatHistory() {
        val raw = prefs.getString("chat_history_json", "").orEmpty()
        if (raw.isEmpty()) return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val role = obj.optString("role")
                val text = obj.optString("text")
                if (role.isNotEmpty() && text.isNotEmpty()) {
                    chatHistory.add(ChatTurn(role, text))
                    appendLog((if (role == "user") "คุณ: " else "Umi AI: ") + text)
                }
            }
        } catch (_: Exception) {}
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
                weatherBackdrop.setLiveWeather(report.isRaining, report.isSnowing)
                if (prefs.getBoolean("auto_outfit_enabled", false)) {
                    val autoIdx = when {
                        report.temperatureC < 10.0 -> 1 // ชุดหน้าหนาวเกาหลี
                        report.temperatureC <= 22.0 -> 2 // ชุดฮูดดี้สบาย ๆ
                        else -> 0 // ชุดเกราะ 3D ไซไฟ
                    }
                    prefs.edit().putInt("outfit_idx", autoIdx).apply()
                    applySelectedOutfit()
                }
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

    private fun showImageSearchPopup(query: String, url: String) {
        try { activeImageDialog?.dismiss() } catch (_: Exception) {}
        val webView = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = android.webkit.WebViewClient()
            loadUrl(url)
        }
        val dm = resources.displayMetrics
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                webView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (dm.heightPixels * 0.56f).toInt()
                )
            )
        }
        activeImageDialog = AlertDialog.Builder(this)
            .setTitle("🖼️ $query")
            .setView(container)
            .setPositiveButton("🌐 เปิดในเบราว์เซอร์") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    Toast.makeText(this, "เปิดเบราว์เซอร์ไม่สำเร็จค่ะ", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("✕ ปิด", null)
            .setOnDismissListener {
                try { webView.destroy() } catch (_: Exception) {}
                activeImageDialog = null
            }
            .show()
    }

    private fun tryHandleWebOrImageSearch(raw: String): String? {
        val t = raw.trim()
        val lower = t.lowercase(Locale.ROOT)

        // สั่งเปิดเบราว์เซอร์สำหรับรูป/หน้าที่เพิ่งค้นหาล่าสุด (เพื่อซูมหรือเซฟรูป)
        if (lower.contains("เปิดเบราว์เซอร์") || lower.contains("เปิดในเบราว์เซอร์") ||
            lower.contains("เปิดแอปเบราว์เซอร์") || lower.contains("เปิด google image") ||
            lower.contains("เปิดกูเกิลอิมเมจ") || lower.contains("เซฟรูปนี้") || lower.contains("บันทึกรูปนี้")
        ) {
            val url = lastSearchUrl
            if (!url.isNullOrEmpty()) {
                try { activeImageDialog?.dismiss() } catch (_: Exception) {}
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "เปิดหน้า ${lastSearchQuery ?: "ค้นหารูป"} ในเบราว์เซอร์ให้แล้วค่ะ กดค้างที่รูปเพื่อบันทึกได้เลยนะคะ"
                } catch (_: Exception) {
                    "เปิดเบราว์เซอร์ไม่สำเร็จค่ะ"
                }
            }
            return "ยังไม่มีรูปที่ค้นหาล่าสุดค่ะ ลองพูดว่า 'หารูป...' ก่อนนะคะ"
        }

        // ค้นหารูปภาพในเน็ต (แสดงเป็นหน้าต่างป๊อปอัปในแอป Umi AI เลย)
        val imgRegex = Regex("(?:ค้นหารูปภาพ|ค้นหารูป|หารูปภาพ|หารูป|ขอดูรูป|อยากดูรูป|เปิดรูป|ดูรูป|ขอรูป|โชว์รูป|หาภาพ)\\s*(.+)")

        val imgMatch = imgRegex.find(t)
        if (imgMatch != null) {
            val query = imgMatch.groupValues[1]
                .replace(Regex("(?:ในเน็ต|ในกูเกิล|ใน google|ให้หน่อย|หน่อย|ค่ะ|ครับ)$", RegexOption.IGNORE_CASE), "")
                .trim()
            if (query.isNotEmpty()) {
                val url = "https://www.google.com/search?tbm=isch&q=" + Uri.encode(query)
                lastSearchUrl = url
                lastSearchQuery = query
                mainHandler.post { showImageSearchPopup(query, url) }
                return "แสดงรูป $query ให้แล้วค่ะ ถ้าอยากเซฟกด 'เปิดในเบราว์เซอร์' หรือพูดว่า 'เปิดเบราว์เซอร์' ได้เลยนะคะ"
            }
        }

        // ค้นหาข้อมูลทั่วไปในเน็ต (Google Search)
        val webRegex = Regex("^(?:ค้นหาข้อมูล|ค้นหาในเน็ต|ค้นหา|เสิร์ชหา|เสิร์ช)\\s*(.+)")
        val webMatch = webRegex.find(t)
        if (webMatch != null) {
            val query = webMatch.groupValues[1]
                .replace(Regex("(?:ในเน็ต|ในกูเกิล|ใน google|ให้หน่อย|หน่อย|ค่ะ|ครับ)$", RegexOption.IGNORE_CASE), "")
                .trim()
            if (query.isNotEmpty()) {
                val url = "https://www.google.com/search?q=" + Uri.encode(query)
                lastSearchUrl = url
                lastSearchQuery = query
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "กำลังค้นหา $query ในกูเกิลให้แล้วค่ะ"
                } catch (_: Exception) {
                    "เปิดหน้าค้นหาไม่สำเร็จค่ะ"
                }
            }
        }
        return null
    }

    private fun tryHandleFinanceCommand(raw: String): String? {
        val t = raw.trim().replace(",", "")
        if (t.contains("ล้างรายจ่าย") || t.contains("ลบรายจ่ายทั้งหมด")) {
            prefs.edit().remove("expenses_json").apply()
            return "ล้างรายการรายจ่ายทั้งหมดให้แล้วค่ะ"
        }

        if (t.contains("ใช้ไปเท่าไหร่") || t.contains("สรุปรายจ่าย") || t.contains("ยอดรายจ่าย")) {
            val arr = try { JSONArray(prefs.getString("expenses_json", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
            if (arr.length() == 0) return "ยังไม่มีรายการรายจ่ายที่จดไว้ค่ะ ลองพูดว่า 'จดไว้ว่าซื้อข้าว 12000 วอน' นะคะ"
            val curMonth = java.text.SimpleDateFormat("yyyy-MM", Locale.US).format(Calendar.getInstance().time)
            var totalKrw = 0.0
            var count = 0
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("month") == curMonth) {
                    totalKrw += obj.optDouble("krw", 0.0)
                    count++
                }
            }
            val totalThb = totalKrw * cachedKrwToThb
            return "เดือนนี้จดไว้ $count รายการ รวมเป็นเงิน ${String.format("%,.0f", totalKrw)} วอน คิดเป็นเงินไทยประมาณ ${String.format("%,.0f", totalThb)} บาทค่ะ"
        }

        if (t.contains("จดไว้ว่า") || t.contains("จดรายจ่าย") || t.contains("บันทึกค่า")) {
            val m = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:วอน|krw|บาท|won)?", RegexOption.IGNORE_CASE).find(t)
            if (m != null) {
                val amount = m.groupValues[1].toDoubleOrNull() ?: return null
                val isThb = t.contains("บาท") && !t.contains("วอน")
                val krwAmount = if (isThb) amount / cachedKrwToThb else amount
                val thbAmount = krwAmount * cachedKrwToThb
                val curMonth = java.text.SimpleDateFormat("yyyy-MM", Locale.US).format(Calendar.getInstance().time)
                val arr = try { JSONArray(prefs.getString("expenses_json", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
                arr.put(
                    JSONObject()
                        .put("note", raw.trim())
                        .put("krw", krwAmount)
                        .put("month", curMonth)
                        .put("ts", System.currentTimeMillis())
                )
                prefs.edit().putString("expenses_json", arr.toString()).apply()
                return "จดให้แล้วค่ะ ${String.format("%,.0f", krwAmount)} วอน (ประมาณ ${String.format("%,.0f", thbAmount)} บาท)"
            }
        }

        val fxMatch = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:วอน|krw|won)\\s*(?:เป็น)?กี่บาท", RegexOption.IGNORE_CASE).find(t)
        if (fxMatch != null) {
            val krw = fxMatch.groupValues[1].toDoubleOrNull() ?: return null
            val thb = krw * cachedKrwToThb
            return "${String.format("%,.0f", krw)} วอน เท่ากับประมาณ ${String.format("%,.0f", thb)} บาทค่ะ"
        }
        return null
    }

    private fun tryHandleReminderCommand(raw: String): String? {
        val norm = normalizeThaiNumbers(raw.trim())
        if (!norm.contains("เตือน")) return null

        val cal = Calendar.getInstance()
        val noteMatch = Regex("ว่า\\s*(.+)").find(norm)
        val note = noteMatch?.groupValues?.get(1)?.trim().orEmpty().ifEmpty { "ถึงเวลาที่คุณตั้งเตือนไว้แล้วค่ะ" }

        val relMin = Regex("อีก\\s*(\\d+)\\s*นาที").find(norm)
        val relHour = Regex("อีก\\s*(\\d+)\\s*(?:ชั่วโมง|ชม\\.)").find(norm)
        if (relMin != null || relHour != null) {
            val addMin = relMin?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val addHour = relHour?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (addMin > 0 || addHour > 0) {
                cal.add(Calendar.MINUTE, addMin + addHour * 60)
                val ok = UmiAlarmReceiver.scheduleAlarm(this, cal.timeInMillis, "เตือนความจำ: $note")
                val timeStr = java.text.SimpleDateFormat("HH:mm น.", Locale("th", "TH")).format(cal.time)
                return if (ok) "ตั้งเตือน '$note' เวลา $timeStr ให้แล้วค่ะ" else "ตั้งเตือนไม่สำเร็จค่ะ"
            }
        }

        val timeMatch = Regex("(\\d{1,2})[:.](\\d{2})").find(norm)
            ?: Regex("(\\d{1,2})\\s*(?:โมง|นาฬิกา)").find(norm)
        if (timeMatch != null) {
            val hour = timeMatch.groupValues[1].toIntOrNull() ?: return null
            val min = if (timeMatch.groupValues.size > 2) timeMatch.groupValues[2].toIntOrNull() ?: 0 else 0
            if (hour in 0..23 && min in 0..59) {
                if (norm.contains("พรุ่งนี้")) cal.add(Calendar.DAY_OF_YEAR, 1)
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, min)
                cal.set(Calendar.SECOND, 0)
                if (cal.timeInMillis <= System.currentTimeMillis()) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                val ok = UmiAlarmReceiver.scheduleAlarm(this, cal.timeInMillis, "เตือนความจำ: $note")
                val timeStr = java.text.SimpleDateFormat("HH:mm น.", Locale("th", "TH")).format(cal.time)
                return if (ok) "ตั้งเตือน '$note' เวลา $timeStr ให้แล้วค่ะ" else "ตั้งเตือนไม่สำเร็จค่ะ"
            }
        }
        return null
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

    private fun launchByPackages(packages: List<String>, appLabel: String): String? {
        for (pkg in packages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                return try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    "เปิด $appLabel ให้แล้วค่ะ"
                } catch (_: Exception) {
                    null
                }
            }
        }
        return null
    }

    private fun launchByCategory(category: String, appLabel: String): String? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(category)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            "เปิด $appLabel ให้แล้วค่ะ"
        } catch (_: Exception) {
            null
        }
    }

    private fun launchByLabelKeywords(keywords: List<String>, fallbackLabel: String? = null): String? {
        return try {
            val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = packageManager.queryIntentActivities(launcherIntent, 0)
            for (kw in keywords) {
                val cleanKw = kw.trim().lowercase(Locale.ROOT)
                if (cleanKw.isEmpty()) continue
                val matched = apps.firstOrNull { ri ->
                    val label = ri.loadLabel(packageManager).toString().lowercase(Locale.ROOT)
                    val pkg = ri.activityInfo.packageName.lowercase(Locale.ROOT)
                    label.contains(cleanKw) || pkg.contains(cleanKw)
                }
                if (matched != null) {
                    val launchIntent = packageManager.getLaunchIntentForPackage(matched.activityInfo.packageName)
                        ?: continue
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launchIntent)
                    val display = fallbackLabel ?: matched.loadLabel(packageManager).toString()
                    return "เปิด $display ให้แล้วค่ะ"
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun startWakeWordListen() {
        mainHandler.post {
            if (isListeningForChatReply || isSpeakingNow || pendingBossMode != null) return@post
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return@post
            if (speechRecognizer == null) setupInAppSpeechRecognizer()
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }
            try {
                isListeningForWakeCommand = true
                statusText.text = "👂 รอเรียกชื่อ 'ยูมิ'..."
                speechRecognizer?.cancel()
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                isListeningForWakeCommand = false
            }
        }
    }

    private fun startVoiceInputWithLang(prompt: String, langTag: String) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            pendingBossMode = null
            Toast.makeText(this, "เครื่องนี้ไม่รองรับการรับเสียงภาษานี้ค่ะ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showBossTranslatorDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 28, 48, 20)
        }
        val info = TextView(this).apply {
            text = "กดเลือกทิศทางการแปลเพื่อคุยกับเจ้านายเกาหลีได้เลยค่ะ"
            setPadding(0, 0, 0, 20)
        }
        val koToThBtn = Button(this).apply {
            text = "🇰🇷 ฟังเจ้านาย (เกาหลี → พูดไทย)"
            setOnClickListener {
                pendingBossMode = "ko_to_th"
                startVoiceInputWithLang("ให้เจ้านายพูดภาษาเกาหลีได้เลย...", "ko-KR")
            }
        }
        val thToKoBtn = Button(this).apply {
            text = "🇹🇭 พูดกับเจ้านาย (ไทย → เกาหลีสุภาพ)"
            setOnClickListener {
                pendingBossMode = "th_to_ko"
                startVoiceInputWithLang("พูดภาษาไทยที่อยากบอกเจ้านาย...", "th-TH")
            }
        }
        layout.addView(info)
        layout.addView(koToThBtn)
        layout.addView(thToKoBtn)

        AlertDialog.Builder(this)
            .setTitle("🇰🇷⇄🇹🇭 ล่ามแปลคุยบอส")
            .setView(layout)
            .setNegativeButton("ปิด", null)
            .show()
    }

    private fun handleBossTranslation(spoken: String, mode: String) {
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        if (apiKey.isEmpty()) {
            speak("กรุณาใส่ Gemini API Key ในปุ่มตั้งค่าก่อนใช้โหมดแปลภาษานะคะ")
            return
        }
        if (mode == "ko_to_th") {
            appendLog("🇰🇷 เจ้านาย: $spoken")
            statusText.text = "กำลังแปลเป็นภาษาไทย..."
            scope.launch {
                val prompt = "แปลประโยคภาษาเกาหลีนี้เป็นภาษาไทยที่เข้าใจง่ายและเป็นธรรมชาติ ตอบเฉพาะคำแปลภาษาไทยเท่านั้น ไม่ต้องอธิบายเพิ่ม: $spoken"
                val res = GeminiClient.askGemini(apiKey, prompt, "คุณคือล่ามเกาหลี-ไทยมืออาชีพ", emptyList())
                val thText = res.getOrElse { "แปลไม่สำเร็จค่ะ (${it.message})" }
                appendLog("🇹🇭 แปลไทย: $thText")
                speak(thText)
            }
        } else {
            appendLog("🇹🇭 คุณ: $spoken")
            statusText.text = "กำลังแปลเป็นภาษาเกาหลีสุภาพ..."
            scope.launch {
                val prompt = "แปลประโยคภาษาไทยนี้เป็นภาษาเกาหลีแบบสุภาพสำหรับพูดกับเจ้านาย (존댓말) ตอบเฉพาะประโยคเกาหลีเท่านั้น ไม่ต้องอธิบายเพิ่ม: $spoken"
                val res = GeminiClient.askGemini(apiKey, prompt, "คุณคือล่ามไทย-เกาหลีมืออาชีพ ใช้ภาษาเกาหลีสุภาพเท่านั้น", emptyList())
                val koText = res.getOrElse { "번역하지 못했습니다." }
                appendLog("🇰🇷 พูดกับบอส: $koText")
                speakKorean(koText)
            }
        }
    }

    private fun speakKorean(text: String) {
        stopSpeaking()
        isSpeakingNow = true
        statusText.text = "🇰🇷 กำลังพูดภาษาเกาหลี..."
        startMouthAnimation()
        val useCloud = prefs.getBoolean("use_cloud_tts", true)
        val apiKey = prefs.getString("gemini_api_key", "").orEmpty().trim()
        val voiceName = prefs.getString("gemini_voice", "Aoede") ?: "Aoede"
        if (useCloud && apiKey.isNotEmpty()) {
            scope.launch {
                val res = GeminiClient.synthesizeSpeechWav(this@MainActivity, apiKey, text, voiceName)
                res.onSuccess { wavFile ->
                    try {
                        val mp = MediaPlayer().apply {
                            setDataSource(wavFile.absolutePath)
                            setOnCompletionListener {
                                it.release()
                                if (mediaPlayer === it) mediaPlayer = null
                                stopMouthAnimation()
                                isSpeakingNow = false
                                statusText.text = "พร้อมคุยและรอแชทไร้ปุ่มแล้วค่ะ"
                            }
                            setOnErrorListener { player, _, _ ->
                                player.release()
                                if (mediaPlayer === player) mediaPlayer = null
                                speakKoreanLocalTts(text)
                                true
                            }
                            prepare()
                            start()
                        }
                        mediaPlayer = mp
                    } catch (_: Exception) {
                        speakKoreanLocalTts(text)
                    }
                }.onFailure {
                    speakKoreanLocalTts(text)
                }
            }
        } else {
            speakKoreanLocalTts(text)
        }
    }

    private fun speakKoreanLocalTts(text: String) {
        val prevLang = tts?.language
        tts?.language = Locale.KOREAN
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "umi_ko_${System.currentTimeMillis()}")
        mainHandler.postDelayed({
            if (prevLang != null) tts?.language = prevLang
        }, 4500L)
    }

    private fun tryHandleControlCommand(raw: String): String? {
        val t = raw.trim().lowercase(Locale.ROOT)
        val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

        // เพิ่ม/ลด/ปิดเสียง (ทำงานได้ทันที ไม่ต้องเปิด Accessibility)
        if (t.contains("เพิ่มเสียง") || t.contains("เร่งเสียง") || t.contains("ดังขึ้น")) {
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
            return "เพิ่มเสียงให้แล้วค่ะ"
        }
        if (t.contains("ลดเสียง") || t.contains("เบาเสียง") || t.contains("เบาลง")) {
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            return "ลดเสียงให้แล้วค่ะ"
        }
        if (t.contains("เปิดเสียง")) {
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, android.media.AudioManager.FLAG_SHOW_UI)
            return "เปิดเสียงให้แล้วค่ะ"
        }
        if (t.contains("ปิดเสียง") && !t.contains("เปิดเสียง")) {
            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
            return "ปิดเสียงให้แล้วค่ะ"
        }

        // หยุดเล่น / เล่นต่อ (YouTube / TikTok / Facebook Video)
        if (t.contains("หยุดเล่น") || t.contains("หยุดวิดีโอ") || t.contains("หยุดคลิป") || t.contains("เล่นต่อ") || t.contains("พักวิดีโอ") || t.contains("พอส")) {
            return try {
                val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                audio.dispatchMediaKeyEvent(down)
                audio.dispatchMediaKeyEvent(up)
                if (t.contains("เล่นต่อ")) "เล่นต่อให้แล้วค่ะ" else "หยุดเล่นให้แล้วค่ะ"
            } catch (_: Exception) {
                "สั่งควบคุมการเล่นไม่สำเร็จค่ะ"
            }
        }

        // คำสั่งควบคุมหน้าจอผ่าน UmiAccessibilityService
        val isCloseAppCmd = !t.contains("เปิด") && (
            t.contains("ปิดเฟส") || t.contains("ปิดยูทูบ") || t.contains("ปิดติ๊กต๊อก") ||
            t.contains("ปิดแอป") || t.contains("ปิดแอพ") || t.contains("กลับหน้าหลัก")
        )
        val needsA11y = t.contains("เลื่อนลง") || t.contains("เลื่อนขึ้น") || t.contains("คลิปต่อไป") ||
            t.contains("ดูอันต่อไป") || t.contains("เปิดดูเรื่องนี้") || t.contains("เข้าดู") ||
            t.contains("ดูอันนี้") || t.contains("กดดู") || t.contains("ย้อนกลับ") ||
            t.contains("กลับออก") || t.contains("กดกลับ") || isCloseAppCmd

        if (!needsA11y) return null
        if (!UmiAccessibilityService.isEnabled()) {
            return "ยังไม่ได้เปิดสิทธิ์ควบคุมหน้าจอค่ะ เข้าปุ่มตั้งค่าแล้วกด 'เปิดสิทธิ์ควบคุมหน้าจอ' ให้ Umi AI Controller นะคะ"
        }

        return when {
            t.contains("เลื่อนลง") || t.contains("คลิปต่อไป") || t.contains("ดูอันต่อไป") -> {
                if (UmiAccessibilityService.scrollDown()) "เลื่อนลงให้แล้วค่ะ" else "เลื่อนหน้าจอไม่สำเร็จค่ะ"
            }
            t.contains("เลื่อนขึ้น") -> {
                if (UmiAccessibilityService.scrollUp()) "เลื่อนขึ้นให้แล้วค่ะ" else "เลื่อนหน้าจอไม่สำเร็จค่ะ"
            }
            t.contains("เปิดดูเรื่องนี้") || t.contains("เข้าดู") || t.contains("ดูอันนี้") || t.contains("กดดู") -> {
                if (UmiAccessibilityService.tapCenter()) "กดเปิดดูให้แล้วค่ะ" else "กดเปิดดูไม่สำเร็จค่ะ"
            }
            t.contains("ย้อนกลับ") || t.contains("กลับออก") || t.contains("กดกลับ") -> {
                if (UmiAccessibilityService.goBack()) "ย้อนกลับให้แล้วค่ะ" else "ย้อนกลับไม่สำเร็จค่ะ"
            }
            else -> {
                if (UmiAccessibilityService.goHome()) "ปิดหน้าจอแอปให้แล้วค่ะ" else "กลับหน้าหลักไม่สำเร็จค่ะ"
            }
        }
    }

    private fun showTextSharePicker() {
        val options = arrayOf("LINE", "Facebook Messenger", "KakaoTalk", "เลือกแอปอื่นเอง")
        AlertDialog.Builder(this)
            .setTitle("ส่งข้อความไปที่แอปไหนคะ?")
            .setItems(options) { _, which ->
                val target: Pair<String?, String> = when (which) {
                    0 -> "jp.naver.line.android" to "LINE"
                    1 -> "com.facebook.orca" to "Messenger"
                    2 -> "com.kakao.talk" to "KakaoTalk"
                    else -> null to "แอปแชท"
                }
                val quickChoices = arrayOf(
                    "🎤 พูดข้อความเอง",
                    "ถึงบ้านแล้วนะ",
                    "กำลังเดินทางครับ",
                    "กินข้าวหรือยัง",
                    "ขอโทรกลับทีหลังนะครับ",
                    "โอเคครับ รับทราบ"
                )
                AlertDialog.Builder(this)
                    .setTitle("เลือกข้อความส่งเข้า ${target.second}")
                    .setItems(quickChoices) { _, qIdx ->
                        if (qIdx == 0) {
                            pendingTextShareTarget = target
                            startVoiceInput("พูดข้อความที่จะส่งเข้า ${target.second}...")
                        } else {
                            val reply = openTextShareTo(target.first, target.second, quickChoices[qIdx])
                            appendLog("Umi AI: $reply")
                            speak(reply)
                        }
                    }
                    .setNegativeButton("ยกเลิก", null)
                    .show()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun openTextShareTo(targetPkg: String?, appLabel: String, message: String): String {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (targetPkg != null) setPackage(targetPkg)
        }
        return try {
            val intentToStart = if (targetPkg != null) {
                sendIntent
            } else {
                Intent.createChooser(sendIntent, "เลือกแอปส่งข้อความ").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            startActivity(intentToStart)
            "เตรียมข้อความเข้า $appLabel ให้แล้วค่ะ เลือกชื่อเพื่อนแล้วกดส่งได้เลยนะคะ"
        } catch (_: Exception) {
            // ถ้าไม่เจอแพ็กเกจตรง ให้เปิดหน้าแชร์รวมแทน
            try {
                val fallback = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                }
                startActivity(Intent.createChooser(fallback, "เลือกแอปส่งข้อความ").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                "เตรียมข้อความให้แล้วค่ะ เลือกเพื่อนแล้วกดส่งได้เลยนะคะ"
            } catch (_: Exception) {
                "เปิดหน้าส่งข้อความไม่สำเร็จค่ะ"
            }
        }
    }

    private fun tryHandleSendFriendMessage(raw: String): String? {
        val trimmed = raw.trim()

        // แบบที่ 1 (แม่นที่สุด 100%): "ส่งไลน์ว่า ...", "ส่งแมสเซนเจอร์ว่า ...", "ส่งกาเกาว่า ..."
        val directShare = Regex("(?:ส่ง|ทัก|แชท)(?:ข้อความ)?(?:เข้า|ทาง|ใน)?\\s*(ไลน์|line|แมสเซนเจอร์|เมสเซนเจอร์|messenger|กาเกา|คาเคา|kakaotalk|kakao)\\s*ว่า\\s*(.+)", RegexOption.IGNORE_CASE).find(trimmed)
        if (directShare != null) {
            val appWord = directShare.groupValues[1].lowercase(Locale.ROOT)
            val msg = directShare.groupValues[2].trim()
            if (msg.isNotEmpty()) {
                return when {
                    appWord.contains("ไลน์") || appWord.contains("line") ->
                        openTextShareTo("jp.naver.line.android", "LINE", msg)
                    appWord.contains("แมส") || appWord.contains("เมส") || appWord.contains("messenger") ->
                        openTextShareTo("com.facebook.orca", "Messenger", msg)
                    appWord.contains("กาเกา") || appWord.contains("คาเคา") || appWord.contains("kakao") ->
                        openTextShareTo("com.kakao.talk", "KakaoTalk", msg)
                    else ->
                        openTextShareTo(null, "แชท", msg)
                }
            }
        }

        // แบบที่ 2 (อยู่ในห้องแชทแล้ว): "พิมพ์ว่า ...", "ส่งว่า ..."
        val typeOnly = Regex("^(?:พิมพ์ว่า|ส่งว่า|พิมพ์ข้อความว่า|ส่งข้อความว่า)\\s*(.+)").find(trimmed)
        if (typeOnly != null) {
            val msg = typeOnly.groupValues[1].trim()
            if (msg.isNotEmpty()) {
                if (UmiAccessibilityService.isEnabled() && UmiAccessibilityService.typeAndSendMessage(msg)) {
                    return "พิมพ์ส่งข้อความว่า $msg ให้แล้วค่ะ"
                }
                return openTextShareTo(null, "แชท", msg)
            }
        }

        // แบบเก่า (สำรอง): "ส่งข้อความหา <ชื่อ> ว่า <ข้อความ>" — ถ้าไม่เจอชื่อบนจอจะเด้งหน้าเลือกเพื่อนให้แทน
        val legacy = Regex("(?:ส่งข้อความหา|ทัก)\\s*(.+?)\\s*ว่า\\s*(.+)").find(trimmed) ?: return null
        val friendName = legacy.groupValues[1].trim()
        val msg = legacy.groupValues[2].trim()
        if (friendName.isEmpty() || msg.isEmpty()) return null
        if (UmiAccessibilityService.isEnabled()) {
            if (UmiAccessibilityService.tapByText(friendName)) {
                mainHandler.postDelayed({ UmiAccessibilityService.typeAndSendMessage(msg) }, 650L)
                return "กำลังเปิดแชท $friendName และส่งข้อความว่า $msg ค่ะ"
            }
            if (UmiAccessibilityService.typeAndSendMessage(msg)) {
                return "ส่งข้อความว่า $msg ให้แล้วค่ะ"
            }
        }
        return openTextShareTo(null, "แชท", msg)
    }

    private fun tryHandleAppLaunchCommand(raw: String): String? {
        val t = raw.trim().lowercase(Locale.ROOT)
        val hasOpenWord = t.startsWith("เปิด") || t.contains("เปิดแอป") || t.contains("เปิดแอพ") ||
            t.startsWith("เข้า") || t.startsWith("open ") || t.contains("ดูกล้องวงจรปิด")
        if (!hasOpenWord) return null

        // ข้ามคำสั่งตั้งปลุกหรือถ่ายรูปแปลภาษา
        if (t.contains("ปลุกให้") || t.contains("ตั้งปลุก") || t.contains("ตั้งนาฬิกาปลุก")) return null
        if (t.contains("แปล") && t.contains("กล้อง")) return null

        // 1) กล้องวงจรปิด (เช็กชื่อที่ผู้ใช้ตั้งเองก่อน → แพ็กเกจยอดนิยม → ค้นหาจากชื่อแอป)
        if (t.contains("กล้องวงจรปิด") || t.contains("cctv") || t.contains("กล้องบ้าน") || t.contains("กล้องหน้าบ้าน") || t.contains("ดูกล้อง")) {
            val customName = prefs.getString("cctv_app_name", "").orEmpty().trim()
            if (customName.isNotEmpty()) {
                launchByLabelKeywords(listOf(customName), "กล้องวงจรปิด ($customName)")?.let { return it }
            }
            val cctvPkgs = listOf(
                "com.macrovideo.v380pro",
                "com.macrovideo.v380",
                "com.ezviz",
                "com.tplink.iot",
                "com.xiaomi.smarthome",
                "com.mm.android.DMSS",
                "com.connect.enduser",
                "com.xm.csee",
                "com.mm.android.lc",
                "com.tuya.smartlife",
                "com.tuya.smart",
                "com.yoosee",
                "com.reo.link"
            )
            launchByPackages(cctvPkgs, "กล้องวงจรปิด")?.let { return it }
            val cctvKeywords = listOf(
                "v380", "ezviz", "tapo", "cctv", "imou", "dmss", "hik",
                "icsee", "yoosee", "tuya", "smart life", "smartlife", "reolink", "mi home", "กล้อง"
            )
            launchByLabelKeywords(cctvKeywords, "กล้องวงจรปิด")?.let { return it }
            return "ยังหาแอปกล้องวงจรปิดไม่เจอค่ะ ลองเข้าไปที่ปุ่มตั้งค่าแล้วพิมพ์ชื่อแอปกล้องวงจรปิดไว้ เช่น V380 หรือ Tapo นะคะ"
        }

        // 2) แอปโซเชียล / แชท
        if (t.contains("เฟสบุ๊ค") || t.contains("เฟสบุค") || t.contains("เฟซบุ๊ก") || t.contains("facebook") || Regex("เปิด\\s*เฟส").containsMatchIn(t)) {
            return launchByPackages(listOf("com.facebook.katana"), "Facebook")
                ?: launchByLabelKeywords(listOf("facebook", "เฟซบุ๊ก"), "Facebook")
                ?: "ยังหาแอป Facebook ในเครื่องไม่เจอค่ะ"
        }
        if (t.contains("ยูทูบ") || t.contains("ยูทูป") || t.contains("youtube")) {
            return launchByPackages(listOf("com.google.android.youtube"), "YouTube")
                ?: launchByLabelKeywords(listOf("youtube"), "YouTube")
                ?: "ยังหาแอป YouTube ในเครื่องไม่เจอค่ะ"
        }
        if (t.contains("ติ๊กต๊อก") || t.contains("ติ๊กตอก") || t.contains("tiktok")) {
            return launchByPackages(listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"), "TikTok")
                ?: launchByLabelKeywords(listOf("tiktok"), "TikTok")
                ?: "ยังหาแอป TikTok ในเครื่องไม่เจอค่ะ"
        }
        if (t.contains("ไลน์") || t.contains("line")) {
            return launchByPackages(listOf("jp.naver.line.android"), "LINE")
                ?: "ยังหาแอป LINE ในเครื่องไม่เจอค่ะ"
        }
        if (t.contains("แมสเซนเจอร์") || t.contains("เมสเซนเจอร์") || t.contains("messenger")) {
            return launchByPackages(listOf("com.facebook.orca"), "Messenger")
                ?: "ยังหาแอป Messenger ในเครื่องไม่เจอค่ะ"
        }
        if (t.contains("กาเกา") || t.contains("คาเคา") || t.contains("kakaotalk") || t.contains("kakao")) {
            return launchByPackages(listOf("com.kakao.talk"), "KakaoTalk")
                ?: "ยังหาแอป KakaoTalk ในเครื่องไม่เจอค่ะ"
        }

        // 3) แอปสำคัญประจำเครื่อง
        if (t.contains("ปฏิทิน") || t.contains("ปฎิทิน") || t.contains("calendar")) {
            return launchByPackages(
                listOf("com.samsung.android.calendar", "com.google.android.calendar", "com.android.calendar"),
                "ปฏิทิน"
            ) ?: launchByCategory(Intent.CATEGORY_APP_CALENDAR, "ปฏิทิน")
                ?: launchByLabelKeywords(listOf("calendar", "ปฏิทิน"), "ปฏิทิน")
                ?: "ยังหาแอปปฏิทินไม่เจอค่ะ"
        }
        if (t.contains("เครื่องคิดเลข") || t.contains("คิดเลข") || t.contains("calculator")) {
            return launchByPackages(
                listOf("com.sec.android.app.popupcalculator", "com.google.android.calculator", "com.android.calculator2"),
                "เครื่องคิดเลข"
            ) ?: launchByCategory(Intent.CATEGORY_APP_CALCULATOR, "เครื่องคิดเลข")
                ?: launchByLabelKeywords(listOf("calculator", "เครื่องคิดเลข"), "เครื่องคิดเลข")
                ?: "ยังหาแอปเครื่องคิดเลขไม่เจอค่ะ"
        }
        if (t.contains("นาฬิกาปลุก") || t.contains("นาฬิกา") || t.contains("clock") || t.contains("alarm")) {
            val shownAlarm = try {
                startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "เปิดนาฬิกาปลุกให้แล้วค่ะ"
            } catch (_: Exception) { null }
            return shownAlarm
                ?: launchByPackages(
                    listOf("com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock"),
                    "นาฬิกาปลุก"
                )
                ?: launchByLabelKeywords(listOf("clock", "นาฬิกา"), "นาฬิกาปลุก")
                ?: "ยังหาแอปนาฬิกาปลุกไม่เจอค่ะ"
        }
        if (t.contains("แผนที่") || t.contains("แมพ") || t.contains("maps")) {
            return launchByPackages(listOf("com.google.android.apps.maps"), "แผนที่")
                ?: "ยังหาแอป Google Maps ไม่เจอค่ะ"
        }
        if (t.contains("โครม") || t.contains("chrome") || t.contains("เบราว์เซอร์") || t.contains("เว็บ")) {
            return launchByPackages(listOf("com.android.chrome"), "Chrome")
                ?: launchByCategory(Intent.CATEGORY_APP_BROWSER, "เว็บเบราว์เซอร์")
                ?: "ยังหาเว็บเบราว์เซอร์ไม่เจอค่ะ"
        }
        if (t.contains("คลังภาพ") || t.contains("แกลเลอรี") || t.contains("แกลเลอรี่") || t.contains("รูปภาพ") || t.contains("gallery") || t.contains("photos")) {
            return launchByPackages(listOf("com.sec.android.gallery3d", "com.google.android.apps.photos"), "คลังภาพ")
                ?: launchByCategory(Intent.CATEGORY_APP_GALLERY, "คลังภาพ")
                ?: "ยังหาแอปคลังภาพไม่เจอค่ะ"
        }
        if (t.contains("กล้อง") || t.contains("camera")) {
            return try {
                startActivity(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "เปิดกล้องให้แล้วค่ะ"
            } catch (_: Exception) {
                launchByLabelKeywords(listOf("camera", "กล้อง"), "กล้อง")
                    ?: "เปิดกล้องไม่สำเร็จค่ะ"
            }
        }
        if (t.contains("การตั้งค่า") || t.contains("ตั้งค่าเครื่อง") || t.contains("settings")) {
            return try {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "เปิดการตั้งค่าเครื่องให้แล้วค่ะ"
            } catch (_: Exception) { null }
        }
        if (t.contains("โทรศัพท์") || t.contains("dialer")) {
            return try {
                startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "เปิดแอปโทรศัพท์ให้แล้วค่ะ"
            } catch (_: Exception) { null }
        }

        // 4) คำสั่งทั่วไป: "เปิด <ชื่อแอป>" ค้นหาจากแอปทั้งหมดที่ติดตั้งไว้ในเครื่อง
        val genericName = t
            .removePrefix("เปิดแอป")
            .removePrefix("เปิดแอพ")
            .removePrefix("เปิด")
            .removePrefix("เข้า")
            .removePrefix("open")
            .trim()
        if (genericName.length >= 2) {
            return launchByLabelKeywords(listOf(genericName))
        }
        return null
    }

    private fun showSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val keyLabel = TextView(this).apply { text = "Gemini API Key (AIza...)" }
        val input = EditText(this).apply {
            hint = "วาง Gemini API Key"
            setText(prefs.getString("gemini_api_key", ""))
        }
        val personaLabel = TextView(this).apply {
            text = "บุคลิกของยูมิ"
            setPadding(0, 20, 0, 6)
        }
        val personaSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                personas.map { it.first }
            )
            setSelection(prefs.getInt("persona_idx", 0).coerceIn(0, personas.lastIndex))
        }
        val outfitLabel = TextView(this).apply {
            text = "ชุดของยูมิ"
            setPadding(0, 20, 0, 6)
        }
        val outfitSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                outfitNames
            )
            setSelection(prefs.getInt("outfit_idx", 0).coerceIn(0, outfitNames.lastIndex))
        }
        val autoOutfitCheck = CheckBox(this).apply {
            text = "เปลี่ยนชุดอัตโนมัติตามอุณหภูมิอากาศจริง"
            isChecked = prefs.getBoolean("auto_outfit_enabled", false)
        }
        val backdropLabel = TextView(this).apply {
            text = "บรรยากาศพื้นหลัง (เวลา/อากาศ)"
            setPadding(0, 16, 0, 6)
        }
        val backdropSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                backdropModes.map { it.second }
            )
            val savedMode = prefs.getString("backdrop_mode", "auto") ?: "auto"
            setSelection(backdropModes.indexOfFirst { it.first == savedMode }.coerceAtLeast(0))
        }
        val voiceLabel = TextView(this).apply {
            text = "โทนเสียง AI ธรรมชาติ (Gemini TTS)"
            setPadding(0, 20, 0, 6)
        }
        val voiceSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                geminiVoices
            )
            val savedVoice = prefs.getString("gemini_voice", "Aoede")
            setSelection(geminiVoices.indexOf(savedVoice).coerceAtLeast(0))
        }
        val cloudTtsCheck = CheckBox(this).apply {
            text = "ใช้เสียง AI ธรรมชาติออนไลน์ (แทนเสียงมือถือ)"
            isChecked = prefs.getBoolean("use_cloud_tts", true)
        }
        val handsFreeCheck = CheckBox(this).apply {
            text = "ตอบแชทไร้ปุ่ม (อ่านเสร็จเปิดไมค์ฟังทันที)"
            isChecked = prefs.getBoolean("hands_free_reply", true)
        }
        val bgListenCheck = CheckBox(this).apply {
            text = "โหมดพับจอ/ย่อแอป (Z Flip 6 Foreground Service)"
            isChecked = prefs.getBoolean("bg_listen_mode", true)
        }
        val wakeWordCheck = CheckBox(this).apply {
            text = "เรียกชื่อ 'ยูมิ' ไร้ปุ่ม (ฟังเสียงต่อเนื่อง)"
            isChecked = prefs.getBoolean("wake_word_enabled", false)
        }
        val a11yBtn = Button(this).apply {
            text = if (UmiAccessibilityService.isEnabled()) {
                "✅ สิทธิ์ควบคุมหน้าจอ (เปิดอยู่)"
            } else {
                "เปิดสิทธิ์ควบคุมหน้าจอ (Accessibility)"
            }
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(
                    this@MainActivity,
                    "เลือก 'Umi AI Controller' แล้วกดเปิดใช้งานได้เลยค่ะ",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        val cctvLabel = TextView(this).apply {
            text = "ชื่อแอปกล้องวงจรปิด (ใส่ถ้าสั่งเปิดแล้วไม่เจอ)"
            setPadding(0, 16, 0, 4)
        }
        val cctvInput = EditText(this).apply {
            hint = "เช่น V380, Tapo, EZVIZ, Mi Home"
            setText(prefs.getString("cctv_app_name", ""))
        }
        val clearMemBtn = Button(this).apply {
            text = "ล้างประวัติแชทที่จำไว้"
            setOnClickListener {
                chatHistory.clear()
                prefs.edit().remove("chat_history_json").apply()
                chatLog.text = "Umi AI: ล้างความจำแชทเรียบร้อยแล้วค่ะ เริ่มคุยใหม่ได้เลยนะคะ"
                Toast.makeText(this@MainActivity, "ล้างความจำแชทแล้วค่ะ", Toast.LENGTH_SHORT).show()
            }
        }

        layout.addView(keyLabel)
        layout.addView(input)
        layout.addView(personaLabel)
        layout.addView(personaSpinner)
        layout.addView(outfitLabel)
        layout.addView(outfitSpinner)
        layout.addView(autoOutfitCheck)
        layout.addView(backdropLabel)
        layout.addView(backdropSpinner)
        layout.addView(voiceLabel)
        layout.addView(voiceSpinner)
        layout.addView(cloudTtsCheck)
        layout.addView(handsFreeCheck)
        layout.addView(bgListenCheck)
        layout.addView(wakeWordCheck)
        layout.addView(a11yBtn)
        layout.addView(cctvLabel)
        layout.addView(cctvInput)
        layout.addView(clearMemBtn)

        val scrollWrapper = ScrollView(this).apply { addView(layout) }

        AlertDialog.Builder(this)
            .setTitle("ตั้งค่า Umi AI v5.2")
            .setView(scrollWrapper)
            .setPositiveButton("บันทึก") { _, _ ->
                prefs.edit()
                    .putString("gemini_api_key", input.text.toString().trim())
                    .putInt("persona_idx", personaSpinner.selectedItemPosition)
                    .putInt("outfit_idx", outfitSpinner.selectedItemPosition)
                    .putBoolean("auto_outfit_enabled", autoOutfitCheck.isChecked)
                    .putString("backdrop_mode", backdropModes[backdropSpinner.selectedItemPosition].first)
                    .putString("gemini_voice", geminiVoices[voiceSpinner.selectedItemPosition])
                    .putBoolean("use_cloud_tts", cloudTtsCheck.isChecked)
                    .putBoolean("hands_free_reply", handsFreeCheck.isChecked)
                    .putBoolean("bg_listen_mode", bgListenCheck.isChecked)
                    .putBoolean("wake_word_enabled", wakeWordCheck.isChecked)
                    .putString("cctv_app_name", cctvInput.text.toString().trim())
                    .apply()
                if (bgListenCheck.isChecked &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                ) {
                    UmiForegroundService.start(this)
                } else {
                    UmiForegroundService.stop(this)
                }
                if (wakeWordCheck.isChecked) {
                    mainHandler.postDelayed(wakeRestartRunnable, 800L)
                } else {
                    mainHandler.removeCallbacks(wakeRestartRunnable)
                }
                applyBackdropMode()
                applySelectedOutfit()
                updateModelBadge()
                Toast.makeText(this, "บันทึกการตั้งค่าแล้วค่ะ", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    private fun appendLog(line: String) {
        val prev = chatLog.text.toString()
        chatLog.text = if (prev.isEmpty()) line else "$prev\n\n$line"
        chatScroll.post { chatScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun requestRuntimePermissionsIfNeeded() {
        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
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
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 100)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 &&
            prefs.getBoolean("bg_listen_mode", true) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            UmiForegroundService.start(this)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(weatherRunnable)
        mainHandler.removeCallbacks(wakeRestartRunnable)
        mainHandler.removeCallbacks(blinkRunnable)
        mainHandler.removeCallbacks(mouthRunnable)
        breathAnimY?.cancel()
        breathAnimScale?.cancel()
        try { unregisterReceiver(chatReceiver) } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        stopSpeaking()
        tts?.shutdown()
    }
}
