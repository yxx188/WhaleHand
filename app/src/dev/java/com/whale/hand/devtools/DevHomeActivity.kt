package com.whale.hand.devtools

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.BackupActivity
import com.whale.hand.BuildConfig

class DevHomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "开发工具")
        DevUi.text(this, root, packageName + " · v" + BuildConfig.VERSION_NAME + "（code " + BuildConfig.VERSION_CODE + "）")

        DevUi.section(this, root, "数据 / 调试")
        DevUi.row(this, root, "数据总览", "各数据文件条数、大小、路径；模型和开关状态") {
            startActivity(Intent(this, DataOverviewActivity::class.java))
        }
        DevUi.row(this, root, "Prompt 注入预览", "看任务 / 聊天实际注入的记忆块和 token 估算，可临时调条数") {
            startActivity(Intent(this, PromptPreviewActivity::class.java))
        }
        DevUi.row(this, root, "实验开关", "默认全关；以后实验特性挂在这里") {
            startActivity(Intent(this, FeatureFlagsActivity::class.java))
        }

        DevUi.section(this, root, "共用工具")
        DevUi.row(this, root, "整包备份 / 迁移", "和使用版同一个功能：导出 / 导入 .whbak") {
            startActivity(Intent(this, BackupActivity::class.java))
        }

        DevUi.section(this, root, "说明")
        DevUi.text(this, root, "这个页面的代码只存在于 src/dev，正式包里不存在。", 12f)
    }
}
