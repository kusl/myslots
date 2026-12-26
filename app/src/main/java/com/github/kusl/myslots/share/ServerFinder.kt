package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeAddress
import com.github.kusl.myslots.core.BridgeClient
import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeInfo
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.BridgeProtocol
import com.github.kusl.myslots.core.BridgeRequest
import com.github.kusl.myslots.core.BridgeResponse
import com.github.kusl.myslots.core.BridgeTransport
import com.github.kusl.myslots.core.Logger
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

class Server(val client: BridgeClient, val info: BridgeInfo) {
    val address: String get() = client.base.toString()
}

class ServerFinder(
    private val ledger: ShareLedger,
    private val guarded: BridgeTransport,
    private val direct: BridgeTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = Logger("ServerFinder")

    suspend fun open(custom: String, lookAgain: Boolean): Server {
        if (custom.isNotBlank()) {
            val base = try {
                BridgeAddress.custom(custom)
            } catch (e: IllegalArgumentException) {
                throw BridgeException(BridgeProblem.NO_ADDRESS, "The chosen address can't be used: ${e.message}", cause = e)
            }
            return connect(base, direct)
        }
        val known = ledger.get(ShareLedger.ADDRESS)
        var asked = false

        suspend fun lookOnce(gapMs: Long): Boolean {
            if (asked || !isDue(gapMs)) return false
            asked = true
            return look()
        }

        val looked = lookOnce(if (lookAgain) ASKED_GAP_MS else if (known == null) RETRY_GAP_MS else DAILY_GAP_MS)
        val found = ledger.get(ShareLedger.FOUND)
        val tried = HashSet<String>()
        var failure: BridgeException? = null

        suspend fun attempt(address: String?): Server? {
            if (address == null || !tried.add(address)) return null
            return try {
                connect(URI(address), guarded).also {
                    if (address != known) {
                        ledger.put(ShareLedger.ADDRESS to address)
                        log.i { "The server is now at $address (was ${known ?: "unknown"})" }
                    }
                }
            } catch (e: BridgeException) {
                currentCoroutineContext().ensureActive()
                if (e.problem == BridgeProblem.BUSY) throw e
                log.w { "No bridge at $address: ${e.message}" }
                failure = failure ?: e
                null
            }
        }

        for (address in if (looked) listOf(found, known) else listOf(known, found)) attempt(address)?.let { return it }
        if (lookOnce(RETRY_GAP_MS)) attempt(ledger.get(ShareLedger.FOUND))?.let { return it }
        throw failure ?: BridgeException(BridgeProblem.NO_ADDRESS, "No address is known and GitHub names none")
    }

    private suspend fun connect(base: URI, transport: BridgeTransport): Server {
        val client = BridgeClient(base, transport)
        return Server(client, runInterruptible(Dispatchers.IO) { client.info() })
    }

    private suspend fun isDue(gapMs: Long): Boolean {
        val lookedAt = ledger.get(ShareLedger.LOOKED_AT)?.toLongOrNull() ?: return true
        return clock() - lookedAt !in 0 until gapMs
    }

    private suspend fun look(): Boolean {
        val found = ledger.get(ShareLedger.FOUND)
        val etag = ledger.get(ShareLedger.ETAG)
        val response = try {
            runInterruptible(Dispatchers.IO) { askGitHub(etag) }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            log.w(e) { "Asking GitHub for the server's address failed" }
            return false
        }
        val now = clock().toString()
        if (response.status == 200) {
            val homepage = try {
                BridgeProtocol.homepage(response.body)
            } catch (e: BridgeException) {
                log.w { "GitHub's answer couldn't be read: ${e.message}" }
                ledger.put(ShareLedger.LOOKED_AT to now)
                return false
            }
            val address = homepage?.let {
                try {
                    BridgeAddress.discovered(it).toString()
                } catch (e: IllegalArgumentException) {
                    log.w { "GitHub names ${it.take(200)}, which can't be used: ${e.message}" }
                    null
                }
            }
            log.i { "GitHub names ${address ?: "no usable address"} (before: ${found ?: "none"})" }
            ledger.put(ShareLedger.FOUND to address, ShareLedger.ETAG to response.headers["etag"], ShareLedger.LOOKED_AT to now)
            return true
        }
        ledger.put(ShareLedger.LOOKED_AT to now)
        if (response.status == 304) {
            log.i { "GitHub still names ${found ?: "no usable address"}" }
            return true
        }
        log.w { "GitHub answered HTTP ${response.status}; keeping ${found ?: "no address"}" }
        return false
    }

    private fun askGitHub(etag: String?): BridgeResponse {
        var url = URI(DISCOVERY_URL)
        val headers = if (etag == null) emptyMap() else mapOf("If-None-Match" to etag)
        repeat(MAX_HOPS) {
            val response = guarded.send(BridgeRequest("GET", url, MAX_ANSWER_BYTES, "application/vnd.github+json", headers = headers))
            val location = response.location
            if (response.status !in REDIRECTS || location == null) return response
            url = try {
                url.resolve(location)
            } catch (e: IllegalArgumentException) {
                throw IOException("GitHub redirects to an unreadable address", e)
            }
            log.i { "GitHub redirects to $url" }
        }
        throw IOException("GitHub redirects too often")
    }

    companion object {
        const val DISCOVERY_URL = "https://api.github.com/repos/kusl/myblazorplayground"
        const val ASKED_GAP_MS = 60_000L
        const val RETRY_GAP_MS = 60 * 60_000L
        const val DAILY_GAP_MS = 24 * 60 * 60_000L
        private const val MAX_HOPS = 4
        private const val MAX_ANSWER_BYTES = 256 * 1024
        private val REDIRECTS = setOf(301, 302, 307, 308)
    }
}
