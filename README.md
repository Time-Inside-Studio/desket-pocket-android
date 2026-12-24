<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/logo/desket-pocket-b1-framed-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/logo/desket-pocket-b1-framed-light.png">
  <img src="docs/assets/logo/desket-pocket-b1-framed-light.png" height="72" alt="Desket Pocket">
</picture>

### for Android

简体中文 · [English](README.en.md)

Desket Pocket 的 Android 原生客户端（Kotlin + Jetpack Compose + AndroidX JavaScriptEngine）。支持导入 v4 角色包（`.petpkg`）、应用内陪伴与悬浮窗陪伴、衣柜换装、本地与在线对话、桌面小组件、实时活动及多设备同步。

[使用快速上手](#使用快速上手) · [平台特性](#平台特性) · [开发快速上手](#开发快速上手) · [相关仓库](#相关仓库)

</div>

## 使用快速上手

运行环境要求 Android 9（API 28）及以上版本，且已更新 Android System WebView。使用前将角色包（`.petpkg`）保存至手机存储；如需自行构建安装包，见[开发快速上手](#开发快速上手)。

1. **导入角色包**。在「我的空间」点击「选择资源包」，从手机文件中选取 `.petpkg`，核对名称、版本与来源后点击「确认安装 → 查看角色」。
2. **启动角色**。在「角色库」点击「启动角色」进入陪伴页。轻触立绘可进行本地互动，右上角「陪伴菜单」可打开衣柜试穿并点击「应用搭配」。
3. **配置在线聊天（可选）**。本地互动与换装可离线使用。如需自由对话，在「管理 → 链接与模型」填写 API 地址与密钥并保存；在「用途与模型配置」开启并选择文字聊天模型后保存；点击「测试接口」确认连通后，返回「陪伴」页底部输入框即可开始对话，向上拖动对话面板可查看历史记录。

## 平台特性

- **悬浮窗陪伴**：在「设置 → 陪伴」开启「悬浮窗陪伴」并授予在其他应用上层显示权限。切换至其他应用后，支持单指拖动、双指缩放及长按打开喂食、休息与对话菜单；暂时隐藏后可从常驻通知恢复。
- **桌面小组件与实时活动**：可在「设置 → 桌面小组件」开启「共享陪伴状态」添加桌面组件，或在启动角色后开启限时陪伴倒计时通知。
- **功耗与帧率档位**：在「设置 → 陪伴 → 省电与动作表现设置」中按需切换流畅优先、均衡或省电档位。

详细功能见[使用手册](docs/user-guide/introduction.md)、[陪伴与衣柜](docs/user-guide/introduction.md#陪伴与衣柜)、[省电设置](docs/user-guide/introduction.md#省电与动作表现设置)与[设备同步](docs/user-guide/introduction.md#设备同步)。

> **从旧版迁移**：更换应用包名后，新版与旧版数据相互独立。请保留旧应用，先将需要的数据同步至可信设备，安装新版后重新扫码加入设备组，核对角色、会话和模型设置并按需重新配置密钥，确认无误后再移除旧成员与旧应用。仅存在旧应用中的本地数据不会自动迁移。

## 开发快速上手

构建依赖：JDK 17 或 21、Android SDK 36（`compileSdk = 36`、`minSdk = 28`）以及 Build Tools 35.0.0。仓库已包含 Gradle Wrapper 与内置核心脚本。用 Android Studio 打开项目并运行 `app` 即可调试。

命令行构建调试包并执行单元测试：

```sh
git clone https://github.com/Time-Inside-Studio/desket-pocket-android.git
cd desket-pocket-android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Windows PowerShell 使用 `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`。调试包输出路径为 `app/build/outputs/apk/debug/app-debug.apk`。

项目结构、悬浮窗生命周期、脚本更新、跨设备同步测试与发布签名见[开发指南](docs/contributing/README.md)。

## 相关仓库

| 仓库 | 说明 |
| --- | --- |
| [desket](https://github.com/Time-Inside-Studio/desket) | Windows 与 macOS 桌面客户端（含资源包制作工具） |
| [desket-core](https://github.com/Time-Inside-Studio/desket-core) | 跨端共享的 TypeScript 核心库 |
| [desket-pocket-apple](https://github.com/Time-Inside-Studio/desket-pocket-apple) | Apple 平台客户端（iPhone / iPad） |
