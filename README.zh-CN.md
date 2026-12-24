# BetterOutlook

[English](README.md) · **简体中文**

> 让 Outlook 更好用。为 Android 版 Outlook 打造的轻量级 LSPosed 增强模块。

BetterOutlook 从日常阅读和管理邮件的细节入手，让收发邮件更顺手。模块仅在 Outlook 主进程中运行，无需修改原版 APK。

## 功能

| 功能                       | 说明                                                                        | 最低 Xposed API |
|----------------------------|-----------------------------------------------------------------------------|:---------------:|
| **收件箱去广告**           | 拦截广告请求，移除普通收件箱及「重点」「其他」标签页中的广告和占位。        |       101       |
| **一键全部已读**           | 当前文件夹有未读邮件时，列表顶部才会显示已读图标。点按打开原生确认弹窗。    |       101       |
| **垃圾邮件仅显示未读数量** | 侧栏文件夹列表和收藏夹中的「垃圾邮件」只显示未读数，全部已读时隐藏数字。    |       101       |
| **多选时优先标为已读**     | 在邮件列表或搜索结果中混选已读和未读邮件时，底部菜单显示「标为已读」。      |       101       |
| **修复邮件滚动**           | 上滑时邮件头和翻译栏随正文移出屏幕，恢复部分长邮件快速滑动后的惯性滚动。    |       101       |
| **邮件翻译**               | 将邮件翻译为简体中文，可在邮件内切换微软翻译、微软Azure 和自定义AI。        |       101       |
| **微软翻译**               | 默认使用 Edge 网页翻译接口，无需申请 Azure 订阅密钥。                       |       101       |
| **双语对照**               | 在原文段落下方显示译文，可切换为仅显示译文，切换时无需重复请求。            |       101       |
| **提前显示翻译栏**         | 正文可读时就显示翻译栏，无需等待图片加载完成。                              |       101       |
| **BetterOutlook 设置**     | 在「设置 → 更多 → BetterOutlook」中管理各项功能，进入「邮件翻译」配置服务。 |       101       |

确认后会将整个文件夹标为已读，包括「重点」和「其他」两个标签页以及尚未下载的邮件。在统一收件箱中，此操作会影响所有账号。操作无法撤销。

### 邮件翻译

默认使用「微软翻译」。如需更改，打开「设置 → 更多 → BetterOutlook → 邮件翻译」。

- **微软翻译** 无需密钥。翻译时会把正文直接发送给微软的 Edge 网页翻译服务。
  这个[非公开接口](https://github.com/c1375rick/BabelTower/blob/main/docs/architecture.md)可能限流或失效，失败后不会自动切换服务商。
- **微软Azure** 使用 Azure Translator
  公共接口。填写[订阅密钥](https://learn.microsoft.com/zh-cn/azure/ai-services/translator/text-translation/reference/authentication)。
  全局资源的区域留空，区域资源或多服务资源需填写区域代码，如 `eastasia`。
- **自定义AI** 使用 OpenAI 兼容接口。填写 HTTPS 基础地址（如 `https://api.openai.com/v1`）或完整的
  `/chat/completions` 地址，并填写 API Key。点「模型」可从服务商的 `/models` 接口获取列表并下拉选择，
  也可直接输入模型 ID。模型需要能按要求返回 JSON 对象。

点「测试连接」用当前配置翻译示例短句。选择默认显示方式后点「保存」，所有账号共用设置。
切换到「微软翻译」会保留「微软Azure」和「自定义AI」的配置。密钥使用 Android Keystore 加密，同一引擎、同一接口可留空沿用已保存的密钥。
关闭翻译会保留设置，点「清除此引擎」只移除当前选中的 AI 或 Azure 配置。

点正文上方的「翻译」，请求过程中可取消，失败后可重试。点「…」可切换「仅译文」和「双语对照」，
也可为这封邮件临时选择其他引擎。切换引擎后会恢复原文，需再次点「翻译」才会发送正文。
点「查看原文」可移除译文。

请只翻译允许分享给服务商的邮件。点「翻译」会发送正文文字，可能包含引用和签名。
模块跳过附件、正文被截断、含交互式卡片或 Outlook 禁止复制的邮件。
长邮件可能分多次请求。使用「微软Azure」和「自定义AI」时，测试和翻译都可能产生费用。取消无法撤回已发出的内容。

## 兼容性

| 组件    | 要求                               |
|---------|------------------------------------|
| Android | 12L（API 32）及以上                |
| LSPosed | 支持现代 Xposed API 101 及以上版本 |
| Outlook | `com.microsoft.office.outlook`     |

BetterOutlook 跟随 Outlook 的语言设置。默认英文文案位于 `res/values/strings.xml`，中文文案位于 `res/values-zh/strings.xml`。
热重载成功后，新打开的界面会读取新版模块 APK 内的文案。

使用 **Xposed API 101** 时，每次更新模块后都需要重启 Outlook。**API 102 及以上版本**支持自动热重载。
覆盖安装前，请退出 Outlook 设置页，关闭带翻译栏的邮件和「一键全部已读」确认弹窗，并等待翻译请求结束。
如果模块拒绝了本次热重载，或旧版不支持热重载，请重启一次 Outlook。

当前适配基于 Outlook **5.2648.2**（版本代码 **82648023**）的 APK 静态分析，尚待真机验证。Outlook 更新后，内部方法可能发生变化。

## 安装与启用

1. 安装 BetterOutlook APK，可通过[源码构建](#源码构建)获取。
2. 在 LSPosed 中启用 **BetterOutlook**，确认作用域已勾选 **Microsoft Outlook**。
3. 强行停止 Outlook 后重新打开。「修复邮件滚动」和「提前显示翻译栏」默认关闭。

在 Outlook 中打开「设置 → 更多 → BetterOutlook」。一级弹窗中的开关修改后立即保存，本机所有账号共用。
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
