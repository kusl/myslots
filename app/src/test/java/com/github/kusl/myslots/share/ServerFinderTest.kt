package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.BridgeRequest
import com.github.kusl.myslots.core.BridgeResponse
import com.github.kusl.myslots.core.BridgeTransport
import com.github.kusl.myslots.core.TestSpins
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerFinderTest {
    private val hour = 60 * 60_000L
    private val hosts = HashMap<String, BridgeTransport>()
    private val asked = ArrayList<BridgeRequest>()
    private val direct = ArrayList<String>()
    private var github: (BridgeRequest) -> BridgeResponse = { throw UnknownHostException("api.github.com") }
    private var now = TestSpins.T0
    private val ledger = MemoryLedger()
    private val finder = ServerFinder(
        ledger,
        guarded = { request ->
            if (request.url.host == "api.github.com") {
                asked += request
                github(request)
            } else {
                (hosts[request.url.host] ?: throw UnknownHostException(request.url.host)).send(request)
            }
        },
        direct = { request ->
            direct += request.url.toString()
            (hosts[request.url.host] ?: throw UnknownHostException(request.url.host)).send(request)
        },
        clock = { now },
    )

    private fun names(homepage: String?, etag: String = "\"1\"") {
        val value = if (homepage == null) "null" else "\"$homepage\""
        github = { request ->
            if (request.headers["If-None-Match"] == etag) {
                BridgeResponse(304, emptyMap(), ByteArray(0))
            } else {
                FakeBridge.json(200, """{"name":"myblazorplayground","homepage":$value}""", mapOf("etag" to etag))
            }
        }
    }

    private suspend fun problem(custom: String = "", again: Boolean = false): BridgeProblem {
        try {
            finder.open(custom, again)
        } catch (e: BridgeException) {
            return e.problem
        }
        throw AssertionError("Expected no server")
    }

    @Test
    fun `the default server is found through GitHub without a token and then remembered for a day`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        names("https://one.example/")
        assertEquals("https://one.example", finder.open("", false).address)
        assertEquals("https://api.github.com/repos/kusl/myblazorplayground", asked.single().url.toString())
        assertEquals("application/vnd.github+json", asked.single().accept)
        assertEquals(emptyMap<String, String>(), asked.single().headers)
        now += 23 * hour
        finder.open("", false)
        assertEquals(1, asked.size)
        now += hour
        finder.open("", false)
        assertEquals(2, asked.size)
        assertEquals("\"1\"", asked.last().headers["If-None-Match"])
        assertTrue(direct.isEmpty())
    }

    @Test
    fun `when the tunnel moves the new address is found right away, but GitHub is asked at most hourly`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        names("https://one.example")
        finder.open("", false)
        hosts.remove("one.example")
        now += 2 * hour
        assertEquals(BridgeProblem.AWAY, problem())
        assertEquals(2, asked.size)
        hosts["two.example"] = FakeBridge()
        names("https://two.example", etag = "\"2\"")
        now += 10 * 60_000
        assertEquals(BridgeProblem.AWAY, problem())
        assertEquals(2, asked.size)
        now += hour
        assertEquals("https://two.example", finder.open("", false).address)
        assertEquals("https://two.example", ledger.get(ShareLedger.ADDRESS))
        assertEquals(3, asked.size)
    }

    @Test
    fun `a new address must prove itself, and the old one stays until then`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        names("https://one.example")
        finder.open("", false)
        hosts["parked.example"] = BridgeTransport { FakeBridge.html(200) }
        names("https://parked.example", etag = "\"2\"")
        now += 25 * hour
        assertEquals("https://one.example", finder.open("", false).address)
        assertEquals("https://one.example", ledger.get(ShareLedger.ADDRESS))
        hosts["parked.example"] = FakeBridge()
        hosts.remove("one.example")
        assertEquals("https://parked.example", finder.open("", false).address)
        assertEquals(2, asked.size)
    }

    @Test
    fun `GitHub being away, refusing or naming nothing useful never loses a working address`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        names("https://one.example")
        finder.open("", false)
        val bad = listOf<(BridgeRequest) -> BridgeResponse>(
            { throw UnknownHostException("api.github.com") },
            { FakeBridge.json(403, """{"message":"API rate limit exceeded"}""") },
            { FakeBridge.html(502) },
            { FakeBridge.html(200) },
            { FakeBridge.json(200, """{"homepage":null}""") },
            { FakeBridge.json(200, """{"homepage":"http://one.example"}""") },
            { FakeBridge.json(200, """{"homepage":"https://me:pw@one.example"}""") },
            { FakeBridge.json(200, """{"homepage":"https://one.example:8443"}""") },
            { BridgeResponse(301, mapOf("location" to it.url.toString()), ByteArray(0)) },
        )
        for (answer in bad) {
            github = answer
            now += 25 * hour
            assertEquals("https://one.example", finder.open("", false).address)
        }
    }

    @Test
    fun `with no address at all the reason is plain and GitHub isn't pestered`() = runBlocking<Unit> {
        assertEquals(BridgeProblem.NO_ADDRESS, problem())
        assertNull(ledger.get(ShareLedger.LOOKED_AT))
        names(null)
        assertEquals(BridgeProblem.NO_ADDRESS, problem())
        assertEquals(BridgeProblem.NO_ADDRESS, problem())
        assertEquals(2, asked.size)
        hosts["one.example"] = FakeBridge()
        names("https://one.example", etag = "\"2\"")
        now += 30_000
        assertEquals(BridgeProblem.NO_ADDRESS, problem(again = true))
        now += 30_000
        assertEquals("https://one.example", finder.open("", true).address)
        assertEquals(3, asked.size)
    }

    @Test
    fun `a renamed repository is followed and a busy server is waited for`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        github = {
            if (it.url.path == "/repositories/7") {
                FakeBridge.json(200, """{"homepage":"https://one.example"}""")
            } else {
                BridgeResponse(301, mapOf("location" to "https://api.github.com/repositories/7"), ByteArray(0))
            }
        }
        assertEquals("https://one.example", finder.open("", false).address)
        val before = asked.size
        hosts["one.example"] = BridgeTransport { FakeBridge.html(429, mapOf("retry-after" to "9")) }
        now += 2 * hour
        assertEquals(BridgeProblem.BUSY, problem())
        assertEquals(before, asked.size)
    }

    @Test
    fun `a chosen server wins, GitHub isn't asked and the default stays known`() = runBlocking<Unit> {
        hosts["one.example"] = FakeBridge()
        names("https://one.example")
        finder.open("", false)
        assertEquals(BridgeProblem.AWAY, problem("https://mine.example:8443"))
        hosts["mine.example"] = FakeBridge()
        now += 48 * hour
        assertEquals("https://mine.example:8443", finder.open("mine.example:8443", true).address)
        assertEquals("https://mine.example:8443/bridge/v1", direct.last())
        assertEquals(1, asked.size)
        assertEquals("https://one.example", ledger.get(ShareLedger.ADDRESS))
        assertEquals(BridgeProblem.NO_ADDRESS, problem("http://mine.example"))
    }
}
