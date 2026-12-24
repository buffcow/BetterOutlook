package io.github.buffcow.betteroutlook.hook.translation.language

import android.content.Context
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLanguage
import androidx.annotation.WorkerThread

/**
 * Resolves a confident system language prediction to a supported translation language.
 * Uncertain or unsupported results leave the translation action available.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/24 18:23</p>
 */
internal object SystemLanguageDetector {
    private const val MIN_CONFIDENCE = 0.85f

    @WorkerThread
    fun detect(context: Context, sample: String): TranslationLanguage? {
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier
        if (classifier == null || classifier === TextClassifier.NO_OP) return null
        // A system service exception may include the input in its message.
        val locale = classifier.detectLanguage(TextLanguage.Request.Builder(sample).build()).run {
            if (localeHypothesisCount == 0) return null
            val best = getLocale(0)
            if (getConfidenceScore(best) !in MIN_CONFIDENCE..1f) return null
            best.toLocale()
        }
        return with(locale) {
            if (language == "zh" && script.isEmpty()) ChineseScriptDetector.detect(sample)
            else TranslationLanguage.fromDetectedLocale(this)
        }
    }
}
