package com.pureskip.adblocker.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.databinding.ActivityRulesBinding
import com.pureskip.adblocker.databinding.ItemRuleBinding
import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.MatchType

/**
 * 拦截规则管理页面：支持启停内置规则、添加/删除自定义规则。
 */
class RulesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRulesBinding
    private lateinit var adapter: RulesAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRulesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(R.drawable.ic_back)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = RulesAdapter(
            onToggle = { rule, enabled ->
                RuleRepository.toggleRule(rule.id, enabled)
            },
            onDelete = { rule ->
                RuleRepository.deleteRule(rule.id)
                refreshList()
            }
        )

        binding.rvRules.layoutManager = LinearLayoutManager(this)
        binding.rvRules.adapter = adapter

        binding.btnAddRule.setOnClickListener { QuickRuleDialog.show(this) { refreshList() } }
        binding.btnAddRule.setOnLongClickListener { showAddRuleDialog(); true }
        binding.btnResetRules.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复内置规则")
                .setMessage("将重新启用并重置所有自带规则，您自己添加的规则会保留。")
                .setPositiveButton("确定") { _, _ ->
                    RuleRepository.resetBuiltInRules()
                    refreshList()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        refreshList()
    }

    private fun refreshList() {
        adapter.submit(RuleRepository.getRules())
    }

    private fun showAddRuleDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_rule, null)
        val etName = dialogView.findViewById<TextInputEditText>(R.id.etRuleName)
        val etPkg = dialogView.findViewById<TextInputEditText>(R.id.etPackageName)
        val spinnerType = dialogView.findViewById<Spinner>(R.id.spinnerMatchType)
        val etPattern = dialogView.findViewById<TextInputEditText>(R.id.etPattern)

        val types = MatchType.entries.toTypedArray()
        val labels = types.map { it.label }
        spinnerType.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)

        MaterialAlertDialogBuilder(this)
            .setTitle("新增跳过规则")
            .setView(dialogView)
            .setPositiveButton("保存") { _, _ ->
                val name = etName.text?.toString()?.trim().orEmpty()
                val pkg = etPkg.text?.toString()?.trim().orEmpty().ifEmpty { "*" }
                val type = types[spinnerType.selectedItemPosition]
                val pattern = etPattern.text?.toString()?.trim().orEmpty()

                if (name.isEmpty() || pattern.isEmpty()) {
                    Toast.makeText(this, "请填写规则名称与匹配内容", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (type == MatchType.TEXT_REGEX || type == MatchType.CONTENT_DESC) {
                    val validRegex = runCatching { Regex(pattern) }.isSuccess
                    if (!validRegex) {
                        Toast.makeText(this, "正则表达式语法无效，请检查", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                }

                RuleRepository.createUserRule(name, pkg, type, pattern)
                refreshList()
                Toast.makeText(this, "规则已保存并即时生效", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private class RulesAdapter(
        private val onToggle: (AdRule, Boolean) -> Unit,
        private val onDelete: (AdRule) -> Unit
    ) : RecyclerView.Adapter<RulesAdapter.RuleVH>() {

        private var items: List<AdRule> = emptyList()

        fun submit(data: List<AdRule>) {
            items = data
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RuleVH {
            val binding = ItemRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return RuleVH(binding)
        }

        override fun onBindViewHolder(holder: RuleVH, position: Int) {
            val rule = items[position]
            with(holder.binding) {
                tvRuleName.text = rule.name
                val scope = if (rule.packageName == "*") "全部应用" else rule.packageName
                val tag = if (rule.builtIn) "内置" else "自定义"
                tvRuleMeta.text = "[$tag] 范围：$scope · ${rule.matchType.label} · ${rule.action.label}"
                tvRulePattern.text = "匹配：${rule.pattern}"

                switchRuleEnabled.setOnCheckedChangeListener(null)
                switchRuleEnabled.isChecked = rule.enabled
                switchRuleEnabled.setOnCheckedChangeListener { _, isChecked ->
                    onToggle(rule, isChecked)
                }

                btnDeleteRule.visibility = if (rule.builtIn) View.GONE else View.VISIBLE
                btnDeleteRule.setOnClickListener { onDelete(rule) }
            }
        }

        override fun getItemCount(): Int = items.size

        class RuleVH(val binding: ItemRuleBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
