# BetterOutlook

**English** · [简体中文](README.zh-CN.md)

> Make Outlook better. A lightweight LSPosed module for Outlook on Android.

BetterOutlook brings small improvements to the way you read and manage mail. It runs only in Outlook’s main process and leaves the
original APK untouched.

## Features

| Feature                        | Description                                                                                                            | Minimum Xposed API |
|--------------------------------|------------------------------------------------------------------------------------------------------------------------|:------------------:|
| **Inbox ad blocking**          | Blocks ad requests and removes ad rows and placeholders from the regular inbox and the **Focused** and **Other** tabs. |        101         |
| **Mark all as read**           | The toolbar button appears only when the folder has unread mail. Tap it to open Outlook’s confirmation dialog.         |        101         |
| **Junk Email unread count**    | Shows only unread messages in the Junk Email badge in the folder list and Favorites. Hides the badge at zero.          |        101         |
| **Prefer Mark as Read**        | Shows **Mark as Read** when you select both read and unread messages in a mail list or search results.                 |        101         |
| **Fix message scrolling**      | Lets the header and translation bar scroll out of view and restores momentum when swiping through long messages.       |        101         |
| **Message translation**        | Switch between Microsoft Translator, Google Translate, Microsoft Azure, AI Translator and DeepL in a message.          |        101         |
| **Long and formatted mail**    | Translate in batches, preview completed paragraphs and retry missing text while keeping links and table cells intact.  |        101         |
| **AI Translator streaming**    | Preview whole paragraphs as they arrive. Up to two AI batches can run at once, including with JSON-only services.      |        101         |
| **Target language**            | Follow Outlook’s language, choose a fixed language for all accounts or change it for one message.                      |        101         |
| **Automatic retranslation**    | Change the engine or target language while viewing a translation or after a failure to translate the message again.    |        101         |
| **Translation settings**       | Tap **… → Translation settings** on the translation bar to open translation preferences directly from a message.       |        101         |
| **Detect message language**    | Use Android’s text classifier to identify the language of a message from a sample of its body.                         |        101         |
| **Hide the translation bar**   | Hide the bar when the message language matches the target. Simplified and Traditional Chinese count as different.      |        101         |
| **Reveal the translation bar** | Expand sender and recipient details to show a hidden bar temporarily. Collapse them to restore automatic visibility.   |        101         |
| **Microsoft Translator**       | Translate messages with the default engine without entering an API key.                                                |        101         |
| **Google Translate**           | Translate messages without an API key. Google detects the source language of each segment.                             |        101         |
| **Custom Google server**       | Use a trusted HTTPS reverse proxy for Google Translate. Test the connection before saving or restore direct access.    |        101         |
| **DeepL Translator**           | Enter a DeepL API key to translate messages. BetterOutlook selects the official endpoint automatically.                |        101         |
| **DeepL usage**                | Check characters used, the account limit and the remaining balance in DeepL settings. Tap the refresh icon to update.  |        101         |
| **Bilingual view**             | Show translations below the original paragraphs or display only the translation. Switch views without a new request.   |        101         |
| **Show translation bar early** | Show the translation bar as soon as the message text is visible, even while images are loading.                        |        101         |
| **Cache translations**         | Reuse encrypted translations on this device for up to 7 days, even after reopening a message.                          |        101         |
| **BetterOutlook settings**     | Open **Settings → More → BetterOutlook** for separate feature, translation and translator settings pages.              |        101         |

Marking a folder as read affects the entire folder, including **Focused** and **Other** and messages that haven’t been
downloaded. In the unified inbox, it applies to all accounts. Outlook can’t undo this action.

### Message translation

Microsoft Translator is the default engine. Configure translation under **Settings → More → BetterOutlook → Message translation**:

- **Microsoft Translator** uses Microsoft
  Edge’s [unofficial interface](https://github.com/c1375rick/BabelTower/blob/main/docs/architecture.md) without an API key; it may
  be rate limited or become unavailable.
- **Google Translate** uses an unofficial Google endpoint without an API key. Leave **Custom server** blank to connect
  directly, or enter a trusted HTTPS reverse proxy. The service may limit requests or become unavailable.
  For Serbian, Google chooses the script even if you select Latin or Cyrillic.
- **Microsoft Azure** uses the public Azure Translator endpoint with
  your [subscription key](https://learn.microsoft.com/en-us/azure/ai-services/translator/text-translation/reference/authentication).
  Leave the region blank for global resources, or enter a region code such as `eastasia`.
- **AI Translator** works with OpenAI-compatible HTTPS APIs. Enter a base URL (or full `/chat/completions` URL), an API key, and a
  model ID (or pick from `/models`). Streaming with JSON fallback is enabled by default; **Disable reasoning**
  (`reasoning_effort=none`) is optional and off by default.
- **DeepL Translator** needs only a [DeepL API key](https://developers.deepl.com/docs/getting-started/auth).
  Keys ending in `:fx` use `api-free.deepl.com`. Other keys use `api.deepl.com`.
  English translations use US English. For Serbian, DeepL chooses the script even if you select Latin or Cyrillic.
  Opening the editor with a saved key or running a successful connection test refreshes
  [account usage](https://developers.deepl.com/api-reference/usage-and-quota/check-usage-and-limits).
  Tap the refresh icon to check the current key without saving it. A separate key limit appears when available.
  Usage checks send no message text and run only in DeepL settings.

Tap a translator under **Default translator** to edit, test, save, or clear its configuration. Connection tests for AI Translator
report latency and whether streaming is supported. Use the radio button on the right to choose the default engine (unconfigured
engines are disabled); saving an editor does not change the default. Keys are protected by Android Keystore and filled back into
the password field when editing. Changing the AI endpoint clears the key filled in for the previous endpoint.
If the saved key cannot be read, enter it again before testing or saving.

#### Custom server for Google Translate

Open **Google Translate** and enter a server URL such as `https://example.com/google`. BetterOutlook appends
`/translate_a/t` unless the address already ends with that path. Omit credentials, query parameters and fragments.
The server must accept the same form POST as Google and preserve the query parameters, repeated `q` fields and response order.

**Test connection** sends two sample sentences in one request to the custom server and checks for two distinct translations.
Direct connections to Google use one sample sentence. **Save** applies the setting to all accounts.
The server can read the message text sent for translation. BetterOutlook keeps translations cached separately per endpoint,
never follows redirects and does not retry a failed custom request directly with Google. Choose **Reset server** or save
an empty address to reconnect directly.

#### Display and cache

**Target language** defaults to **Auto** (following Outlook, then the system locale, then English) and can be fixed globally or
overridden for a single message above the body. Use **…** on the translation bar to switch between **Translation only** and
**Bilingual** or pick another engine. Enabling both **Detect message language** and **Hide the bar for matching languages** hides
the bar when the body matches your target; expand sender and recipient details to show it temporarily.

While viewing a translation or after a failed attempt, changing the engine or target language on the bar automatically
translates the current message again. BetterOutlook reuses matching cached paragraphs when caching is enabled and sends
only the remaining text to the selected provider. Before the first translation or after you return to the original,
changing either option only updates the selection for that message.

**Cache translations** is on by default and stores encrypted paragraph translations locally for up to 7 days. **Clear translation
cache** removes cached entries for all accounts and is disabled when the cache is empty. Only translate mail you can share with
your provider. Azure, AI services and DeepL may charge for tests and translations.

## Compatibility

| Component | Requirement                    |
|-----------|--------------------------------|
| Android   | 10 (API 29) or later           |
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

1. Install the BetterOutlook APK. You can [build it from source](#build-from-source).
2. Enable **BetterOutlook** in LSPosed and confirm that **Microsoft Outlook** is selected in its scope.
3. Force stop Outlook, then reopen it. **Fix message scrolling** and **Show translation bar early** are off by default.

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
