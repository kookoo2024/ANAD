# 净视跳广告 (PureSkip)

本地离线运行的 Android 自动跳广告与关闭视频弹窗助手，基于系统 `AccessibilityService`（无障碍服务）实现，**不联网、无广告、不收集任何隐私数据**。

## 核心功能

1. **自动跳过开屏广告 & 视频弹窗**
   - 自动识别并点击常见开屏广告“跳过 / 3s 跳过 / Skip”按钮。
   - 自动关闭刷视频时弹出的推广弹窗、青少年模式提示（“我知道了 / 暂不开启 / 关闭广告”）。
2. **智能防误触机制**
   - 过滤输入框、超长文本以及占屏面积过大的广告底图，防止误点击跳转到广告落地页。
   - 规则命中后自带 1.2 秒冷却防抖，避免重复点击。
   - 伪装按钮支持 `dispatchGesture` 模拟坐标轻触兜底。
3. **悬浮抓包球（一键解决顽固弹窗）**
   - 在首页开启“显示悬浮抓包球”后（利用无障碍自带悬浮层，无需额外授权），刷视频遇到关不掉的弹窗时，点一下屏幕右侧青色靶心浮球，点击列表中对应的“× / 关闭”控件，即可自动生成该应用的专属跳过规则并立即生效。
4. **应用白名单 & 拦截记录**
   - 默认保护微信、支付宝、系统设置等应用。
   - 支持在拦截记录中一键将误触应用加入白名单。

## 如何生成手机安装的 APK

本工程为标准 Android Studio (Kotlin + Gradle 8.7) 工程，支持两种方式打包：

### 方式一：Android Studio 本地打包（推荐）
1. 用 **Android Studio** 打开 `AdSkipper` 目录。
2. 等待 Gradle 自动同步完成。
3. 菜单选择 **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**，生成的 APK 位于：
   `app/build/outputs/apk/debug/app-debug.apk`
4. 传到手机安装后，打开 App 并开启“无障碍服务”即可使用。

### 方式二：GitHub Actions 云端自动编译与发布（无需本地装软件）
1. 在 GitHub 新建一个仓库（公开或私有均可），将 `AdSkipper` 目录内全部文件推送到仓库。
2. 触发自动编译与发布（任选一种）：
   - **点按钮一键发布**：打开仓库 **Actions -> Build and Release Android APK -> Run workflow**（默认勾选发布到 Releases）。
   - **打标签自动发布**：推送 `v1.0.0` 等标签（`git tag v1.0.0 && git push origin v1.0.0`）。
3. 等待约 2 分钟编译完成后，打开仓库右侧 **Releases** 页面即可直接下载 `PureSkip-v1.0.0.apk` 到手机安装（已签名，无需解压 zip）。
   - 如需使用自己的正式签名证书，可在仓库 **Settings -> Secrets and variables -> Actions** 中配置：`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`；未配置时自动使用调试签名，同样可直接安装使用。

## 手机端保活建议
部分国产 ROM（MIUI / HyperOS / ColorOS / OriginOS / EMUI）在锁屏或后台清理时会关闭无障碍服务，建议：
- 在系统电池设置中将“净视跳广告”设为 **无限制 / 不优化**；
- 在最近任务界面下拉锁定该应用卡片。
