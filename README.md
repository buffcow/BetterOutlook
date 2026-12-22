# BetterOutlook

**English** · [简体中文](README.zh-CN.md)

> Make Outlook better. A lightweight LSPosed module for Outlook on Android.

BetterOutlook brings small improvements to the way you read and manage mail. It runs only in Outlook’s main process and leaves the
original APK untouched.

## Features

| Feature                     | Description                                                                                                            | Minimum Xposed API |
|-----------------------------|------------------------------------------------------------------------------------------------------------------------|:------------------:|
| **Inbox ad blocking**       | Blocks ad requests and removes ad rows and placeholders from the regular inbox and the **Focused** and **Other** tabs. |        101         |
| **Mark all as read**        | The toolbar button appears only when the folder has unread mail. Tap it to open Outlook’s confirmation dialog.         |        101         |
| **Junk Email unread count** | Shows only unread messages in the Junk Email badge in the folder list and Favorites. Hides the badge at zero.          |        101         |
| **Prefer Mark as Read**     | Shows **Mark as Read** when you select both read and unread messages in a mail list or search results.                 |        101         |
| **BetterOutlook settings**  | Open **Settings → More → BetterOutlook** to manage each feature using Outlook’s native switches.                       |        101         |

Marking a folder as read affects the entire folder, including **Focused** and **Other** and messages that haven’t been
downloaded. In the unified inbox, it applies to all accounts. Outlook can’t undo this action.

## Compatibility

| Component | Requirement                    |
|-----------|--------------------------------|
| Android   | 12L (API 32) or later          |
| LSPosed   | Modern Xposed API 101 or later |
| Outlook   | `com.microsoft.office.outlook` |

On **Xposed API 101**, restart Outlook after each module update. On **API 102 or later**, BetterOutlook reloads automatically when
you install an update. Restart Outlook once if you’re upgrading from a version without hot reload or if Outlook’s settings
screen or the toolbar’s **Mark all as read** confirmation was open during the update.

The hooks are based on static analysis of Outlook **5.2648.2** (build **82648023**). Device verification is pending. Outlook
updates may change the internal methods the module uses.

## Installation

1. Install the BetterOutlook APK. You can [build it from source](#build-from-source).
2. Enable **BetterOutlook** in LSPosed and confirm that **Microsoft Outlook** is selected in its scope.
3. Force stop Outlook, then reopen it. All features are on by default.

In Outlook, open **Settings → More → BetterOutlook**. Changes are saved immediately for all accounts on this device.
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
