package com.pureskip.adblocker.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.databinding.ActivityMainBinding
import com.pureskip.adblocker.service.AdSkipAccessibilityService

/**
 * 主界面：展示无障碍状态、今日/累计跳过统计、功能开关与子页面入口。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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
        bindActions()
        renderStatsAndSwitches()
        renderServiceStatus()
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
    }

    override fun onStop() {
        super.onStop()
        RuleRepository.removeListener(repoListener)
        AdSkipAccessibilityService.removeStatusListener(serviceStatusListener)
    }

    private fun bindActions() {
        binding.btnAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }

        binding.cardTodayStats.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        binding.cardTotalStats.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }

        binding.rowRules.setOnClickListener {
            startActivity(Intent(this, RulesActivity::class.java))
        }
        binding.rowWhitelist.setOnClickListener {
            startActivity(Intent(this, WhitelistActivity::class.java))
        }
        binding.rowLogs.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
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
    }

    private fun renderStatsAndSwitches() {
        binding.tvTodayCount.text = RuleRepository.getTodayCount().toString()
        binding.tvTotalCount.text = RuleRepository.getTotalCount().toString()

        val rules = RuleRepository.getRules()
        val enabledCount = rules.count { it.enabled }
        binding.tvRuleCountSummary.text = "共 ${rules.size} 条规则（已启用 $enabledCount 条）"

        binding.switchMaster.isChecked = RuleRepository.isMasterEnabled
        binding.switchPopupEnhanced.isChecked = RuleRepository.isPopupEnhancedEnabled
        binding.switchGestureFallback.isChecked = RuleRepository.isGestureFallbackEnabled
        binding.switchFloatingInspector.isChecked = RuleRepository.isFloatingInspectorEnabled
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
