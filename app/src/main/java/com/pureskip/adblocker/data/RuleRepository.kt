package com.pureskip.adblocker.data

import android.content.Context
import android.content.SharedPreferences
import com.pureskip.adblocker.model.AdRule
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.RuleAction
import com.pureskip.adblocker.model.SkipRecord
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 规则、白名单、配置与统计数据持久化仓库（线程安全）。
 */
object RuleRepository {

    private const val PREF_NAME = "pureskip_prefs"
    private const val KEY_RULES = "rules_json"
    private const val KEY_WHITELIST = "whitelist_pkgs"
    private const val KEY_LOGS = "skip_logs_json"
    private const val KEY_TOTAL_COUNT = "total_skip_count"
    private const val KEY_TODAY_COUNT = "today_skip_count"
    private const val KEY_TODAY_DATE = "today_date"
    private const val KEY_MASTER_ENABLED = "master_enabled"
    private const val KEY_GESTURE_FALLBACK = "gesture_fallback_enabled"
    private const val KEY_FLOATING_INSPECTOR = "floating_inspector_enabled"
    private const val KEY_POPUP_ENHANCED = "popup_enhanced_enabled"
    private const val KEY_AUTO_UPDATE = "auto_check_update_enabled"
    private const val KEY_UPDATE_MIRROR = "update_mirror_prefix"
    private const val KEY_BUILTIN_VERSION = "builtin_rules_version"

    private const val BUILTIN_RULES_VERSION = 5
    private const val MAX_LOG_SIZE = 100

    private lateinit var prefs: SharedPreferences

    private val rulesCache = CopyOnWriteArrayList<AdRule>()
    private val whitelistCache = CopyOnWriteArraySet<String>()
    private val logsCache = CopyOnWriteArrayList<SkipRecord>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        loadRules()
        loadWhitelist(context.packageName)
        loadLogs()
        resetTodayIfNeeded()
        initialized = true
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyChanged() {
        listeners.forEach { runCatching { it.invoke() } }
    }

    var isMasterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()
            notifyChanged()
        }

    var isGestureFallbackEnabled: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_FALLBACK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_FALLBACK, value).apply()
            notifyChanged()
        }

    var isFloatingInspectorEnabled: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_INSPECTOR, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FLOATING_INSPECTOR, value).apply()
            notifyChanged()
        }

    var isPopupEnhancedEnabled: Boolean
        get() = prefs.getBoolean(KEY_POPUP_ENHANCED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_POPUP_ENHANCED, value).apply()
            notifyChanged()
        }

    var isAutoCheckUpdateEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_UPDATE, value).apply()
            notifyChanged()
        }

    var updateMirrorPrefix: String
        get() = prefs.getString(KEY_UPDATE_MIRROR, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_UPDATE_MIRROR, value.trim()).apply()
            notifyChanged()
        }

    fun getRules(): List<AdRule> = rulesCache.toList()

    fun getEnabledRulesForPackage(packageName: String): List<AdRule> {
        val enhanced = isPopupEnhancedEnabled
        return rulesCache.filter { rule ->
            rule.enabled &&
                (rule.packageName == "*" || rule.packageName == packageName) &&
                (enhanced || !rule.id.startsWith("builtin_popup_"))
        }
    }

    @Synchronized
    fun addOrUpdateRule(rule: AdRule) {
        val idx = rulesCache.indexOfFirst { it.id == rule.id }
        if (idx >= 0) {
            rulesCache[idx] = rule
        } else {
            rulesCache.add(0, rule)
        }
        saveRules()
        notifyChanged()
    }

    fun createUserRule(
        name: String,
        packageName: String,
        matchType: MatchType,
        pattern: String,
        action: RuleAction = RuleAction.CLICK
    ): AdRule {
        val rule = AdRule(
            id = "user_${UUID.randomUUID().toString().take(8)}",
            name = name.trim(),
            packageName = packageName.trim().ifEmpty { "*" },
            matchType = matchType,
            pattern = pattern.trim(),
            enabled = true,
            builtIn = false,
            useGestureFallback = true,
            action = action
        )
        addOrUpdateRule(rule)
        return rule
    }

    @Synchronized
    fun toggleRule(ruleId: String, enabled: Boolean) {
        val idx = rulesCache.indexOfFirst { it.id == ruleId }
        if (idx >= 0) {
            rulesCache[idx] = rulesCache[idx].copy(enabled = enabled)
            saveRules()
            notifyChanged()
        }
    }

    @Synchronized
    fun deleteRule(ruleId: String) {
        val removed = rulesCache.removeAll { it.id == ruleId && !it.builtIn }
        if (removed) {
            saveRules()
            notifyChanged()
        }
    }

    @Synchronized
    fun resetBuiltInRules() {
        val userRules = rulesCache.filter { !it.builtIn }
        rulesCache.clear()
        rulesCache.addAll(userRules)
        rulesCache.addAll(defaultBuiltInRules())
        saveRules()
        notifyChanged()
    }

    fun isWhitelisted(packageName: String): Boolean = whitelistCache.contains(packageName)

    fun getWhitelist(): Set<String> = whitelistCache.toSet()

    @Synchronized
    fun setWhitelisted(packageName: String, whitelisted: Boolean) {
        if (whitelisted) {
            whitelistCache.add(packageName)
        } else {
            whitelistCache.remove(packageName)
        }
        prefs.edit().putStringSet(KEY_WHITELIST, whitelistCache.toSet()).apply()
        notifyChanged()
    }

    @Synchronized
    fun recordSkip(
        packageName: String,
        appName: String,
        ruleName: String,
        matchedText: String
    ) {
        resetTodayIfNeeded()
        val total = prefs.getLong(KEY_TOTAL_COUNT, 0L) + 1
        val today = prefs.getInt(KEY_TODAY_COUNT, 0) + 1
        prefs.edit()
            .putLong(KEY_TOTAL_COUNT, total)
            .putInt(KEY_TODAY_COUNT, today)
            .apply()

        val record = SkipRecord(
            timestamp = System.currentTimeMillis(),
            packageName = packageName,
            appName = appName,
            ruleName = ruleName,
            matchedText = matchedText
        )
        logsCache.add(0, record)
        while (logsCache.size > MAX_LOG_SIZE) {
            logsCache.removeAt(logsCache.lastIndex)
        }
        saveLogs()
        notifyChanged()
    }

    fun getTodayCount(): Int {
        resetTodayIfNeeded()
        return prefs.getInt(KEY_TODAY_COUNT, 0)
    }

    fun getTotalCount(): Long = prefs.getLong(KEY_TOTAL_COUNT, 0L)

    fun getLogs(): List<SkipRecord> = logsCache.toList()

    @Synchronized
    fun clearLogs() {
        logsCache.clear()
        saveLogs()
        notifyChanged()
    }

    private fun resetTodayIfNeeded() {
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val savedDate = prefs.getString(KEY_TODAY_DATE, "")
        if (savedDate != todayStr) {
            prefs.edit()
                .putString(KEY_TODAY_DATE, todayStr)
                .putInt(KEY_TODAY_COUNT, 0)
                .apply()
        }
    }

    private fun loadRules() {
        val raw = prefs.getString(KEY_RULES, null)
        rulesCache.clear()
        if (raw.isNullOrBlank()) {
            rulesCache.addAll(defaultBuiltInRules())
            prefs.edit().putInt(KEY_BUILTIN_VERSION, BUILTIN_RULES_VERSION).apply()
            saveRules()
            return
        }
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val matchType = runCatching {
                    MatchType.valueOf(obj.getString("matchType"))
                }.getOrDefault(MatchType.TEXT_REGEX)
                val action = runCatching {
                    RuleAction.valueOf(obj.optString("action", RuleAction.CLICK.name))
                }.getOrDefault(RuleAction.CLICK)
                rulesCache.add(
                    AdRule(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        packageName = obj.optString("packageName", "*"),
                        matchType = matchType,
                        pattern = obj.getString("pattern"),
                        enabled = obj.optBoolean("enabled", true),
                        builtIn = obj.optBoolean("builtIn", false),
                        useGestureFallback = obj.optBoolean("useGestureFallback", true),
                        action = action,
                        requirePattern = obj.optString("requirePattern", "")
                    )
                )
            }
            mergeNewBuiltInRulesIfNeeded()
        }.onFailure {
            rulesCache.clear()
            rulesCache.addAll(defaultBuiltInRules())
            prefs.edit().putInt(KEY_BUILTIN_VERSION, BUILTIN_RULES_VERSION).apply()
            saveRules()
        }
    }

    /**
     * 版本升级时自动增量合并新增的内置规则（保留用户已有启停状态与自定义规则）。
     */
    private fun mergeNewBuiltInRulesIfNeeded() {
        val savedVer = prefs.getInt(KEY_BUILTIN_VERSION, 1)
        if (savedVer >= BUILTIN_RULES_VERSION) return

        // 用最新内置规则定义整体替换旧内置规则（修正旧版正则），仅保留用户的启停状态
        val enabledById = rulesCache.filter { it.builtIn }.associate { it.id to it.enabled }
        val userRules = rulesCache.filter { !it.builtIn }
        val refreshedBuiltIns = defaultBuiltInRules().map { def ->
            enabledById[def.id]?.let { def.copy(enabled = it) } ?: def
        }
        rulesCache.clear()
        rulesCache.addAll(userRules)
        rulesCache.addAll(refreshedBuiltIns)
        saveRules()
        prefs.edit().putInt(KEY_BUILTIN_VERSION, BUILTIN_RULES_VERSION).apply()
    }

    private fun saveRules() {
        val array = JSONArray()
        rulesCache.forEach { rule ->
            array.put(
                JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("packageName", rule.packageName)
                    put("matchType", rule.matchType.name)
                    put("pattern", rule.pattern)
                    put("enabled", rule.enabled)
                    put("builtIn", rule.builtIn)
                    put("useGestureFallback", rule.useGestureFallback)
                    put("action", rule.action.name)
                    put("requirePattern", rule.requirePattern)
                }
            )
        }
        prefs.edit().putString(KEY_RULES, array.toString()).apply()
    }

    private fun loadWhitelist(selfPackage: String) {
        whitelistCache.clear()
        val saved = prefs.getStringSet(KEY_WHITELIST, null)
        if (saved == null) {
            val defaults = mutableSetOf(
                selfPackage,
                "com.android.systemui",
                "com.android.settings",
                "com.tencent.mm",
                "com.eg.android.AlipayGphone",
                "com.android.packageinstaller",
                "com.google.android.packageinstaller"
            )
            whitelistCache.addAll(defaults)
            prefs.edit().putStringSet(KEY_WHITELIST, defaults).apply()
        } else {
            whitelistCache.addAll(saved)
            whitelistCache.add(selfPackage)
        }
    }

    private fun loadLogs() {
        logsCache.clear()
        val raw = prefs.getString(KEY_LOGS, null) ?: return
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                logsCache.add(
                    SkipRecord(
                        timestamp = obj.getLong("timestamp"),
                        packageName = obj.getString("packageName"),
                        appName = obj.optString("appName", obj.getString("packageName")),
                        ruleName = obj.optString("ruleName", "默认规则"),
                        matchedText = obj.optString("matchedText", "")
                    )
                )
            }
        }
    }

    private fun saveLogs() {
        val array = JSONArray()
        logsCache.forEach { log ->
            array.put(
                JSONObject().apply {
                    put("timestamp", log.timestamp)
                    put("packageName", log.packageName)
                    put("appName", log.appName)
                    put("ruleName", log.ruleName)
                    put("matchedText", log.matchedText)
                }
            )
        }
        prefs.edit().putString(KEY_LOGS, array.toString()).apply()
    }

    /**
     * 内置规则：涵盖开屏倒计时跳过与刷视频常见广告/打扰弹窗关闭。
     */
    /** 「广告」标签，或以「广告」开头的广告标题（如「广告 【高中英语语法】…」） */
    const val HONGGUO_FEED_AD_TAG = "^广告([\\s·|丨:：【\\[(（].*)?$"

    fun defaultBuiltInRules(): List<AdRule> = listOf(
        // 红果免费短剧（com.phoenix.read）专项规则
        AdRule(
            id = "builtin_hongguo_skip_btn",
            name = "红果免费短剧 · 跳过/关闭广告按钮",
            packageName = "com.phoenix.read",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(\\d+\\s*[s秒]?\\s*)?(跳过|跳过广告|关闭广告|点击跳过|跳过此广告|继续看剧)(\\s*\\d+\\s*[s秒]?)?$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_hongguo_close_text",
            name = "红果免费短剧 · 退出/不感兴趣弹窗",
            packageName = "com.phoenix.read",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(关闭|不感兴趣|残忍离开|直接退出|放弃奖励|坚持退出|暂不领取)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_hongguo_close_desc",
            name = "红果免费短剧 · 图标关闭按钮描述",
            packageName = "com.phoenix.read",
            matchType = MatchType.CONTENT_DESC,
            pattern = "^(关闭|关闭广告|跳过|跳过广告|close|skip)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_hongguo_swipe_up",
            name = "红果免费短剧 · 上滑跳过穿插广告",
            packageName = "com.phoenix.read",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(?!.*\\d+\\s*(s|秒|S)).*(上滑|上划|向上滑|往上滑).*(继续|观看|看剧|短剧|跳过|下一集|领金币).*$",
            enabled = true,
            builtIn = true,
            action = RuleAction.SWIPE_UP
        ),
        AdRule(
            id = "builtin_hongguo_feed_ad_tag",
            name = "红果免费短剧 · 推荐页视频广告（带「广告」标记）",
            packageName = "com.phoenix.read",
            matchType = MatchType.TEXT_REGEX,
            pattern = HONGGUO_FEED_AD_TAG,
            enabled = true,
            builtIn = true,
            action = RuleAction.SWIPE_UP
        ),
        AdRule(
            id = "builtin_hongguo_feed_ad_cta",
            name = "红果免费短剧 · 推荐页广告按钮（查看详情/立即下载）",
            packageName = "com.phoenix.read",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(查看详情|了解详情|立即下载|免费下载|去看看|去逛逛|立即购买|立即领取|立即咨询|打开看看)$",
            enabled = true,
            builtIn = true,
            action = RuleAction.SWIPE_UP,
            requirePattern = HONGGUO_FEED_AD_TAG
        ),
        // 通用开屏与常用视频应用规则
        AdRule(
            id = "builtin_splash_skip_zh",
            name = "通用开屏「跳过」",
            packageName = "*",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(\\d+\\s*[s秒]?\\s*)?(点击)?跳过(广告|视频)?(\\s*\\d+\\s*[s秒]?)?$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_splash_skip_en",
            name = "通用开屏「Skip」",
            packageName = "*",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(\\d+\\s*s?\\s*)?skip(\\s*(ad|ads|video))?(\\s*\\d+\\s*s?)?$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_close_ad",
            name = "通用「关闭广告」按钮",
            packageName = "*",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(关闭广告|跳过此广告|关闭此广告|不再显示此广告|不感兴趣并关闭)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_teen_dismiss",
            name = "青少年模式 / 常见弹窗「我知道了」",
            packageName = "*",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(我知道了|知道了|暂不开启|以后再说|残忍拒绝|不了，?谢谢|暂不升级|暂不更新|下次再说)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_desc_close_ad",
            name = "无障碍描述「关闭广告 / 跳过」",
            packageName = "*",
            matchType = MatchType.CONTENT_DESC,
            pattern = "^(关闭广告|跳过广告|跳过|close ad|skip ad)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_bili_close",
            name = "B站信息流/弹窗关闭图标",
            packageName = "tv.danmaku.bili",
            matchType = MatchType.CONTENT_DESC,
            pattern = "^(关闭|跳过|跳过广告|关闭广告)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_douyin_skip",
            name = "抖音广告跳过/关闭标签",
            packageName = "com.ss.android.ugc.aweme",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(跳过广告|关闭广告|\\d+s?\\s*跳过)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_kuaishou_skip",
            name = "快手广告跳过/关闭标签",
            packageName = "com.smile.gifmaker",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(跳过广告|关闭广告|跳过\\s*\\d*s?)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_qqlive_skip",
            name = "腾讯视频跳过/关闭广告",
            packageName = "com.tencent.qqlive",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(跳过广告|关闭广告|跳过|关闭此条广告)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_iqiyi_skip",
            name = "爱奇艺跳过/关闭广告",
            packageName = "com.qiyi.video",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(跳过广告|关闭广告|关闭|\\d+秒可关闭)$",
            enabled = true,
            builtIn = true
        ),
        AdRule(
            id = "builtin_popup_youku_skip",
            name = "优酷跳过/关闭广告",
            packageName = "com.youku.phone",
            matchType = MatchType.TEXT_REGEX,
            pattern = "^(跳过广告|关闭广告|跳过)$",
            enabled = true,
            builtIn = true
        )
    )
}
