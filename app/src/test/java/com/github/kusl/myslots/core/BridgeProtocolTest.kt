package com.github.kusl.myslots.core

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BridgeProtocolTest {

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun refused(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("Expected a refusal")
    }

    @Test
    fun `ids and base64 match the server's test vectors`() {
        val vectors = listOf(
            Triple("6869", "aGk=", "8f434346648f6b96df89dda901c5176b10a6d83961dd3c1ac88b59b2dc327aa4"),
            Triple("00", "AA==", "6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d"),
            Triple("fbeffffe", "++///g==", "126629276c574cf904bc5c4207c7481c093151ba09f3338529d2b1f4ced62b5e"),
            Triple("6e61c3af766520e29883", "bmHDr3ZlIOKYgw==", "090b6d95f29a5638955bac4d0cd4ba18e8733d26d0889afcc3d58c357847088e"),
        )
        for ((bytes, data, id) in vectors) {
            assertEquals(data, BridgeProtocol.encodeData(hex(bytes)))
            assertArrayEquals(hex(bytes), BridgeProtocol.decodeData(data))
            assertEquals(id, BridgeProtocol.idOf(hex(bytes)))
            assertArrayEquals(hex(bytes), BridgeProtocol.intactData(BridgeItem(id, data)))
        }
        for (bad in listOf("aGk", "--__", "hello!")) assertNull(BridgeProtocol.decodeData(bad))
        for (id in listOf("", vectors[0].third.uppercase(), "8f43", "zz" + vectors[0].third.drop(2))) {
            assertNull(BridgeProtocol.intactData(BridgeItem(id, "aGk=")))
        }
    }

    @Test
    fun `answers with fields from newer servers still parse`() {
        val info = BridgeProtocol.parseInfo(
            """{"protocol":"opaque-record-bridge","version":1,"server":"s","future":{"a":[1,{"b":null}]},"limits":{"maxRequestBytes":1000,"maxPushRecords":5,"maxPullRecords":6,"new":1},
            "channels":[{"app":"other","channel":"spins","epoch":"x","cursor":"x.1","maxRecordBytes":1},
            {"app":"myslots","channel":"spins","description":"d","epoch":"e","cursor":"e.42","records":42,"usedBytes":5,"capacityBytes":6,"maxRecordBytes":131072}]}""".encodeToByteArray(),
        )
        assertEquals("e.42", info.spins!!.cursor)
        assertEquals(BridgeLimits(1000, 5, 6), info.limits)
        assertNull(info.copy(channels = info.channels.take(1)).spins)
        assertTrue(BridgeProtocol.parsePage("""{"epoch":"e","reset":true,"records":[],"cursor":"c","more":false,"x":1}""".encodeToByteArray()).reset)
    }

    @Test
    fun `paths carry the cursor untouched`() {
        assertEquals("/bridge/v1/myslots/spins/records?limit=50", BridgeProtocol.pullPath(null, 50))
        assertEquals("/bridge/v1/myslots/spins/records?limit=50", BridgeProtocol.pullPath("", 50))
        assertEquals("/bridge/v1/myslots/spins/records?limit=5&after=a%2Bb%26c%3D.1", BridgeProtocol.pullPath("a+b&c=.1", 5))
    }

    @Test
    fun `the homepage comes out of GitHub's answer, or nothing does`() {
        val answer = """{"id":1,"owner":{"login":"kusl","homepage":"https://wrong.example"},"homepage":" https://a-b.trycloudflare.com ","mirror_url":null}"""
        assertEquals("https://a-b.trycloudflare.com", BridgeProtocol.homepage(answer.encodeToByteArray()))
        for (none in listOf("{}", """{"homepage":null}""", """{"homepage":""}""", """{"homepage":7}""", """{"homepage":["x"]}""")) {
            assertNull(none, BridgeProtocol.homepage(none.encodeToByteArray()))
        }
        for (bad in listOf("", "<html>", "[]", "null")) {
            try {
                BridgeProtocol.homepage(bad.encodeToByteArray())
                fail("Expected $bad to be refused")
            } catch (e: BridgeException) {
                assertEquals(BridgeProblem.NO_ADDRESS, e.problem)
            }
        }
    }

    @Test
    fun `addresses are reduced to a plain https origin`() {
        assertEquals("https://slots.example", BridgeAddress.custom(" Slots.Example/bridge/v1?x=1#y ").toString())
        assertEquals("https://10.0.0.5:8443", BridgeAddress.custom("https://10.0.0.5:8443/").toString())
        assertEquals("https://slots.example", BridgeAddress.custom("https://slots.example:443").toString())
        for (bad in listOf("", "  ", "http://slots.example", "ftp://x.example", "https://", "https://me:pw@x.example", "https://x.example:70000", "a b")) refused { BridgeAddress.custom(bad) }
        assertEquals("https://a-b.trycloudflare.com", BridgeAddress.discovered("https://a-b.trycloudflare.com/").toString())
        for (bad in listOf("http://a.example", "a.example", "https://a.example:8443", "https://u@a.example")) refused { BridgeAddress.discovered(bad) }
    }

    @Test
    fun `waits grow, stay within reason and respect the server`() {
        val random = Random(1)
        val minutes = listOf(1, 1, 5, 30, 120, 120)
        for ((failures, expected) in minutes.withIndex()) repeat(50) {
            val delay = BridgeBackoff.delayMs(failures, null, random)
            assertTrue("$failures: $delay", delay in expected * 60_000L..expected * 72_000L)
        }
        assertEquals(9_000_000L, BridgeBackoff.delayMs(1, 9_000_000, random))
        assertTrue(BridgeBackoff.delayMs(3, 1_000, random) >= 30 * 60_000L)
    }
}
