# BetterOutlook

[English](README.md) · **简体中文**

> 让 Outlook 更好用。为 Android 版 Outlook 打造的轻量级 LSPosed 增强模块。

BetterOutlook 从日常阅读和管理邮件的细节入手，让收发邮件更顺手。模块仅在 Outlook 主进程中运行，无需修改原版 APK。

## 功能

| 功能                       | 说明                                                                         | 最低 Xposed API |
|----------------------------|------------------------------------------------------------------------------|:---------------:|
| **收件箱去广告**           | 拦截广告请求，移除普通收件箱及「重点」「其他」标签页中的广告和占位。         |       101       |
| **一键全部已读**           | 当前文件夹有未读邮件时，列表顶部才会显示已读图标。点按打开原生确认弹窗。     |       101       |
| **垃圾邮件仅显示未读数量** | 侧栏文件夹列表和收藏夹中的「垃圾邮件」只显示未读数，全部已读时隐藏数字。     |       101       |
| **多选时优先标为已读**     | 在邮件列表或搜索结果中混选已读和未读邮件时，底部菜单显示「标为已读」。       |       101       |
| **BetterOutlook 设置**     | 在「设置 → 更多 → BetterOutlook」中使用 Outlook 原生开关，分别控制各项功能。 |       101       |

确认后会将整个文件夹标为已读，包括「重点」和「其他」两个标签页以及尚未下载的邮件。在统一收件箱中，此操作会影响所有账号。操作无法撤销。

## 兼容性

| 组件    | 要求                               |
|---------|------------------------------------|
| Android | 12L（API 32）及以上                |
| LSPosed | 支持现代 Xposed API 101 及以上版本 |
| Outlook | `com.microsoft.office.outlook`     |

使用 **Xposed API 101** 时，每次更新模块后都需要重启 Outlook。**API 102 及以上版本**支持自动热重载，覆盖安装新版模块即可。
如果从不支持热重载的旧版升级，或更新时 Outlook 设置页或工具栏的「一键全部已读」确认弹窗仍开着，请重启一次 Outlook。

当前适配基于 Outlook **5.2648.2**（版本代码 **82648023**）的 APK 静态分析，尚待真机验证。Outlook 更新后，内部方法可能发生变化。

## 安装与启用

1. 安装 BetterOutlook APK，可通过[源码构建](#源码构建)获取。
2. 在 LSPosed 中启用 **BetterOutlook**，确认作用域已勾选 **Microsoft Outlook**。
3. 强行停止 Outlook 后重新打开，各项功能默认均已开启。

在 Outlook 中打开「设置 → 更多 → BetterOutlook」。修改后立即保存，本机所有账号共用。
「一键全部已读」开关会刷新工具栏按钮。「收件箱去广告」开关在 Outlook 下次检查广告位或请求广告时生效。
关闭「垃圾邮件仅显示未读数量」可恢复显示垃圾邮件总数。清除 Outlook 应用数据会重置所有开关。

如需恢复原有行为，在 LSPosed 中停用模块并重启 Outlook 即可。

## 问题排查

在 LSPosed 日志中搜索 `BetterOutlook`。反馈问题时，请附上 Outlook 版本、出现问题的页面和相关日志，并先移除个人信息。

<details>
<summary>收件箱仍然显示广告</summary>

检查日志中是否同时出现 `Installed inbox ad placement hook` 和 `Installed inbox ad fetch hook`。BetterOutlook 会从
`ConversationListAdsViewModel` 的依赖中分别定位广告展示和请求方法。如果 Outlook 更新导致方法签名变化，模块会跳过无法唯一匹配的 Hook。

</details>

## 源码构建

准备好 JDK 25 和 Android SDK Platform 37 后，在项目根目录运行以下命令。

```sh
./gradlew assembleDebug
```

Windows 用户可运行 `.\gradlew.bat assembleDebug`。生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 许可证

[Apache License 2.0](LICENSE)
