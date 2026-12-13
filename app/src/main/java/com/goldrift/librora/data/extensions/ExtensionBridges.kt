package com.goldrift.librora.data.extensions

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.JsObject
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.goldrift.librora.core.network.HttpRefusalReason
import com.goldrift.librora.core.network.HttpRequest
import com.goldrift.librora.core.network.HttpResult
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.UrlRefusalReason
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.sources.zlibrary.DiamWallSolver
import java.security.MessageDigest
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

internal class ElementRegistry {
    private val elements = LinkedHashMap<Int, Element>()
    private var nextId = 1

    @Synchronized
    fun put(element: Element): Int {
        val id = nextId++
        elements[id] = element
        return id
    }

    @Synchronized
    fun get(handle: Any?): Element {
        val id = handleId(handle)
        return elements[id] ?: throw IllegalArgumentException("unknown handle")
    }

    @Synchronized
    fun clear() {
        elements.clear()
    }

    private fun handleId(handle: Any?): Int {
        val number = handle as? Number ?: throw IllegalArgumentException("unknown handle")
        val asDouble = number.toDouble()
        if (asDouble % 1.0 != 0.0) throw IllegalArgumentException("unknown handle")
        return number.toInt()
    }
}

internal fun installBridgeFunctions(
    quickJs: QuickJs,
    context: JsExtensionContext,
    client: SourceHttpClient,
    logger: (String) -> Unit,
    handles: ElementRegistry,
) {
    val manifest = context.manifest
    val manifestHosts = manifest.hosts.map { it.lowercase(Locale.ROOT) }.toSet()

    quickJs.asyncFunction("fetch") { args ->
        toJsValue(fetchBridge(args, context, client, manifestHosts, textOnly = false))
    }
    quickJs.asyncFunction("fetchText") { args ->
        toJsValue(fetchBridge(args, context, client, manifestHosts, textOnly = true))
    }
    quickJs.function("parseHtml") { args ->
        val html = args.stringArg(0) ?: throw IllegalArgumentException("parseHtml requires a string")
        handles.put(Jsoup.parse(html))
    }
    quickJs.function("queryAll") { args ->
        val element = handles.get(args.getOrNull(0))
        val selector = args.stringArg(1) ?: throw IllegalArgumentException("queryAll requires a selector string")
        element.select(selector).map { handles.put(it) }
    }
    quickJs.function("text") { args ->
        handles.get(args.getOrNull(0)).text()
    }
    quickJs.function("attr") { args ->
        val element = handles.get(args.getOrNull(0))
        val name = args.stringArg(1) ?: throw IllegalArgumentException("attr requires a name string")
        element.attr(name).ifEmpty { null }
    }
    quickJs.function("html") { args ->
        handles.get(args.getOrNull(0)).outerHtml()
    }
    quickJs.function("cryptoSha1Hex") { args ->
        val value = args.stringArg(0) ?: throw IllegalArgumentException("cryptoSha1Hex requires a string")
        val digest = MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
        digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
    quickJs.function("powSha1Solve") { args ->
        val seed = args.stringArg(0)
        val index = args.intArg(1)
        val expectedHex = args.stringArg(2)
        val maxTries = args.intArg(3)
        if (seed == null || index == null || expectedHex == null || maxTries == null || maxTries < 0) {
            null
        } else {
            DiamWallSolver().solvePow(seed, index, expectedHex, maxTries)?.let { answer ->
                toJsValue(mapOf<String, Any?>("counter" to answer.answer, "seconds" to answer.elapsedSeconds))
            }
        }
    }
    quickJs.function("applyCookies") { args ->
        val host = args.stringArg(0)?.lowercase(Locale.ROOT)
        val values = args.mapArg(1)
        if (host == null || host !in manifestHosts ||
            ExtensionCapability.CHALLENGE_POW_SHA1 !in manifest.capabilities ||
            values == null || values.isEmpty() || values.values.any { it !is String }
        ) {
            false
        } else {
            context.cookieJar.put(manifest.id, host, values.mapValues { it.value as String })
            true
        }
    }
    quickJs.function("log") { args ->
        logger(Redactor.redactText(args.firstOrNull()?.toString().orEmpty()))
        null
    }
}

private suspend fun fetchBridge(
    args: Array<Any?>,
    context: JsExtensionContext,
    client: SourceHttpClient,
    manifestHosts: Set<String>,
    textOnly: Boolean,
): Any? {
    val url = args.stringArg(0) ?: return refusedMap(HttpRefusalReason.INVALID_URL, UrlRefusalReason.MALFORMED_URL)
    val options = args.getOrNull(1)
    val optionsMap: Map<String, Any?> = when (options) {
        null -> emptyMap()
        is Map<*, *> -> options.entries.associate { it.key.toString() to it.value }
        else -> return errorMap("fetch options must be an object")
    }
    val methodRaw = optionsMap["method"]
    val method = when (methodRaw) {
        null -> "GET"
        is String -> methodRaw.uppercase(Locale.ROOT)
        else -> return errorMap("fetch method must be a string")
    }
    val headers = LinkedHashMap<String, String>()
    when (val rawHeaders = optionsMap["headers"]) {
        null -> Unit
        is Map<*, *> -> {
            for ((key, value) in rawHeaders) {
                if (value !is String) return errorMap("fetch headers must be string values")
                headers[key.toString()] = value
            }
        }
        else -> return errorMap("fetch headers must be an object")
    }
    val body = when (val rawBody = optionsMap["body"]) {
        null -> null
        is String -> rawBody
        else -> return errorMap("fetch body must be a string")
    }
    val contentType = when (val rawType = optionsMap["contentType"]) {
        null -> null
        is String -> rawType
        else -> return errorMap("fetch contentType must be a string")
    }
    val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT)
    if (host != null && host in manifestHosts) {
        val cookies = context.cookieJar.get(context.manifest.id, host)
        if (cookies.isNotEmpty() && headers.keys.none { it.equals("Cookie", ignoreCase = true) }) {
            headers["Cookie"] = cookies.entries.joinToString("; ") { it.key + "=" + it.value }
        }
    }
    val result = try {
        client.execute(HttpRequest(url = url, method = method, headers = headers, body = body, contentType = contentType))
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return errorMap(Redactor.redactText(e.message ?: "fetch failed"))
    }
    return when (result) {
        is HttpResult.Success ->
            if (textOnly) result.response.body else successMap(result.response)
        is HttpResult.Blocked -> mapOf(
            "challenge" to mapOf(
                "provider" to result.challenge.provider.name,
                "marker" to result.challenge.marker,
                "solvable" to result.challenge.solvable,
            ),
            "status" to result.response.status,
            "headers" to Redactor.redactHeaders(result.response.headers),
            "body" to result.response.body,
        )
        is HttpResult.RateLimited -> mapOf(
            "rateLimited" to mapOf(
                "retryAfterMillis" to result.retryAfterMillis,
                "hostCooldownMillis" to result.hostCooldownMillis,
                "attempts" to result.attempts,
            ),
            "status" to result.response.status,
            "headers" to Redactor.redactHeaders(result.response.headers),
            "body" to result.response.body,
        )
        is HttpResult.Refused -> refusedMap(result.refusal.reason, result.refusal.urlRefusal)
        is HttpResult.Error -> errorMap(Redactor.redactText(result.message))
    }
}

private fun successMap(response: com.goldrift.librora.core.network.HttpResponse): Map<String, Any?> = mapOf(
    "status" to response.status,
    "headers" to Redactor.redactHeaders(response.headers),
    "body" to response.body,
)

private fun refusedMap(reason: HttpRefusalReason, urlRefusal: UrlRefusalReason?): Map<String, Any?> = mapOf(
    "refused" to mapOf("reason" to reason.name, "urlRefusal" to urlRefusal?.name),
)

private fun errorMap(message: String): Map<String, Any?> = mapOf("error" to mapOf("message" to message))

// Dokar converts plain Kotlin maps to empty JS objects; JsObject (recursively) is the supported shape.
private fun toJsValue(value: Any?): Any? = when (value) {
    is Map<*, *> -> JsObject(value.entries.associate { it.key.toString() to toJsValue(it.value) })
    is List<*> -> value.map { toJsValue(it) }
    else -> value
}

private fun Array<Any?>.stringArg(index: Int): String? = getOrNull(index) as? String

private fun Array<Any?>.intArg(index: Int): Int? {
    val number = getOrNull(index) as? Number ?: return null
    val asDouble = number.toDouble()
    if (asDouble % 1.0 != 0.0) return null
    return number.toInt()
}

private fun Array<Any?>.mapArg(index: Int): Map<String, Any?>? {
    val map = getOrNull(index) as? Map<*, *> ?: return null
    return map.entries.associate { it.key.toString() to it.value }
}
