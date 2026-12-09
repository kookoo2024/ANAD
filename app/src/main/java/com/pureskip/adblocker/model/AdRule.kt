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
 * 规则命中后的执行动作。
 */
enum class RuleAction(val label: String) {
    /** 点击控件（含父容器及坐标点击兜底） */
    CLICK("点击跳过"),
    /** 模拟手指向上滑动（适配红果免费短剧等“上滑继续观看”穿插广告） */
    SWIPE_UP("上滑跳过")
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
    val useGestureFallback: Boolean = true,
    val action: RuleAction = RuleAction.CLICK,
    /** 可选：屏幕上还必须同时出现匹配此正则的文字，规则才生效（防误判） */
    val requirePattern: String = ""
)
