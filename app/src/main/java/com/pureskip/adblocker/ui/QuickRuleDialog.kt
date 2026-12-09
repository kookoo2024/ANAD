package com.pureskip.adblocker.ui

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.pureskip.adblocker.data.RuleRepository
import com.pureskip.adblocker.engine.AdLearner
import com.pureskip.adblocker.model.MatchType
import com.pureskip.adblocker.model.RuleAction

/**
 * 小白版「告诉我广告上的字」：输入文字 → 选应用 → 选划走/点掉，自动生成规则。
 */
object QuickRuleDialog {

    private val apps = listOf(
        "红果免费短剧" to "com.phoenix.read",
        "抖音" to "com.ss.android.ugc.aweme",
        "快手" to "com.smile.gifmaker",
        "所有应用" to "*"
    )

    fun show(activity: Activity, onSaved: () -> Unit = {}) {
        val d = activity.resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, 0)
        }
        fun label(t: String) = TextView(activity).apply {
            text = t; textSize = 14f; setPadding(0, (12 * d).toInt(), 0, (4 * d).toInt())
        }
        val input = EditText(activity).apply {
            hint = "例如：广告、查看详情、立即下载"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val appGroup = RadioGroup(activity)
        apps.forEachIndexed { i, (name, _) ->
            appGroup.addView(RadioButton(activity).apply { id = 1000 + i; text = name })
        }
        appGroup.check(1000)
        val actGroup = RadioGroup(activity)
        actGroup.addView(RadioButton(activity).apply { id = 2000; text = "划走（自动上滑，适合视频广告）" })
        actGroup.addView(RadioButton(activity).apply { id = 2001; text = "点掉它（自动点这几个字，适合「跳过」「关闭」按钮）" })
        actGroup.check(2000)

        box.addView(label("① 广告上能看到的字"))
        box.addView(input)
        box.addView(label("② 在哪个应用里"))
        box.addView(appGroup)
        box.addView(label("③ 看到后怎么做"))
        box.addView(actGroup)

        MaterialAlertDialogBuilder(activity)
            .setTitle("告诉我广告上的字")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val word = input.text.toString().trim()
                if (word.isEmpty()) {
                    Toast.makeText(activity, "先写上广告上的字哦", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val (appName, pkg) = apps[(appGroup.checkedRadioButtonId - 1000).coerceIn(0, apps.lastIndex)]
                val swipe = actGroup.checkedRadioButtonId == 2000
                save(word, pkg, appName, swipe)
                Toast.makeText(
                    activity,
                    "好了！以后在「$appName」看到「$word」会自动${if (swipe) "划走" else "点掉"}",
                    Toast.LENGTH_LONG
                ).show()
                onSaved()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun save(word: String, pkg: String, appName: String, swipe: Boolean) {
        // 「广告」两个字单独处理，避免误伤「广告公司总裁」这类剧名
        val (type, pattern) = if (word == "广告") {
            MatchType.TEXT_REGEX to AdLearner.AD_TAG_PATTERN
        } else {
            MatchType.TEXT_CONTAINS to word
        }
        RuleRepository.createUserRule(
            name = "$appName · 看到「$word」${if (swipe) "划走" else "点掉"}",
            packageName = pkg,
            matchType = type,
            pattern = pattern,
            action = if (swipe) RuleAction.SWIPE_UP else RuleAction.CLICK
        )
    }
}
