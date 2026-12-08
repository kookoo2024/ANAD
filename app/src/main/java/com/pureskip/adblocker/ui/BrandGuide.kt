package com.pureskip.adblocker.ui

import android.os.Build

/**
 * 各品牌系统的设置路径文案。向导按当前手机品牌显示对应说明，
 * 让华为、荣耀、OPPO、vivo、三星等手机的用户都能照着点。
 */
data class BrandGuide(
    val brandName: String,
    /** 无障碍里本应用所在的位置 */
    val accessibilityPath: String,
    /** 开关是灰色 / 提示受限时的解除办法 */
    val restrictedFix: String,
    /** 防止被系统杀掉的设置 */
    val keepAlive: String,
    /** 是否小米系（可直接打开权限编辑页） */
    val isXiaomi: Boolean = false
) {
    companion object {
        fun current(): BrandGuide {
            val b = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
            return when {
                b.contains("xiaomi") || b.contains("redmi") || b.contains("poco") -> BrandGuide(
                    brandName = "小米 / 红米",
                    accessibilityPath = "设置 → 更多设置 → 无障碍 → 已下载的应用 → 净视跳广告",
                    restrictedFix = "设置 → 应用设置 → 应用管理 → 净视跳广告 → 权限管理 → 右上角「⋮」→「允许应用获取权限」",
                    keepAlive = "应用信息里打开「自启动」，省电策略选「无限制」",
                    isXiaomi = true
                )
                b.contains("honor") -> BrandGuide(
                    brandName = "荣耀",
                    accessibilityPath = "设置 → 辅助功能 → 无障碍 → 下载服务（或已安装的服务）→ 净视跳广告",
                    restrictedFix = "长按桌面图标 → 应用信息 → 右上角「⋮」→「允许受限制的设置」",
                    keepAlive = "设置 → 应用和服务 → 应用启动管理 → 净视跳广告：关闭「自动管理」，弹窗里三项全打开"
                )
                b.contains("huawei") -> BrandGuide(
                    brandName = "华为",
                    accessibilityPath = "设置 → 辅助功能 → 无障碍 → 已安装的服务 → 净视跳广告",
                    restrictedFix = "长按桌面图标 → 应用信息 → 右上角「⋮」→「允许受限制的设置」（没有这个选项就直接去开无障碍）",
                    keepAlive = "设置 → 应用和服务 → 应用启动管理 → 净视跳广告：关闭「自动管理」，弹窗里三项全打开"
                )
                b.contains("oppo") || b.contains("realme") || b.contains("oneplus") -> BrandGuide(
                    brandName = "OPPO / 一加 / 真我",
                    accessibilityPath = "设置 → 其他设置（或更多设置）→ 无障碍 → 已下载的应用（或已安装的服务）→ 净视跳广告",
                    restrictedFix = "长按桌面图标 → 应用详情 → 右上角「⋮」→「允许受限制的设置」。\n若找不到该选项或开关一打开就弹回：用手机自带「文件管理」找到安装包，点它覆盖安装一次，再去开无障碍",
                    keepAlive = "应用详情 → 耗电管理 → 打开「允许后台运行 / 允许自启动」"
                )
                b.contains("vivo") || b.contains("iqoo") -> BrandGuide(
                    brandName = "vivo / iQOO",
                    accessibilityPath = "设置 → 快捷与辅助 → 无障碍 → 已下载的服务 → 净视跳广告",
                    restrictedFix = "打开开关时会弹出「风险受限」提示，点「解除限制」并验证锁屏密码即可",
                    keepAlive = "设置 → 电池 → 后台耗电管理 → 净视跳广告 → 允许后台高耗电"
                )
                b.contains("samsung") -> BrandGuide(
                    brandName = "三星",
                    accessibilityPath = "设置 → 辅助功能 → 已安装的应用程序 → 净视跳广告",
                    restrictedFix = "长按桌面图标 → 应用信息 → 右上角「⋮」→「允许受限制的设置」",
                    keepAlive = "应用信息 → 电池 → 选「不受限制」"
                )
                else -> BrandGuide(
                    brandName = Build.MANUFACTURER.ifBlank { "当前手机" },
                    accessibilityPath = "设置 → 搜索「无障碍」→ 已下载的应用 / 已安装的服务 → 净视跳广告",
                    restrictedFix = "长按桌面图标 → 应用信息 → 右上角「⋮」→「允许受限制的设置」",
                    keepAlive = "应用信息 → 电池 → 选「不受限制」，并允许自启动"
                )
            }
        }
    }
}
