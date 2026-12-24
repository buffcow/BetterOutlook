package io.github.buffcow.betteroutlook.hook.translation.web

import org.json.JSONArray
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
            if (!root) return -1;
            const key = Symbol.for('io.github.buffcow.betteroutlook.translation');
            const token = '$token';
            const state = root[key];
            $body
        })()
    """.trimIndent()

    fun bind() = script(
        """
        if (state) state.restore();
        if (!root.textContent.trim()) return 0;
        root[key] = {
            token, first: root.firstChild, last: root.lastChild, edits: [], layers: [],
            clearDisplay() {
                for (const layer of this.layers) layer.remove();
                this.layers.length = 0;
                for (const edit of this.edits) {
                    const [node, original, replacement] = edit;
                    if (root.contains(node) && node.data === replacement) node.data = original;
                    edit.length = 2;
                }
            },
            restore() {
                this.clearDisplay();
                this.edits.length = 0;
            }
        };
        return 1;
    """
    )

    fun release() = script(
        """
        if (state && state.token === token) {
            state.restore();
            delete root[key];
        }
    """
    )

    fun extract() = script(
        """
        $CHECK_DOCUMENT
        state.edits.length = 0;
        $VISIBLE_TEXT
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        const texts = [];
        const nodes = [];
        let size = 0;
        let node;
        while ((node = walker.nextNode())) {
            const original = node.data;
            const text = original.trim();
            if (!/\p{L}/u.test(text) || /^(?:https?:\/\/|mailto:|[^\s@]+@)/i.test(text)) continue;
            if (!visible(node)) continue;
            size += text.length;
            if (size > 40000 || texts.length >= 512 || text.length > 6000) return -2;
            nodes.push([node, original]);
            texts.push(text);
        }
        state.edits = nodes;
        return texts;
    """
    )

    // Only serialized JSON strings enter the script. No HTML parsing, link rewrites or JS interface.
    fun display(translations: List<String>?, bilingual: Boolean) = script(
        """
        $CHECK_DOCUMENT
        const values = ${translations?.let { JSONArray(it).toString() } ?: "null"};
        if (values === null) {
            state.edits.length = 0;
        } else {
            $VISIBLE_TEXT
            if (values.length !== state.edits.length || state.edits.some(([node, original]) =>
                !root.contains(node) || node.data !== original || !visible(node))) return -1;
            if ($bilingual) {
                $BILINGUAL
            } else {
                state.edits.forEach((edit, index) => {
                    const [node, original] = edit;
                    edit[2] = original.replace(original.trim(), () => values[index]);
                    node.data = edit[2];
                });
            }
        }
        // Mirror the renderer's bottom anchor and CSS-pixel measurement after reflow.
        const rect = root.getBoundingClientRect();
        const anchor = document.getElementById('ms-outlook-bottom-anchor');
        const bottom = Math.max(rect.top + Math.max(rect.height, root.scrollHeight),
            anchor ? anchor.getBoundingClientRect().bottom : 0);
        const padding = parseFloat(getComputedStyle(document.body).paddingBottom) || 0;
        return Math.ceil(Math.max(document.documentElement.offsetHeight, bottom + scrollY + padding));
    """)

    private companion object {
        const val CHECK_DOCUMENT = """
            if (!state || state.token !== token) return -1;
            // A bilingual layer may itself be the last child of the root.
            state.clearDisplay();
            if (root.firstChild !== state.first || root.lastChild !== state.last) return -1;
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
                const layer = document.createElement('span');
                layer.lang = 'zh-Hans';
                layer.dir = 'auto';
                layer.textContent = line.parts.join('').trim();
                layer.style.cssText = 'display:block;margin:4px 0 8px;padding-inline-start:8px;' +
                    'border-inline-start:2px solid #479ef5;color:inherit;line-height:1.5;white-space:normal;overflow-wrap:anywhere';
                state.layers.push(layer);
                anchor.parentNode.insertBefore(layer, anchor.nextSibling);
            }
        """
    }
}
