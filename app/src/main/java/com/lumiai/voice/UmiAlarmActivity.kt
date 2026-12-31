package com.lumiai.voice

import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.util.Calendar
import java.util.Locale

class UmiAlarmActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ringtone: Ringtone? = null
    private lateinit var alarmLabelText: TextView

    private val voiceSnoozeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val spoken = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                val minutes = parseSnoozeMinutes(spoken)
                snoozeFor(minutes)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        setContentView(R.layout.activity_alarm)

        alarmLabelText = findViewById(R.id.alarmLabelText)
        val label = intent.getStringExtra(UmiAlarmReceiver.EXTRA_LABEL) ?: "ถึงเวลาปลุกแล้วค่ะ!"
        alarmLabelText.text = label

        tts = TextToSpeech(this, this)
        playRingtone()

        findViewById<Button>(R.id.snooze15Btn).setOnClickListener { snoozeFor(15) }
        findViewById<Button>(R.id.snooze30Btn).setOnClickListener { snoozeFor(30) }
        findViewById<Button>(R.id.voiceSnoozeBtn).setOnClickListener {
            stopRingtone()
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "พูดเช่น เลื่อนปลุกอีก 30 นาที...")
            }
            try {
                voiceSnoozeLauncher.launch(i)
            } catch (_: Exception) {
                Toast.makeText(this, "เครื่องนี้ไม่รองรับรับเสียงค่ะ", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.dismissAlarmBtn).setOnClickListener {
            stopRingtone()
            UmiAlarmReceiver.cancelAlarm(this)
            finish()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("th", "TH")
            tts?.setPitch(1.12f)
            tts?.setSpeechRate(1.0f)
            tts?.speak(
                "ตื่นได้แล้วค่ะ ถึงเวลาปลุกแล้วนะคะ จะให้ยูมิเลื่อนปลุกอีกกี่นาทีดีคะ",
                TextToSpeech.QUEUE_FLUSH,
                null,
                "umi_alarm_greet"
            )
        }
    }

    private fun playRingtone() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ringtone = RingtoneManager.getRingtone(applicationContext, uri)
            ringtone?.play()
        } catch (_: Exception) {}
    }

    private fun stopRingtone() {
        try { ringtone?.stop() } catch (_: Exception) {}
    }

    private fun parseSnoozeMinutes(raw: String): Int {
        val text = raw
            .replace("สิบห้า", "15")
            .replace("สามสิบ", "30")
            .replace("ยี่สิบ", "20")
            .replace("สิบ", "10")
            .replace("ห้า", "5")
        if (text.contains("ครึ่งชั่วโมง")) return 30
        val hr = Regex("(\\d{1,2})\\s*ชั่วโมง").find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (hr != null) return (hr * 60).coerceIn(1, 240)
        val min = Regex("(\\d{1,3})\\s*นาที").find(text)?.groupValues?.get(1)?.toIntOrNull()
        return (min ?: 15).coerceIn(1, 240)
    }

    private fun snoozeFor(minutes: Int) {
        stopRingtone()
        val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, minutes) }
        UmiAlarmReceiver.scheduleAlarm(this, cal.timeInMillis, "เลื่อนปลุกโดย Umi AI")
        val hh = cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
        val mm = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        Toast.makeText(this, "เลื่อนปลุกเป็นเวลา $hh:$mm น. ค่ะ", Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRingtone()
        tts?.stop()
        tts?.shutdown()
    }
}
