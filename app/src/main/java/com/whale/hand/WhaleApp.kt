package com.whale.hand

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.FeatureFlags
import com.whale.hand.agent.AppRules
import com.whale.hand.agent.CategoryStore
import com.whale.hand.agent.EpisodeRecorder
import com.whale.hand.agent.ModelStore
import kotlin.concurrent.thread

class WhaleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AgentConfig.init(this)
        FeatureFlags.init(this)
        ModelStore.init(this)
        AppRules.init(this)
        applyTheme(AgentConfig.themeMode)
        thread(name = "whale-startup") {
            runCatching { CategoryStore.ensureSeed(this@WhaleApp) }
            runCatching { EpisodeRecorder.prune(this@WhaleApp, AgentConfig.episodeKeepDays) }
        }
    }

    companion object {
        /** 0 跟随系统 / 1 浅色 / 2 深色 —— 任何页面都能调 */
        fun applyTheme(mode: Int) {
            AppCompatDelegate.setDefaultNightMode(
                when (mode) {
                    1 -> AppCompatDelegate.MODE_NIGHT_NO
                    2 -> AppCompatDelegate.MODE_NIGHT_YES
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
        }
    }
}
