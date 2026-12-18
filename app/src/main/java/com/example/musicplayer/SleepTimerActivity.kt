package com.example.musicplayer

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class SleepTimerActivity : AppCompatActivity() {

    private lateinit var tvTimerStatus: TextView
    private lateinit var etHour: EditText
    private lateinit var etMinute: EditText
    private lateinit var etSecond: EditText
    private var uiCountDownTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sleep_timer)

        tvTimerStatus = findViewById(R.id.tvTimerStatus)
        etHour = findViewById(R.id.etHour)
        etMinute = findViewById(R.id.etMinute)
        etSecond = findViewById(R.id.etSecond)
        val btnStartTimer = findViewById<Button>(R.id.btnStartTimer)
        val btnCancelTimer = findViewById<Button>(R.id.btnCancelTimer)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        val remaining = PlaybackService.sleepTimerEndTime - System.currentTimeMillis()
        if (remaining > 0) {
            startUiCountdown(remaining)
        } else {
            tvTimerStatus.text = "未设置定时"
        }

        btnStartTimer.setOnClickListener {
            val hour = etHour.text.toString().toLongOrNull() ?: 0L
            val minute = etMinute.text.toString().toLongOrNull() ?: 0L
            val second = etSecond.text.toString().toLongOrNull() ?: 0L

            val millis = (hour * 3600 + minute * 60 + second) * 1000L
            if (millis <= 0) {
                Toast.makeText(this, "请输入有效的时/分/秒", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            sendTimerToService(millis)
            startUiCountdown(millis)
            Toast.makeText(this, "睡眠定时已启动", Toast.LENGTH_SHORT).show()
        }

        btnCancelTimer.setOnClickListener {
            cancelTimer()
        }
    }

    private fun sendTimerToService(millis: Long) {
        val intent = Intent(this, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_START_SLEEP_TIMER
            putExtra("EXTRA_MILLIS", millis)
        }
        startService(intent)
    }

    private fun cancelTimer() {
        val intent = Intent(this, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_CANCEL_SLEEP_TIMER
        }
        startService(intent)

        uiCountDownTimer?.cancel()
        tvTimerStatus.text = "未设置定时"
        etHour.text.clear()
        etMinute.text.clear()
        etSecond.text.clear()
    }

    private fun startUiCountdown(millisInFuture: Long) {
        uiCountDownTimer?.cancel()
        uiCountDownTimer = object : CountDownTimer(millisInFuture, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val totalSeconds = millisUntilFinished / 1000
                val hours = totalSeconds / 3600
                val minutes = totalSeconds % 3600 / 60
                val seconds = totalSeconds % 60
                tvTimerStatus.text = String.format(
                    Locale.getDefault(),
                    "倒计时: %02d:%02d:%02d",
                    hours, minutes, seconds
                )
            }

            override fun onFinish() {
                tvTimerStatus.text = "未设置定时"
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiCountDownTimer?.cancel()
    }
}
