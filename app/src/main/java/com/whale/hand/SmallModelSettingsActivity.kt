package com.whale.hand

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.ModelStore
import com.whale.hand.databinding.ActivitySmallModelSettingsBinding

class SmallModelSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySmallModelSettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySmallModelSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnSave.setOnClickListener { v -> haptic(v); save() }
        load()
    }

    private fun load() {
        val p = ModelStore.activeSmallProfile()
        binding.etSmallUrl.setText(p?.apiUrl.orEmpty())
        binding.etSmallKey.setText(p?.apiKey.orEmpty())
        binding.etSmallModel.setText(p?.model.orEmpty())
    }

    private fun save() {
        val url = binding.etSmallUrl.text?.toString()?.trim().orEmpty()
        val key = binding.etSmallKey.text?.toString()?.trim().orEmpty()
        val model = binding.etSmallModel.text?.toString()?.trim().orEmpty()
        if (url.isBlank() || key.isBlank() || model.isBlank()) {
            toast("三项都要填；想关闭小模型请保留原来填的内容或直接退出");
            return
        }
        val saved = ModelStore.upsertSmall(url, key, model)
        toast(if (saved == null) "小模型配置未保存（模型仓库未初始化）" else "小模型已启用：" + model)
        finish()
    }

    private fun haptic(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}