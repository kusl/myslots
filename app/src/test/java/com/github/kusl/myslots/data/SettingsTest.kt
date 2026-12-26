package com.github.kusl.myslots.data

import com.github.kusl.myslots.core.SpinSpeed
import com.github.kusl.myslots.share.ShareConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {

    @Test
    fun `sound and haptics are on by default`() {
        val s = Settings()
        assertTrue(s.sound)
        assertTrue(s.haptics)
        assertEquals(SpinSpeed.NORMAL, s.speed)
        assertTrue(s.autoSpinInBackground)
        assertFalse(s.stopAutoOnJackpot)
    }

    @Test
    fun `old, new and odd files still load`() {
        assertEquals(Settings(), StoreJson.decodeFromString(Settings.serializer(), "{}"))
        val odd = StoreJson.decodeFromString(Settings.serializer(), """{"sound":false,"speed":"WARP","futureThing":3}""")
        assertFalse(odd.sound)
        assertEquals(SpinSpeed.NORMAL, odd.speed)
        val round = Settings(volume = 33, speed = SpinSpeed.TURBO, haptics = false)
        assertEquals(round, StoreJson.decodeFromString(Settings.serializer(), StoreJson.encodeToString(Settings.serializer(), round)))
    }

    @Test
    fun `sharing is off until it is turned on, also in files from before it existed`() {
        val old = StoreJson.decodeFromString(Settings.serializer(), """{"sound":true,"volume":80,"askedForNotifications":true}""")
        assertEquals(ShareConfig(on = false, server = ""), old.shareConfig)
        assertEquals(ShareConfig(on = true, server = "https://slots.example"), old.copy(shareSpins = true, shareServer = "https://slots.example").shareConfig)
    }

    @Test
    fun `machine options follow the settings`() {
        val options = Settings(speed = SpinSpeed.FAST, autoSpinInBackground = false, stopAutoOnJackpot = true).machineOptions
        assertEquals(SpinSpeed.FAST, options.speed)
        assertFalse(options.autoSpinInBackground)
        assertTrue(options.stopAutoOnJackpot)
    }
}
