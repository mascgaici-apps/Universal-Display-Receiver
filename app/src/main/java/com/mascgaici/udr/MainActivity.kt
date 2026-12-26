package com.mascgaici.udr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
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
            val expiresAt = prefs.getLong(ReceiverService.KEY_PAIR_EXPIRES_AT, 0L)
            val used = prefs.getBoolean(ReceiverService.KEY_PAIR_USED, false)
            val remaining = ((expiresAt - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L)
            val approval = prefs.getString(ReceiverService.KEY_APPROVAL_STATE, ReceiverService.STATE_NONE)
            val pendingIp = prefs.getString(ReceiverService.KEY_PENDING_IP, "") ?: ""
            val pendingDevice = prefs.getString(ReceiverService.KEY_PENDING_DEVICE, "") ?: ""
            val pendingExpires = prefs.getLong(ReceiverService.KEY_PENDING_EXPIRES_AT, 0L)
            val pendingRemaining = ((pendingExpires - System.currentTimeMillis()).coerceAtLeast(0L) / 1000L)

            binding.statusText.text = if (active) "接收服务运行中 · 局域网发现已启动" else "接收器尚未启动"
            binding.deviceAddressText.text = if (active) {
                "本机服务端口：$port\n服务名称：${prefs.getString(ReceiverService.KEY_SERVICE_NAME, "UDR")}"
            } else "Android 11+ · 普通 APK · 无需 Root"
            binding.pairCodeText.text = if (active && !used && remaining > 0) {
                prefs.getString(ReceiverService.KEY_PAIR_CODE, "------") ?: "------"
            } else "------"
            binding.pairCodeHintText.text = when {
                !active -> "配对码（启动接收服务后生成）"
                used -> "配对码已使用；当前连接申请正在处理或已结束"
                remaining <= 0 -> "配对码已过期；停止并重新开启服务可生成新码"
                else -> "一次性配对码 · 剩余 ${remaining / 60}分${remaining % 60}秒"
            }

            val showApproval = active && approval == ReceiverService.STATE_PENDING && pendingRemaining > 0
            binding.approvalPanel.visibility = if (showApproval) View.VISIBLE else View.GONE
            if (showApproval) {
                binding.pendingDeviceText.text = "申请设备：$pendingDevice\n来源地址：$pendingIp\n请求将在 $pendingRemaining 秒后过期"
            }
            binding.approvalStatusText.text = when (approval) {
                ReceiverService.STATE_APPROVED -> "已允许配对（会话凭证有效期 10 分钟；尚未开始视频传输）"
                ReceiverService.STATE_REJECTED -> "已拒绝本次连接申请"
                ReceiverService.STATE_EXPIRED -> "连接申请或会话已过期"
                ReceiverService.STATE_PENDING -> if (pendingRemaining > 0) "等待你确认是否允许此设备连接" else "连接申请已过期；请停止并重新开启接收服务"
                else -> "暂无待处理连接申请"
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
        binding.approveButton.setOnClickListener {
            startService(Intent(this, ReceiverService::class.java).setAction(ReceiverService.ACTION_APPROVE))
        }
        binding.rejectButton.setOnClickListener {
            startService(Intent(this, ReceiverService::class.java).setAction(ReceiverService.ACTION_REJECT))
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
