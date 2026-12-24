package io.github.buffcow.betteroutlook.hook.translation.web

import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Keeps original nodes in the Outlook document. Returns plain text only on demand and checks
 * the render token and node contents again before applying an asynchronous response.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/23 15:14</p>
 */
internal class TranslationScript {
    private val token = UUID.randomUUID().toString()

    // Outlook 5.2648.2 renders the sanitized body into this element. Never fall back
    // to document.body, which also contains Outlook controls and embedded cards.
    private fun script(body: String) = """
        (() => {
            const root = document.querySelector('.ms-outlook-html-content-root');
            const key = Symbol.for('io.github.buffcow.betteroutlook.translation');
            const token = '$token';
            const state = document[key];
            $body
        })()
    """.trimIndent()

    fun bind() = script(
        """
        if (state) {
            state.restore();
            delete document[key];
        }
        if (!root) return -1;
        if (!root.textContent.trim()) return 0;
        document[key] = {
            token, root, edits: [], layers: [], paint: null, unguard: null, painted: false,
            clearDisplay() {
                this.painted = false;
                // A bilingual layer may itself be the last child of the root.
                for (const layer of this.layers) layer.remove();
                this.layers.length = 0;
                for (const edit of this.edits) {
                    const [node, original, replacement, wrapper] = edit;
                    if (wrapper?.parentNode) wrapper.replaceWith(...wrapper.childNodes);
                    if (node.data === replacement && (this.root.contains(node) || node.isConnected)) node.data = original;
                    edit.length = 2;
                }
            },
            restore() {
                if (this.unguard) this.unguard();
                this.clearDisplay();
                this.edits.length = 0;
                this.paint = null;
                this.collect = null;
            },
            measure(root) {
                // Mirror the renderer's bottom anchor and CSS-pixel measurement after reflow.
                const rect = root.getBoundingClientRect();
                const anchor = document.getElementById('ms-outlook-bottom-anchor');
                const bottom = Math.max(rect.top + Math.max(rect.height, root.scrollHeight),
                    anchor ? anchor.getBoundingClientRect().bottom : 0);
                const padding = parseFloat(getComputedStyle(document.body).paddingBottom) || 0;
                return Math.ceil(Math.max(document.documentElement.offsetHeight, bottom + scrollY + padding));
            }
        };
        return 1;
    """
    )

    fun release() = script(
        """
        if (state && state.token === token) {
            state.restore();
            delete document[key];
        }
    """
    )

    // Read only the original body. Sampling must never restore or replace a user's translation.
    fun sample() = script(
        """
        $CHECK_DOCUMENT
        if (root !== state.root || state.painted) return -1;
        $MESSAGE_TEXT
        const limit = 1500;
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        let sample = '';
        let visited = 0;
        let node;
        while (sample.length < limit && visited++ < 2048 && (node = walker.nextNode())) {
            const text = node.data.slice(0, limit).trim();
            if (!translatable(node, text) || node.parentElement.closest('.gmail_signature,#Signature')) continue;
            const part = text.replace(/(?:https?:\/\/|mailto:)\S+|(?:^|\s)[^\s@]+@\S+/gi, ' ')
                .replace(/\s+/g, ' ').trim();
            if (!part) continue;
            if (sample) sample += ' ';
            sample += part.slice(0, limit - sample.length);
        }
        return [sample.replace(/[\uD800-\uDBFF]$/, '').trim()];
    """
    )

    fun extract() = script(
        """
        $CHECK_DOCUMENT
        if (root !== state.root) return -1;
        state.restore();
        $MESSAGE_TEXT
        state.collect = root => {
            const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
            const nodes = [];
            let size = 0;
            let node;
            while ((node = walker.nextNode())) {
                const original = node.data;
                const text = original.trim();
                if (!translatable(node, text)) continue;
                size += text.length;
                if (size > 40000 || nodes.length >= 512 || text.length > 6000) return null;
                nodes.push([node, original]);
            }
            return nodes;
        };
        const edits = state.collect(root);
        if (!edits) return -2;
        state.edits = edits;
        return edits.map(([, original]) => original.trim());
    """
    )

    // Only serialized JSON strings enter the script. No HTML parsing, link rewrites or JS interface.
    fun display(translations: List<String>?, target: TranslationLanguage, bilingual: Boolean, early: Boolean) = script(
        """
        $CHECK_DOCUMENT
        const values = ${translations?.let { JSONArray(it).toString() } ?: "null"};
        if (values === null) {
            state.restore();
            state.root = root;
            return state.measure(root);
        }
        $VISIBLE_TEXT
        const translationSpan = () => {
            const span = document.createElement('span');
            span.lang = ${JSONObject.quote(target.tag)};
            span.dir = 'auto';
            return span;
        };
        state.paint = root => {
            state.clearDisplay();
            // If Outlook rebuilt the DOM, only reuse a result for the same ordered source text.
            const edits = state.collect(root);
            if (!edits || edits.length !== values.length || edits.length !== state.edits.length ||
                edits.some(([, s], i) => s.trim() !== state.edits[i][1].trim())) return false;
            state.edits = edits;
            state.root = root;
            if ($bilingual) {
                $BILINGUAL
            } else {
                state.edits.forEach((edit, index) => {
                    const [node, original] = edit;
                    // Keep language and direction local to the translation, even inside a link.
                    const wrapper = translationSpan();
                    node.replaceWith(wrapper);
                    wrapper.appendChild(node);
                    edit[3] = wrapper;
                    edit[2] = original.replace(original.trim(), () => values[index]);
                    node.data = edit[2];
                });
            }
            state.painted = true;
            return true;
        };
        if (!state.paint(root)) return -1;
        if ($early && !state.unguard) {
            $ORIGINAL_SNAPSHOT
        }
        return state.measure(root);
    """)

    fun refresh(early: Boolean) = script(
        """
        $CHECK_DOCUMENT
        if (!state.paint) return -1;
        if (!$early && state.unguard) state.unguard();
        // Ordinary image reflow only needs a measurement. Leave intact bilingual layers alone.
        const intact = state.painted && root === state.root &&
            state.edits.every(([node, original, replacement, wrapper]) =>
                (!wrapper || node.parentNode === wrapper) &&
                root.contains(node) && node.data === (replacement ?? original)) &&
            state.layers.every(layer => root.contains(layer));
        if (!intact && !state.paint(root)) return -1;
        return state.measure(root);
    """)

    private companion object {
        const val CHECK_DOCUMENT = """
            if (!root || !state || state.token !== token) return -1;
        """

        const val ORIGINAL_SNAPSHOT = """
            // Outlook 5.2648.2 reads the final height and HTML synchronously. Let it measure
            // the original once, then restore the current translation before the next frame.
            const api = window.htmlApi;
            const request = api?.requestRenderingResult;
            if (typeof request === 'function') {
                const snapshot = function(...args) {
                    if (api.requestRenderingResult !== snapshot || !state.unguard) return request.apply(this, args);
                    state.unguard();
                    state.clearDisplay();
                    try {
                        return request.apply(this, args);
                    } finally {
                        if (state.paint) state.paint(state.root);
                    }
                };
                api.requestRenderingResult = snapshot;
                state.unguard = () => {
                    if (api.requestRenderingResult === snapshot) api.requestRenderingResult = request;
                    state.unguard = null;
                };
            }
        """

        const val VISIBLE_TEXT = """
            const visible = node => {
                const parent = node.parentElement;
                if (!parent || parent.closest('style,script,noscript,template,svg,code,pre,textarea,select,' +
                    'button,blockquote,.gmail_quote,#divRplyFwdMsg,[hidden],[aria-hidden="true"],[contenteditable]')) return false;
                if (!parent.getClientRects().length || getComputedStyle(parent).visibility !== 'visible') return false;
                return !parent.checkVisibility || parent.checkVisibility({checkOpacity:true, checkVisibilityCSS:true});
            };
        """

        const val MESSAGE_TEXT = """
            $VISIBLE_TEXT
            const translatable = (node, text) =>
                /\p{L}/u.test(text) && !/^(?:https?:\/\/|mailto:|[^\s@]+@)/i.test(text) && visible(node);
        """

        const val BILINGUAL = """
            // Group inline fragments and links on one line. Keep local punctuation, numbers
            // and URLs in the translated line without adding them to the network payload.
            const blocks = 'p,div,li,td,th,h1,h2,h3,h4,h5,h6,section,article,header,footer,dt,dd,figcaption';
            const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
            const replacements = new Map(state.edits.map(([node], i) => [node, values[i]]));
            const groups = [];
            let group = null;
            let node;
            while ((node = walker.nextNode())) {
                if (node.nodeType === Node.ELEMENT_NODE) {
                    if (node.matches(blocks + ',br,hr')) group = null;
                    continue;
                }
                if (!node.data || !visible(node)) continue;
                const nearest = node.parentElement.closest(blocks);
                const block = nearest && root.contains(nearest) ? nearest : root;
                if (!group || group.block !== block) {
                    group = {block, parts: [], translated: false};
                }
                if (replacements.has(node)) {
                    if (!group.translated) groups.push(group);
                    group.translated = true;
                    group.parts.push(node.data.replace(node.data.trim(), () => replacements.get(node)));
                } else {
                    group.parts.push(node.data);
                }
                if (node.data.trim()) group.anchor = node;
            }
            // Insert only after traversal so the walker never visits our own output.
            // Several fragments may share a link. Insert from the end to preserve their order.
            for (const line of groups.reverse()) {
                let anchor = line.anchor;
                while (anchor.parentElement !== line.block && !anchor.parentElement.querySelector('br,hr')) {
                    anchor = anchor.parentElement;
                }
                const link = anchor.parentElement.closest('a');
                if (link && link !== root && root.contains(link)) anchor = link;
                if (anchor.nextSibling && anchor.nextSibling.nodeName === 'BR') anchor = anchor.nextSibling;
                const layer = translationSpan();
                layer.textContent = line.parts.join('').trim();
                layer.style.cssText = 'display:block;margin:4px 0 8px;padding-inline-start:8px;' +
                    'border-inline-start:2px solid #479ef5;color:inherit;line-height:1.5;white-space:normal;overflow-wrap:anywhere';
                state.layers.push(layer);
                anchor.parentNode.insertBefore(layer, anchor.nextSibling);
            }
        """
    }
}
