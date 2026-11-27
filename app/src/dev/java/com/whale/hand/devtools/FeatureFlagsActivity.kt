package com.whale.hand.devtools

import android.os.Bundle
import android.widget.Switch
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.FeatureFlags

/** 实验开关架子：默认全关，这里可以单独打开做实验。 */
class FeatureFlagsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "实验开关")
        DevUi.text(this, root, "默认全关。现在的开关只是架子，还没有接具体逻辑；以后实验特性挂在这里，正式版保持默认。", 12f)
        for (flag in FeatureFlags.ALL) {
            val sw = Switch(this).apply {
                text = flag.title
                isChecked = FeatureFlags.isOn(flag.key)
                setPadding(0, DevUi.dp(this@FeatureFlagsActivity, 12), 0, 0)
                setOnCheckedChangeListener { _, checked ->
                    FeatureFlags.set(this@FeatureFlagsActivity, flag.key, checked)
                }
            }
            root.addView(sw)
            DevUi.text(this, root, flag.desc, 12f)
        }
    }
}
