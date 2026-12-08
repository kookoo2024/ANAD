package com.pureskip.adblocker.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.databinding.ActivityLogsBinding
import com.pureskip.adblocker.databinding.ItemLogBinding
import com.pureskip.adblocker.model.SkipRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 拦截记录页面：展示每次跳过详情，并支持把误触应用直接加入白名单。
 */
class LogsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLogsBinding
    private lateinit var adapter: LogsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLogsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(R.drawable.ic_back)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = LogsAdapter { record ->
            MaterialAlertDialogBuilder(this)
                .setTitle("加入白名单")
                .setMessage("确认将「${record.appName}」(${record.packageName}) 加入白名单？之后将不再对该应用执行跳过点击。")
                .setPositiveButton("加入") { _, _ ->
                    RuleRepository.setWhitelisted(record.packageName, true)
                    Toast.makeText(this, "已加入白名单", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.rvLogs.layoutManager = LinearLayoutManager(this)
        binding.rvLogs.adapter = adapter

        binding.btnClearLogs.setOnClickListener {
            RuleRepository.clearLogs()
            refreshLogs()
        }

        refreshLogs()
    }

    private fun refreshLogs() {
        val logs = RuleRepository.getLogs()
        adapter.submit(logs)
        binding.tvEmptyLogs.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
        binding.tvLogSummary.text = "共 ${logs.size} 条最近记录（累计跳过 ${RuleRepository.getTotalCount()} 次）"
    }

    private class LogsAdapter(
        private val onWhitelistClick: (SkipRecord) -> Unit
    ) : RecyclerView.Adapter<LogsAdapter.LogVH>() {

        private var items: List<SkipRecord> = emptyList()
        private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

        fun submit(data: List<SkipRecord>) {
            items = data
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogVH {
            val binding = ItemLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return LogVH(binding)
        }

        override fun onBindViewHolder(holder: LogVH, position: Int) {
            val log = items[position]
            with(holder.binding) {
                tvLogApp.text = log.appName
                tvLogTime.text = timeFormat.format(Date(log.timestamp))
                tvLogDetail.text = "命中规则：${log.ruleName} · 控件：「${log.matchedText}」"
                btnAddToWhitelist.setOnClickListener { onWhitelistClick(log) }
            }
        }

        override fun getItemCount(): Int = items.size

        class LogVH(val binding: ItemLogBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
