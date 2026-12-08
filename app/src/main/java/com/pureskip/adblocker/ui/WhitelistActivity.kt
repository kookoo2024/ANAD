package com.pureskip.adblocker.ui

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.pureskip.adblocker.R
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.databinding.ActivityWhitelistBinding
import com.pureskip.adblocker.databinding.ItemAppWhitelistBinding
import java.util.concurrent.Executors

/**
 * 应用白名单页面：开关开启表示“加入白名单，跳过广告检测”。
 */
class WhitelistActivity : AppCompatActivity() {

    private data class AppEntry(
        val packageName: String,
        val appName: String,
        val icon: Drawable,
        var whitelisted: Boolean
    )

    private lateinit var binding: ActivityWhitelistBinding
    private lateinit var adapter: AppAdapter
    private val executor = Executors.newSingleThreadExecutor()
    private var allApps: List<AppEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWhitelistBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(R.drawable.ic_back)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = AppAdapter { entry, checked ->
            entry.whitelisted = checked
            RuleRepository.setWhitelisted(entry.packageName, checked)
        }
        binding.rvApps.layoutManager = LinearLayoutManager(this)
        binding.rvApps.adapter = adapter

        binding.etSearchApp.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                filterApps(s?.toString().orEmpty())
            }
        })

        loadInstalledApps()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun loadInstalledApps() {
        executor.execute {
            val pm = packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(mainIntent, 0)
            val seen = HashSet<String>()
            val list = ArrayList<AppEntry>()

            for (info in resolved) {
                val pkg = info.activityInfo.packageName
                if (pkg == packageName || !seen.add(pkg)) continue
                val label = info.loadLabel(pm).toString()
                val icon = info.loadIcon(pm)
                list.add(
                    AppEntry(
                        packageName = pkg,
                        appName = label,
                        icon = icon,
                        whitelisted = RuleRepository.isWhitelisted(pkg)
                    )
                )
            }

            val sorted = list.sortedWith(
                compareByDescending<AppEntry> { it.whitelisted }.thenBy { it.appName.lowercase() }
            )

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = sorted
                binding.tvWhitelistLoading.visibility = View.GONE
                filterApps(binding.etSearchApp.text?.toString().orEmpty())
            }
        }
    }

    private fun filterApps(query: String) {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        adapter.submit(filtered)
    }

    private class AppAdapter(
        private val onToggle: (AppEntry, Boolean) -> Unit
    ) : RecyclerView.Adapter<AppAdapter.AppVH>() {

        private var items: List<AppEntry> = emptyList()

        fun submit(data: List<AppEntry>) {
            items = data
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppVH {
            val binding = ItemAppWhitelistBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return AppVH(binding)
        }

        override fun onBindViewHolder(holder: AppVH, position: Int) {
            val item = items[position]
            with(holder.binding) {
                ivAppIcon.setImageDrawable(item.icon)
                tvAppName.text = item.appName
                tvAppPkg.text = item.packageName

                switchWhitelist.setOnCheckedChangeListener(null)
                switchWhitelist.isChecked = item.whitelisted
                switchWhitelist.setOnCheckedChangeListener { _, isChecked ->
                    onToggle(item, isChecked)
                }
            }
        }

        override fun getItemCount(): Int = items.size

        class AppVH(val binding: ItemAppWhitelistBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
