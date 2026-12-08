package com.pureskip.adblocker.model

/**
 * 单次跳过拦截记录。
 */
data class SkipRecord(
    val timestamp: Long,
    val packageName: String,
    val appName: String,
    val ruleName: String,
    val matchedText: String
)

/**
 * 悬浮抓包器捕获的屏幕控件快照（纯数据，不持有 AccessibilityNodeInfo 引用）。
 */
data class NodeSnapshot(
    val packageName: String,
    val className: String,
    val text: String,
    val contentDescription: String,
    val viewId: String,
    val clickable: Boolean,
    val boundsSummary: String
)
