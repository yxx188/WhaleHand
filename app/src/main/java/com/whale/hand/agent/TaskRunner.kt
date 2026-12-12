package com.whale.hand.agent

import android.content.Context
import android.provider.Settings
import com.whale.hand.chat.ChatMsg
import com.whale.hand.chat.ChatStore
import com.whale.hand.service.AgentAccessibilityService
import com.whale.hand.service.FloatingService
import kotlin.concurrent.thread

object TaskRunner {

    interface Listener {
        fun onLog(msg: String) {}
        fun onProgress(step: Int, estRemaining: Int, action: String, elapsedMs: Long) {}
        fun onFinish(reason: String, exitReason: String, steps: Int) {}
    }

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<Listener>()

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    @Volatile
    private var loop: AgentLoop? = null

    @Volatile
    private var logId: String = ""

    @Volatile
    private var activeGoal: String = ""

    @Volatile
    private var sessionId: String? = null

    fun isRunning(): Boolean = loop != null

    fun runningGoal(): String = activeGoal

    fun start(ctx: Context, goalText: String, sid: String?): String? {
        val goal = goalText.trim()
        if (goal.isEmpty()) return "先写下要它做什么"
        val svc = AgentAccessibilityService.instance ?: return "先去开启 WhaleHand 的无障碍服务"
        if (!Settings.canDrawOverlays(ctx)) return "请先授权悬浮窗权限"
        if (AgentConfig.apiKey.isBlank()) return "先在设置里填好 API Key"
        if (loop != null) return "已经有任务在跑了"

        val app = ctx.applicationContext
        val l = AgentLoop(svc, goal)
        val startedAt = System.currentTimeMillis()
        logId = TaskLogStore.begin(app, goal)
        activeGoal = goal
        sessionId = sid

        l.onLog = { msg ->
            TaskLogStore.line(app, msg)
            listeners.forEach { runCatching { it.onLog(msg) } }
        }
        l.onProgress = { step, est, action, elapsed ->
            FloatingService.updateProgress(step, est, action, elapsed)
            listeners.forEach { runCatching { it.onProgress(step, est, action, elapsed) } }
        }
        var lastExitReason = ""
        var lastSteps = 0
        l.onFinishDetail = { exitReason, _message, steps ->
            lastExitReason = exitReason
            lastSteps = steps
            val sec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            TaskLogStore.line(app, "■ 结束：$exitReason（$steps 步 · ${sec}s）")
            TaskLogStore.end(app, exitReason, steps)
            val s = sessionId
            if (!s.isNullOrBlank()) {
                if (exitReason == "done") {
                    ChatStore.append(
                        app, s,
                        ChatMsg("task", "任务完成（$steps 步 · ${sec}s · ${TokenTracker.summary()} · ${MapTracker.summary()}）")
                    )
                } else {
                    val tail = runCatching { TaskLogStore.read(app, logId) }
                        .getOrDefault("")
                        .lines()
                        .filter { it.isNotBlank() }
                        .takeLast(6)
                        .joinToString("\n")
                    val tailBlock = if (tail.isBlank()) "" else "\n最近几步：\n" + tail
                    ChatStore.append(
                        app, s,
                        ChatMsg(
                            "task",
                            "任务没做成：" + exitReason + "（" + steps + " 步 · ${sec}s · ${TokenTracker.summary()}）" + tailBlock,
                            task = goal
                        )
                    )
                }
            }
        }
        l.onPauseChanged = { isPaused ->
            if (isPaused) {
                FloatingService.onResumeClick = { l.resume() }
                FloatingService.showPaused()
            } else {
                FloatingService.onResumeClick = null
                FloatingService.clearPaused()
            }
        }

        l.onFinish = { reason ->
            TaskLogStore.line(app, "■ $reason")
            thread(name = "whale-mirror") {
                runCatching { DebugMirror.mirrorAll(app) }
            }
            loop = null
            FloatingService.onResumeClick = null
            FloatingService.stop(app)
            listeners.forEach { runCatching { it.onFinish(reason, lastExitReason, lastSteps) } }
        }

        loop = l
        TaskLogStore.line(app, "▶ 目标：$goal")
        FloatingService.onStopClick = { l.stop() }
        FloatingService.start(app)
        l.start()
        return null
    }

    fun stop() {
        loop?.stop()
    }

    fun pause(): Boolean = loop?.pause() ?: false

    fun resume(): Boolean = loop?.resume() ?: false

    fun isPaused(): Boolean = loop?.isPaused() ?: false

    fun maybeAutoPauseOnUserClick(): Boolean {
        val l = loop ?: return false
        if (l.isPaused()) return false
        if (System.currentTimeMillis() - l.lastActionAt < 900L) return false
        return l.pause()
    }
}
