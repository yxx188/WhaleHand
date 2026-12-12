package com.whale.hand

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.AgentConfig
import com.whale.hand.agent.ModelStore
import com.whale.hand.databinding.ActivityVisionSettingsBinding

class VisionSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVisionSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVisionSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnSave.setOnClickListener { v -> haptic(v); save() }

        binding.swVision.setOnCheckedChangeListener { _, c -> AgentConfig.visionEnabled = c }

        load()
    }

    private fun load() {
        val profile = ModelStore.activeVisionProfile()
        binding.etVisionUrl.setText(profile?.apiUrl ?: AgentConfig.visionUrl)
        binding.etVisionKey.setText(profile?.apiKey ?: AgentConfig.visionKey)
        binding.etVisionModel.setText(profile?.model ?: AgentConfig.visionModel)
        binding.swVision.isChecked = AgentConfig.visionEnabled
    }

    private fun save() {
        val url = binding.etVisionUrl.text?.toString()?.trim().orEmpty()
            .ifBlank { "https://open.bigmodel.cn/api/paas/v4/chat/completions" }
        val key = binding.etVisionKey.text?.toString()?.trim().orEmpty()
        val model = binding.etVisionModel.text?.toString()?.trim().orEmpty()
            .ifBlank { "glm-4v-flash" }

        AgentConfig.visionUrl = url
        AgentConfig.visionKey = key
        AgentConfig.visionModel = model
        AgentConfig.visionEnabled = binding.swVision.isChecked

        val saved = ModelStore.upsertVision(url, key, model)
        toast(if (saved == null) "视觉配置已保存（模型档案未初始化，仅写入旧配置）" else "视觉配置已保存")
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
