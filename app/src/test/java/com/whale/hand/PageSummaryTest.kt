package com.whale.hand

import com.whale.hand.agent.PageSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageSummaryTest {

    @Test
    fun fromTreeParsesPackageAndCounts() {
        val tree = """
            package:com.demo.app
            #1 [TAP] 登录 size=120x48
            #2 [TAP] 注册 size=120x48
            #3 [TEXT] 欢迎使用 size=300x40
            #4 [TEXT] 请先登录 size=300x40
            #5 [TEXT] 忘记密码 size=200x30
            #6 [INPUT] 手机号 size=320x52
            #7 [INPUT] 密码 size=320x52
        """.trimIndent()
        val s = PageSummary.fromTree(tree)
        assertEquals("com.demo.app", s.pkg)
        assertEquals(2, s.taps)
        assertEquals(3, s.texts)
        assertEquals(2, s.inputs)
        assertEquals("表单页", s.pageType)
    }

    @Test
    fun fromTreeDetectsListPage() {
        val tree = """
            package:com.shop
            #1 [TAP] 商品A size=360x120
            #2 [TAP] 商品B size=360x120
            #3 [TAP] 商品C size=360x120
            #4 [TEXT] 价格 size=360x120
        """.trimIndent()
        val s = PageSummary.fromTree(tree)
        assertEquals(3, s.taps)
        assertEquals(1, s.texts)
        assertEquals(1, s.listGroups)
        assertEquals("列表页", s.pageType)
    }

    @Test
    fun fromTreeDetectsDetailPage() {
        val tree = """
            package:com.demo
            #1 [TAP] 返回 size=100x48
            #2 [TEXT] 标题 size=300x40
            #3 [TEXT] 正文 size=300x60
            #4 [TEXT] 页脚 size=200x30
        """.trimIndent()
        val s = PageSummary.fromTree(tree)
        assertEquals(1, s.taps)
        assertEquals(3, s.texts)
        assertEquals(0, s.inputs)
        assertEquals("详情/内容页", s.pageType)
    }

    @Test
    fun toPromptLineContainsCounts() {
        val tree = """
            package:com.demo
            #1 [TAP] 登录 size=120x48
            #2 [TEXT] 欢迎 size=300x40
            #3 [INPUT] 账号 size=320x52
        """.trimIndent()
        val line = PageSummary.fromTree(tree).toPromptLine()
        assertTrue(line.contains("com.demo"))
        assertTrue(line.contains("可点 1"))
        assertTrue(line.contains("文字 1"))
        assertTrue(line.contains("输入 1"))
    }

    @Test
    fun fromTreeWithoutPackageReturnsBlankPackage() {
        val s = PageSummary.fromTree("#1 [TAP] 登录 size=120x48")
        assertEquals("", s.pkg)
        assertEquals(1, s.taps)
        assertEquals("未知页面", s.pageType)
    }
}
