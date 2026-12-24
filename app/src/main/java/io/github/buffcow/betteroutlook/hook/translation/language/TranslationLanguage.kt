package io.github.buffcow.betteroutlook.hook.translation.language

import android.content.Context
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * Defines concrete translation targets shared by the menus, engines, cache and message renderer.
 * Automatic selection is resolved against Outlook's UI locales before starting a request.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 17:45</p>
 */
internal enum class TranslationLanguage(val tag: String, val nativeName: String, val englishName: String) {
    SIMPLIFIED_CHINESE("zh-Hans", "简体中文", "Simplified Chinese"),
    TRADITIONAL_CHINESE("zh-Hant", "繁體中文", "Traditional Chinese"),
    ENGLISH("en", "English", "English"),
    JAPANESE("ja", "日本語", "Japanese"),
    KOREAN("ko", "한국어", "Korean"),
    ARABIC("ar", "العربية", "Arabic"),
    BENGALI("bn", "বাংলা", "Bengali"),
    BULGARIAN("bg", "Български", "Bulgarian"),
    CATALAN("ca", "Català", "Catalan"),
    CROATIAN("hr", "Hrvatski", "Croatian"),
    CZECH("cs", "Čeština", "Czech"),
    DANISH("da", "Dansk", "Danish"),
    DUTCH("nl", "Nederlands", "Dutch"),
    ESTONIAN("et", "Eesti", "Estonian"),
    FILIPINO("fil", "Filipino", "Filipino"),
    FINNISH("fi", "Suomi", "Finnish"),
    FRENCH("fr", "Français", "French"),
    CANADIAN_FRENCH("fr-CA", "Français (Canada)", "Canadian French"),
    GERMAN("de", "Deutsch", "German"),
    GREEK("el", "Ελληνικά", "Greek"),
    HEBREW("he", "עברית", "Hebrew"),
    HINDI("hi", "हिन्दी", "Hindi"),
    HUNGARIAN("hu", "Magyar", "Hungarian"),
    INDONESIAN("id", "Bahasa Indonesia", "Indonesian"),
    ITALIAN("it", "Italiano", "Italian"),
    LATVIAN("lv", "Latviešu", "Latvian"),
    LITHUANIAN("lt", "Lietuvių", "Lithuanian"),
    MALAY("ms", "Bahasa Melayu", "Malay"),
    NORWEGIAN("nb", "Norsk bokmål", "Norwegian Bokmål"),
    PERSIAN("fa", "فارسی", "Persian"),
    POLISH("pl", "Polski", "Polish"),
    BRAZILIAN_PORTUGUESE("pt-BR", "Português (Brasil)", "Brazilian Portuguese"),
    EUROPEAN_PORTUGUESE("pt-PT", "Português (Portugal)", "European Portuguese"),
    ROMANIAN("ro", "Română", "Romanian"),
    RUSSIAN("ru", "Русский", "Russian"),
    SERBIAN_CYRILLIC("sr-Cyrl", "Српски (ћирилица)", "Serbian (Cyrillic)"),
    SERBIAN_LATIN("sr-Latn", "Srpski (latinica)", "Serbian (Latin)"),
    SLOVAK("sk", "Slovenčina", "Slovak"),
    SLOVENIAN("sl", "Slovenščina", "Slovenian"),
    SPANISH("es", "Español", "Spanish"),
    SWEDISH("sv", "Svenska", "Swedish"),
    TAMIL("ta", "தமிழ்", "Tamil"),
    TELUGU("te", "తెలుగు", "Telugu"),
    THAI("th", "ไทย", "Thai"),
    TURKISH("tr", "Türkçe", "Turkish"),
    UKRAINIAN("uk", "Українська", "Ukrainian"),
    URDU("ur", "اردو", "Urdu"),
    VIETNAMESE("vi", "Tiếng Việt", "Vietnamese");

    companion object {
        fun fromTag(tag: String?) = entries.firstOrNull { it.tag == tag }

        fun automatic(context: Context): TranslationLanguage =
            firstSupported(context.resources.configuration.locales)
                ?: firstSupported(Resources.getSystem().configuration.locales)
                ?: ENGLISH

        // Defaults for the UI locale must not turn an ambiguous source into a match.
        fun fromDetectedLocale(locale: Locale): TranslationLanguage? = with(locale) {
            when {
                language == "zh" && script != "Hans" && script != "Hant" -> null
                language == "sr" && script != "Cyrl" && script != "Latn" -> null
                language == "pt" && country != "BR" && country != "PT" -> null
                else -> match(this)
            }
        }

        private fun firstSupported(locales: LocaleList): TranslationLanguage? {
            for (index in 0 until locales.size()) {
                match(locales[index])?.let { return it }
            }
            return null
        }

        private fun match(locale: Locale): TranslationLanguage? = with(locale) {
            // toLanguageTag normalizes legacy Android language codes such as iw and in.
            when (val code = toLanguageTag().substringBefore('-')) {
                "zh" -> when (script) {
                    "Hans" -> SIMPLIFIED_CHINESE
                    "Hant" -> TRADITIONAL_CHINESE
                    else -> when (country) {
                        "TW", "HK", "MO" -> TRADITIONAL_CHINESE
                        else -> SIMPLIFIED_CHINESE
                    }
                }

                "pt" -> if (country == "PT") EUROPEAN_PORTUGUESE else BRAZILIAN_PORTUGUESE
                "fr" -> if (country == "CA") CANADIAN_FRENCH else FRENCH
                "sr" -> if (script == "Latn") SERBIAN_LATIN else SERBIAN_CYRILLIC
                "no" -> NORWEGIAN
                "tl" -> FILIPINO
                else -> fromTag(code)
            }
        }
    }
}
