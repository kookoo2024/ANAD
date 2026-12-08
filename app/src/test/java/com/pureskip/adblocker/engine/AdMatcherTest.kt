package com.pureskip.adblocker.engine

import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.RuleAction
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

    @Test
    fun matchesHongguoSwipeUpAndCloseRules() {
        val matcher = AdMatcher()
        val hongguoRules = listOf(
            AdRule(
                id = "hg_swipe",
                name = "红果上滑跳过",
                packageName = "com.phoenix.read",
                matchType = MatchType.TEXT_REGEX,
                pattern = "^(?!.*\\d+\\s*(s|秒|S)).*(上滑|上划|向上滑|往上滑).*(继续|观看|看剧|短剧|跳过|下一集|领金币).*$",
                action = RuleAction.SWIPE_UP
            ),
            AdRule(
                id = "hg_close",
                name = "红果关闭弹窗",
                packageName = "com.phoenix.read",
                matchType = MatchType.TEXT_REGEX,
                pattern = "^(关闭|不感兴趣|残忍离开|直接退出|放弃奖励|坚持退出|暂不领取)$",
                action = RuleAction.CLICK
            )
        )

        // 横向宽条“上滑继续观看”也应被 SWIPE_UP 命中
        val wideSwipeHint = sampleNode(text = "上滑继续观看", width = 900, height = 100)
        val swipeMatch = matcher.matchNode("com.phoenix.read", wideSwipeHint, hongguoRules)
        assertNotNull(swipeMatch)
        assertEquals(RuleAction.SWIPE_UP, swipeMatch?.rule?.action)

        // 红果 2026-12 实际文案「上滑继续观看短剧」
        val realHint = sampleNode(text = "上滑继续观看短剧", width = 600, height = 80)
        assertEquals(RuleAction.SWIPE_UP, matcher.matchNode("com.phoenix.read", realHint, hongguoRules)?.rule?.action)

        // 倒计时未结束时（如「6s后上滑继续观看短剧」）不应触发
        val countdownHint = sampleNode(text = "6s后上滑继续观看短剧", width = 600, height = 80)
        assertNull(matcher.matchNode("com.phoenix.read", countdownHint, hongguoRules))

        // 模糊匹配：文案变体也能命中
        listOf("上滑 继续观看短剧 ︿", "广告结束，上滑继续看剧", "向上滑动跳过", "上划继续观看").forEach { t ->
            assertEquals(t, RuleAction.SWIPE_UP, matcher.matchNode("com.phoenix.read", sampleNode(text = t, width = 600, height = 80), hongguoRules)?.rule?.action)
        }
        // 倒计时变体不触发
        listOf("5秒后可上滑继续观看", "上滑继续观看 3s").forEach { t ->
            assertNull(t, matcher.matchNode("com.phoenix.read", sampleNode(text = t, width = 600, height = 80), hongguoRules))
        }

        // 退出广告确认弹窗
        val leaveBtn = sampleNode(text = "残忍离开", width = 240, height = 90)
        val closeMatch = matcher.matchNode("com.phoenix.read", leaveBtn, hongguoRules)
        assertNotNull(closeMatch)
        assertEquals(RuleAction.CLICK, closeMatch?.rule?.action)

        // 非红果包名不触发专项规则
        assertNull(matcher.matchNode("com.other.video", wideSwipeHint, hongguoRules))
    }
}
