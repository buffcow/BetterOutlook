package io.github.buffcow.betteroutlook.hook.translation

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.WebView
import android.widget.LinearLayout
import io.github.buffcow.betteroutlook.R
import io.github.buffcow.betteroutlook.extension.findMethod
import io.github.buffcow.betteroutlook.extension.invokeUnwrapped
import io.github.buffcow.betteroutlook.hook.HookInstaller
import io.github.buffcow.betteroutlook.hook.HookRegistry
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings
import io.github.buffcow.betteroutlook.hook.settings.FeatureSettings.TranslationChange
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationEngine
import io.github.buffcow.betteroutlook.hook.translation.language.SystemLanguageDetector
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import io.github.buffcow.betteroutlook.hook.translation.ui.MessageScrollAnchor
import io.github.buffcow.betteroutlook.hook.translation.ui.TranslationBar
import io.github.buffcow.betteroutlook.hook.translation.web.TranslationScript
import io.github.buffcow.betteroutlook.logDebug
import io.github.buffcow.betteroutlook.logError
import io.github.buffcow.betteroutlook.resource.dp
import io.github.buffcow.betteroutlook.resource.outlookResourceId
import org.json.JSONArray
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.ceil

/**
 * Binds on-demand translation to each visible or completed, copyable message in the reading pane.
 * Outlook retains ownership of the WebView, its rendering result and the original HTML cache.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:15</p>
 */
internal class MailTranslationHook(
    private val loader: ClassLoader,
    private val hooks: HookRegistry,
    private val settings: FeatureSettings,
    private val openTranslationSettings: (View) -> Unit,
) : HookInstaller() {
    private val main = Handler(Looper.getMainLooper())
    private val attached = WeakHashMap<WebView, Reading>()
    private val sessions = mutableMapOf<WebView, Session>()
    private val retained = mutableMapOf<MailKey, MessageTranslation>()
    private val conversationListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            discard { key, _ -> key.conversation === view }
        }
    }
    private lateinit var renderer: Renderer
    private var callbacks = 0
    private var stopped = false

    private data class Message(val account: Any, val id: Any, val run: String)

    // A render run identifies one document. The same mail can return in a different WebView.
    private data class MailKey(val conversation: ViewGroup, val account: Any, val id: Any)

    // A completed but inconclusive check is distinct from an unread message. Never retain the sample.
    private class Detection(val message: Message, val source: TranslationLanguage?)

    // Survives a script rebind, but not a detach or reuse of Outlook's cached WebView.
    private class Reading {
        var revealed: Message? = null
        var detection: Detection? = null
    }

    private enum class BarState { UNBOUND, HIDDEN, SHOWN }

    private fun remember(key: MailKey, translation: MessageTranslation) {
        if (retained.keys.none { it.conversation === key.conversation }) {
            key.conversation.addOnAttachStateChangeListener(conversationListener)
        }
        retained.put(key, translation)?.cancel()
    }

    private fun discard(matches: (MailKey, MessageTranslation) -> Boolean) {
        val conversations = mutableSetOf<ViewGroup>()
        val it = retained.iterator()
        while (it.hasNext()) {
            val (key, translation) = it.next()
            if (!matches(key, translation)) continue
            translation.cancel()
            it.remove()
            conversations.add(key.conversation)
        }
        for (conversation in conversations) {
            if (retained.keys.none { it.conversation === conversation }) {
                conversation.removeOnAttachStateChangeListener(conversationListener)
            }
        }
    }

    private fun onTranslationChanged(translation: MessageTranslation) {
        sessions.values.toList().forEach {
            if (it.translation === translation) it.onTranslationChanged()
        }
    }

    private inner class Renderer(type: Class<*>) {
        private val state = type.findMethod("getCurrentState")
        private val account = type.findMethod("getAccountId")
        private val message = type.findMethod("getMessageId")
        private val runId = type.findMethod("getRunId")
        private val copy = type.findMethod("isCopyAllowed")
        private val excluded = listOf(
            "isForPreRendering", "isBodyTruncated", "isBodyNotAvailable", "isFullBodyForPrinting", "isActionableMessage"
        ).map { type.findMethod(it) }
        private val density = type.findMethod("getScreenDensity")
        private val update = type.findMethod("updateHeight", Integer.TYPE)

        private fun stateName(view: WebView) = (state.invokeUnwrapped(view) as? Enum<*>)?.name

        fun destroyed(view: WebView) = stateName(view) == "Destroyed"

        fun visible(view: WebView) = stateName(view) == "Visible"

        private fun identity(view: WebView, allowVisible: Boolean): Message? {
            when (stateName(view)) {
                "Complete" -> Unit
                "Visible" -> if (!allowVisible) return null
                else -> return null
            }
            return renderKey(view)
        }

        // The header may be tapped while the body is still loading. This key alone never
        // authorizes showing a bar. current() checks eligibility again before binding it.
        fun renderKey(view: WebView): Message? {
            return Message(
                account.invokeUnwrapped(view) ?: return null,
                message.invokeUnwrapped(view) ?: return null,
                runId.invokeUnwrapped(view) as? String ?: return null,
            )
        }

        fun copyRestricted(view: WebView): Message? {
            val key = identity(view, allowVisible = true) ?: return null
            return key.takeIf { copy.invokeUnwrapped(view) != true }
        }

        fun current(view: WebView): Message? {
            val key = identity(view, allowVisible = settings.showTranslationBarEarly) ?: return null
            if (copy.invokeUnwrapped(view) != true || excluded.any { it.invokeUnwrapped(view) != false }) return null
            return key
        }

        fun restoreHeight(view: WebView, message: Message, pixels: Int) {
            // An early session still needs cleanup when the user turns the option off.
            if (pixels > 0 && identity(view, allowVisible = true) == message) update.invokeUnwrapped(view, pixels)
        }

        fun resize(view: WebView, cssHeight: Int) {
            val scale = density.invokeUnwrapped(view) as Float
            val pixels = ceil(cssHeight * scale).toInt()
            if (pixels > 0) update.invokeUnwrapped(view, pixels)
        }
    }

    override fun install() {
        val type = loader.loadClass("com.microsoft.office.outlook.renderer.webview.MessageRenderingWebViewV2")
        renderer = Renderer(type)

        fun observe(id: String, target: Method, endReading: Boolean = false) {
            hooks.intercept("mail.translation.$id", target) { chain ->
                val result = chain.proceed()
                (chain.thisObject as? WebView)?.let { schedule(it, endReading = endReading) }
                result
            }
        }

        // Reconcile after the ViewGroup finishes attaching/detaching its children. Cached
        // messages may already be complete when attached and never fire another render event.
        with(type) {
            observe("detach", findMethod("onDetachedFromWindow"), endReading = true)
            observe("destroy", findMethod("destroy"), endReading = true)
            observe("reuse", findMethod("prepareForReuse", 1), endReading = true)
            observe("render", findMethod("render", 5))
            observe("copy", findMethod("updateCopyAllowed", 1))
            observe("preRender", findMethod("setIsForPreRendering", 1))
            observe("attach", findMethod("onAttachedToWindow"))
            observe("complete", findMethod("onRenderingComplete", 1))
            observe("ready", findMethod("onChangedToComplete", 2))
        }
        // This overload changes the state to Visible and posts Outlook's layout callbacks.
        // Queue reconciliation after them, without touching the view on the JS bridge thread.
        runCatching {
            val source = loader.loadClass("com.microsoft.office.outlook.android.emailrenderer.ui.HeightChangeSource")
            observe("renderPass", type.findMethod("onRenderingPass", Integer.TYPE, source))
        }.onFailure { logError("Early message translation unavailable", it) }
        runCatching {
            val headerType = loader.loadClass("com.acompli.acompli.ui.conversation.v3.views.MessageHeaderView")
            hooks.intercept("mail.translation.expandDetails", headerType.findMethod("onClick", View::class.java)) { chain ->
                val header = chain.thisObject as? ViewGroup
                // Outlook also expands details during some automatic binds. Only a user's
                // collapsed-to-expanded click should override language detection.
                val details = header?.run {
                    val id = context.outlookResourceId("expanded_header", "id")
                    if (id == 0) null else findViewById<View>(id)
                }
                val before = details?.visibility
                val result = chain.proceed()
                if (details != null && before != details.visibility) {
                    runCatching { onDetailsChanged(header, details.visibility == View.VISIBLE) }
                        .onFailure { logError("Unable to update message translation visibility", it) }
                }
                result
            }
        }.onFailure { logError("Message details translation shortcut unavailable", it) }
        logDebug("Installed inline message translation")
    }

    @Synchronized
    private fun onDetailsChanged(header: ViewGroup, expanded: Boolean) {
        if (stopped) return
        if (expanded && (!settings.translationEnabled || !settings.detectMessageLanguage ||
                    !settings.hideSameLanguageBar)
        ) return
        // Both Outlook message layouts put the header and body in the same vertical column.
        // Never look up the first message in the conversation or inspect recipient text.
        val column = header.parent as? LinearLayout ?: return
        for ((view, reading) in attached) {
            if (!view.isAttachedToWindow || bodyOf(view)?.parent !== column) continue
            reading.revealed = if (expanded) renderer.renderKey(view) else null
            schedule(view)
        }
    }

    @Synchronized
    fun onSettingChanged(change: TranslationChange) {
        if (stopped) return
        when (change) {
            TranslationChange.DisplayMode -> {
                val showBoth = settings.bilingual
                retained.values.forEach { it.bilingual = showBoth }
                sessions.values.toList().forEach { it.updateMode(showBoth) }
                return
            }

            is TranslationChange.Engine -> {
                // A per-message choice may differ from the default in either direction.
                // Invalidate only work that actually used the edited credentials.
                val isDefault = settings.translationProvider == change.provider
                discard { _, translation -> translation.engine.provider == change.provider }
                for (view in attached.keys.toList()) {
                    val session = sessions[view]
                    if (session == null) {
                        // The previously unconfigured default can now offer a translation bar.
                        if (isDefault) schedule(view)
                    } else if (session.provider == change.provider) {
                        remove(view)
                        reconcile(view, restoring = session)
                    }
                }
                return
            }
            // Cancel the old provider's requests before rebinding open messages.
            TranslationChange.Rebind -> {
                discard { _, _ -> true }
                sessions.keys.toList().forEach(::remove)
            }
            TranslationChange.BarTiming -> Unit
        }
        attached.keys.toList().forEach(::schedule)
    }

    @Synchronized
    private fun schedule(view: WebView, delay: Long = 0L, endReading: Boolean = false) {
        if (stopped) return
        // A fast reattach can replace the queued detach callback before it runs.
        if (endReading) attached.remove(view)
        main.removeCallbacksAndMessages(view)
        main.postDelayed({ reconcile(view) }, view, delay)
    }

    @Synchronized
    private fun reconcile(view: WebView, restoring: Session? = null) {
        if (stopped) return
        runCatching {
            val active = view.isAttachedToWindow && !renderer.destroyed(view)
            if (!active) {
                attached.remove(view)
                return remove(view)
            }
            val reading = attached.getOrPut(view) { Reading() }
            val body = if (settings.translationEnabled) bodyOf(view) else null
            val message = if (body != null) renderer.current(view) else null
            val previous = sessions[view]
            if (previous != null) {
                if (previous.reading === reading && previous.message == message && previous.body === body) {
                    previous.onRenderPass()
                    return
                }
                remove(view)
            }
            if (body == null) return
            val conversation = ancestor(body, "conversations_recycler_view")
            if (message == null) {
                if (conversation != null && retained.isNotEmpty()) {
                    renderer.copyRestricted(view)?.let {
                        val key = MailKey(conversation, it.account, it.id)
                        discard { mail, _ -> mail == key }
                    }
                }
                return
            }
            // Keep a temporary selection on this message only. If the provider was
            // cleared, return to the configured default without starting a request.
            val selected = restoring?.takeIf { it.reading === reading && it.message == message }?.provider
            val key = conversation?.let { MailKey(it, message.account, message.id) }
            val translation = key?.let(retained::get)
            val engine = translation?.engine ?: selected?.let { settings.translationEngine(it) }
            ?: settings.translationEngine() ?: return
            val session = Session(view, body, message, reading, engine, key, translation)
            sessions[view] = session
            session.bind()
        }.onFailure {
            remove(view)
            logError("Unable to bind message translation", it)
        }
    }

    // Both row_conversation_message layouts place this FrameLayout in a vertical column.
    // Keep Outlook's child indices inside the body container and the WebView parent intact.
    private fun bodyOf(view: WebView) = ancestor(view, "message_body_container")

    private fun ancestor(view: View, name: String): ViewGroup? {
        val id = view.context.outlookResourceId(name, "id")
        if (id == 0) return null
        var parent = view.parent
        while (parent is ViewGroup) {
            if (parent.id == id) return parent
            parent = parent.parent
        }
        return null
    }

    private inner class Session(
        val view: WebView,
        val body: ViewGroup,
        val message: Message,
        val reading: Reading,
        private var engine: TranslationEngine,
        private val key: MailKey?,
        translation: MessageTranslation?,
    ) {
        var translation = translation
            private set
        private val running get() = translation?.running == true
        private val failed get() = translation?.failed
        val provider get() = engine.provider
        private val script = TranslationScript()
        private val scrollAnchor = key?.let { MessageScrollAnchor(it.conversation, body) }
        private val bar by lazy(LazyThreadSafetyMode.NONE) { TranslationBar(body.context) }
        private var barState = BarState.UNBOUND

        // Header visibility and language detection are independent. A temporary reveal never
        // cancels the current sample, restarts its deadline or invalidates its result.
        private var checkingLanguage = false
        private var hideWhenCollapsed = translation?.hideWhenCollapsed ?: false
        private val detectionTimeout = Runnable { finishDetection(null, timedOut = true) }
        private val detectionRetry = Runnable { retryDetection() }
        private var retriedDetection = false
        private var sampledEarly = false
        private var detection: TranslationClient.Task? = null
        private var target = translation?.target ?: settings.translationTarget ?: TranslationLanguage.automatic(body.context)
        private val detectionTarget = target
        private var bilingual = translation?.bilingual ?: settings.bilingual
        private var pendingMode: Boolean? = null

        // Keep only the current result so changing the layout never submits mail again.
        private var translations: TranslationScript.Values? = null
        private var changed = false
        private var pendingUpdate: (() -> Unit)? = null
        private var busy = false
        private var pendingLayout = false
        private var bindRetries = 0
        private var originalHeight = 0
        private var observer: ViewTreeObserver? = null
        private var lastWidth = 0
        private var lastContentHeight = 0

        // Outlook can skip image-size notifications after Complete. Only a translated
        // message needs this check, and unchanged frames never run JavaScript.
        private val layoutListener = ViewTreeObserver.OnPreDrawListener {
            with(view) {
                if (isAttachedToWindow && (width != lastWidth || contentHeight != lastContentHeight)) {
                    rememberSize()
                    schedule(this)
                }
            }
            true
        }

        private fun rememberSize() = with(view) {
            lastWidth = width
            lastContentHeight = contentHeight
        }

        private fun watchLayout() {
            if (observer?.isAlive == true) return
            rememberSize()
            observer = view.viewTreeObserver.apply { addOnPreDrawListener(layoutListener) }
        }

        private fun stopWatchingLayout() {
            observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(layoutListener)
            observer = null
        }

        fun bind() {
            evaluate(script.bind(translation?.sources)) { result ->
                // The first visible pass may still contain a placeholder. Give the DOM two
                // short chances to settle, then rely on the next native pass or completion.
                if (result != "1" && bindRetries < 2 && (pendingLayout || renderer.visible(view))) {
                    bindRetries++
                    schedule(view, 150L * bindRetries)
                    return@evaluate
                }
                if (result != "1") return@evaluate remove(view)
                translation?.let {
                    // A cached WebView has a fresh document token, even when its mail is unchanged.
                    translations = null
                    showBar()
                    if (sessions[view] !== this) return@evaluate
                    if (it.extracting) extract(it) else onTranslationChanged()
                    return@evaluate
                }
                if (barState == BarState.UNBOUND && settings.detectMessageLanguage && settings.hideSameLanguageBar) {
                    barState = BarState.HIDDEN
                    val cached = reading.detection
                    if (cached != null && cached.message == message) {
                        applyDetection(cached.source)
                    } else {
                        sampleLanguage()
                        if (barState == BarState.HIDDEN && reading.revealed == message) showBar()
                    }
                } else {
                    showBar()
                }
            }
        }

        private fun showBar() {
            val column = body.parent as? LinearLayout
            if (column == null || column.orientation != LinearLayout.VERTICAL) return remove(view)
            val margin = body.context.dp(16)
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(margin, 0, margin, 0) }
            with(bar) {
                barState = BarState.SHOWN
                if (running || failed != null) display(engine.provider, target, translated = false)
                updateBar()
                onAction { runAction { toggle() } }
                onTarget { changeOption { openTargets() } }
                onOptions { changeOption { openOptions() } }
            }
            with(column) { addView(bar, indexOfChild(body), params) }
        }

        private fun detachBar() = with(bar) {
            dispose()
            (parent as? ViewGroup)?.removeView(this)
        }

        private fun restoreCollapsedBar(): Boolean {
            if (barState != BarState.SHOWN || !hideWhenCollapsed) return false
            // Keep Cancel and Show original accessible until the message is back to idle.
            if (reading.revealed == message || busy || running || translations != null) return false
            scrollAnchor?.capture()
            detachBar()
            barState = BarState.HIDDEN
            return true
        }

        private fun sampleLanguage() {
            checkingLanguage = true
            hideWhenCollapsed = true
            // Cover both sampling and classification. Render passes cancel jobs tagged with the view,
            // so this deadline belongs to the session and cannot be extended by image reflows.
            main.postDelayed(detectionTimeout, DETECTION_TIMEOUT_MS)
            readSample()
        }

        private fun readSample() {
            runCatching {
                sampledEarly = renderer.visible(view)
                evaluateInSession(script.sample()) { value ->
                    if (!checkingLanguage) return@evaluateInSession
                    runCatching { detectLanguage(value) }.onFailure { finishDetection(null) }
                }
            }.onFailure { finishDetection(null) }
        }

        private fun retryDetection(): Unit = synchronized(this@MailTranslationHook) {
            if (!checkingLanguage || sessions[view] !== this) return
            runCatching {
                if (!current()) return rebind()
                // An expanded header allows translation before detection finishes. Never reset
                // the script underneath an extraction, a request or a displayed translation.
                if (busy || running || translations != null) return finishDetection(null)
                if (barState == BarState.SHOWN) return readSample()
                // Outlook may have replaced the placeholder root since the first sample.
                // Re-establish the document token before sampling, while the bar is still hidden.
                evaluateInSession(script.bind()) { result ->
                    if (!checkingLanguage) return@evaluateInSession
                    if (result == "1") readSample() else finishDetection(null)
                }
            }.onFailure { finishDetection(null) }
        }

        private fun detectLanguage(value: String) {
            if (!current()) return rebind()
            val sample = JSONArray(value).opt(0) as? String
            if (sample.isNullOrBlank()) return finishDetection(null)
            val context = view.context.applicationContext
            detection = settings.translationClient.submit({
                ensureActive()
                SystemLanguageDetector.detect(context, sample)
            }) { result ->
                detection = null
                finishDetection(result.getOrNull())
            }
        }

        private fun cancelDetection() {
            checkingLanguage = false
            main.removeCallbacks(detectionTimeout)
            main.removeCallbacks(detectionRetry)
            detection?.cancel()
            detection = null
        }

        private fun finishDetection(
            source: TranslationLanguage?,
            timedOut: Boolean = false,
        ): Unit = synchronized(this@MailTranslationHook) {
            // Decide once. Never withdraw a visible bar because of a late result.
            if (!checkingLanguage || sessions[view] !== this) return
            runCatching {
                if (!current()) return rebind()
                // Retry an inconclusive sample or a non-match taken before rendering completed.
                // Keep the original timeout so a slow classifier cannot postpone the bar indefinitely.
                if (!timedOut && !retriedDetection && (source == null || (sampledEarly && source != detectionTarget))) {
                    retriedDetection = true
                    main.postDelayed(detectionRetry, DETECTION_RETRY_MS)
                    return
                }
                cancelDetection()
                if (timedOut) logDebug("Message language detection timed out, showing translation bar")
                reading.detection = Detection(message, source)
                applyDetection(source)
            }.onFailure {
                remove(view)
                logError("Unable to bind message translation", it)
            }
        }

        private fun applyDetection(source: TranslationLanguage?) {
            hideWhenCollapsed = source == detectionTarget
            translation?.hideWhenCollapsed = hideWhenCollapsed
            if (barState == BarState.SHOWN) {
                restoreCollapsedBar()
            } else if (!hideWhenCollapsed || reading.revealed == message) {
                showBar()
            }
        }

        private fun current(): Boolean = sessions[view] === this && attached[view] === reading && settings.translationEnabled &&
                view.isAttachedToWindow && bodyOf(view) === body && renderer.current(view) == message

        private fun updateBar() {
            // The initial insertion and a later error message can both increase the row height.
            scrollAnchor?.capture()
            translation?.takeIf { it.running }?.let {
                bar.loading()
                bar.progress(it.done, it.total)
                return
            }
            val error = failed ?: if (changed) TranslationFailure(R.string.translation_changed) else null
            if (error == null) bar.display(engine.provider, target, translations != null)
            else bar.failure(error, translations != null && failed != null)
        }

        fun onRenderPass() {
            if (busy) {
                pendingLayout = true
                return
            }
            when (barState) {
                BarState.UNBOUND -> return bind()
                BarState.HIDDEN -> {
                    if (reading.revealed == message) showBar()
                    return
                }

                BarState.SHOWN -> {
                    if (restoreCollapsedBar()) return
                    if (bar.parent == null) return bind()
                }
            }
            if (translations == null) return
            // A pass can replace Outlook's layout height even if every text node survived.
            updateLayout(script.refresh(renderer.visible(view)))
        }

        private fun runAction(action: () -> Unit) {
            runCatching(action).onFailure { bar.failure(TranslationClient.failure(it)) }
        }

        private fun openTargets() {
            bar.showTargets(target) { language ->
                changeOption {
                    if (language == target) return@changeOption
                    target = language
                    onSelectionChanged()
                }
            }
        }

        private fun onSelectionChanged() {
            // A provider change requires a fresh tap before sharing message text from an idle bar.
            // Discard the old plan before looking up cached paragraphs for the new engine and target.
            if (translations != null || failed != null) {
                forgetTranslation()
                startTranslation()
            } else resetTranslation()
        }

        private fun resetTranslation() {
            forgetTranslation()
            changed = false
            if (translations == null) {
                // A failed request may have no preview. Refresh the selection even in that case.
                updateBar()
                restoreCollapsedBar()
            } else {
                display(null) { restoreCollapsedBar() }
            }
        }

        private fun openOptions() {
            bar.showOptions(
                engine.provider, bilingual,
                configured = { settings.translationEngine(it) != null },
                selectEngine = { provider ->
                    changeOption {
                        if (provider == engine.provider) return@changeOption
                        engine = settings.translationEngine(provider) ?: return@changeOption
                        onSelectionChanged()
                    }
                },
                selectMode = { showBoth -> changeOption { updateMode(showBoth) } },
                showOriginal = if (translations != null && (failed != null || changed)) {
                    { changeOption { resetTranslation() } }
                } else null,
                openSettings = { openTranslationSettings(bar) },
            )
        }

        fun updateMode(showBoth: Boolean) {
            // Finish any in-flight WebView update before applying the latest layout preference.
            translation?.bilingual = showBoth
            if (busy) {
                pendingMode = showBoth
                return
            }
            if (showBoth == bilingual) return
            bilingual = showBoth
            translations?.let { texts -> runAction { display(texts) } }
        }

        private fun changeOption(change: () -> Unit) {
            runAction {
                if (!busy && !running && current()) change()
            }
        }

        private fun toggle() {
            if (running) {
                forgetTranslation()
                applyWhenReady { resetTranslation() }
                return
            }
            if (busy) return
            if (!current()) {
                schedule(view)
                return
            }
            if (translations != null && failed == null && !changed) resetTranslation()
            else startTranslation()
        }

        private fun startTranslation() {
            val cache = if (settings.cacheTranslations) {
                TranslationCache(view.context.applicationContext, message.account, engine, target)
            } else null
            val job = MessageTranslation(
                engine, target, bilingual, hideWhenCollapsed && !checkingLanguage, cache, translation?.work,
            )
            translation = job
            if (key != null) remember(key, job)
            changed = false
            with(bar) {
                display(engine.provider, target, translated = false)
                loading()
            }
            // Measure the restored body before retrying, even if the new extraction fails.
            if (translations == null) extract(job)
            else display(null) { if (translation === job) extract(job) }
        }

        private fun extract(job: MessageTranslation) {
            fun submit(value: String) {
                job.submit(value, settings.translationClient, main, this@MailTranslationHook::onTranslationChanged)
            }

            evaluate(script.extract(), inactive = { value ->
                // Scrolling can detach the row between the tap and the extraction callback.
                // Only accept the original, still-copyable document. A replacement binding
                // takes over an unfinished extraction if Outlook already reused the WebView.
                if (key != null && retained[key] === job && job.extracting &&
                    !view.isAttachedToWindow && settings.translationEnabled &&
                    value.startsWith('[') && renderer.current(view) == message &&
                    sessions.values.none { it !== this && it.translation === job }
                ) submit(value)
            }) { value ->
                if (translation !== job) return@evaluate
                if (value == "-1") return@evaluate rebind()
                submit(value)
            }
        }

        private fun forgetTranslation() {
            val job = translation ?: return
            translation = null
            if (key == null) job.cancel() else discard { _, item -> item === job }
        }

        // Corrections bypass preview throttling. A later correction, final result or cancellation
        // supersedes the queued snapshot if WebView is still applying the previous one.
        private fun applyWhenReady(update: () -> Unit) {
            if (busy) pendingUpdate = update else update()
        }

        fun onTranslationChanged() {
            if (barState != BarState.SHOWN) return
            // A preview may still be measuring in WebView when the last response arrives.
            applyWhenReady {
                val job = translation ?: return@applyWhenReady
                runAction {
                    if (!current()) return@runAction schedule(view)
                    val values = job.values
                    when {
                        values !== translations && values != null -> display(values)
                        // A failed stream can leave only unconfirmed preview rows.
                        values == null && translations != null -> display(null) { restoreCollapsedBar() }
                        running -> bar.progress(job.done, job.total)
                        !restoreCollapsedBar() -> updateBar()
                    }
                }
            }
        }

        private fun rebind() {
            remove(view)
            schedule(view)
        }

        private fun display(texts: TranslationScript.Values?, after: () -> Unit = {}) {
            if (texts != null && translations == null && originalHeight == 0) {
                originalHeight = with(view) { layoutParams?.height?.takeIf { it > 0 } ?: height }
            }
            updateLayout(script.display(texts, target, bilingual, renderer.visible(view))) {
                translations = texts
                updateBar()
                if (texts == null) {
                    stopWatchingLayout()
                    originalHeight = 0
                } else {
                    watchLayout()
                }
                after()
            }
        }

        private fun updateLayout(source: String, applied: () -> Unit = {}) {
            evaluate(source) { result ->
                if (result == "-1") return@evaluate rebind()
                val layout = JSONArray(result)
                val height = layout.getInt(0)
                // Rebinding immediately would repaint the same retained result in a zero-size row.
                if (height <= 0) return@evaluate remove(view)
                val wasChanged = changed
                changed = layout.getBoolean(1)
                // Images may have loaded since the original height was recorded.
                scrollAnchor?.capture()
                renderer.resize(view, height)
                if (wasChanged != changed) updateBar()
                applied()
            }
        }

        private fun evaluate(source: String, inactive: ((String) -> Unit)? = null, done: (String) -> Unit) {
            busy = true
            try {
                evaluateJavascript(source) { result ->
                    busy = false
                    runCatching {
                        if (current()) {
                            done(result)
                            if (!busy && sessions[view] === this) {
                                pendingUpdate?.let {
                                    pendingUpdate = null
                                    it()
                                }
                            }
                            if (!busy && sessions[view] === this) {
                                pendingMode?.let {
                                    pendingMode = null
                                    updateMode(it)
                                }
                            }
                            if (pendingLayout && sessions[view] === this && !busy) {
                                pendingLayout = false
                                onRenderPass()
                            }
                        } else {
                            if (sessions[view] === this) schedule(view)
                            inactive?.invoke(result)
                        }
                    }.onFailure {
                        if (sessions[view] === this) remove(view)
                        logError("Unable to update message translation")
                    }
                }
            } catch (error: Throwable) {
                busy = false
                throw error
            }
        }

        private fun evaluateInSession(source: String, done: (String) -> Unit) {
            evaluateJavascript(source) { if (sessions[view] === this) done(it) }
        }

        private fun evaluateJavascript(source: String, done: (String) -> Unit) {
            callbacks++
            try {
                view.evaluateJavascript(source) { result ->
                    synchronized(this@MailTranslationHook) {
                        callbacks--
                        done(result.orEmpty())
                    }
                }
            } catch (error: Throwable) {
                callbacks--
                throw error
            }
        }

        fun close() {
            scrollAnchor?.clear()
            stopWatchingLayout()
            cancelDetection()
            // Only the conversation owns an off-screen translation. Other layouts stay view-scoped.
            if (key == null) forgetTranslation()
            pendingUpdate = null
            translations = null
            if (barState == BarState.SHOWN) detachBar()
            if (renderer.destroyed(view)) return
            view.evaluateJavascript(script.release(), null)
            renderer.restoreHeight(view, message, originalHeight)
        }
    }

    private fun remove(view: WebView) {
        val session = sessions.remove(view) ?: return
        runCatching { session.close() }.onFailure { logError("Unable to release message translation") }
    }

    // The bar and WebView callbacks hold this class loader until the message leaves the screen.
    @Synchronized
    fun stopIfIdle(stopOthers: () -> Boolean): Boolean {
        if (sessions.isNotEmpty() || retained.isNotEmpty() || callbacks != 0) return false
        if (!settings.translationClient.stopIfIdle(stopOthers)) return false
        stopped = true
        main.removeCallbacksAndMessages(null)
        return true
    }

    private companion object {
        // The first classification can include system service startup and lazy ICU initialization.
        const val DETECTION_TIMEOUT_MS = 1_200L
        const val DETECTION_RETRY_MS = 150L
    }
}
