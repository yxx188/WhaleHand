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
        DevUi.row(this, root, "页面快照检查", "抓当前屏：dump树/OCR/dHash/截图/包体匹配") {
            startActivity(Intent(this, PageSnapshotActivity::class.java))
        }
        DevUi.row(this, root, "实时状态", "当前任务步数/plan/memory/token/包体命中，2 秒自动刷新") {
            startActivity(Intent(this, LiveStateActivity::class.java))
        }
        DevUi.row(this, root, "包体管理", "已导入包体列表、页面/边数、删除") {
            startActivity(Intent(this, PackageManagerActivity::class.java))
        }
        DevUi.row(this, root, "手动动作测试", "不调模型直接点/滚/返回/shell，测手势和找节点") {
            startActivity(Intent(this, ActionTesterActivity::class.java))
        }
        DevUi.row(this, root, "任务日志", "应用内看任务日志，支持看最新（2 秒刷新）") {
            startActivity(Intent(this, LogViewerActivity::class.java))
        }
        DevUi.row(this, root, "包体编辑器", "上传截图 → 框选可交互区域 → 标注跳转 → 保存页面 + 自动生成导航边") {
            startActivity(Intent(this, PackageEditorActivity::class.java))
        }
        DevUi.row(this, root, "包体模拟器", "点截图热区 → 选跳转目标 → 自动生成导航边（手机交互，电脑拉取做包体）") {
            startActivity(Intent(this, PackageSimulatorActivity::class.java))
        }
        DevUi.row(this, root, "自动抓取", "开启后正常操作手机，页面切换自动存档（截图+dump+点击记录）") {
            startActivity(Intent(this, AutoCaptureActivity::class.java))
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
