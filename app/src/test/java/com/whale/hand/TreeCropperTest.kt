package com.whale.hand

import com.whale.hand.agent.TreeCropper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeCropperTest {

    private val page = """
        package:com.demo
        #1 [TAP] 登录 size=120x48
        #2 [TEXT] 欢迎回来 size=300x40
        #3 [TEXT] 忘记密码 size=200x30
        #4 [INPUT] 手机号 size=320x52
    """.trimIndent()

    @Test
    fun cropKeepsTapAndInputLines() {
        val out = TreeCropper.crop(page)
        assertTrue(out.contains("#1 [TAP] 登录"))
        assertTrue(out.contains("#4 [INPUT] 手机号"))
    }

    @Test
    fun cropKeepsKeywordTextLine() {
        val out = TreeCropper.crop(page, keepKeywords = listOf("忘记密码"), maxLines = 3)
        assertTrue(out.contains("#1 [TAP] 登录"))
        assertTrue(out.contains("#3 [TEXT] 忘记密码"))
        assertTrue(out.contains("#4 [INPUT] 手机号"))
        assertFalse(out.contains("#2 [TEXT] 欢迎回来"))
    }

    @Test
    fun cropPreservesOriginalIdOrder() {
        val out = TreeCropper.crop(page, maxLines = 100)
        val ids = Regex("""#(\d+)""").findAll(out).map { it.groupValues[1].toInt() }.toList()
        assertEquals(listOf(1, 2, 3, 4), ids)
    }

    @Test
    fun cropReportsDroppedNodes() {
        val out = TreeCropper.crop(page, maxLines = 2)
        assertTrue(out.contains("#1 [TAP] 登录"))
        assertTrue(out.contains("#4 [INPUT] 手机号"))
        assertTrue(out.contains("已裁剪 2 个非关键节点"))
        assertFalse(out.contains("#2 [TEXT] 欢迎回来"))
    }

    @Test
    fun cropKeepsPackageHeader() {
        assertTrue(TreeCropper.crop(page).startsWith("package:com.demo\n"))
    }

    @Test
    fun cropBlankTreeReturnsInput() {
        assertEquals("", TreeCropper.crop(""))
        val blank = "   \n"
        assertEquals(blank, TreeCropper.crop(blank))
    }
}
