package com.github.kusl.myslots.core

import java.io.IOException
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Test

class BridgeClientTest {
    private val sent = ArrayList<BridgeRequest>()
    private var answer: (BridgeRequest) -> BridgeResponse = { BridgeResponse(200, emptyMap(), ByteArray(0)) }
    private val client = BridgeClient(URI("https://bridge.example:8443")) {
        sent += it
        answer(it)
    }

    private fun answers(status: Int, body: String, vararg headers: Pair<String, String>) {
        answer = { BridgeResponse(status, mapOf(*headers), body.encodeToByteArray()) }
    }

    private fun problem(block: () -> Unit): BridgeException {
        try {
            block()
        } catch (e: BridgeException) {
            return e
        }
        throw AssertionError("Expected a BridgeException")
    }

    @Test
    fun `only the real protocol and version count as a bridge`() {
        answers(200, """{"protocol":"opaque-record-bridge","version":1}""")
        assertEquals(1, client.info().version)
        assertEquals("https://bridge.example:8443/bridge/v1", sent.single().url.toString())
        for (body in listOf("""{"protocol":"opaque-record-bridge","version":2}""", """{"protocol":"other","version":1}""", "{}", "<html>", "", "[]")) {
            answers(200, body)
            assertEquals(body, BridgeProblem.NOT_A_BRIDGE, problem { client.info() }.problem)
        }
    }

    @Test
    fun `every kind of failure gets its own meaning`() {
        fun of(status: Int, body: String = "<html>", vararg headers: Pair<String, String>): BridgeException {
            answers(status, body, *headers)
            return problem { client.pull(null, 1) }
        }
        assertEquals(BridgeProblem.CHANNEL_CLOSED, of(404, """{"error":"unknown_channel","message":"m"}""").problem)
        assertEquals(BridgeProblem.NOT_A_BRIDGE, of(404).problem)
        assertEquals(BridgeProblem.NOT_A_BRIDGE, of(302, "", "location" to "https://elsewhere.example/").problem)
        assertEquals(BridgeProblem.TOO_LARGE, of(413, """{"error":"request_too_large","message":"m"}""").problem)
        assertEquals(BridgeProblem.REFUSED, of(400, """{"error":"invalid_request","message":"m"}""").problem)
        for (status in listOf(500, 502, 503, 530)) assertEquals(BridgeProblem.AWAY, of(status).problem)
        val busy = of(503, """{"error":"unavailable","message":"m"}""", "Retry-After" to "30")
        assertEquals(BridgeProblem.BUSY to 30_000L, busy.problem to busy.retryAfterMs)
        assertEquals(1_000L, of(429, "Too many requests.", "retry-after" to "1").retryAfterMs)
        assertEquals(60_000L, of(429, "Too many requests.").retryAfterMs)
        assertEquals(86_400_000L, of(429, "", "retry-after" to "99999999999").retryAfterMs)
        answer = { throw IOException("Unable to resolve host") }
        assertEquals(BridgeProblem.AWAY, problem { client.info() }.problem)
        answer = { throw AnswerTooLargeException(it.maxBytes) }
        assertEquals(BridgeProblem.TOO_LARGE, problem { client.pull(null, 1) }.problem)
    }

    @Test
    fun `a push is a JSON list of base64 strings`() {
        answers(200, """{"epoch":"e","results":[{"id":"x","status":"stored"}]}""")
        assertEquals("stored", client.push(listOf("hi".encodeToByteArray(), byteArrayOf(0))).results.single().status)
        assertEquals("POST", sent.single().method)
        assertEquals("""{"records":["aGk=","AA=="]}""", sent.single().body!!.decodeToString())
        answers(200, """{"epoch":"e"}""")
        assertEquals(BridgeProblem.NOT_A_BRIDGE, problem { client.push(emptyList()) }.problem)
    }
}
