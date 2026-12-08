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
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.NodeSnapshot
import kotlin.math.abs

/**
 * 基于 TYPE_ACCESSIBILITY_OVERLAY 的悬浮规则采集器（无需额外申请悬浮窗权限）。
 */
class FloatingInspectorOverlay(
    private val context: Context,
    private val onCaptureRequest: () -> List<NodeSnapshot>,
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
            contentDescription = "抓取广告按钮"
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

    private fun togglePanel() {
        if (panelView != null) {
            dismissPanel()
            return
        }
        val snapshots = onCaptureRequest()
        if (snapshots.isEmpty()) {
            Toast.makeText(context, "未检测到可用的界面控件（可能当前在白名单应用中）", Toast.LENGTH_SHORT).show()
            return
        }
        showPanel(snapshots)
    }

    private fun showPanel(snapshots: List<NodeSnapshot>) {
        val root = LayoutInflater.from(themedContext).inflate(R.layout.overlay_inspector_panel, null)
        val pkgName = snapshots.first().packageName
        root.findViewById<TextView>(R.id.tvInspectorPkg).text = "当前应用：$pkgName（共 ${snapshots.size} 项）"
        root.findViewById<View>(R.id.btnClosePanel).setOnClickListener { dismissPanel() }

        val container = root.findViewById<LinearLayout>(R.id.containerNodes)
        val inflater = LayoutInflater.from(themedContext)

        snapshots.forEach { snap ->
            val itemView = inflater.inflate(R.layout.item_inspector_node, container, false)
            val primary = buildPrimaryLabel(snap)
            val secondary = buildString {
                if (snap.viewId.isNotEmpty()) append("ID: ${snap.viewId}\n")
                append("类名: ${snap.className.substringAfterLast('.')} · 区域: ${snap.boundsSummary}")
                if (snap.clickable) append(" · 可点击")
            }

            itemView.findViewById<TextView>(R.id.tvNodePrimary).text = primary
            itemView.findViewById<TextView>(R.id.tvNodeSecondary).text = secondary
            itemView.setOnClickListener {
                addRuleFromSnapshot(snap)
                dismissPanel()
            }
            container.addView(itemView)
        }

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

    private fun dismissPanel() {
        panelView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        panelView = null
    }

    private fun buildPrimaryLabel(snap: NodeSnapshot): String {
        return when {
            snap.text.isNotEmpty() -> "文字：${snap.text}"
            snap.contentDescription.isNotEmpty() -> "描述：${snap.contentDescription}"
            snap.viewId.isNotEmpty() -> "控件 ID：${snap.viewId.substringAfterLast('/')}"
            else -> snap.className.substringAfterLast('.')
        }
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

        val appSuffix = snap.packageName.substringAfterLast('.')
        RuleRepository.createUserRule(
            name = "$appSuffix · $ruleLabel",
            packageName = snap.packageName,
            matchType = matchType,
            pattern = pattern
        )
        Toast.makeText(context, "已添加精准拦截规则，正在自动跳过", Toast.LENGTH_SHORT).show()
        onRuleAdded(snap.packageName)
    }
}
