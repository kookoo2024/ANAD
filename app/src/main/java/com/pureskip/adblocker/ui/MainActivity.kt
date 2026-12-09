package com.pureskip.adblocker.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.databinding.ActivityMainBinding
import com.pureskip.adblocker.service.AdSkipAccessibilityService
import com.pureskip.adblocker.update.AppUpdater
import com.pureskip.adblocker.update.ReleaseInfo
import java.io.File

/**
 * 主界面：展示无障碍状态、今日/累计跳过统计、功能开关、在线更新与子页面入口。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var pendingInstallApk: File? = null
    private var autoCheckedOnce = false
    private lateinit var setupGuide: SetupGuide

    private val repoListener: () -> Unit = {
        runOnUiThread { renderStatsAndSwitches() }
    }

    private val serviceStatusListener: (Boolean) -> Unit = {
        runOnUiThread { renderServiceStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        RuleRepository.init(this)
        setupGuide = SetupGuide(this) { isAccessibilityEnabled() }
        bindActions()
        renderStatsAndSwitches()
        renderServiceStatus()

        // 首次打开且未开启时，自动弹出一键开启向导，无需用户自己找按钮
        if (savedInstanceState == null && !isAccessibilityEnabled()) {
            binding.root.post { setupGuide.start() }
        }

        if (!autoCheckedOnce && RuleRepository.isAutoCheckUpdateEnabled) {
            autoCheckedOnce = true
            checkForUpdates(silent = true)
        }
    }

    override fun onStart() {
        super.onStart()
        RuleRepository.addListener(repoListener)
        AdSkipAccessibilityService.addStatusListener(serviceStatusListener)
    }

    override fun onResume() {
        super.onResume()
        renderServiceStatus()
        renderStatsAndSwitches()
        setupGuide.onResume()

        // 若用户刚从“允许安装未知应用”授权页面返回，自动继续安装已下载的更新包
        pendingInstallApk?.let { file ->
            if (file.exists() && AppUpdater.canInstallPackages(this)) {
                pendingInstallApk = null
                AppUpdater.installApk(this, file)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        RuleRepository.removeListener(repoListener)
        AdSkipAccessibilityService.removeStatusListener(serviceStatusListener)
    }

    private fun bindActions() {
        binding.btnAccessibility.setOnClickListener {
            if (isAccessibilityEnabled()) openAccessibilitySettings() else setupGuide.start()
        }
        binding.cardStatus.setOnClickListener {
            if (!isAccessibilityEnabled()) setupGuide.start()
        }

        binding.cardTodayStats.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        binding.cardTotalStats.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }

        binding.rowQuickRule.setOnClickListener { QuickRuleDialog.show(this) }
        binding.rowRules.setOnClickListener {
            startActivity(Intent(this, RulesActivity::class.java))
        }
        binding.rowWhitelist.setOnClickListener {
            startActivity(Intent(this, WhitelistActivity::class.java))
        }
        binding.rowLogs.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        binding.rowCheckUpdate.setOnClickListener {
            checkForUpdates(silent = false)
        }
        binding.rowCheckUpdate.setOnLongClickListener {
            showMirrorConfigDialog()
            true
        }

        binding.switchMaster.setOnCheckedChangeListener { _, isChecked ->
            RuleRepository.isMasterEnabled = isChecked
            renderServiceStatus()
        }

        binding.switchPopupEnhanced.setOnCheckedChangeListener { _, isChecked ->
            RuleRepository.isPopupEnhancedEnabled = isChecked
        }

        binding.switchGestureFallback.setOnCheckedChangeListener { _, isChecked ->
            RuleRepository.isGestureFallbackEnabled = isChecked
        }

        binding.switchFloatingInspector.setOnCheckedChangeListener { _, isChecked ->
            RuleRepository.isFloatingInspectorEnabled = isChecked
            if (isChecked && !isAccessibilityEnabled()) {
                Toast.makeText(this, "请先开启上方无障碍服务，悬浮球才会出现", Toast.LENGTH_SHORT).show()
            }
        }

        binding.switchAutoUpdate.setOnCheckedChangeListener { _, isChecked ->
            RuleRepository.isAutoCheckUpdateEnabled = isChecked
        }
    }

    private fun renderStatsAndSwitches() {
        binding.tvTodayCount.text = RuleRepository.getTodayCount().toString()
        binding.tvTotalCount.text = RuleRepository.getTotalCount().toString()

        val rules = RuleRepository.getRules()
        val enabledCount = rules.count { it.enabled }
        binding.tvRuleCountSummary.text = "共 ${rules.size} 条规则（已启用 $enabledCount 条）"

        val currentVer = AppUpdater.getCurrentVersionName(this)
        val mirrorTip = if (RuleRepository.updateMirrorPrefix.isNotEmpty()) "已配置镜像加速" else "长按可配置下载加速"
        binding.tvUpdateSummary.text = "当前版本 v$currentVer · $mirrorTip"

        binding.switchMaster.isChecked = RuleRepository.isMasterEnabled
        binding.switchPopupEnhanced.isChecked = RuleRepository.isPopupEnhancedEnabled
        binding.switchGestureFallback.isChecked = RuleRepository.isGestureFallbackEnabled
        binding.switchFloatingInspector.isChecked = RuleRepository.isFloatingInspectorEnabled
        binding.switchAutoUpdate.isChecked = RuleRepository.isAutoCheckUpdateEnabled
    }

    private fun renderServiceStatus() {
        val accessibilityOn = isAccessibilityEnabled()
        val masterOn = RuleRepository.isMasterEnabled
        val active = accessibilityOn && masterOn

        if (active) {
            binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
            binding.tvStatusTitle.text = getString(R.string.status_running)
            binding.tvStatusDesc.text = getString(R.string.status_running_desc)
            binding.btnAccessibility.text = getString(R.string.btn_accessibility_settings)
        } else if (accessibilityOn) {
            binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_inactive_bg))
            binding.tvStatusTitle.text = "服务已暂停"
            binding.tvStatusDesc.text = "无障碍权限已开启，但总开关已关闭。开启下方总开关即可恢复拦截。"
            binding.btnAccessibility.text = getString(R.string.btn_accessibility_settings)
        } else {
            binding.cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_inactive_bg))
            binding.tvStatusTitle.text = getString(R.string.status_stopped)
            binding.tvStatusDesc.text = getString(R.string.status_stopped_desc)
            binding.btnAccessibility.text = getString(R.string.btn_open_accessibility)
        }
    }

    private fun checkForUpdates(silent: Boolean) {
        if (!silent) {
            Toast.makeText(this, "正在检查新版本...", Toast.LENGTH_SHORT).show()
        }
        val currentVersion = AppUpdater.getCurrentVersionName(this)
        AppUpdater.checkLatestRelease(
            currentVersion = currentVersion,
            onResult = { release ->
                if (isFinishing || isDestroyed) return@checkLatestRelease
                if (release != null) {
                    showUpdateAvailableDialog(release, currentVersion)
                } else if (!silent) {
                    Toast.makeText(this, "当前已是最新版本 v$currentVersion", Toast.LENGTH_SHORT).show()
                }
            },
            onError = { err ->
                if (!silent && !isFinishing && !isDestroyed) {
                    Toast.makeText(this, "检查更新失败：$err", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun showUpdateAvailableDialog(release: ReleaseInfo, currentVersion: String) {
        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format("%.1f MB", release.apkSizeBytes / (1024f * 1024f))
        } else {
            "未知大小"
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("发现新版本 ${release.tagName}")
            .setMessage("当前版本：v$currentVersion\n安装包大小：$sizeMb\n\n更新说明：\n${release.releaseNotes}")
            .setPositiveButton("立即更新") { _, _ ->
                startDownloadAndInstall(release)
            }
            .setNeutralButton("设置下载加速") { _, _ ->
                showMirrorConfigDialog()
            }
            .setNegativeButton("暂不更新", null)
            .show()
    }

    private fun startDownloadAndInstall(release: ReleaseInfo) {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        val tvProgress = TextView(this).apply {
            text = "正在连接服务器下载 ${release.tagName}..."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val progressBar = LinearProgressIndicator(this).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (14 * density).toInt()
            }
        }
        container.addView(tvProgress)
        container.addView(progressBar)

        var cancelDownload: (() -> Unit)? = null
        val dialog: AlertDialog = MaterialAlertDialogBuilder(this)
            .setTitle("正在下载更新")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("取消下载") { d, _ ->
                cancelDownload?.invoke()
                d.dismiss()
            }
            .create()
        dialog.show()

        cancelDownload = AppUpdater.downloadApk(
            context = this,
            rawUrl = release.apkUrl,
            mirrorPrefix = RuleRepository.updateMirrorPrefix,
            onProgress = { pct ->
                if (!isFinishing && !isDestroyed) {
                    progressBar.progress = pct
                    tvProgress.text = "已下载 $pct%"
                }
            },
            onCompleted = { apkFile ->
                if (dialog.isShowing) dialog.dismiss()
                if (isFinishing || isDestroyed) return@downloadApk
                if (AppUpdater.canInstallPackages(this)) {
                    AppUpdater.installApk(this, apkFile)
                } else {
                    pendingInstallApk = apkFile
                    MaterialAlertDialogBuilder(this)
                        .setTitle("需要安装授权")
                        .setMessage("新版本安装包已下载完成，请允许“净视跳广告”安装未知来源应用以完成更新。")
                        .setPositiveButton("去授权") { _, _ ->
                            AppUpdater.openInstallPermissionSettings(this)
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            },
            onError = { err ->
                if (dialog.isShowing) dialog.dismiss()
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, "下载出错：$err", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun showMirrorConfigDialog() {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val input = EditText(this).apply {
            hint = "留空则直连 GitHub，例如 https://ghfast.top/"
            setText(RuleRepository.updateMirrorPrefix)
            setSingleLine()
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("配置 GitHub 下载加速镜像")
            .setMessage("若手机直连 GitHub 下载较慢，可填入第三方加速前缀；留空表示直连。")
            .setView(wrapper)
            .setPositiveButton("保存") { _, _ ->
                RuleRepository.updateMirrorPrefix = input.text?.toString().orEmpty()
                renderStatsAndSwitches()
                Toast.makeText(this, "下载配置已更新", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "无法直接打开无障碍设置，请在系统设置中搜索“无障碍”", Toast.LENGTH_LONG).show()
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (AdSkipAccessibilityService.isRunning) return true
        val expectedService = "$packageName/${AdSkipAccessibilityService::class.java.name}"
        val enabledServices = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull() ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = splitter.next()
            if (component.equals(expectedService, ignoreCase = true) ||
                component.contains(AdSkipAccessibilityService::class.java.simpleName)
            ) {
                return true
            }
        }
        return false
    }
}
