package com.goldrift.librora.data.extensions

import com.dokar.quickjs.QuickJs
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.network.HostRateLimiter
import com.goldrift.librora.core.network.HttpTransport
import com.goldrift.librora.core.network.InitialRequestPolicy
import com.goldrift.librora.core.network.OkHttpTransport
import com.goldrift.librora.core.network.RedirectPolicy
import com.goldrift.librora.core.network.SourceHttpClient
import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.security.Redactor
import com.google.gson.Gson
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface JsRuntime {
    suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any?

    /** True iff the script loads and every declared-capability entry exists; never invokes an entry. */
    suspend fun probe(context: JsExtensionContext): Boolean = false
}

data class JsExtensionContext(
    val manifest: ExtensionManifest,
    val script: String,
    val settingsValues: Map<String, Any?>,
    val cookieJar: ExtensionCookieJar,
)

class ExtensionCookieJar {
    private val store = ConcurrentHashMap<Pair<SourceId, String>, Map<String, String>>()

    fun put(sourceId: SourceId, host: String, values: Map<String, String>) {
        store[sourceId to host.lowercase(Locale.ROOT)] = values.toMap()
    }

    fun get(sourceId: SourceId, host: String): Map<String, String> =
        store[sourceId to host.lowercase(Locale.ROOT)] ?: emptyMap()

    fun clear(sourceId: SourceId) {
        store.keys.removeIf { it.first == sourceId }
    }
}

class JsCallException(message: String) : Exception(message)

class QuickJsRuntime(
    private val transport: HttpTransport = OkHttpTransport(),
    private val validator: SourceUrlValidator = SourceUrlValidator(),
    private val rateLimiter: HostRateLimiter = HostRateLimiter(),
    private val httpClientFactory: (ExtensionManifest) -> SourceHttpClient =
        defaultHttpClientFactory(transport, validator, rateLimiter),
    private val logger: (String) -> Unit = {},
    private val timeoutMs: Long = 30_000,
    maxConcurrentCalls: Int = 4,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : JsRuntime {

    private val semaphore = Semaphore(maxConcurrentCalls.also { require(it >= 1) { "maxConcurrentCalls must be at least 1" } })

    override suspend fun call(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? =
        semaphore.withPermit {
            try {
                withTimeout(timeoutMs) { runOnce(context, entry, request) }
            } catch (e: TimeoutCancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: JsCallException) {
                throw e
            } catch (e: Exception) {
                throw JsCallException(Redactor.redactText(e.message ?: "JS execution failed"))
            }
        }

    override suspend fun probe(context: JsExtensionContext): Boolean = semaphore.withPermit {
        try {
            withTimeout(timeoutMs) { probeOnce(context) }
        } catch (e: TimeoutCancellationException) {
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun probeOnce(context: JsExtensionContext): Boolean {
        val quickJs = QuickJs.create(dispatcher)
        val handles = ElementRegistry()
        try {
            installBridgeFunctions(quickJs, context, httpClientFactory(context.manifest), logger, handles)
            val settings = context.settingsValues.filterValues { it is String || it is Boolean || it is Number }
            quickJs.evaluate<Any?>("globalThis.settings = JSON.parse(" + Gson().toJson(Gson().toJson(settings)) + ");")
            quickJs.evaluate<Any?>("Object.freeze(globalThis.settings);")
            quickJs.evaluate<Any?>(context.script)
            val entries = context.manifest.capabilities.mapNotNull { capability ->
                when (capability) {
                    ExtensionCapability.SEARCH -> "search"
                    ExtensionCapability.DETAIL -> "detail"
                    ExtensionCapability.RESOLVE_DOWNLOAD -> "resolveDownload"
                    ExtensionCapability.RESOLVE_TORRENT -> "resolveTorrent"
                    ExtensionCapability.CHALLENGE_POW_SHA1 -> null
                }
            }
            val names = Gson().toJson(entries)
            val result = quickJs.evaluate<Any?>(
                "$names.every(function (name) { return typeof globalThis[name] === 'function'; })",
            )
            return result == true
        } finally {
            handles.clear()
            quickJs.close()
        }
    }

    private suspend fun runOnce(context: JsExtensionContext, entry: String, request: Map<String, Any?>): Any? {
        val quickJs = QuickJs.create(dispatcher)
        val handles = ElementRegistry()
        try {
            installBridgeFunctions(quickJs, context, httpClientFactory(context.manifest), logger, handles)
            val settings = context.settingsValues.filterValues {
                it is String || it is Boolean || it is Number
            }
            quickJs.evaluate<Any?>("globalThis.settings = JSON.parse(" + Gson().toJson(Gson().toJson(settings)) + ");")
            quickJs.evaluate<Any?>("Object.freeze(globalThis.settings);")
            quickJs.evaluate<Any?>("globalThis.__request = JSON.parse(" + Gson().toJson(Gson().toJson(request)) + ");")
            quickJs.evaluate<Any?>(context.script)
            val entryJson = Gson().toJson(entry)
            val raw = quickJs.evaluate<Any?>(
                "if (typeof globalThis[" + entryJson + "] !== 'function') { throw new Error('entry is not a function'); }\n" +
                    "await globalThis[" + entryJson + "](globalThis.__request);",
            )
            return normalizeJsValue(raw)
        } finally {
            handles.clear()
            quickJs.close()
        }
    }

    private companion object {
        fun defaultHttpClientFactory(
            transport: HttpTransport,
            validator: SourceUrlValidator,
            rateLimiter: HostRateLimiter,
        ): (ExtensionManifest) -> SourceHttpClient = { manifest ->
            val allowedHosts = manifest.hosts.map { it.lowercase(Locale.ROOT) }.toSet()
            SourceHttpClient(
                validator = validator,
                transport = transport,
                rateLimiter = rateLimiter,
                initialRequestPolicy = InitialRequestPolicy { it.host.lowercase(Locale.ROOT) in allowedHosts },
                redirectPolicy = RedirectPolicy { _, to -> to.host.lowercase(Locale.ROOT) in allowedHosts },
            )
        }
    }
}

private fun normalizeJsValue(value: Any?): Any? = when (value) {
    null -> null
    is Map<*, *> -> value.entries.associate { it.key.toString() to normalizeJsValue(it.value) }
    is List<*> -> value.map { normalizeJsValue(it) }
    is Array<*> -> value.map { normalizeJsValue(it) }
    is Set<*> -> value.map { normalizeJsValue(it) }
    is String, is Boolean, is Number -> value
    else -> throw IllegalStateException("unsupported JS return type")
}
