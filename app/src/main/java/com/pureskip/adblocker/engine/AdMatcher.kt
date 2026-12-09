package com.pureskip.adblocker.engine

import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.RuleAction
import java.util.concurrent.ConcurrentHashMap

/**
 * 控件特征快照（解耦 Android AccessibilityNodeInfo 以便测试与防误触）。
 */
data class NodeFeature(
    val text: String,
    val contentDescription: String,
    val viewId: String,
    val isEditable: Boolean,
    val isVisible: Boolean,
    val width: Int,
    val height: Int,
    val screenWidth: Int,
    val screenHeight: Int
)

/**
 * 匹配命中结果。
 */
data class MatchResult(
    val rule: AdRule,
    val matchedLabel: String
)

/**
 * 广告节点匹配引擎：支持正则缓存、大面积广告图防误触与冷却防抖。
 */
class AdMatcher(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {

    private val regexCache = ConcurrentHashMap<String, Regex>()
    private val lastTriggerMap = ConcurrentHashMap<String, Long>()

    fun matchNode(
        packageName: String,
        node: NodeFeature,
        rules: List<AdRule>,
        nowMs: Long = System.currentTimeMillis()
    ): MatchResult? {
        if (!node.isVisible || node.isEditable) return null
        if (node.width <= 0 || node.height <= 0) return null

        val cleanText = normalize(node.text)
        val cleanDesc = normalize(node.contentDescription)
        val cleanId = node.viewId.trim()

        for (rule in rules) {
            if (!rule.enabled) continue
            if (rule.packageName != "*" && rule.packageName != packageName) continue
            if (isInCooldown(packageName, rule.id, nowMs)) continue

            val matchedLabel = evaluateRule(rule, node, cleanText, cleanDesc, cleanId)
            if (matchedLabel != null) {
                return MatchResult(rule, matchedLabel)
            }
        }
        return null
    }

    fun markTriggered(packageName: String, ruleId: String, nowMs: Long = System.currentTimeMillis()) {
        lastTriggerMap["$packageName|$ruleId"] = nowMs
    }

    fun clearCooldowns() {
        lastTriggerMap.clear()
    }

    private fun isInCooldown(packageName: String, ruleId: String, nowMs: Long): Boolean {
        val last = lastTriggerMap["$packageName|$ruleId"] ?: return false
        return nowMs - last < cooldownMs
    }

    private fun evaluateRule(
        rule: AdRule,
        node: NodeFeature,
        cleanText: String,
        cleanDesc: String,
        cleanId: String
    ): String? {
        val pattern = rule.pattern.trim()
        if (pattern.isEmpty()) return null
        val checkButtonSize = rule.action == RuleAction.CLICK
        // 上滑类规则匹配的是广告标题/标签，允许较长文字
        val maxLen = if (rule.action == RuleAction.SWIPE_UP) MAX_SWIPE_TEXT_LENGTH else MAX_TEXT_LENGTH

        return when (rule.matchType) {
            MatchType.VIEW_ID -> {
                if (cleanId.isNotEmpty() &&
                    (cleanId == pattern || cleanId.endsWith(":id/$pattern") || cleanId.endsWith("/$pattern"))
                ) {
                    cleanText.ifEmpty { cleanDesc.ifEmpty { cleanId.substringAfterLast('/') } }
                } else {
                    null
                }
            }

            MatchType.CONTENT_DESC -> {
                if (checkButtonSize && !isReasonableButtonSize(node)) return null
                if (cleanDesc.isNotEmpty() && cleanDesc.length <= maxLen && matchesRegex(pattern, cleanDesc)) {
                    cleanDesc
                } else {
                    null
                }
            }

            MatchType.TEXT_REGEX -> {
                if (checkButtonSize && !isReasonableButtonSize(node)) return null
                val candidate = when {
                    cleanText.isNotEmpty() && cleanText.length <= maxLen && matchesRegex(pattern, cleanText) -> cleanText
                    cleanDesc.isNotEmpty() && cleanDesc.length <= maxLen && matchesRegex(pattern, cleanDesc) -> cleanDesc
                    else -> null
                }
                candidate
            }

            MatchType.TEXT_CONTAINS -> {
                if (checkButtonSize && !isReasonableButtonSize(node)) return null
                val lowerPattern = pattern.lowercase()
                when {
                    cleanText.isNotEmpty() && cleanText.length <= maxLen && cleanText.lowercase().contains(lowerPattern) -> cleanText
                    cleanDesc.isNotEmpty() && cleanDesc.length <= maxLen && cleanDesc.lowercase().contains(lowerPattern) -> cleanDesc
                    else -> null
                }
            }
        }
    }

    /**
     * 防止点击到全屏或半屏广告背景图导致误跳转到广告落地页。
     */
    private fun isReasonableButtonSize(node: NodeFeature): Boolean {
        if (node.screenWidth <= 0 || node.screenHeight <= 0) return true
        val widthRatio = node.width.toFloat() / node.screenWidth.toFloat()
        val heightRatio = node.height.toFloat() / node.screenHeight.toFloat()
        return widthRatio <= MAX_WIDTH_RATIO && heightRatio <= MAX_HEIGHT_RATIO
    }

    /** 判断屏幕上的任一文字是否满足规则的附加条件。 */
    fun screenSatisfies(rule: AdRule, screenTexts: Collection<String>): Boolean {
        val req = rule.requirePattern.trim()
        if (req.isEmpty()) return true
        return screenTexts.any { matchesRegex(req, normalize(it)) }
    }

    private fun matchesRegex(pattern: String, input: String): Boolean {
        val regex = regexCache.getOrPut(pattern) {
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrElse { Regex("a^") }
        }
        return regex.matches(input)
    }

    private fun normalize(raw: String): String {
        return raw.replace('\n', ' ')
            .replace('\r', ' ')
            .replace("\\s+".toRegex(), " ")
            .trim()
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 1200L
        const val MAX_TEXT_LENGTH = 18
        const val MAX_SWIPE_TEXT_LENGTH = 60
        const val MAX_WIDTH_RATIO = 0.65f
        const val MAX_HEIGHT_RATIO = 0.25f
    }
}
