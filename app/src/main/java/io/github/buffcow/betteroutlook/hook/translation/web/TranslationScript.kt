package io.github.buffcow.betteroutlook.hook.translation.web

import io.github.buffcow.betteroutlook.BuildConfig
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
            const key = Symbol.for('${BuildConfig.APPLICATION_ID}.translation');
            const token = '$token';
            let state = document[key];
            $body
        })()
    """.trimIndent()

    fun bind(sources: String? = null) = script(
        """
        if (state) {
            state.restore();
            delete document[key];
        }
        if (!root) return -1;
        if (!root.textContent.trim()) return 0;
        state = document[key] = {
            token, root, edits: [], layers: [], sources: [], paint: null, unguard: null, painted: false,
            observer: null, frame: 0, changed: false, pending: [], bilingual: null, rows: [],
            clearDisplay() {
                this.observer?.disconnect();
                cancelAnimationFrame(this.frame);
                this.frame = 0;
                this.pending.length = 0;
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
                this.sources.length = 0;
                this.rows = [];
                this.observer = null;
                this.changed = false;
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
        ${sources?.let(::restoreSources).orEmpty()}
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
            if (!translatable(node, text) || node.parentElement.closest(
                '.gmail_signature,#Signature,blockquote,.gmail_quote,#divRplyFwdMsg')) continue;
            const part = text.replace(/(?:https?:\/\/|mailto:)\S+|(?:^|\s)[^\s@]+@\S+/gi, ' ')
                .replace(/\s+/g, ' ').trim();
            if (!part) continue;
            if (sample) sample += ' ';
            sample += part.slice(0, limit - sample.length);
        }
        return [sample.replace(/[\uD800-\uDBFF]$/, '').trim()];
    """
    )

    // A recycled row has new nodes, possibly in a different order. Index the saved rows by
    // their original paragraphs and let paint() match the current document by text.
    private fun restoreSources(sources: String) = """
        ${collector()}
        state.sources = JSON.parse(${JSONObject.quote(sources)}).map(row => JSON.stringify(row));
    """

    fun extract() = script(
        """
        $CHECK_DOCUMENT
        if (root !== state.root) return -1;
        state.restore();
        ${collector()}
        const groups = state.collect(root);
        if (!groups) return -2;
        state.sources = groups.map(group => JSON.stringify(group.texts));
        return groups.map(group => group.texts);
    """
    )

    private fun collector() = """
        $MESSAGE_TEXT
        // Group inline fragments and links on one line. Keep local punctuation, numbers
        // and URLs in the translated line without adding them to the network payload.
        const blocks = 'p,div,li,td,th,h1,h2,h3,h4,h5,h6,section,article,header,footer,dt,dd,figcaption,' +
            'blockquote,pre,button,caption,summary,address,aside,main';
        state.collect = (root, partial = false) => {
            const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
            const groups = [];
            let group = null;
            let size = 0;
            let count = 0;
            let node;
            while ((node = walker.nextNode())) {
                if (node.nodeType === Node.ELEMENT_NODE) {
                    if (node.matches(blocks + ',br,hr,table,img,code')) group = null;
                    continue;
                }
                const original = node.data;
                if (!original || !visible(node)) continue;
                const nearest = node.parentElement.closest(blocks);
                const block = nearest && root.contains(nearest) ? nearest : root;
                if (!group || group.block !== block) group = {block, parts: [], texts: []};
                const text = content(original);
                if (/\p{L}/u.test(text)) {
                    size += text.length;
                    if (size > 100000 || ++count > 2048) {
                        if (!partial) return null;
                        // A reply expanded during translation. Keep only complete, bounded groups.
                        if (group.texts.length) groups.pop();
                        state.changed = true;
                        break;
                    }
                    if (!group.texts.length) groups.push(group);
                    group.parts.push([node, original, group.texts.length, text]);
                    group.texts.push(text);
                } else {
                    group.parts.push([node, original, -1]);
                }
                if (original.trim()) group.anchor = node;
            }
            return groups;
        };
    """

    // Only serialized JSON strings enter the script. No HTML parsing, link rewrites or JS interface.
    class Values(rows: List<List<String>?>) {
        // Serialize on the translation worker once, including null slots for incomplete paragraphs.
        val json = JSONArray(rows).toString()
    }

    fun display(translations: Values?, target: TranslationLanguage, bilingual: Boolean, early: Boolean) = script(
        """
        $CHECK_DOCUMENT
        const values = ${translations?.json ?: "null"};
        if (values === null) {
            state.restore();
            state.root = root;
            return [state.measure(root), false];
        }
        const translationSpan = () => {
            const span = document.createElement('span');
            span.lang = ${JSONObject.quote(target.tag)};
            span.dir = 'auto';
            return span;
        };
        const bySource = new Map();
        state.sources.forEach((key, index) => bySource.set(key, values[index]));
        // Previews only add results. Keep earlier wrappers and layers in place while the
        // document is untouched. A mutation, a new root or a mode change needs a fresh match.
        // A rejected stream or a retry may replace provisional rows. Repaint in that case.
        const append = state.painted && root === state.root && state.bilingual === $bilingual &&
            !state.frame && !state.observer?.takeRecords().length &&
            state.rows.every((row, i) => !row || (values[i]?.length === row.length &&
                row.every((value, j) => values[i][j] === value)));
        state.rows = values;
        state.observer?.disconnect();
        state.observer = new MutationObserver(() => {
            cancelAnimationFrame(state.frame);
            state.frame = requestAnimationFrame(() => {
                if (document[key] === state && state.painted && state.root.isConnected) state.paint(state.root);
            });
        });
        state.paint = (root, incremental = false) => {
            let groups;
            if (incremental) {
                state.observer.disconnect();
                groups = state.pending;
            } else {
                state.clearDisplay();
                state.edits = [];
                state.root = root;
                state.changed = false;
                // If Outlook rebuilt the DOM, only reuse a result for the same ordered source text.
                groups = state.collect(root, true);
            }
            state.pending = [];
            state.bilingual = $bilingual;
            const edits = [];
            const lines = [];
            for (const group of groups) {
                const source = JSON.stringify(group.texts);
                if (!bySource.has(source)) {
                    state.changed = true;
                    continue;
                }
                const row = bySource.get(source);
                if (!row) {
                    state.pending.push(group);
                    continue;
                }
                if (row.length !== group.texts.length) return false;
                const parts = [];
                for (const [node, original, index, text] of group.parts) {
                    if (index < 0) {
                        parts.push(original);
                        continue;
                    }
                    const start = original.lastIndexOf(text);
                    const replacement = original.slice(0, start) + row[index] + original.slice(start + text.length);
                    edits.push([node, original, replacement]);
                    parts.push(replacement);
                }
                lines.push({block: group.block, anchor: group.anchor, parts});
            }
            state.edits.push(...edits);
            if ($bilingual) {
                for (const edit of edits) edit.length = 2;
                $BILINGUAL
            } else {
                edits.forEach(edit => {
                    const [node] = edit;
                    // Keep language and direction local to the translation, even inside a link.
                    const wrapper = translationSpan();
                    wrapper.style.overflowWrap = 'anywhere';
                    node.replaceWith(wrapper);
                    wrapper.appendChild(node);
                    edit[3] = wrapper;
                    node.data = edit[2];
                });
            }
            state.painted = true;
            state.observer.observe(root, {subtree:true, childList:true, characterData:true,
                attributes:true, attributeFilter:['hidden','aria-hidden','open','class','style']});
            return true;
        };
        if (!state.paint(root, append)) return -1;
        if ($early && !state.unguard) {
            $ORIGINAL_SNAPSHOT
        }
        return [state.measure(root), state.changed];
    """)

    fun refresh(early: Boolean) = script(
        """
        $CHECK_DOCUMENT
        if (!state.paint) return -1;
        if (!$early && state.unguard) state.unguard();
        // Ordinary image reflow only needs a measurement. Leave intact bilingual layers alone.
        const intact = state.painted && !state.frame && root === state.root &&
            state.edits.every(([node, original, replacement, wrapper]) =>
                (!wrapper || node.parentNode === wrapper) &&
                root.contains(node) && node.data === (replacement ?? original)) &&
            state.layers.every(layer => root.contains(layer));
        if (!intact && !state.paint(root)) return -1;
        return [state.measure(root), state.changed];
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
                if (!parent || parent.isContentEditable || parent.closest(
                    'style,script,noscript,template,svg,code,kbd,samp,textarea,select,pre[class*="language-"],' +
                    '[hidden],[aria-hidden="true"],[translate="no"],.notranslate')) return false;
                if (!parent.getClientRects().length || getComputedStyle(parent).visibility !== 'visible') return false;
                return !parent.checkVisibility || parent.checkVisibility({checkOpacity:true, checkVisibilityCSS:true});
            };
        """

        const val MESSAGE_TEXT = """
            $VISIBLE_TEXT
            const content = raw => raw.trim().replace(/^(?:(?:https?:\/\/|mailto:)\S+|[^\s@]+@\S+)(?:\s+|$)/i, '');
            const translatable = (node, text) => /\p{L}/u.test(content(text)) && visible(node);
        """

        const val BILINGUAL = """
            // Insert only after traversal so the walker never visits our own output.
            // Several fragments may share a link. Insert from the end to preserve their order.
            for (const line of lines.reverse()) {
                let anchor = line.anchor;
                while (anchor.parentElement !== line.block && !anchor.parentElement.querySelector('br,hr')) {
                    anchor = anchor.parentElement;
                }
                const link = anchor.parentElement.closest('a');
                if (link && link !== root && line.block.contains(link)) anchor = link;
                if (line.block.matches('button') && line.block !== root) anchor = line.block;
                if (anchor.nextSibling && anchor.nextSibling.nodeName === 'BR') anchor = anchor.nextSibling;
                const layer = translationSpan();
                layer.textContent = line.parts.join('').trim();
                layer.style.cssText = 'display:block;margin:4px 0 8px;padding-inline-start:8px;' +
                    'border-inline-start:2px solid #479ef5;color:inherit;line-height:1.5;overflow-wrap:anywhere';
                layer.style.whiteSpace = line.block.closest('pre') ? 'pre-wrap' : 'normal';
                state.layers.push(layer);
                anchor.parentNode.insertBefore(layer, anchor.nextSibling);
            }
        """
    }
}
