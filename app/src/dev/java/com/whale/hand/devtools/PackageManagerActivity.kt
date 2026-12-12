package com.whale.hand.devtools

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.whale.hand.agent.PackageStore
import com.whale.hand.agent.PageMatcher
import java.io.File

class PackageManagerActivity : AppCompatActivity() {

    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = DevUi.page(this)
        DevUi.title(this, root, "包体管理")
        DevUi.text(this, root, "导入入口在「数据与工具 → 导入界面包体」。这里只看和删。", 12f)
        DevUi.button(this, root, "刷新") { render() }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)
        render()
    }

    private fun render() {
        body.removeAllViews()
        val list = runCatching { PackageStore.list(this) }.getOrDefault(emptyList())
        if (list.isEmpty()) {
            DevUi.text(this, body, "还没有导入任何包体。", 13f)
            return
        }
        for (p in list) {
            DevUi.section(this, body, p.name + "（" + p.id + "）")
            DevUi.text(this, body, buildString {
                appendLine("应用包名：" + p.appPackage)
                appendLine("页面：" + p.pages.size + " · 导航边：" + p.edges.size + " · targets：" + p.targets.size)
                appendLine("目录：" + p.dir.absolutePath)
                appendLine("大小：" + sizeOf(p.dir))
            }, 12f)

            for (pg in p.pages.values) {
                DevUi.text(this, body, "  · " + pg.id + " / " + pg.name +
                    " · 特征 " + pg.features.size + " · 操作 " + pg.operations.size, 12f)
            }

            DevUi.button(this, body, "删除「" + p.name + "」") {
                val ok = runCatching { PackageStore.delete(this, p.id) }.getOrDefault(false)
                PageMatcher.invalidate()
                Toast.makeText(this, if (ok) "已删除" else "删除失败", Toast.LENGTH_SHORT).show()
                render()
            }
        }
    }

    private fun sizeOf(dir: File): String {
        val bytes = runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        return if (bytes < 1024) bytes.toString() + " B"
        else if (bytes < 1024 * 1024) (bytes / 1024).toString() + " KB"
        else String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    }
}