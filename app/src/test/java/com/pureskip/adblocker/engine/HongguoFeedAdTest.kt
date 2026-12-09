package com.pureskip.adblocker.engine

import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.model.RuleAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HongguoFeedAdTest {

    private val rules = RuleRepository.defaultBuiltInRules().filter { it.packageName == "com.phoenix.read" }
    private val tagRule = rules.first { it.id == "builtin_hongguo_feed_ad_tag" }
    private val ctaRule = rules.first { it.id == "builtin_hongguo_feed_ad_cta" }

    private fun node(text: String, w: Int = 700, h: Int = 60) = NodeFeature(
        text = text, contentDescription = "", viewId = "", isEditable = false, isVisible = true,
        width = w, height = h, screenWidth = 1080, screenHeight = 2400
    )

    @Test
    fun feedAdTitleTriggersSwipe() {
        val m = AdMatcher()
        val r = m.matchNode("com.phoenix.read", node("广告 【高中英语语法】易蓓高中英语语...展开"), listOf(tagRule))
        assertNotNull(r)
        assertEquals(RuleAction.SWIPE_UP, r!!.rule.action)
        assertNotNull(AdMatcher().matchNode("com.phoenix.read", node("广告", 60, 40), listOf(tagRule)))
    }

    @Test
    fun normalDramaTitleNotMatched() {
        val m = AdMatcher()
        assertNull(m.matchNode("com.phoenix.read", node("广告公司总裁的替身娇妻"), listOf(tagRule)))
        assertNull(m.matchNode("com.phoenix.read", node("第12集 闪婚后，我成了广告女王"), listOf(tagRule)))
    }

    @Test
    fun ctaRequiresAdTagOnScreen() {
        val m = AdMatcher()
        assertNotNull(m.matchNode("com.phoenix.read", node("查看详情", 620, 90), listOf(ctaRule)))
        assertTrue(m.screenSatisfies(ctaRule, listOf("@易蓓文教官方旗舰店", "广告 【高中英语语法】易蓓", "查看详情")))
        assertFalse(m.screenSatisfies(ctaRule, listOf("某商品", "查看详情")))
    }

    @Test
    fun learnerPicksAdTag() {
        val l = AdLearner.learn(listOf("关注", "推荐", "@易蓓文教官方旗舰店", "广告 【高中英语语法】易蓓高中英语语...展开", "查看详情"))
        assertNotNull(l)
        assertEquals(AdLearner.AD_TAG_PATTERN, l!!.pattern)
        val cta = AdLearner.learn(listOf("推荐", "立即下载"))
        assertTrue(Regex(cta!!.pattern).matches("立即下载"))
        assertNull(AdLearner.learn(listOf("推荐", "第3集")))
    }
}
