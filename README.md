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
| **Message translation**        | Translate messages with Microsoft Translator, Microsoft Azure or a custom AI provider. Switch engines in a message.    |        101         |
| **Long and formatted mail**    | Translate in batches, preview completed paragraphs and retry missing text while keeping links and table cells intact.  |        101         |
| **Custom AI streaming**        | Preview whole paragraphs as they arrive. Up to two AI batches can run at once, including with JSON-only services.      |        101         |
| **Target language**            | Follow Outlook’s language, choose a fixed language for all accounts or change it for one message.                      |        101         |
| **Detect message language**    | Use Android’s text classifier to identify the language of a message from a sample of its body.                         |        101         |
| **Hide the translation bar**   | Hide the bar when the message language matches the target. Simplified and Traditional Chinese count as different.      |        101         |
| **Reveal the translation bar** | Expand sender and recipient details to show a hidden bar temporarily. Collapse them to restore automatic visibility.   |        101         |
| **Microsoft Translator**       | Translate messages with the default engine without entering an API key.                                                |        101         |
| **Bilingual view**             | Show translations below the original paragraphs or display only the translation. Switch views without a new request.   |        101         |
| **Show translation bar early** | Show the translation bar as soon as the message text is visible, even while images are loading.                        |        101         |
| **Cache translations**         | Reuse encrypted translations on this device for up to 7 days, even after reopening a message.                          |        101         |
| **BetterOutlook settings**     | Open **Settings → More → BetterOutlook** for separate feature, translation and translator settings pages.              |        101         |

Marking a folder as read affects the entire folder, including **Focused** and **Other** and messages that haven’t been
downloaded. In the unified inbox, it applies to all accounts. Outlook can’t undo this action.

### Message translation

Microsoft Translator is the default engine. To change it, open **Settings → More → BetterOutlook → Message translation**.

- **Microsoft Translator** uses Microsoft Edge’s translation service without an API key.
  The [unofficial interface](https://github.com/c1375rick/BabelTower/blob/main/docs/architecture.md)
  may throttle requests or stop working. A failed request never switches providers automatically.
- **Microsoft Azure** uses the public Azure Translator endpoint. Enter your
  [subscription key](https://learn.microsoft.com/en-us/azure/ai-services/translator/text-translation/reference/authentication).
  Leave the region blank for a global resource. For regional or multi-service resources, enter the region code, such as
  `eastasia`.
- **Custom AI** uses an OpenAI-compatible API. Enter an HTTPS base URL such as `https://api.openai.com/v1` or the full
  `/chat/completions` URL and an API key. Tap **Model** to fetch the provider’s `/models` list or type a model ID directly.
  The model must be able to return translations as a JSON object.

**Stream translations when supported** is on by default for Custom AI. BetterOutlook reads Chat Completions
streams and previews complete paragraphs. A regular JSON reply is used directly. BetterOutlook retries once without
the streaming option only when the service explicitly rejects streaming. Turn this option off for gateways that return
incompatible streams. Failed batches lose their previews immediately, even before a retry with smaller batches.
Only validated results enter the cache.

Each AI translation request has a 120-second limit. A stream also times out after 60 seconds without nonblank
assistant content. Keepalives and reasoning do not reset this timer.

Custom AI shares two request slots across open messages. The first batch is shortened when that does not add
requests. After a rate limit, remaining batches in that job run one at a time. **Disable reasoning** is off by
default. Enable it only for models that accept `reasoning_effort=none`. Test the configuration and tap **Save**
to keep changes to either AI option.

**Target language** starts on **Auto**, which shows the language it will use in parentheses. It follows Outlook’s
language preferences, then the system’s, falling back to English if none are supported. To keep a fixed language,
select its native name from the list. The target language and general translation switches take effect immediately for all
accounts.
Open a translator under **Translators** to edit its settings. **Test connection** translates a sample using the selected
language and current fields. Tap **Save** in the top bar to save this configuration and make the translator the default.
Going back discards unsaved edits. If Android recreates the page, re-enter any key you had typed but had not saved.
Switching to Microsoft Translator preserves both saved keys. Android Keystore protects
the keys for custom AI and Azure. Leave the key blank to reuse it for the same engine and endpoint. Disabling translation
keeps your settings. **Clear engine** removes only the selected AI or Azure configuration.

To hide the translation bar for messages in your target language, turn on **Detect message language**, then **Hide the bar for
matching languages**. Both switches are off by default. BetterOutlook checks
the message only when both are on. Detection depends on Android’s text classifier and does not contact your
translation provider. If detection fails, times out or gives an uncertain result, the bar stays visible.
This includes cases where Android cannot distinguish Simplified from Traditional Chinese.

If the bar is hidden, expand sender and recipient details to show it temporarily. Collapsing the details hides it
again. During translation or while viewing a translation, the bar stays available until you cancel or show the
original. Toggling details neither starts a translation nor restarts language detection. The current reading session
reuses the detection result without storing the text sample. Reopening the message starts a fresh check.

Tap the language name or its arrow above a message to change the target for that message only. Tap **Translate**
to start. You can cancel or retry a request. Use **…** to switch between **Translation only** and **Bilingual**
or pick another engine. Changing the language or engine restores the original and waits for another tap on **Translate**. Tap
**Show original** to remove the translation.

The bar shows batch progress for long messages. Completed paragraphs appear as they become available. If a request
fails or the body changes, tap **Retry** to translate missing text, or use **… → Show original** to remove a partial
translation. Retry keeps completed fragments in the open message even when disk caching is off. Switching the target
or engine discards that work. Newly revealed text is never submitted automatically.

The limit is 100,000 UTF-16 code units across 2,048 translatable text nodes. Long nodes are split and reassembled.
Inline formatting and links share paragraph context where possible. If the provider changes the boundary markers,
BetterOutlook translates those fragments separately. Visible quotes, plain preformatted text and button labels can
be included. Hidden text and marked code blocks are skipped.

**Cache translations** is on by default. After showing the original or reopening a message, tap **Translate** again.
Identical paragraphs can be reused across messages in the same account with the same target language and engine
configuration. **Test connection** always contacts the provider.

BetterOutlook encrypts translations in Outlook’s private cache. Entries expire after 7 days. The cache holds up to
200 files or 10 MiB, whichever limit comes first. Android may remove them sooner. Turn off **Cache translations**
to stop reading and writing entries immediately. **Clear translation cache** removes cached translations
for all accounts without changing engine settings.

Only translate mail you can share with your provider. A new translation sends body text, which may include quotes or
signatures. The module skips attachments, truncated messages, interactive cards and messages Outlook prevents you from copying.
Long messages may use multiple requests. Transient errors can trigger one automatic retry per batch. Oversized requests
or truncated model responses can trigger smaller batches. Custom AI and Azure may charge for tests, retries and translations.
Cancelling cannot recall text already sent.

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
