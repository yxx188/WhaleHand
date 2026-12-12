package com.whale.hand.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class FloatingService : Service() {

    companion object {
        const val NOTIF_ID = 1001

        @Volatile
        private var current: FloatingService? = null

        var onStopClick: (() -> Unit)?
            get() = OverlayManager.onStopClick
            set(v) { OverlayManager.onStopClick = v }

        var onResumeClick: (() -> Unit)?
            get() = OverlayManager.onResumeClick
            set(v) { OverlayManager.onResumeClick = v }

        fun start(ctx: Context) {
            OverlayManager.showStatus()
            runCatching {
                ctx.startForegroundService(Intent(ctx, FloatingService::class.java))
            }
        }

        fun showPaused() {
            OverlayManager.showWaiting("已暂停 · 点继续")
        }

        fun clearPaused() {
            OverlayManager.clearWaiting()
        }

        fun stop(ctx: Context) {
            OverlayManager.hideStatus()
            runCatching { ctx.stopService(Intent(ctx, FloatingService::class.java)) }
        }

        fun updateProgress(step: Int, estRemaining: Int, action: String, elapsedMs: Long) {
            val elapsed = (elapsedMs / 1000).toInt()
            val text = if (estRemaining > 0) {
                "第 $step 步 · 还剩 $estRemaining 步"
            } else {
                "第 $step 步 · ${elapsed}s"
            }
            val total = if (estRemaining > 0) step + estRemaining else 0
            android.util.Log.d("WH_PROGRESS", "update step=$step est=$estRemaining total=$total text=$text")
            OverlayManager.updateProgress(text, step, total)
            runCatching { current?.updateProgressNotification(step, estRemaining, action, elapsed) }
        }

        fun showTap(x: Int, y: Int, label: String? = null) =
            OverlayManager.showTap(x, y, label)

        fun showSwipe(x1: Int, y1: Int, x2: Int, y2: Int, label: String? = null) =
            OverlayManager.showSwipe(x1, y1, x2, y2, label)

        fun hideMarker() = OverlayManager.hideMarker()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        current = this
        startForeground(NOTIF_ID, buildNotification())
        }

    private fun updateProgressNotification(
        step: Int,
        estRemaining: Int,
        action: String,
        elapsedSec: Int
    ) {
        runCatching {
            val b = baseNotificationBuilder()
                .setContentTitle("WhaleHand · 第 $step 步")
                .setContentText(action.take(40))
            if (estRemaining > 0) {
                val total = (step + estRemaining).coerceAtLeast(step + 1)
                b.setProgress(total, step, false)
                b.setSubText("预计还需 $estRemaining 步 · ${elapsedSec}s")
            } else {
                b.setSubText("已用 ${elapsedSec}s")
            }
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, b.build())
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_AGENT") {
            onStopClick?.invoke()
        }
        return START_STICKY
    }

    private fun baseNotificationBuilder(): Notification.Builder {
        val channelId = "whale_hand"
        val nm = getSystemService(NotificationManager::class.java)

        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId, "运行状态", NotificationManager.IMPORTANCE_LOW
                )
            )
        }

        val stopIntent = Intent(this, FloatingService::class.java)
            .setAction("STOP_AGENT")

        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = Intent(this, com.whale.hand.ChatActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this, 2, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val b = Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "停止",
                stopPending
            )

        if (Build.VERSION.SDK_INT >= 36) {
            b.setShortCriticalText("WhaleHand 运行中")
        }
        return b
    }

    private fun buildNotification(status: String = "AI 正在操作你的手机，点通知或悬浮条可停止"): Notification =
        baseNotificationBuilder()
            .setContentTitle("WhaleHand 运行中")
            .setContentText(status.take(60))
            .build()

    override fun onDestroy() {
        current = null
        super.onDestroy()
    }
}
