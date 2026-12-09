package com.pureskip.adblocker.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.engine.AdLearner
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.RuleAction
import android.os.Handler
import android.os.Looper
import com.pureskip.adblocker.model.NodeSnapshot
import kotlin.math.abs

/**
 * 基于 TYPE_ACCESSIBILITY_OVERLAY 的悬浮规则采集器（无需额外申请悬浮窗权限）。
 */
class FloatingInspectorOverlay(
    private val context: Context,
    private val onCaptureRequest: () -> List<NodeSnapshot>,
    private val onCaptureTexts: () -> Pair<String, List<String>>,
    private val onSwipeUp: () -> Boolean,
    private val onRuleAdded: (packageName: String) -> Unit
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val themedContext = ContextThemeWrapper(context, R.style.Theme_PureSkip)

    private var fabView: View? = null
    private var fabParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null

    fun showFab() {
        if (fabView != null) return

        val density = context.resources.displayMetrics.density
        val sizePx = (48 * density).toInt()
        val padPx = (11 * density).toInt()

        val icon = ImageView(themedContext).apply {
            setImageResource(R.drawable.ic_target)
            setColorFilter(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.bg_floating_fab)
            setPadding(padPx, padPx, padPx, padPx)
            elevation = 8 * density
            contentDescription = "遇到没跳过的广告，点我"
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (12 * density).toInt()
            y = (context.resources.displayMetrics.heightPixels * 0.42f).toInt()
        }

        attachDragAndClick(icon, params)

        runCatching {
            windowManager.addView(icon, params)
            fabView = icon
            fabParams = params
        }
    }

    fun hideAll() {
        dismissPanel()
        fabView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        fabView = null
        fabParams = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndClick(view: View, params: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).toInt()
                    val dy = (event.rawY - startRawY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        // Gravity.END 下，向左拖动增大 x
                        params.x = (startX - dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        togglePanel()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    private fun togglePanel() {
        if (panelView != null) {
            dismissPanel()
            return
        }
        showMenuPanel()
    }

    /** 第一层：两个大按钮，用大白话问用户发生了什么。 */
    private fun showMenuPanel() {
        val (root, container) = inflatePanel(
            title = "这一页没跳过？",
            hint = "选一个最像的情况，剩下的交给我："
        )
        addItem(container, "📺  这是广告，帮我划走", "以后再遇到同样的广告，会自动上滑跳过") {
            dismissPanel()
            learnAndSwipe()
        }
        addItem(container, "✖  有「跳过 / 关闭」按钮，帮我点", "下一步选出那个按钮，以后自动点它") {
            dismissPanel()
            showButtonPanel()
        }
        attachPanel(root)
    }

    private fun learnAndSwipe() {
        val (pkg, texts) = onCaptureTexts()
        if (pkg.isEmpty()) {
            toast("当前页面不能操作（可能在白名单应用里）")
            return
        }
        val learned = AdLearner.learn(texts)
        handler.postDelayed({ onSwipeUp() }, 200L)
        if (learned == null) {
            toast("已帮你划走。这个广告没有文字标记，暂时学不会，可截图发给开发者")
            return
        }
        val exists = RuleRepository.getRules().any {
            it.enabled && (it.packageName == pkg || it.packageName == "*") && it.pattern == learned.pattern
        }
        if (!exists) {
            RuleRepository.createUserRule(
                name = "${appLabel(pkg)} · 自动划走「${learned.shownText}」",
                packageName = pkg,
                matchType = MatchType.TEXT_REGEX,
                pattern = learned.pattern,
                action = RuleAction.SWIPE_UP
            )
        }
        toast("学会了！以后看到「${learned.shownText}」会自动划走")
        onRuleAdded(pkg)
    }

    /** 第二层：只列出看得懂的按钮，用位置描述无文字按钮。 */
    private fun showButtonPanel() {
        val snapshots = onCaptureRequest()
            .filter { it.text.length in 1..10 || it.contentDescription.length in 1..10 || (it.viewId.isNotEmpty() && it.clickable) }
            .take(12)
        if (snapshots.isEmpty()) {
            toast("这一页没找到按钮，试试「这是广告，帮我划走」")
            return
        }
        val (root, container) = inflatePanel(
            title = "点一下要自动按的按钮",
            hint = "以后在这个应用里出现它，就会自动帮你点："
        )
        snapshots.forEach { snap ->
            val label = when {
                snap.text.isNotEmpty() && snap.text.length <= 10 -> "「${snap.text}」"
                snap.contentDescription.isNotEmpty() && snap.contentDescription.length <= 10 -> "「${snap.contentDescription}」"
                else -> "没有文字的小按钮"
            }
            addItem(container, label, "位置：${positionWords(snap.boundsSummary)}") {
                addRuleFromSnapshot(snap)
                dismissPanel()
            }
        }
        attachPanel(root)
    }

    private fun inflatePanel(title: String, hint: String): Pair<View, LinearLayout> {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.overlay_inspector_panel, null)
        root.findViewById<TextView>(R.id.tvInspectorTitle).text = title
        root.findViewById<TextView>(R.id.tvInspectorPkg).visibility = View.GONE
        root.findViewById<TextView>(R.id.tvInspectorHint).text = hint
        root.findViewById<View>(R.id.btnClosePanel).setOnClickListener { dismissPanel() }
        return root to root.findViewById(R.id.containerNodes)
    }

    private fun addItem(container: LinearLayout, primary: String, secondary: String, onClick: () -> Unit) {
        val item = LayoutInflater.from(themedContext).inflate(R.layout.item_inspector_node, container, false)
        item.findViewById<TextView>(R.id.tvNodePrimary).text = primary
        item.findViewById<TextView>(R.id.tvNodeSecondary).text = secondary
        item.setOnClickListener { onClick() }
        container.addView(item)
    }

    private fun attachPanel(root: View) {
        val density = context.resources.displayMetrics.density
        val width = (context.resources.displayMetrics.widthPixels * 0.9f).toInt()
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (28 * density).toInt()
        }
        runCatching {
            windowManager.addView(root, params)
            panelView = root
        }
    }

    /** 把 "left,top (wxh)" 转成「右上角」这类说法。 */
    private fun positionWords(bounds: String): String {
        val nums = Regex("-?\\d+").findAll(bounds).map { it.value.toInt() }.toList()
        if (nums.size < 4) return "屏幕上"
        val cx = nums[0] + nums[2] / 2f
        val cy = nums[1] + nums[3] / 2f
        val dm = context.resources.displayMetrics
        val v = when {
            cy < dm.heightPixels / 3f -> "上"
            cy > dm.heightPixels * 2 / 3f -> "下"
            else -> "中"
        }
        val h = when {
            cx < dm.widthPixels / 3f -> "左"
            cx > dm.widthPixels * 2 / 3f -> "右"
            else -> "中"
        }
        return when {
            v == "中" && h == "中" -> "屏幕中间"
            h == "中" -> "屏幕${v}方中间"
            v == "中" -> "屏幕${h}侧"
            else -> "${h}${v}角"
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))

    private fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    private fun dismissPanel() {
        panelView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        panelView = null
    }

    private fun addRuleFromSnapshot(snap: NodeSnapshot) {
        val (matchType, pattern, ruleLabel) = when {
            snap.viewId.isNotEmpty() -> {
                val shortId = snap.viewId.substringAfterLast(":id/")
                Triple(MatchType.VIEW_ID, shortId, "按钮ID($shortId)")
            }

            snap.text.isNotEmpty() -> {
                Triple(MatchType.TEXT_REGEX, Regex.escape(snap.text), "文字(${snap.text})")
            }

            snap.contentDescription.isNotEmpty() -> {
                Triple(MatchType.CONTENT_DESC, Regex.escape(snap.contentDescription), "描述(${snap.contentDescription})")
            }

            else -> {
                Toast.makeText(context, "该控件没有可用的文字或 ID，无法生成规则", Toast.LENGTH_SHORT).show()
                return
            }
        }

        RuleRepository.createUserRule(
            name = "${appLabel(snap.packageName)} · 自动点${if (snap.text.isNotEmpty()) "「${snap.text}」" else "关闭按钮"}",
            packageName = snap.packageName,
            matchType = matchType,
            pattern = pattern
        )
        Toast.makeText(context, "记住了！以后会自动帮你点这个按钮", Toast.LENGTH_SHORT).show()
        onRuleAdded(snap.packageName)
    }
}
