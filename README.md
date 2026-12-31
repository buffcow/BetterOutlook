# BetterOutlook

**English** · [简体中文](README.zh-CN.md)

> Make Outlook better. A lightweight LSPosed module for Outlook on Android.

BetterOutlook brings small improvements to the way you read and manage mail. It runs only in Outlook’s main process and leaves the
original APK untouched.

## Features

| Feature                                         | Description                                                                                             | Minimum Xposed API |
|-------------------------------------------------|---------------------------------------------------------------------------------------------------------|:------------------:|
| **Inbox ad blocking**                           | Blocks ad requests and removes inbox ads and placeholders.                                              |        101         |
| **Mark all as read**                            | Tap the toolbar button and confirm to mark the entire folder as read.                                   |        101         |
| **Junk Email unread count**                     | Shows only the unread count for Junk Email in the folder list and Favorites.                            |        101         |
| **Prefer Mark as Read**                         | Prioritizes **Mark as Read** when you select both read and unread messages.                             |        101         |
| **Fix message scrolling**                       | Lets the header and translation bar scroll with the text and fixes lost momentum in some long messages. |        101         |
| **Dismiss Mi Push notifications**               | Dismisses only notifications that uniquely match visible messages in the open conversation.             |        101         |
| **[Message translation](#message-translation)** | Switch engines and languages in a message, read bilingual text and reuse cached translations.           |        101         |
| **BetterOutlook settings**                      | Manage features and translation preferences in Outlook settings.                                        |        101         |

> **You can’t undo Mark all as read.** It covers both **Focused** and **Other**, including messages that haven’t been
> downloaded. In the unified inbox, it applies to all accounts.

You can enable **Dismiss Mi Push notifications** under **Settings → More → BetterOutlook → Reading mail**.
BetterOutlook matches the mailbox, message and Mi Push IDs in memory. Notifications received while the feature was off,
before Outlook restarted or before the module reloaded may remain.

### Message translation

Open **Settings → More → BetterOutlook → Message translation** or tap **… → Translation settings** on the translation bar.
Tap an engine’s name to configure it and test the connection. Use the radio button on the right to set the default.

| Translation engine                 | Required settings                                                                                                            | Notes                                                                                                                                               |
|------------------------------------|------------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------------------|
| **Microsoft Translator (default)** | No key required                                                                                                              | Uses the [Microsoft Edge translation endpoint](https://github.com/c1375rick/BabelTower/blob/main/docs/architecture.md).                             |
| **Google Translate**               | No key required                                                                                                              | Connects directly to Google or through a trusted HTTPS reverse proxy.                                                                               |
| **Microsoft Azure**                | [Subscription key](https://learn.microsoft.com/en-us/azure/ai-services/translator/text-translation/reference/authentication) | Leave the region blank for global resources. Otherwise, enter a region code such as `eastasia`.                                                     |
| **AI Translator**                  | HTTPS endpoint, API key and model ID                                                                                         | Works with OpenAI-compatible APIs that return streaming or standard JSON responses.                                                                 |
| **DeepL Translator**               | [DeepL API key](https://developers.deepl.com/docs/getting-started/auth)                                                      | Selects the endpoint automatically and shows [usage and limits](https://developers.deepl.com/api-reference/usage-and-quota/check-usage-and-limits). |

Microsoft Translator and Google Translate use unofficial endpoints that may limit requests or become unavailable.
Azure, AI providers and DeepL may charge for connection tests and translations. Providers and custom proxies can read
the text you send. Only translate content you can share with them. Android Keystore protects saved keys.

#### Reading translated messages

- **Display** — Tap **…** to switch between **Translation only** and **Bilingual**. Preview long messages paragraph by
  paragraph with links and tables intact.
- **Target language** — Follow Outlook’s language by default, set a global preference or override it for one message.
  Switching engines or languages while viewing a translation or after a failure automatically retranslates the message.
- **Translation bar** — Show the bar as soon as the text loads or use language detection to hide it when the message
  matches your target language. Expand sender and recipient details to reveal it temporarily.
- **Cache** — By default, BetterOutlook stores encrypted translations on this device for up to 7 days. Clear the cache
  for all accounts in translation settings.

<details>
<summary>Custom server for Google Translate</summary>

Enter a trusted HTTPS URL such as `https://example.com/google` without credentials, query parameters or fragments.
BetterOutlook appends `/translate_a/t` if needed. The proxy must accept Google’s form POST and preserve query parameters,
repeated `q` fields and response order.

Saving applies the server to all accounts. BetterOutlook never follows redirects or retries a failed request directly
with Google. Save an empty address to restore direct access.

</details>

## Compatibility

| Component | Requirement                    |
|-----------|--------------------------------|
| Android   | 10 (API 29) or later           |
| ABI       | `arm64-v8a` only               |
| LSPosed   | Modern Xposed API 101 or later |
| Outlook   | `com.microsoft.office.outlook` |

BetterOutlook follows Outlook’s language settings. On Android 10 and 11, the module may use the system language
if Outlook cannot look up the module by package name. English strings live in `res/values/strings.xml` and Chinese strings in
`res/values-zh/strings.xml`. After a successful hot reload, newly opened screens read strings from the updated module APK.

On **Xposed API 101**, restart Outlook after each module update. **API 102 or later** supports automatic hot reload.
Before installing an update, exit BetterOutlook and Outlook settings, any open messages and any **Mark all as read**
confirmation. Let pending translation requests finish. If the module declines the reload or the previous version lacks
hot reload support, restart Outlook once.

The hooks are based on static analysis of Outlook **5.2648.2** (build **82648023**). Outlook
updates may change the internal methods the module uses.

## Installation

1.
Open [BetterOutlook Releases in the LSPosed module repository](https://github.com/Xposed-Modules-Repo/io.github.buffcow.betteroutlook/releases).
Under **Assets**, download and install the `.apk` file. You can also [build the APK from source](#build-from-source).
2. Enable **BetterOutlook** in LSPosed and confirm that **Microsoft Outlook** is selected in its scope.
3. Force stop Outlook, then reopen it. **Fix message scrolling**, **Dismiss Mi Push notifications** and **Show translation bar
   early** are off by default.

In Outlook, open **Settings → More → BetterOutlook**. Switches on the main page apply immediately to all accounts on this
device. Settings open in Outlook’s task. If the private Activity is unavailable, the entry tries the original dialogs.
The toolbar button updates when you change its switch. Ad blocking applies the next time Outlook checks or requests an ad.
Turn off **Show only unread count for Junk Email** to restore Outlook’s total message count.
Clearing Outlook’s app data resets all switches.

To restore the original behavior, disable the module in LSPosed and restart Outlook.

## Troubleshooting

Check the LSPosed log for the `BetterOutlook` tag. When reporting a problem, include your Outlook version, the affected screen and
the relevant log lines. Remove personal information before sharing logs.

<details>
<summary>Ads still appear in the inbox</summary>

Look for both `Installed inbox ad placement hook` and `Installed inbox ad fetch hook`. BetterOutlook matches each method
independently among the dependencies of `ConversationListAdsViewModel`. If an Outlook update changes a signature, the module skips
any hook it can no longer identify uniquely.

</details>

## Build from source

With JDK 25 and Android SDK Platform 37 installed, run the following command from the repository root.

```sh
./gradlew assembleDebug
```

On Windows, run `.\gradlew.bat assembleDebug`. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## License

[Apache License 2.0](LICENSE)
