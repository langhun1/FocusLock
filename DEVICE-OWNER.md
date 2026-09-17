# 真·关不掉：Device Owner（设备所有者 / kiosk）配置与说明

> 目标：专注开始后，**系统层**禁止强制停止、卸载、退出固定、进安全模式、改系统时间；
> 只有倒计时结束（或管理员码解除）才能出来。

---

## 0. 先认清边界

普通 APK（不 root、不是 Device Owner）**做不到"绝对关不掉"**。系统永远保留这几条硬通道：

| 硬通道 | 普通 APK | Device Owner |
|---|---|---|
| 设置 / 通知栏任务管理器「强制停止」 | ❌ 拦不住（进程被杀，无障碍服务一起死） | ✅ 屏蔽 |
| 卸载 | ❌ 拦不住 | ✅ 屏蔽 |
| Lock Task「返回+最近任务」取消固定 | ❌ 拦不住 | ✅ 屏蔽 |
| 安全模式 | ❌ 拦不住 | ✅ 禁用 |
| 恢复出厂设置 | ❌ 拦不住 | ✅ 禁用 |
| 改系统时间（拨快即提前解锁） | ❌ 拦不住 | ✅ 禁用 |
| 硬件长按电源强制重启 | ❌ | ❌（物理按键，任何软件都拦不住） |

**结论：要"关不掉"，就必须预配 Device Owner。** 代码已经写好（见下方"代码结构"），
未预配时全部安全退化为 no-op，App 仍按原来的"无障碍 + 屏幕固定"温和锁运行。

---

## 1. 一次性预配（ADB，适合一两台设备）

前提：**设备必须没有已登录的账号**（Google / 小米 / 华为等任何账号都不行），
最稳的做法是先恢复出厂设置。

```bash
# 1) 恢复出厂设置 → 开机跳过所有账号登录 → 安装 FocusLock 并打开一次（让设备管理员组件注册）

# 2) 打开手机「开发者选项 → USB 调试」，连电脑，确认能识别
adb devices

# 3) 配置 Device Owner（包名/组件名固定，不随版本变化）
adb shell dpm set-device-owner com.focuslock.app/com.focuslock.app.admin.FocusDeviceAdminReceiver
```

成功会输出：`Success: Device owner set to package ComponentInfo{...}`

App 里「主界面 → 设备所有者强锁」会变成绿色 **超强锁 / 已启用**。

### 常见报错

| 报错 | 原因 | 处理 |
|---|---|---|
| `Not allowed to set the device owner because there are already some accounts on the device` | 设备上有已登录账号 | 恢复出厂；或删除全部账号（设置 → 账号）；部分国行系统必须恢复出厂 |
| `Not allowed to set the device owner because this device has already been provisioned` | 设备已被预配过 | 恢复出厂 |
| `Attempt to set device owner but device is already owned by...` | 已有其它 Device Owner | 恢复出厂 |
| `Unknown admin: ComponentInfo{...}` | App 没装 / 没打开过 / 组件名写错 | 重装并打开一次；核对命令 |
| `SecurityException: Not allowed to set the device owner because user is not affiliated...` | 多用户 / 工作资料 | 恢复出厂后只用主用户 |

## 2. 批量预配（QR / NFC，适合机构、自习室、考场）

Android 官方的 **Dedicated device（专用设备）** 预配：
在恢复出厂后的"欢迎"界面连点 6 下屏幕 → 扫码 / 贴 NFC →
系统自动下载安装 App 并把它设为 Device Owner。

需要自己搭一个预配二维码（内含 APK 下载地址、校验和、Device Admin 组件名）。
本项目未内置，需要时再单独做。

---

## 3. 生效的策略一览

预配成 Device Owner 后，`KioskManager` 会落实：

**长期有效（随 App 启动 / 服务启动 / 开机反复落实，幂等）**

- `setLockTaskPackages([com.focuslock.app])` —— 允许本 App 进入真 Lock Task
- `setUninstallBlocked(true)` —— 禁止卸载
- `addUserRestriction`：
  - `DISALLOW_SAFE_MODE`（Android 9+）
  - `DISALLOW_FACTORY_RESET`
  - `DISALLOW_DEBUGGING_FEATURES`
  - `DISALLOW_ADD_USER`
  - `DISALLOW_CONFIG_DATE_TIME`（堵死"改时钟提前解锁"）
- `addPersistentPreferredActivity(HOME)` —— 把主界面固化成本机桌面，按 Home 永远回到 App
- `BootReceiver`：开机 / 应用升级后重新落实策略，并恢复未结束的专注会话

> 说明：为了让 Home 键能固化回本 App，`AndroidManifest.xml` 里给 `MainActivity` 声明了一个
> `CATEGORY_HOME` 的 intent-filter。**未预配的普通设备上这不会改变默认桌面**
> （除非用户自己在"默认应用 → 主屏幕应用"里主动选择）；只有 Device Owner 执行
> `addPersistentPreferredActivity` 后才会被系统强制固定。

**专注工作段期间（结束后自动恢复）**

- `setLockTaskFeatures(NONE)` —— 关闭 Home / 最近任务 / 通知栏 / 电源菜单 / 锁屏
- `setStatusBarDisabled(true)` —— 关闭状态栏（休息段会恢复，方便看通知）
- `startLockTask()` —— 真正的 Lock Task，没有"取消固定"手势

**到点自动解锁**：阶段结束 → `exitWorkLock()` → `stopLockTask()` + 状态栏恢复。

---

## 4. 管理员解除（别把自己锁死）

「主界面 → 设备所有者强锁 → 管理员解除」，输入 **本机专业版激活码**：

```bash
node tools/license-gen.js <设备码>     # 设备码在 App「升级专业版」弹窗里，形如 A1B2-C3D4-E5F6
```

解除后会撤销全部限制（允许卸载、允许恢复出厂、允许改时间、允许安全模式），
但 **Android 不允许 App 自行摘掉 Device Owner 身份** ——
要彻底移除，解除限制后执行一次「恢复出厂设置」。

> ⚠️ 请务必在把设备交出去之前，先把该设备的激活码（管理员码）记录保存好。

---

## 5. 代码结构

| 文件 | 作用 |
|---|---|
| `app/src/main/java/com/focuslock/app/admin/FocusDeviceAdminReceiver.kt` | 设备管理员 / Device Owner 接收器，`dpm` 命令的目标组件 |
| `app/src/main/java/com/focuslock/app/admin/KioskManager.kt` | 全部强锁策略：长期策略、进入/退出 Lock Task、管理员解除、管理员码校验 |
| `app/src/main/java/com/focuslock/app/lock/BootReceiver.kt` | 开机 / 升级后自恢复 |
| `app/src/main/res/xml/device_admin_receiver.xml` | 设备管理员声明的策略 |
| `app/src/main/java/com/focuslock/app/focus/FocusActivity.kt` | `syncLockTask()` 在进入/离开工作段时调用 `enterWorkLock/exitWorkLock` |
| `app/src/main/java/com/focuslock/app/MainActivity.kt` / `focus/FocusService.kt` | 每次界面/服务启动都重新落实长期策略 |
| `app/src/main/java/com/focuslock/app/ui/SetupScreen.kt` | 「设备所有者强锁」状态行 + 预配说明 + 管理员解除弹窗 |

---

## 6. 诚实提醒

- 即使 Device Owner，**硬件长按电源强制重启**仍然是物理出口；恢复出厂（recovery 里清数据）也能破，
  除非再配 `DISALLOW_FACTORY_RESET`（已配，但 recovery 仍可能绕过，取决于机型）。
- 预配后的设备基本等于一台"专注专用机"，不再适合日常当普通手机用。
- 面向普通消费者卖的 APK **无法**自动获得 Device Owner，只能走上面的预配流程。
  如果你要的只是"自己管住自己"，不预配版（无障碍 + 屏幕固定）就已经够用。
