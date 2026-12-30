# Android 开发指南

使用 Kotlin 和 Jetpack Compose 开发界面。日常构建读取 `app/src/main/assets/` 中的脚本与清单。首先验证一次导入、启动和退出，再根据改动选择悬浮窗、模型服务或设备互通测试。

## 构建和调试

安装 JDK 17 或 21、Android SDK 36 与 Build Tools 35.0.0。通过 `ANDROID_HOME` 或 Android Studio 生成的 `local.properties` 指定 SDK。运行设备需要 Android 9 及以上。Core 优先使用支持 Promise 返回和字素分段的 AndroidX JavaScriptSandbox，系统能力受限时自动使用内置 QuickJS 和 Android 字符边界迭代器。启动角色后可在诊断报告的 `engine` 字段核对当前引擎。

在项目根目录使用 Gradle Wrapper。Windows PowerShell 把 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
./gradlew :app:installDebug
```

第二条命令将调试包安装到已连接的设备或模拟器。

Android 版采用 Kotlin、Jetpack Compose 与 AndroidX JavaScriptEngine。正式版应用 ID 和 Kotlin namespace 均为 `app.desket.pocket`，Debug 版应用 ID 为 `app.desket.pocket.debug`。两个版本的通知、小组件操作、应用数据及配对凭据相互独立。

## 设计与验证

- **界面。** 从 `PocketWorkspace.kt` 找到页面入口。Compose 组件接收状态并上报操作，`PocketViewModel.kt` 协调异步任务。使用 Material 3 主题、系统字号和语义标签，检查横竖屏、深色模式、键盘遮挡及 TalkBack 焦点。
- **实例。** 同一角色的陪伴页与悬浮窗共享运行实例。切换角色时按实例身份校验回调，结束陪伴时释放前台服务、窗口、播放任务与隔离环境。测试切后台、回到应用和撤销悬浮窗权限。
- **数据。** 服务配置从本机设置读取，密钥使用 Android Keystore 保护。用合成会话验证诊断导出、模型错误和重试，核对报告只包含允许分享的字段。
- **验收。** 用可见立绘导入角色，测试轻触、长按、双指缩放和换装。切到其他应用再返回，确认位置、搭配与会话连续。最后停止角色再重新启动，核对存档。

## 发布签名

复制 [keystore.properties.example](../../keystore.properties.example) 为本机 `keystore.properties`，填写密钥库路径、别名和凭据，或使用示例列出的环境变量。发布配置见 [app/build.gradle.kts](../../app/build.gradle.kts)。

[历史功能对照与验收记录](desktop-parity.md)按阶段记录实现范围。以下联调步骤用于更新内置脚本或验证跨设备协议。

## GitHub Releases

在仓库 Actions Secrets 中配置原发布密钥库的 Base64 内容 `DESKET_KEYSTORE_BASE64`、密钥库密码 `DESKET_KEYSTORE_PASSWORD`、别名 `DESKET_KEY_ALIAS` 和密钥密码 `DESKET_KEY_PASSWORD`。每次发版递增 `versionCode`，更新 `versionName` 和更新日志，推送对应的 `v` 前缀 tag，例如 `v0.2.0-dev`。

[发布工作流](../../.github/workflows/release.yml) 校验签名与版本后发布 Universal APK。带 dev、alpha、beta 或 rc 后缀的版本标记为预发布。在「设置 → 关于」中检查更新并下载，系统下载管理器负责后台传输。应用验证摘要、包名和版本后可启动系统安装程序。

## 运行边界

| 层 | 当前实现 |
| --- | --- |
| Core | `createCoreRuntime` 处理角色生命周期；共享规则处理养成、触摸、对话、会话、衣柜、记忆、重要事件和世界书 |
| Android 宿主 | `CoreBridge.kt` 将 AndroidX 沙箱或 QuickJS 实例、时钟、资源读取、存档接到 Core；调用经 Host Protocol v1 序列化，存档成功后向界面提交状态 |
| Android Player | `PresentationPlayer.kt` 校验场景序号与 Plan 基准，在本地采样呼吸、眨眼、视线、口型及帧图层；`CharacterView.kt` 按显示帧反算触点并检查图层透明度 |
| 悬浮陪伴 | `CompanionOverlay.kt` 通过用户启动的前台服务托管悬浮窗，和主界面共用一个运行实例、Player 和存档。应用进入后台且悬浮陪伴关闭时暂停播放 |
| 设备同步 | `PocketDiscovery.kt` 负责局域网发现、活动 VPN 识别和选路；`PocketPeer.kt` 负责 TLS 证书指纹、连接与独立 Keystore 凭据；`PocketSync.kt` 负责预览、版本复核和发送状态。角色数据通过现有 Host 队列进入 Core，模型设置经本机连接仓库写入 |

新安装从空角色库开始。已安装的角色按 `characterId` 保存各自的角色状态与会话，单聊历史存入 SQLite，每个会话加载最近 500 条普通消息与 30 条事件。前台每分钟推进养成状态，交互与前后台切换使用离散事件。

## 更新内置脚本与桥接测试

更新和桥接测试使用 Bun 1.4.4。工具默认使用同级 `desket-core` 和 `desket-public`。桌面仓库检出到 `../desket-public`，桥接测试按 `vendor.json` 中的固定提交读取测试素材。更新脚本读取桌面当前提交中的 `snapshot.json`，从该清单指定的 Core 提交构建脚本并核对逐模块摘要。

跨仓联调时，先在桌面仓运行 `bun run core:sync --worktree`，再在 Pocket 仓运行 `bun tools/vendor-assets.ts --worktree`。开发包的 `vendor.json` 以 `coreCommit`、`desktopCommit` 记录基线，`worktreeSnapshot` 标记桌面开发快照摘要，应用展示 `dev-` 与实际包摘要。发布时先固定 Core 提交和桌面快照，再使用下列默认命令生成正式资源。

```powershell
bun tools/vendor-assets.ts
bun test tools/pocket-host.test.ts
```

`app/src/main/assets/vendor.json` 保存两个来源提交和 Core 脚本摘要。升级时一同更新该清单和生成的脚本。

## 设备互通与角色包回归

配对互通测试使用电脑端 `bun tools/build-runtime.cts` 构建的运行时。将 `DESKET_TEST_DESKTOP` 设为桌面仓库的绝对路径，执行 `./gradlew.bat :app:testDebugUnitTest --rerun --tests '*PocketSyncTest'`，Kotlin JVM 客户端将连接回环地址上的临时 Bun 进程，验证证书指纹、一次性邀请、模型配置双向传输、对话分批合并及清理后的记录保留范围。测试资料保存在临时目录。

将 `DESKET_TEST_PACKS` 设为角色类 `.petpkg` 目录，`DESKET_TEST_COLLECTION` 设为集合包文件。测试使用临时资料目录验证集合入口、成员清单及角色库分类，对每个角色执行 Kotlin 解压、索引校验、安装、重新加载、Bun 中的 Core 启动、触摸、边缘姿态切换，以及 Kotlin Player 场景读取。具有可选服装的角色还会执行缩略图、草稿和应用搭配检查。图片在此测试中验证文件存在和大小，Android 位图解码、WebView 沙箱与跨应用悬浮窗属于设备验证范围。

```powershell
$env:DESKET_TEST_PACKS = './fixtures/character-archives'
$env:DESKET_TEST_COLLECTION = './fixtures/collection.petpkg'
.\gradlew.bat :app:testDebugUnitTest --rerun --tests '*CharacterPackagesTest'
```
