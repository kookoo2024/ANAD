package com.pureskip.adblocker.engine

/**
 * 「这是广告」一键学习：从当前页面的文字里挑出最能代表广告的特征，生成上滑规则。
 * 纯 Kotlin，便于单测。
 */
object AdLearner {

    data class Learned(val pattern: String, val shownText: String)

    /** 通用「广告」标签：单独的「广告」或以「广告 」「广告·」「广告【」开头的标题 */
    const val AD_TAG_PATTERN = "^广告([\\s·|丨:：【\\[(（].*)?$"

    private val adTagRegex = Regex(AD_TAG_PATTERN)
    private val shortAdWords = Regex("^(广告|赞助|推广|AD|Ad|ad)([\\s·|丨]?\\d+\\s*[s秒]?)?$")
    private val ctaWords = setOf(
        "查看详情", "了解详情", "立即下载", "免费下载", "去看看", "去逛逛",
        "立即购买", "立即领取", "立即咨询", "打开看看", "立即安装", "领取优惠"
    )
    private val swipeHint = Regex(".*(上滑|上划|向上滑).*")

    fun learn(texts: List<String>): Learned? {
        val clean = texts.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }

        clean.firstOrNull { adTagRegex.matches(it) }?.let {
            return Learned(AD_TAG_PATTERN, if (it.length > 12) it.take(12) + "…" else it)
        }
        clean.firstOrNull { shortAdWords.matches(it) }?.let {
            return Learned("^(广告|赞助|推广|ad)([\\s·|丨]?\\d+\\s*[s秒]?)?$", it)
        }
        clean.firstOrNull { swipeHint.matches(it) && it.length <= 30 }?.let {
            return Learned("^" + Regex.escape(it) + "$", it)
        }
        clean.firstOrNull { it in ctaWords }?.let {
            return Learned("^" + Regex.escape(it) + "$", it)
        }
        return null
    }
}
