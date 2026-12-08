package com.pureskip.adblocker

import android.app.Application
import com.pureskip.adblocker.data.RuleRepository

/**
 * 应用入口：初始化规则与统计仓库。
 */
class PureSkipApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RuleRepository.init(this)
    }
}
