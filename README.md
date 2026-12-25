<div align="center">

<img src="docs/assets/logo/desket-pocket-b1-framed-bg-light.png" height="80" alt="Desket Pocket">

### for Android

Desket Pocket 的 Android 原生客户端，把桌面角色带到手机与悬浮窗中随时陪伴

**简体中文** · [English](README.en.md)

[![Platform](https://img.shields.io/badge/platform-Android%209%2B-1D1815?style=flat-square)](#获取与安装)
[![Stack](https://img.shields.io/badge/stack-Kotlin%20%C2%B7%20Compose-4A423C?style=flat-square)](#从源码构建)
[![Engine](https://img.shields.io/badge/engine-AndroidX%20JS%20Engine-766D66?style=flat-square)](#从源码构建)
[![License](https://img.shields.io/badge/license-MITNC--1.0-1D1815?style=flat-square)](LICENSE)

[功能](#功能) · [获取与安装](#获取与安装) · [快速上手](#快速上手) · [从源码构建](#从源码构建)

</div>

## 功能

- **应用内与悬浮窗陪伴**：既可在专属陪伴页互动，也可开启悬浮窗陪伴让角色停留在其他应用顶层，支持单指拖动、双指缩放、长按快捷菜单以及从常驻通知快速恢复。
- **衣柜换装与边缘互动**：可视化浏览服装、配饰、姿态与表情，按住「对比」即时查看试穿前后效果；支持贴边探头与底部坐姿互动。
- **离线台词与在线 AI 聊天**：本地互动、台词与换装完全离线可用；接入兼容 OpenAI 协议的 AI 聊天服务后，支持逐字显示回复、长期记忆、角色手记、背景资料（世界书）、对话辅助、主动关心与 2–4 人群聊。
- **桌面小组件与限时陪伴**：开启共享陪伴状态后可添加桌面小组件查看角色状态；启动角色后支持开启 30 / 60 分钟限时陪伴倒计时通知（Android 16 及以上支持系统实时更新）。
- **省电与流畅度档位**：内置流畅、均衡、省电三档调度，可按需平衡动画帧率、深度待机时机与续航表现，并支持「防止立绘模糊放大」。
- **点对点设备同步与安全存储**：通过配对码与 Desket 桌面端或 Apple 端组成设备组，在局域网或 Tailscale 下点对点同步角色包、聊天记录、长期记忆与设置；访问密钥保存在 Android Keystore，资源包经 Ed25519 来源验证。

## 获取与安装

从 [GitHub Releases](https://github.com/Time-Inside-Studio/desket-pocket-android/releases) 获取 APK 安装包，或按[从源码构建](#从源码构建)自行编译。

| 平台 | 运行要求 | 说明 |
| --- | --- | --- |
| Android | Android 9（API 28）及以上 | 需保持系统 Android System WebView 为较新版本，并支持 AndroidX JavaScriptSandbox |

**系统权限说明**

- **悬浮窗陪伴**：在「设置 → 陪伴与交互 → 悬浮窗陪伴」开启时，需授予「在其他应用上层显示」权限。
- **通知与限时陪伴**：限时陪伴倒计时与后台主动关心需要授予系统通知权限。
- **扫码配对**：扫描电脑或其他设备的配对码时需授予相机权限。

**从旧版迁移**

更换应用包名（`app.desket.pocket`）后，新版与旧版数据相互独立。请保留旧应用，先将需要的数据同步至可信设备，安装新版后重新扫码加入设备组，核对角色、会话和模型设置并按需重新配置访问密钥，确认无误后再移除旧成员与旧应用。仅存在旧应用中的本地数据不会自动迁移。

## 快速上手

使用前请先将 v4 角色包（`.petpkg`）保存至手机存储。

1. **导入角色包**：在「我的空间」点击「选择资源包」，从手机文件中选取 `.petpkg`，核对名称、版本与来源验证状态后点击「确认安装 → 查看角色」。
2. **启动角色**：在「角色库」点击「启动角色」进入陪伴页。轻触立绘可触发本地互动，右上角「陪伴菜单」可打开衣柜试穿并点击「应用搭配」。
3. **配置在线聊天（可选）**：本地互动与换装可离线使用。如需自由对话，在「设置 → 聊天与智能 → AI 聊天服务」填写服务地址与访问密钥并保存，选择聊天模型并点击测试确认连通后，返回「陪伴」页底部输入框即可开始对话，向上拖动对话面板可查看历史记录。

更多使用说明见[使用手册](docs/user-guide/introduction.md)、[陪伴与衣柜](docs/user-guide/introduction.md#陪伴与衣柜)、[省电与动作表现设置](docs/user-guide/introduction.md#省电与动作表现设置)与[设备同步](docs/user-guide/introduction.md#设备同步)。

## 从源码构建

需要 JDK 17 或 21、Android SDK 36（`compileSdk = 36`、`minSdk = 28`）以及 Build Tools 35.0.0。仓库已包含 Gradle Wrapper 与预构建的 `Desket Core` 脚本，用 Android Studio 打开项目并运行 `app` 即可调试。

```sh
git clone https://github.com/Time-Inside-Studio/desket-pocket-android.git
cd desket-pocket-android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Windows PowerShell 请将 `./gradlew` 替换为 `.\gradlew.bat`。调试包默认输出至 `app/build/outputs/apk/debug/app-debug.apk`。

| 任务 | 命令 | 说明 |
| --- | --- | --- |
| 安装调试包到设备 | `./gradlew :app:installDebug` | 将 Debug 构建（`app.desket.pocket.debug`）安装到已连接设备或模拟器 |
| 更新内置核心脚本 | `bun tools/vendor-assets.ts` | 需 Bun 1.4.4 与同级 `desket-core` / `desket-public` 仓库 |
| 桥接脚本测试 | `bun test tools/pocket-host.test.ts` | 验证打包给 Android 宿主的 Core 与宿主桥接脚本 |

项目结构、悬浮窗生命周期、跨设备同步回归测试与发布签名见[开发指南](docs/contributing/README.md)。

## 相关仓库

| 仓库 | 说明 |
| --- | --- |
| [desket](https://github.com/Time-Inside-Studio/desket) | Windows 与 macOS 桌面客户端（含资源包制作工具） |
| [desket-core](https://github.com/Time-Inside-Studio/desket-core) | 跨端共享的 TypeScript 核心库 |
| [desket-pocket-apple](https://github.com/Time-Inside-Studio/desket-pocket-apple) | Desket Pocket Apple 原生客户端（iPhone / iPad） |

## 支持与反馈

给仓库点一个 Star 是支持项目最直接的方式。使用中遇到问题可在应用内「设置 → 帮助与关于 → 问题反馈与诊断」生成脱敏报告，Bug 反馈与功能建议请提交至 [GitHub Issues](https://github.com/Time-Inside-Studio/desket-pocket-android/issues)。

## 许可证

本项目自有代码采用 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)。随项目提供的第三方组件及资源分别适用其各自的许可条款。
