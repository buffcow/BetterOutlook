# BetterOutlook

[English](README.md) · **简体中文**

> 让 Outlook 更好用。为 Android 版 Outlook 打造的轻量级 LSPosed 增强模块。

BetterOutlook 从日常阅读和管理邮件的细节入手，让收发邮件更顺手。模块仅在 Outlook 主进程中运行，无需修改原版 APK。

## 功能

| 功能                      | 说明                                                           | 最低 Xposed API |
|---------------------------|----------------------------------------------------------------|:---------------:|
| **收件箱去广告**          | 拦截广告请求，移除收件箱中的广告和占位。                       |       101       |
| **一键全部已读**          | 点工具栏按钮并确认，即可将当前文件夹的所有邮件标为已读。       |       101       |
| **垃圾邮件未读数**        | 文件夹列表和收藏夹中的「垃圾邮件」只显示未读数。               |       101       |
| **多选时优先标为已读**    | 混选已读和未读邮件时，优先显示「标为已读」。                   |       101       |
| **修复邮件滚动**          | 让邮件头和翻译栏随正文滚动，修复部分长邮件无法惯性滚动的问题。 |       101       |
| **清除小米推送通知**      | 逐封匹配当前会话中可见的邮件，只清除能唯一对应的小米推送通知。 |       101       |
| **[邮件翻译](#邮件翻译)** | 在邮件内切换翻译引擎和目标语言，支持双语对照和译文缓存。       |       101       |
| **BetterOutlook 设置**    | 在 Outlook 设置中统一管理功能开关和翻译偏好。                  |       101       |

> **一键全部已读无法撤销。** 操作范围包括「重点」和「其他」两个标签页及尚未下载的邮件。在统一收件箱中，所有账号都会受到影响。

可在「设置 → 更多 → BetterOutlook」的「阅读邮件」分组中开启「清除小米推送通知」。
模块只在内存中记录邮箱、邮件和推送 ID 的对应关系。功能关闭期间、Outlook 进程重启前或模块热重载前收到的通知可能会保留。

### 邮件翻译

打开「设置 → 更多 → BetterOutlook → 邮件翻译」，或在邮件翻译栏点「… → 翻译设置」。
点引擎名称可配置并测试连接，点右侧单选按钮可设为默认引擎。

| 翻译引擎             | 所需配置                                                                                                             | 说明                                                                                                                      |
|----------------------|----------------------------------------------------------------------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------|
| **微软翻译（默认）** | 无需密钥                                                                                                             | 使用 [Microsoft Edge 翻译接口](https://github.com/c1375rick/BabelTower/blob/main/docs/architecture.md)。                  |
| **Google 翻译**      | 无需密钥                                                                                                             | 默认直连 Google，也可使用可信的 HTTPS 反向代理。                                                                          |
| **微软 Azure**       | [订阅密钥](https://learn.microsoft.com/zh-cn/azure/ai-services/translator/text-translation/reference/authentication) | 全局资源的区域留空，其他资源填写区域代码，如 `eastasia`。                                                                 |
| **AI 翻译**          | HTTPS 接口地址、API 密钥、模型 ID                                                                                    | 兼容 OpenAI 接口，支持流式输出和普通 JSON 响应。                                                                          |
| **DeepL 翻译**       | [DeepL API 密钥](https://developers.deepl.com/docs/getting-started/auth)                                             | 自动选择服务地址，可查询[用量和配额](https://developers.deepl.com/api-reference/usage-and-quota/check-usage-and-limits)。 |

微软翻译和 Google 翻译使用非公开接口，可能限流或失效。使用 Azure、AI 翻译或 DeepL 测试连接和翻译邮件可能产生费用。
翻译服务商和自定义代理可读取待翻译的正文，请只翻译允许分享的内容。密钥由 Android Keystore 保护。

#### 阅读与翻译

- **显示方式**　点翻译栏「…」切换「仅译文」或「双语对照」。长邮件可逐段预览，保留链接和表格结构。
- **目标语言**　默认跟随 Outlook，可全局指定或为单封邮件临时更改。查看译文时或翻译失败后，切换引擎或目标语言会自动重译。
- **翻译栏**　可在正文加载后提前显示，也可自动识别邮件语言并隐藏同语言邮件的翻译栏。展开收发件人详情可临时显示。
- **译文缓存**　默认在本机加密保存译文，最长 7 天。可在翻译设置中清空所有账号的缓存。

<details>
<summary>Google 翻译自定义服务器</summary>

填写可信的 HTTPS 地址，如 `https://example.com/google`，不要包含账号密码、查询参数或片段。模块会按需补上 `/translate_a/t`。
代理需兼容 Google 的表单 POST 请求，保留查询参数、多个 `q` 字段及译文顺序。

保存后对所有账号生效。模块不会跟随重定向，请求失败时也不会自动直连 Google。清空地址后保存即可恢复直连。

</details>

## 兼容性

| 组件    | 要求                               |
|---------|------------------------------------|
| Android | 10（API 29）及以上                 |
| ABI     | 仅支持 `arm64-v8a`                 |
| LSPosed | 支持现代 Xposed API 101 及以上版本 |
| Outlook | `com.microsoft.office.outlook`     |

BetterOutlook 跟随 Outlook 的语言设置。在 Android 10 和 11 上，如果 Outlook 无法通过包名找到模块，模块界面可能会使用系统语言。
默认英文文案位于 `res/values/strings.xml`，中文文案位于 `res/values-zh/strings.xml`。
热重载成功后，新打开的界面会读取新版模块 APK 内的文案。

使用 **Xposed API 101** 时，每次更新模块后都需要重启 Outlook。**API 102 及以上版本**支持自动热重载。
覆盖安装前，请退出 BetterOutlook 和 Outlook 设置页，关闭已打开的邮件和「一键全部已读」确认弹窗，并等待翻译请求结束。
如果模块拒绝了本次热重载，或旧版不支持热重载，请重启一次 Outlook。

当前适配基于 Outlook **5.2648.2**（版本代码 **82648023**）的 APK 静态分析，Outlook 更新后，内部方法可能发生变化。

## 安装与启用

1.
打开 [LSPosed 模块仓库的 BetterOutlook 发布页](https://github.com/Xposed-Modules-Repo/io.github.buffcow.betteroutlook/releases)，
在 **Assets** 中下载并安装 `.apk` 文件。也可以[从源码构建 APK](#源码构建)。
2. 在 LSPosed 中启用 **BetterOutlook**，确认作用域已勾选 **Microsoft Outlook**。
3. 强行停止 Outlook 后重新打开。「修复邮件滚动」「清除小米推送通知」和「提前显示翻译栏」默认关闭。

在 Outlook 中打开「设置 → 更多 → BetterOutlook」。主设置页中的开关修改后立即保存，本机所有账号共用。
设置页在 Outlook 内逐级打开。若宿主的代理 Activity 不可用，入口会尝试使用原有设置弹窗。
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
