package com.pureskip.adblocker.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pureskip.adblocker.service.AdSkipAccessibilityService

/**
 * 一键开启向导：尽量直接跳到「本应用的无障碍开关」，并在返回后自动检测、自动进入下一步。
 *
 * 步骤：
 *  1. 打开无障碍开关（优先直达本服务详情页，失败再退回无障碍列表并高亮）
 *  2. 若没开成功（多为 Android 13+ 侧载应用的「受限制的设置」），引导一键解除
 *  3. 开成功后：申请忽略电池优化（系统弹窗点一下即可）+ 小米/红米等引导自启动
 */
class SetupGuide(private val activity: AppCompatActivity, private val isEnabled: () -> Boolean) {

    private enum class Pending { NONE, ACCESSIBILITY, RESTRICTED, BATTERY, AUTOSTART }

    private var pending = Pending.NONE
    private var failedAttempts = 0
    private val handler = Handler(Looper.getMainLooper())

    private val prefs by lazy { activity.getSharedPreferences("setup_guide", Context.MODE_PRIVATE) }

    /** 用户点「一键开启」 */
    fun start() {
        if (isEnabled()) {
            continueAfterEnabled(force = true)
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("一键开启（约 10 秒）")
            .setMessage(
                "马上为你打开系统开关页面，你只需要：\n\n" +
                    "① 找到「净视跳广告」并点开\n" +
                    "② 打开开关 → 点「允许 / 确定」\n" +
                    "③ 按返回键回到这里\n\n" +
                    "回来后会自动检测，后面的设置我会一步步带你完成。"
            )
            .setPositiveButton("开始") { _, _ ->
                if (isXiaomi() && !prefs.getBoolean("restricted_done", false)) {
                    prefs.edit().putBoolean("restricted_done", true).apply()
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("第 1 步：解除小米的限制")
                        .setMessage("小米/红米会拦截非商店安装的应用。\n\n马上打开权限页，点右上角「⋮」→「允许应用获取权限」，然后按返回键，会自动进入第 2 步。")
                        .setPositiveButton("去解除") { _, _ -> openRestrictedSettings() }
                        .setNegativeButton("已经解除过", { _, _ -> openAccessibility() })
                        .show()
                } else {
                    openAccessibility()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 在 Activity.onResume 中调用：从系统设置返回后自动判断下一步 */
    fun onResume() {
        val step = pending
        if (step == Pending.NONE) return
        pending = Pending.NONE
        // 系统写入设置有少许延迟，稍等再检测
        handler.postDelayed({ handleReturn(step) }, 400L)
    }

    private fun handleReturn(step: Pending) {
        if (activity.isFinishing || activity.isDestroyed) return
        when (step) {
            Pending.ACCESSIBILITY, Pending.RESTRICTED -> {
                if (isEnabled()) {
                    Toast.makeText(activity, "✅ 无障碍已开启，广告跳过已生效", Toast.LENGTH_SHORT).show()
                    continueAfterEnabled(force = false)
                } else if (step == Pending.RESTRICTED) {
                    // 刚解除完限制，直接再去开开关
                    openAccessibility()
                } else {
                    failedAttempts++
                    showNotEnabledHelp()
                }
            }
            Pending.BATTERY -> askAutostartIfNeeded()
            Pending.AUTOSTART -> showAllDone()
            Pending.NONE -> Unit
        }
    }

    private fun showNotEnabledHelp() {
        val needRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val msg = buildString {
            append("还没有开启成功。\n\n")
            if (isXiaomi()) {
                append("如果提示「已拒绝此应用获取敏感权限」或开关是灰的，这是小米对非商店安装应用的保护，解除一次即可：\n\n")
                append("点「解除限制」→ 在打开的权限页点右上角「⋮」→「允许应用获取权限」→ 按返回键，会自动带你回去开开关。\n\n")
                append("如果只是没找到，点「再试一次」。")
            } else if (needRestricted) {
                append("如果开关是灰色的、点不动，或提示「受限制的设置」，这是系统对非应用商店安装的保护，需要先解除一次：\n\n")
                append("点「解除限制」→ 在打开的页面点右上角「⋮」→「允许受限制的设置」→ 验证后按返回键。\n\n")
                append("如果只是没找到，点「再试一次」。")
            } else {
                append("请在列表里找到「净视跳广告」，打开开关并确认。")
            }
        }
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle("差一步")
            .setMessage(msg)
            .setPositiveButton("再试一次") { _, _ -> openAccessibility() }
            .setNegativeButton("取消", null)
        if (needRestricted || isXiaomi()) {
            builder.setNeutralButton("解除限制") { _, _ -> openRestrictedSettings() }
        }
        builder.show()
    }

    private fun openAccessibility() {
        pending = Pending.ACCESSIBILITY
        val component = ComponentName(activity, AdSkipAccessibilityService::class.java)
        val flat = component.flattenToString()

        // 1) Android 13+：直达本服务的开关详情页
        val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").apply {
            putExtra(Intent.EXTRA_COMPONENT_NAME, flat)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        }
        // 2) 无障碍列表，并尽量高亮本应用条目
        val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            val args = Bundle().apply { putString(":settings:fragment_args_key", flat) }
            putExtra(":settings:fragment_args_key", flat)
            putExtra(":settings:show_fragment_args", args)
            addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY)
        }

        val opened = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && tryStart(detail)) || tryStart(list)
        if (!opened) {
            pending = Pending.NONE
            Toast.makeText(activity, "无法自动打开，请在系统设置里搜索「无障碍」", Toast.LENGTH_LONG).show()
            return
        }
        toastLong(
            if (failedAttempts == 0) "找到「净视跳广告」→ 打开开关 → 确定，然后按返回键"
            else "打开「净视跳广告」的开关 → 确定，然后按返回键"
        )
    }

    private fun isXiaomi(): Boolean {
        val b = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")
    }

    private fun openRestrictedSettings() {
        pending = Pending.RESTRICTED
        if (isXiaomi()) {
            // 小米/红米 HyperOS：直接打开本应用「权限管理」页，右上角 ⋮ → 允许应用获取权限
            val miui = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", activity.packageName)
            }
            val miuiExplicit = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                putExtra("extra_pkgname", activity.packageName)
            }
            if (tryStart(miuiExplicit) || tryStart(miui)) {
                toastLong("点右上角「⋮」→「允许应用获取权限」，然后按返回键")
                return
            }
        }
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
        if (tryStart(intent)) {
            toastLong("点右上角「⋮」→「允许受限制的设置」，完成后按返回键")
        } else {
            pending = Pending.NONE
        }
    }

    /** 开启成功后：电池优化 → 自启动 → 完成；已做过的步骤自动跳过 */
    private fun continueAfterEnabled(force: Boolean) {
        if (!isIgnoringBattery()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("防止被系统关掉")
                .setMessage("手机省电功能可能会悄悄关掉跳广告服务。\n\n接下来系统会弹出一个窗口，点「允许」即可。")
                .setPositiveButton("好的") { _, _ -> requestIgnoreBattery() }
                .setNegativeButton("跳过") { _, _ -> askAutostartIfNeeded() }
                .show()
        } else {
            askAutostartIfNeeded()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBattery() {
        pending = Pending.BATTERY
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}"))
        if (!tryStart(intent)) {
            pending = Pending.NONE
            askAutostartIfNeeded()
        }
    }

    private fun askAutostartIfNeeded() {
        val intents = autostartIntents()
        if (intents.isEmpty() || prefs.getBoolean("autostart_asked", false)) {
            showAllDone()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("最后一步：允许自启动")
            .setMessage("${Build.MANUFACTURER} 手机需要允许自启动，重启手机后才能继续自动跳广告。\n\n在打开的页面里找到「净视跳广告」，打开开关，然后按返回键。")
            .setPositiveButton("去开启") { _, _ ->
                prefs.edit().putBoolean("autostart_asked", true).apply()
                pending = Pending.AUTOSTART
                if (intents.any { tryStart(it) }) {
                    toastLong("找到「净视跳广告」→ 打开开关，然后按返回键")
                } else {
                    pending = Pending.NONE
                    showAllDone()
                }
            }
            .setNegativeButton("跳过") { _, _ ->
                prefs.edit().putBoolean("autostart_asked", true).apply()
                showAllDone()
            }
            .show()
    }

    private fun showAllDone() {
        if (activity.isFinishing || activity.isDestroyed) return
        MaterialAlertDialogBuilder(activity)
            .setTitle("🎉 全部设置完成")
            .setMessage("现在去看短剧吧。遇到广告会自动跳过或自动上滑，首页的「今日已跳过」数字会随之增加。")
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun isIgnoringBattery(): Boolean {
        val pm = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(activity.packageName)
    }

    /** 常见国产 ROM 的自启动管理页；不认识的机型返回 null（直接跳过此步） */
    private fun autostartIntents(): List<Intent> {
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        val candidates = when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
            brand.contains("huawei") || brand.contains("honor") -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            )
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity")
            )
            brand.contains("vivo") || brand.contains("iqoo") -> listOf(
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            )
            else -> emptyList()
        }
        return candidates.map { Intent().setComponent(it).addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY) }
    }

    private fun tryStart(intent: Intent): Boolean {
        // 不用 resolveActivity（Android 11+ 包可见性会误判），直接启动，失败交给下一个备选
        return runCatching { activity.startActivity(intent); true }.getOrDefault(false)
    }

    private fun toastLong(text: String) {
        // 系统设置页打开后再提示，连续两次以延长显示时间
        handler.postDelayed({ Toast.makeText(activity.applicationContext, text, Toast.LENGTH_LONG).show() }, 300L)
        handler.postDelayed({ Toast.makeText(activity.applicationContext, text, Toast.LENGTH_LONG).show() }, 3800L)
    }
}
