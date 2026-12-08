package com.pureskip.adblocker.model

/**
 * 规则匹配方式。
 */
enum class MatchType(val label: String) {
    /** 文本或描述正则匹配 */
    TEXT_REGEX("文本正则"),
    /** 文本或描述包含关键字 */
    TEXT_CONTAINS("包含文字"),
    /** 控件 View ID 后缀或完整匹配 */
    VIEW_ID("控件 ID"),
    /** 无障碍 contentDescription 匹配 */
    CONTENT_DESC("控件描述")
}

/**
 * 广告跳过/弹窗关闭规则。
 */
data class AdRule(
    val id: String,
    val name: String,
    val packageName: String = "*",
    val matchType: MatchType,
    val pattern: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val useGestureFallback: Boolean = true
)
