package com.pureskip.adblocker.engine

import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.MatchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AdMatcherTest {

    private val defaultRules = listOf(
        AdRule(
            id = "skip_zh",
            name = "通用跳过",
            packageName = "*",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(\\d+\\s*[s秒]?\\s*)?(点击)?跳过(广告|视频)?(\\s*\\d+\\s*[s秒]?)?$"
        ),
        AdRule(
            id = "view_id_bili",
            name = "B站关闭弹窗",
            packageName = "tv.danmaku.bili",
            matchType = MatchType.VIEW_ID,
            pattern = "ad_close_btn"
        )
    )

    private fun sampleNode(
        text: String = "",
        desc: String = "",
        viewId: String = "",
        isEditable: Boolean = false,
        isVisible: Boolean = true,
        width: Int = 180,
        height: Int = 80
    ) = NodeFeature(
        text = text,
        contentDescription = desc,
        viewId = viewId,
        isEditable = isEditable,
        isVisible = isVisible,
        width = width,
        height = height,
        screenWidth = 1080,
        screenHeight = 2400
    )

    @Test
    fun matchesSplashSkipVariants() {
        val matcher = AdMatcher()
        assertNotNull(matcher.matchNode("com.demo.video", sampleNode(text = "跳过"), defaultRules))
        assertNotNull(matcher.matchNode("com.demo.video", sampleNode(text = "3s 跳过"), defaultRules))
        assertNotNull(matcher.matchNode("com.demo.video", sampleNode(text = "跳过广告 5秒"), defaultRules))
        assertNotNull(matcher.matchNode("com.demo.video", sampleNode(text = "点击跳过"), defaultRules))
    }

    @Test
    fun rejectsOversizedAdBannerToPreventMisclick() {
        val matcher = AdMatcher()
        // 宽高占屏过大，属于整块广告落地页容器而非跳过按钮
        val hugeBanner = sampleNode(text = "跳过广告", width = 1000, height = 900)
        assertNull(matcher.matchNode("com.demo.video", hugeBanner, defaultRules))
    }

    @Test
    fun rejectsEditableAndLongTextNodes() {
        val matcher = AdMatcher()
        assertNull(matcher.matchNode("com.demo.video", sampleNode(text = "跳过", isEditable = true), defaultRules))
        assertNull(
            matcher.matchNode(
                "com.demo.video",
                sampleNode(text = "这是一个超过十八个字符的正文标题包含跳过广告字样"),
                defaultRules
            )
        )
    }

    @Test
    fun matchesPackageScopedViewId() {
        val matcher = AdMatcher()
        val closeIcon = sampleNode(viewId = "tv.danmaku.bili:id/ad_close_btn")

        val matched = matcher.matchNode("tv.danmaku.bili", closeIcon, defaultRules)
        assertNotNull(matched)
        assertEquals("view_id_bili", matched?.rule?.id)

        // 其他应用不应命中 B 站专属 ID 规则
        assertNull(matcher.matchNode("com.other.app", closeIcon, defaultRules))
    }

    @Test
    fun enforcesCooldownPerPackageAndRule() {
        val matcher = AdMatcher(cooldownMs = 1200L)
        val node = sampleNode(text = "跳过")

        assertNotNull(matcher.matchNode("com.demo.video", node, defaultRules, nowMs = 1000L))
        matcher.markTriggered("com.demo.video", "skip_zh", nowMs = 1000L)

        // 冷却期内不再重复触发
        assertNull(matcher.matchNode("com.demo.video", node, defaultRules, nowMs = 1500L))
        // 超过冷却期后恢复
        assertNotNull(matcher.matchNode("com.demo.video", node, defaultRules, nowMs = 2300L))
    }
}
