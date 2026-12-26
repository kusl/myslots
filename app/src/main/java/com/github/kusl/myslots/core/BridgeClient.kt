package com.github.kusl.myslots.core

import java.io.IOException
import java.net.URI
import java.util.Locale

class BridgeRequest(
    val method: String,
    val url: URI,
    val maxBytes: Int,
    val accept: String = "application/json",
    val body: ByteArray? = null,
    val headers: Map<String, String> = emptyMap(),
)

class BridgeResponse(val status: Int, headers: Map<String, String>, val body: ByteArray) {
    val headers: Map<String, String> = headers.mapKeys { it.key.lowercase(Locale.ROOT) }
    val location: String? get() = headers["location"]
}

class AnswerTooLargeException(maxBytes: Int) : IOException("The answer is over $maxBytes bytes")

fun interface BridgeTransport {
    fun send(request: BridgeRequest): BridgeResponse
}

class BridgeClient(val base: URI, private val transport: BridgeTransport) {
    private val log = Logger("BridgeClient")

    fun info(): BridgeInfo {
        val response = send("GET", BridgeProtocol.PATH_INFO, MAX_INFO_BYTES)
        if (response.status == 404) throw BridgeException(BridgeProblem.NOT_A_BRIDGE, "$base has no bridge")
        val info = BridgeProtocol.parseInfo(accepted(response).body)
        if (info.protocol != BridgeProtocol.PROTOCOL || info.version != BridgeProtocol.VERSION) {
            throw BridgeException(
                BridgeProblem.NOT_A_BRIDGE,
                "$base speaks ${info.protocol.take(40)} ${info.version}, not ${BridgeProtocol.PROTOCOL} ${BridgeProtocol.VERSION}",
            )
        }
        return info
    }

    fun pull(cursor: String?, limit: Int): BridgePage =
        BridgeProtocol.parsePage(accepted(send("GET", BridgeProtocol.pullPath(cursor, limit), MAX_PAGE_BYTES)).body)

    fun push(records: List<ByteArray>): BridgePushAnswer =
        BridgeProtocol.parsePushAnswer(accepted(send("POST", BridgeProtocol.PATH_RECORDS, MAX_INFO_BYTES, BridgeProtocol.encodePush(records))).body)

    private fun send(method: String, path: String, maxBytes: Int, body: ByteArray? = null): BridgeResponse {
        val started = System.nanoTime()
        try {
            val response = transport.send(BridgeRequest(method, URI(base.toString() + path), maxBytes, body = body))
            log.i { "$method $path: ${response.status}, sent ${body?.size ?: 0}, got ${response.body.size} bytes in ${elapsed(started)} ms" }
            return response
        } catch (e: AnswerTooLargeException) {
            throw BridgeException(BridgeProblem.TOO_LARGE, "$method $path: ${e.message}", cause = e)
        } catch (e: IOException) {
            throw BridgeException(BridgeProblem.AWAY, "$method $base$path failed after ${elapsed(started)} ms: ${e.message ?: e.javaClass.simpleName}", cause = e)
        }
    }

    private fun accepted(response: BridgeResponse): BridgeResponse {
        val status = response.status
        if (status in 200..299) return response
        val code = BridgeProtocol.errorCode(response.body)
        val said = "$base answered HTTP $status${code?.let { " (${it.take(40)})" } ?: ""}"
        val retryAfter = response.headers["retry-after"]?.trim()?.toLongOrNull()?.coerceIn(0, MAX_RETRY_AFTER_SECONDS)?.times(1_000)
        throw when {
            status == 429 -> BridgeException(BridgeProblem.BUSY, said, retryAfter ?: DEFAULT_RETRY_AFTER_MS)
            status == 503 && retryAfter != null -> BridgeException(BridgeProblem.BUSY, said, retryAfter)
            status == 413 -> BridgeException(BridgeProblem.TOO_LARGE, said)
            status == 404 && code == UNKNOWN_CHANNEL -> BridgeException(BridgeProblem.CHANNEL_CLOSED, said)
            status == 404 || status in 300..399 ->
                BridgeException(BridgeProblem.NOT_A_BRIDGE, said + (response.location?.let { ", pointing to ${it.take(200)}" } ?: ""))
            status >= 500 -> BridgeException(BridgeProblem.AWAY, said)
            else -> BridgeException(BridgeProblem.REFUSED, said)
        }
    }

    private fun elapsed(started: Long) = (System.nanoTime() - started) / 1_000_000

    companion object {
        const val MAX_INFO_BYTES = 512 * 1024
        const val MAX_PAGE_BYTES = 4 * 1024 * 1024
        private const val UNKNOWN_CHANNEL = "unknown_channel"
        private const val MAX_RETRY_AFTER_SECONDS = 86_400L
        private const val DEFAULT_RETRY_AFTER_MS = 60_000L
    }
}
