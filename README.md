# Desket Pocket for Android

Android 版采用 Kotlin、Jetpack Compose 与 AndroidX JavaScriptEngine。应用 ID 和 Kotlin namespace 均为 `com.time_inside.desket_pocket`。Android 系统按应用 ID 分配独立的数据目录。

## 构建

需要 JDK 17 或 21、Android SDK 36 与 SDK Build Tools 35.0.0。通过 `ANDROID_HOME` 或 Android Studio 创建的 `local.properties` 指定 SDK。应用支持 Android 9 及以上，设备的 Android System WebView 需支持 AndroidX JavaScriptSandbox 的 Promise 返回能力。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
bun test tools/pocket-host.test.ts
```

调试 APK 路径为 `app/build/outputs/apk/debug/app-debug.apk`。Gradle 使用随工程分发的 Core 脚本。Bun 用于刷新脚本和运行桥接测试，测试夹具读取同级 `desket-public` 的固定提交。

## 首次使用

1. 在「我的空间」选择资源包，或从「更多 → 资源包」导入 `.petpkg`。
2. 核对角色、版本、来源及文件数量，确认安装后选择「查看角色」。
3. 在「角色库」选择资源版本，按需查看档案、保存角色设置，再选择「启动角色」。首帧就绪后进入「陪伴」。
4. 在「陪伴」轻触角色不同部位，底部可打开对话与衣柜，右上角菜单提供日常互动、角色资料和「保存并停止」。角色档案和会话随角色保留。
5. 在「设置 → 链接」保存 API 服务，在「用途配置」分别选择文字聊天和记忆总结模型。测试接口会发送模拟消息，以服务商计费规则为准。

## 设备同步

1. 在同一可信局域网内，两端进入「设置 → 设备同步」选择范围，电脑开启同步。手机扫码，或在附近电脑列表核对指纹、输入八位临时码。完整邀请可手动粘贴，有效期 15 分钟。
2. 同步范围取两端当前选择的交集。角色包和集合包可分别开启，按 ID 与版本补齐缺失资源。相处偏好和个人世界书使用手机当前角色，匹配电脑上同 ID 同版本的角色包。
3. 模型设置覆盖同一 HTTPS Chat Completions 地址、聊天模型、聊天开关和记忆模型。双方开启凭据同步后，可在手机输入新密钥并在电脑确认替换同地址连接。已有密钥由本机管理。
4. 配对后立即检查，活跃时每分钟检查，后台交由 WorkManager 以 15 分钟为最小周期调度。手机优先选用同子网、证书匹配且往返时间较短的可达地址。两端同时修改时手动选择拉取预览或发送，电脑手动确认前先停止桌宠。电脑「解除配对」撤销授权，手机「解除本机配对」清除本地记录。

## 陪伴与衣柜

- **悬浮窗**：点击陪伴页底部「悬浮窗」，按系统提示允许在其他应用上层显示。切到桌面或其他应用后，轻触不同部位互动，单指拖动，双指缩放。回到 Pocket 时由应用内画布接管显示。
- **长按角色**：打开快捷菜单，可喂食、玩耍、休息或唤醒。「对话」在当前应用上方打开输入框，使用当前会话，回复显示在角色旁。「衣柜」进入 Pocket 试穿。轻触菜单外侧收起菜单。
- **锁定与复原**：「锁定」固定位置和大小，保留轻触互动和长按菜单。解锁后选「复原」恢复初始位置与大小。重新开启悬浮窗时沿用上次的位置、缩放和锁定状态。
- **隐藏与关闭**：「隐藏」暂时收起角色，在常驻通知或陪伴页恢复。「关闭」结束悬浮服务，常驻通知和陪伴页也提供关闭入口。
- **状态条**：「设置」和「陪伴 → 右上角菜单」共用「显示状态条」开关。饱腹、精力和洁净默认隐藏，开启后在陪伴页和小组件显示，选择保存在本机。
- **衣柜**：点击多列网格中的衣服、配件、姿态或表情，固定预览区立即显示草稿。按住「对比」查看当前搭配，松开回到草稿。「应用搭配」完成预检并保存。横屏时预览与选项并排显示。

## 运行边界

| 层 | 当前实现 |
| --- | --- |
| Core | `createCoreRuntime` 处理角色生命周期；共享规则处理养成、触摸、对话、会话、衣柜、记忆、重要事件和世界书 |
| Android 宿主 | `CoreBridge.kt` 将 AndroidX 隔离环境、时钟、资源读取、存档接到 Core；调用经 Host Protocol v1 序列化，存档成功后向界面提交状态 |
| Android Player | `PresentationPlayer.kt` 校验场景序号与 Plan 基准，在本地采样呼吸、眨眼、视线、口型及帧图层；`CharacterView.kt` 按显示帧反算触点并检查图层透明度 |
| 悬浮陪伴 | `CompanionOverlay.kt` 通过用户启动的前台服务托管悬浮窗，和主界面共用一个运行实例、Player 和存档。应用进入后台且悬浮陪伴关闭时暂停播放 |
| 局域网同步 | `PocketPeer.kt` 负责 TLS 证书指纹、连接与独立 Keystore 凭据；`PocketSync.kt` 负责预览、版本复核和发送状态。角色数据通过现有 Host 队列进入 Core，模型设置经本机连接仓库写入 |

新安装从空角色库开始。已安装的角色按 `characterId` 保存各自的角色状态与会话，每个会话保留最近 500 条消息。前台每分钟推进养成状态，交互与前后台切换使用离散事件。[桌面对照与迁移进度](docs/desktop-parity.md)

## 更新 Core

默认使用同级 `desket-core` 和 `desket-public`。脚本读取桌面当前提交中的 `snapshot.json`，从该清单指定的 Core 提交构建脚本并核对逐模块摘要。

```powershell
bun tools/vendor-assets.ts
bun test tools/pocket-host.test.ts
```

`app/src/main/assets/vendor.json` 保存两个来源提交和 Core 脚本摘要。升级时一同更新该清单和生成的脚本。

## 桌面角色包回归

配对互通测试使用电脑端 `bun tools/build-runtime.cts` 构建的运行时。将 `DESKET_TEST_DESKTOP` 设为桌面仓库的绝对路径，执行 `./gradlew.bat :app:testDebugUnitTest --rerun --tests '*PocketSyncTest'`，Kotlin JVM 客户端将连接回环地址上的临时 Bun 进程，验证证书指纹、一次性邀请和模型配置双向传输。测试资料保存在临时目录。

将 `DESKET_TEST_PACKS` 设为仅包含角色类 `.petpkg` 的目录，运行以下命令。测试使用临时资料目录，对每个包执行 Kotlin 解压、索引校验、安装、重新加载、Bun 中的 Core 启动与触摸，以及 Kotlin Player 场景读取。具有可选服装的角色还会执行缩略图、草稿和应用搭配检查。图片在此测试中验证文件存在和大小，Android 位图解码、WebView 沙箱与跨应用悬浮窗属于设备验证范围。

```powershell
$env:DESKET_TEST_PACKS = 'D:/path/to/character-archives'
.\gradlew.bat :app:testDebugUnitTest --rerun --tests '*CharacterPackagesTest'
```
