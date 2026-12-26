package com.mascgaici.udr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.mascgaici.udr.databinding.ActivityMainBinding
import com.mascgaici.udr.receiver.ReceiverService

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences(ReceiverService.PREFS, MODE_PRIVATE)
            val active = prefs.getBoolean(ReceiverService.KEY_RUNNING, false)
            val port = prefs.getInt(ReceiverService.KEY_PORT, 0)
            val code = prefs.getString(ReceiverService.KEY_PAIR_CODE, "------") ?: "------"
            val expiresAt = prefs.getLong(ReceiverService.KEY_PAIR_EXPIRES_AT, 0L)
            val used = prefs.getBoolean(ReceiverService.KEY_PAIR_USED, false)
            val remaining = ((expiresAt - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L)
            binding.statusText.text = if (active) "接收服务运行中 · 局域网发现已启动" else "接收器尚未启动"
            binding.deviceAddressText.text = if (active) {
                "本机服务端口：$port\\n服务名称：${prefs.getString(ReceiverService.KEY_SERVICE_NAME, "UDR")}"
            } else "Android 11+ · 普通 APK · 无需 Root"
            binding.pairCodeText.text = if (active && !used && remaining > 0) code else "------"
            binding.pairCodeHintText.text = when {
                !active -> "配对码（启动接收服务后生成）"
                used -> "配对码已使用；停止并重新开启服务可生成新码"
                remaining <= 0 -> "配对码已过期；停止并重新开启服务可生成新码"
                else -> "一次性配对码 · 剩余 ${remaining / 60}分${remaining % 60}秒"
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.startButton.setOnClickListener {
            requestNotificationPermissionIfNeeded()
            val intent = Intent(this, ReceiverService::class.java).setAction(ReceiverService.ACTION_START)
            ContextCompat.startForegroundService(this, intent)
        }
        binding.stopButton.setOnClickListener {
            stopService(Intent(this, ReceiverService::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 301)
    }
}
