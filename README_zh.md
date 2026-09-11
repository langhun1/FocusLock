# 专注锁 FocusLock 🔒

**把手机锁起来，把专注找回来。**

一个极简的安卓「专注 / 锁机」应用：设定时长后，手机变成一块只有倒计时的黑屏——退不出去、切不了应用、刷不了短视频。倒计时结束自动震动解锁。适合学习、深度工作、戒手机。

<div align="center">

| 主界面 | 专注锁屏 | 统计 | 番茄钟 |
|:---:|:---:|:---:|:---:|
| <img src="screenshots/1-main.png" width="180"> | <img src="screenshots/2-focus.png" width="180"> | <img src="screenshots/3-stats.png" width="180"> | <img src="screenshots/4-pomodoro.png" width="180"> |

</div>

## ✨ 功能特性

- **强锁** — 专注期间拦截 返回 / Home / 最近任务 / 上滑手势 / 切换应用；最近任务界面出现即被关闭并拉回，划掉 App 也会立刻被拉回，**唯一退出方式是重启手机**（系统级，任何 App 都拦不住）
- **通知栏保留** — 锁屏期间仍可下拉看消息、回消息；来电始终可用
- **🍅 番茄钟** — 工作 → 短休 → 工作…自动循环，每 4 轮长休，休息段自动解锁
- **📊 统计** — 月历热力图 + 最近 14 天柱状图 + 连续专注天数
- **白名单** — 勾选专注期间仍可打开的应用（如微信）
- **数据备份与恢复** — 离线「恢复码」打包白名单/历史/设置/专业版授权，卸载重装或换机一键找回
- **专业版升级** — 一次性买断，激活码解锁番茄钟、完整统计、白名单不限量
- **结束提醒** — 多段震动 + 提示音 + 通知 + 自动亮屏完成页

## 🆓 免费版 vs 专业版

| 功能 | 免费版 | 专业版 |
|---|---|---|
| 黑屏锁机专注 | ✅ | ✅ |
| 白名单 | ≤ 3 个 | 不限量 |
| 🍅 番茄钟循环 | ❌ | ✅ |
| 📊 完整统计 | ❌ | ✅ |

## 🛠️ 技术栈

- **Kotlin** + **Jetpack Compose**（Material 3）
- 100% 离线 — 无网络权限，数据不出手机
- `minSdk 26`（Android 8.0+）· `targetSdk 35`
- 无第三方运行时依赖

## 🔧 构建

环境要求：JDK 17 + Android SDK（platform 35、build-tools 35）。

```bash
# 克隆
git clone https://github.com/<your-name>/focuslock.git
cd focuslock

# 构建 debug APK（无需签名配置）
./gradlew assembleDebug

# 构建签名 release APK —— 先在项目根目录创建 keystore.properties：
#   storeFile=keystore/release.keystore
#   storePassword=你的密码
#   keyAlias=focuslock
#   keyPassword=你的密码
./gradlew assembleRelease
```

APK 产物在 `app/build/outputs/apk/` 下。

## 🧠 锁定原理

Android 不允许普通 App 彻底锁死用户，所以 FocusLock 叠了四层防线：

1. **无障碍服务** — 吞掉返回/最近任务键；同时监听 `WINDOW_STATE_CHANGED` **和** `WINDOWS_CHANGED` 两类窗口事件——手势导航"上滑悬停"进最近任务时**不发按键事件**，只靠窗口层监听才能抓到
2. **最近任务 / 桌面拦截** — 识别到最近任务界面立刻关闭它并拉回专注页；桌面（Launcher）不做豁免，按 Home 直接弹回
3. **划掉即恢复** — 从最近任务划掉 App 时，前台服务通过 `onTaskRemoved` 立即把专注页拉回来（服务用 `START_STICKY` 保活）
4. **屏幕固定（`startLockTask`）** — 系统「固定屏幕」开关打开后，Android 自身就会禁掉 Home 与最近任务手势，这是最强的一层；开关未打开时 App 会黄色警告并一键跳转去开启

外加 **前台服务 + WakeLock**：熄屏也计时准确，到点触发震动/铃声。

> ⚠️ 诚实的边界：重启、强制停止、`adb uninstall` 永远能绕过任何 App。100% 的 Kiosk 锁需要 Device Owner 模式（需单独的配置流程）。

## 📦 备份与恢复

设置 → **数据备份** → 生成恢复码（复制存到备忘录/云端）。重装或换机后粘贴恢复码，即可找回白名单、历史、设置、专业版授权。

## 💰 商业化

卖家的完整操作手册（定价、激活码流程、买家话术）见 **[SELLER-GUIDE.md](SELLER-GUIDE.md)**。

## 📄 开源协议

[MIT](LICENSE) — 可自由使用、修改、学习。

---

<div align="center">

### ⭐ 如果 FocusLock 帮到了你，点个 Star 吧！⭐

*每一个 ⭐ 都是继续开发的动力，感谢支持！* 🙏

</div>
