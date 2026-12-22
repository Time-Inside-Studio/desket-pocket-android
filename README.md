<div align="center">

<img src="app/src/main/res/drawable-nodpi/desket_icon.png" width="104" alt="Desket Pocket">

# Desket Pocket for Android

**在 Android 手机上和角色聊天、换装，让角色陪你一起看书或浏览网页。**

打开应用可以全屏互动，切换应用后可以用悬浮窗继续陪伴。

[使用快速上手](#使用快速上手) · [悬浮窗陪伴](#悬浮窗陪伴) · [开发快速上手](#开发快速上手)

</div>

## 使用快速上手

在 Android 9 或更高版本的设备上安装 Desket Pocket APK，更新 Android System WebView，并把角色包（`.petpkg`）保存到手机。也可以从[源码构建 APK](#开发快速上手)。

1. 在「我的空间」点「选择资源包」，从手机文件中选取角色包。
2. 核对名称、版本和来源，点「确认安装 → 查看角色」。
3. 在「角色库」点「启动角色」。进入「陪伴」后轻触立绘，在右上角「陪伴菜单」打开衣柜，试穿后点「应用搭配」。

### 开启在线聊天

本地互动和换装可以离线使用。想让角色回复自由输入的消息时，准备模型服务商提供的 API 地址、密钥和模型名。

1. 打开「管理 → 链接与模型」，填写 API 地址和密钥，点「保存服务配置」。
2. 在「用途与模型配置」开启「启用文字聊天模型」，选择模型，点「保存用途配置」。
3. 点「测试接口」确认连接。回到「陪伴」，在底部输入第一条消息，向上拖动对话面板查看记录。

### 悬浮窗陪伴

在「设置 → 陪伴」开启「悬浮窗陪伴」，按系统提示允许在其他应用上层显示。启动角色后切换到其他应用，单指拖动角色，双指缩放，长按打开喂食、休息和对话菜单。暂时隐藏后可从常驻通知恢复。

[使用手册](docs/user-guide/introduction.md) · [小组件和衣柜](docs/user-guide/introduction.md#陪伴与衣柜) · [省电设置](docs/user-guide/introduction.md#省电与动作表现设置) · [设备同步](docs/user-guide/introduction.md#设备同步)

> **从旧版迁移**　从旧包名迁移时，保留旧应用并先把需要的内容同步到可信设备。安装新应用后，重新扫码加入设备组，核对角色、会话和模型设置，必要时重新配置密钥。确认资料完整后再移除旧成员和旧应用。仅存在旧应用中的本地资料不会自动迁移。

## 开发快速上手

仓库已包含 Gradle Wrapper 和应用内置脚本。准备 JDK 17 或 21、Android SDK 36 和 Build Tools 35.0.0。用 Android Studio 打开项目并选择设备，运行 `app` 即可调试。

也可以在终端构建调试包并运行单元测试。

```sh
git clone https://github.com/Time-Inside-Studio/desket-pocket-android.git
cd desket-pocket-android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Windows PowerShell 使用 `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`。构建产物在 `app/build/outputs/apk/debug/app-debug.apk`。

[开发指南](docs/contributing/README.md)介绍项目结构、界面规范、悬浮窗生命周期、真机验证和发布签名。
