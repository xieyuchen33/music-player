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
    private lateinit var etMinutes: EditText
    private var uiCountDownTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sleep_timer)

        tvTimerStatus = findViewById(R.id.tvTimerStatus)
        etMinutes = findViewById(R.id.etMinutes)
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
            val inputText = etMinutes.text.toString()
            if (inputText.isNotEmpty()) {
                val minutes = inputText.toLongOrNull()
                if (minutes != null && minutes > 0) {
                    val millis = minutes * 60 * 1000L
                    sendTimerToService(millis)
                    startUiCountdown(millis)
                    Toast.makeText(this, "睡眠定时已启动", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "请输入有效的数字", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "请输入分钟数", Toast.LENGTH_SHORT).show()
            }
        }

        btnCancelTimer.setOnClickListener {
            cancelTimer()
        }
    }

    private fun sendTimerToService(millis: Long) {
        val intent = Intent(this, PlaybackService::class.java).apply {
            action = "ACTION_START_SLEEP_TIMER"
            putExtra("EXTRA_MILLIS", millis)
        }
        startService(intent)
    }

    private fun cancelTimer() {
        val intent = Intent(this, PlaybackService::class.java).apply {
            action = "ACTION_CANCEL_SLEEP_TIMER"
        }
        startService(intent)

        uiCountDownTimer?.cancel()
        tvTimerStatus.text = "未设置定时"
        etMinutes.text.clear()
    }

    private fun startUiCountdown(millisInFuture: Long) {
        uiCountDownTimer?.cancel()
        uiCountDownTimer = object : CountDownTimer(millisInFuture, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val minutes = millisUntilFinished / 1000 / 60
                val seconds = millisUntilFinished / 1000 % 60
                tvTimerStatus.text = String.format(Locale.getDefault(), "倒计时: %02d:%02d", minutes, seconds)
            }

            override fun onFinish() {
                tvTimerStatus.text = "未设置定时"
            }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        // 🚀 只取消页面上的显示计时，全局服务里的定时继续
        uiCountDownTimer?.cancel()
    }
}