/**
 * Resolves user-supplied HTTPS translation endpoints while preserving reverse proxy path prefixes.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/28 16:34</p>
 */
package io.github.buffcow.betteroutlook.hook.translation.network

import io.github.buffcow.betteroutlook.R
import java.net.URI
import java.net.URL

/** Accepts a server root, a base path or a complete API path. Only the engine supplies query parameters. */
internal fun translationEndpoint(address: String, apiPath: String, rootPath: String = apiPath): URL = runCatching {
    with(URI(address)) {
        require(scheme.equals("https", true) && !host.isNullOrEmpty() && rawUserInfo == null)
        require(rawQuery == null && rawFragment == null && (port == -1 || port in 1..65535))
        val base = address.trimEnd('/')
        val suffix = when {
            rawPath.isNullOrBlank() || rawPath == "/" -> rootPath
            base.endsWith(apiPath) -> ""
            else -> apiPath
        }
        URL(base + suffix)
    }
}.getOrElse {
    throw TranslationFailure(R.string.translation_error_url)
}
