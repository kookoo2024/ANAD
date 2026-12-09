package com.pureskip.adblocker.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.engine.AdMatcher
import com.pureskip.adblocker.engine.NodeFeature
import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.NodeSnapshot
import com.pureskip.adblocker.model.RuleAction
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 净视跳广告核心无障碍服务：监测弹窗与开屏广告按钮并自动安全点击跳过。
 */
class AdSkipAccessibilityService : AccessibilityService() {

    private val matcher = AdMatcher()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var inspectorOverlay: FloatingInspectorOverlay? = null

    @Volatile
    private var lastScanPkg: String = ""

    @Volatile
    private var lastScanTimeMs: Long = 0L

    private val settingsListener: () -> Unit = {
        mainHandler.post { syncFloatingOverlay() }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        RuleRepository.init(applicationContext)
        instance = this
        isRunning = true

        inspectorOverlay = FloatingInspectorOverlay(
            context = this,
            onCaptureRequest = { captureVisibleCandidates() },
            onCaptureTexts = { captureScreenTexts() },
            onSwipeUp = { swipeUpNow() },
            onRuleAdded = { pkg ->
                matcher.clearCooldowns()
                mainHandler.postDelayed({ scanActiveWindow(pkg, force = true) }, 150L)
            }
        )
        RuleRepository.addListener(settingsListener)
        syncFloatingOverlay()
        notifyStatusChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !RuleRepository.isMasterEnabled) return

        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || RuleRepository.isWhitelisted(pkg)) return

        val isWindowChanged = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val now = System.currentTimeMillis()

        // 内容高频刷新时进行防抖节流，新窗口弹出时立刻扫描
        if (!isWindowChanged && pkg == lastScanPkg && now - lastScanTimeMs < CONTENT_SCAN_THROTTLE_MS) {
            return
        }

        lastScanPkg = pkg
        lastScanTimeMs = now
        scanActiveWindow(pkg, force = isWindowChanged)
    }

    override fun onInterrupt() {
        // 系统中断服务时无需特殊处理
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        isRunning = false
        instance = null
        RuleRepository.removeListener(settingsListener)
        inspectorOverlay?.hideAll()
        inspectorOverlay = null
        notifyStatusChanged()
    }

    private fun syncFloatingOverlay() {
        val overlay = inspectorOverlay ?: return
        if (isRunning && RuleRepository.isFloatingInspectorEnabled) {
            overlay.showFab()
        } else {
            overlay.hideAll()
        }
    }

    private fun scanActiveWindow(expectedPkg: String, force: Boolean) {
        val root = rootInActiveWindow ?: return
        val activePkg = root.packageName?.toString()?.trim().orEmpty()
        if (activePkg.isEmpty() || RuleRepository.isWhitelisted(activePkg)) {
            return
        }
        if (!force && activePkg != expectedPkg) {
            return
        }

        val rules = RuleRepository.getEnabledRulesForPackage(activePkg)
        if (rules.isEmpty()) return

        val metrics = resources.displayMetrics
        val screenWidth = metrics.widthPixels
        val screenHeight = metrics.heightPixels
        val now = System.currentTimeMillis()

        val nodesToRecycle = ArrayList<AccessibilityNodeInfo>(64)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)

        var visited = 0
        val screenTexts = ArrayList<String>(128)
        val pending = ArrayList<Triple<AccessibilityNodeInfo, AdRule, String>>()
        try {
            while (queue.isNotEmpty() && visited < MAX_SCAN_NODES) {
                val (node, depth) = queue.removeFirst()
                visited++

                node.text?.toString()?.takeIf { it.isNotBlank() }?.let { screenTexts.add(it) }
                node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { screenTexts.add(it) }

                val matched = evaluateNode(node, activePkg, rules, screenWidth, screenHeight, now)
                if (matched != null) {
                    val (rule, label) = matched
                    if (rule.requirePattern.isNotBlank()) {
                        // 需要屏幕上同时出现其他特征，扫描完再判断
                        pending.add(Triple(node, rule, label))
                    } else if (execute(node, rule, label, activePkg, screenWidth, screenHeight, now, nodesToRecycle)) {
                        return
                    }
                }

                if (depth < MAX_SCAN_DEPTH) {
                    val count = node.childCount
                    for (i in 0 until count) {
                        val child = node.getChild(i) ?: continue
                        nodesToRecycle.add(child)
                        queue.add(child to (depth + 1))
                    }
                }
            }
            for ((node, rule, label) in pending) {
                if (matcher.screenSatisfies(rule, screenTexts) &&
                    execute(node, rule, label, activePkg, screenWidth, screenHeight, now, nodesToRecycle)
                ) {
                    return
                }
            }
        } finally {
            nodesToRecycle.forEach { child ->
                runCatching {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
        }
    }

    private fun execute(
        node: AccessibilityNodeInfo,
        rule: AdRule,
        label: String,
        activePkg: String,
        screenWidth: Int,
        screenHeight: Int,
        now: Long,
        recyclePool: MutableList<AccessibilityNodeInfo>
    ): Boolean {
        val executed = when (rule.action) {
            RuleAction.CLICK -> performSafeClick(node, rule, screenWidth, screenHeight, recyclePool)
            RuleAction.SWIPE_UP -> performSwipeUp(screenWidth, screenHeight)
        }
        if (executed) {
            matcher.markTriggered(activePkg, rule.id, now)
            RuleRepository.recordSkip(
                packageName = activePkg,
                appName = resolveAppName(activePkg),
                ruleName = rule.name,
                matchedText = label
            )
        }
        return executed
    }

    /** 悬浮球「这是广告」：立即上滑一次。 */
    fun swipeUpNow(): Boolean {
        val m = resources.displayMetrics
        return performSwipeUp(m.widthPixels, m.heightPixels)
    }

    /** 抓取当前页面全部可见文字（含长标题），供「学会这个广告」使用。 */
    private fun captureScreenTexts(): Pair<String, List<String>> {
        val root = rootInActiveWindow ?: return "" to emptyList()
        val pkg = root.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return "" to emptyList()
        val out = ArrayList<String>()
        val pool = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < MAX_SCAN_NODES) {
                val (node, depth) = queue.removeFirst()
                visited++
                if (node.isVisibleToUser) {
                    node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                    node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
                }
                if (depth < MAX_SCAN_DEPTH) {
                    for (i in 0 until node.childCount) {
                        val c = node.getChild(i) ?: continue
                        pool.add(c); queue.add(c to (depth + 1))
                    }
                }
            }
        } finally {
            pool.forEach { runCatching { @Suppress("DEPRECATION") it.recycle() } }
        }
        return pkg to out.distinct()
    }

    private fun evaluateNode(
        node: AccessibilityNodeInfo,
        pkg: String,
        rules: List<AdRule>,
        screenWidth: Int,
        screenHeight: Int,
        nowMs: Long
    ): Pair<AdRule, String>? {
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty()
        if (text.isEmpty() && desc.isEmpty() && viewId.isEmpty()) return null

        val rect = Rect()
        node.getBoundsInScreen(rect)

        val feature = NodeFeature(
            text = text,
            contentDescription = desc,
            viewId = viewId,
            isEditable = node.isEditable,
            isVisible = node.isVisibleToUser,
            width = rect.width(),
            height = rect.height(),
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )

        val result = matcher.matchNode(pkg, feature, rules, nowMs) ?: return null
        return result.rule to result.matchedLabel
    }

    private fun performSafeClick(
        targetNode: AccessibilityNodeInfo,
        rule: AdRule,
        screenWidth: Int,
        screenHeight: Int,
        recyclePool: MutableList<AccessibilityNodeInfo>
    ): Boolean {
        if (targetNode.isClickable && targetNode.isEnabled) {
            if (targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }

        // 向上查找最多 3 层可点击父容器（且父容器不能过大，避免误点整屏广告）
        var current: AccessibilityNodeInfo? = targetNode.parent
        var hops = 0
        while (current != null && hops < MAX_PARENT_HOPS) {
            recyclePool.add(current)
            if (current.isClickable && current.isEnabled) {
                val parentRect = Rect()
                current.getBoundsInScreen(parentRect)
                val reasonableParent = parentRect.width() <= screenWidth * 0.7f &&
                    parentRect.height() <= screenHeight * 0.35f
                if (reasonableParent && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            current = current.parent
            hops++
        }

        // 若节点本身和父容器均不可点击，则使用无障碍手势兜底点击中心点
        if (rule.useGestureFallback && RuleRepository.isGestureFallbackEnabled) {
            val rect = Rect()
            targetNode.getBoundsInScreen(rect)
            if (rect.width() in 4..screenWidth && rect.height() in 4..screenHeight) {
                val cx = rect.centerX().toFloat().coerceIn(1f, (screenWidth - 1).toFloat())
                val cy = rect.centerY().toFloat().coerceIn(1f, (screenHeight - 1).toFloat())
                return tapByGesture(cx, cy)
            }
        }
        return false
    }

    private fun tapByGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * 模拟从下往上的快速滑动，用于关闭“上滑继续观看 / 上滑跳过”穿插广告。
     */
    private fun performSwipeUp(screenWidth: Int, screenHeight: Int): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return false
        val startX = screenWidth * 0.5f
        // 从底部提示条附近起手，避开中部商品卡片/按钮，防止误触广告
        val startY = screenHeight * 0.86f
        val endY = screenHeight * 0.30f
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(startX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * 抓取当前活动窗口内的候选可交互控件，供悬浮抓包面板展示。
     */
    private fun captureVisibleCandidates(): List<NodeSnapshot> {
        val root = rootInActiveWindow ?: return emptyList()
        val pkg = root.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return emptyList()

        val metrics = resources.displayMetrics
        val maxW = (metrics.widthPixels * 0.75f).toInt()
        val maxH = (metrics.heightPixels * 0.35f).toInt()

        val results = ArrayList<NodeSnapshot>()
        val seenKeys = HashSet<String>()
        val recyclePool = ArrayList<AccessibilityNodeInfo>(64)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)

        try {
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_SCAN_NODES && results.size < 40) {
                val (node, depth) = queue.removeFirst()
                visited++

                if (node.isVisibleToUser && !node.isEditable) {
                    val text = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val viewId = node.viewIdResourceName.orEmpty()

                    if (text.isNotEmpty() || desc.isNotEmpty() || (viewId.isNotEmpty() && node.isClickable)) {
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        if (rect.width() in 8..maxW && rect.height() in 8..maxH) {
                            val key = "$text|$desc|$viewId"
                            if (seenKeys.add(key)) {
                                results.add(
                                    NodeSnapshot(
                                        packageName = pkg,
                                        className = node.className?.toString().orEmpty(),
                                        text = text.take(30),
                                        contentDescription = desc.take(30),
                                        viewId = viewId,
                                        clickable = node.isClickable,
                                        boundsSummary = "${rect.left},${rect.top} (${rect.width()}x${rect.height()})"
                                    )
                                )
                            }
                        }
                    }
                }

                if (depth < MAX_SCAN_DEPTH) {
                    val count = node.childCount
                    for (i in 0 until count) {
                        val child = node.getChild(i) ?: continue
                        recyclePool.add(child)
                        queue.add(child to (depth + 1))
                    }
                }
            }
        } finally {
            recyclePool.forEach { child ->
                runCatching {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
        }

        // 将含“跳过/关闭”字样或可点击且有 ID 的节点排在最前面
        return results.sortedByDescending { snap ->
            var score = 0
            val combined = "${snap.text} ${snap.contentDescription} ${snap.viewId}".lowercase()
            if (combined.contains("跳过") || combined.contains("skip")) score += 50
            if (combined.contains("关闭") || combined.contains("close") || combined.contains("dismiss")) score += 40
            if (snap.viewId.isNotEmpty()) score += 20
            if (snap.clickable) score += 10
            score
        }
    }

    private fun resolveAppName(packageName: String): String {
        return runCatching {
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrDefault(packageName)
    }

    companion object {
        private const val CONTENT_SCAN_THROTTLE_MS = 120L
        private const val MAX_SCAN_NODES = 800
        private const val MAX_SCAN_DEPTH = 24
        private const val MAX_PARENT_HOPS = 3

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var instance: AdSkipAccessibilityService? = null

        private val statusListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

        fun addStatusListener(listener: (Boolean) -> Unit) {
            statusListeners.add(listener)
        }

        fun removeStatusListener(listener: (Boolean) -> Unit) {
            statusListeners.remove(listener)
        }

        private fun notifyStatusChanged() {
            val running = isRunning
            statusListeners.forEach { runCatching { it(running) } }
        }
    }
}
