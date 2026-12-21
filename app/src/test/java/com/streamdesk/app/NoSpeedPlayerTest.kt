package com.streamdesk.app

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The player's on-screen controls get no speed command, so their ⚙ menu has no "Playback speed". */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NoSpeedPlayerTest {
    @Test
    fun controlsCantChangeSpeed() {
        val real = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        try {
            assertTrue(real.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
            val seen = NoSpeedPlayer(real)
            assertFalse(seen.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
            assertFalse(seen.availableCommands.contains(Player.COMMAND_SET_SPEED_AND_PITCH))
            // Everything else still reaches the real player: play/pause and the audio track choice
            assertTrue(seen.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
            assertTrue(seen.isCommandAvailable(Player.COMMAND_GET_TRACKS))
        } finally {
            real.release()
        }
    }
}
