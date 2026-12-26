package com.streamdesk.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.view.KeyEvent
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

private const val TV = "w960dp-h540dp-land-television"
private const val PHONE = "w411dp-h891dp-port"

/**
 * A paused live channel gives the account's one screen back. (A TV box once kept one open for almost 7 days: the TV was
 * switched off, which pauses the sound, while the box and the player stayed on.) The real player, on a simulated server.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TV)
class PausedStreamTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()

    @Before
    fun start() {
        // Ten minutes of silence as a WAV file, whatever the link is called: the player looks at what it gets
        val samples = 8000 * 600
        val wav = Buffer().writeUtf8("RIFF").writeIntLe(36 + samples).writeUtf8("WAVEfmt ").writeIntLe(16).writeShortLe(1).writeShortLe(1)
            .writeIntLe(8000).writeIntLe(8000).writeShortLe(1).writeShortLe(8).writeUtf8("data").writeIntLe(samples).write(ByteArray(samples) { 0x80.toByte() })
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(wav.clone())
        }
        server.start()
        Updates.resetForTests()
        seedChannels(context)
    }

    @After
    fun stop() {
        Updates.resetForTests()
        server.shutdown()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun <T> PlayerActivity.field(name: String): T {
        // (a "by mutableStateOf" property is kept in name$delegate)
        val f = runCatching { PlayerActivity::class.java.getDeclaredField(name) }.getOrElse { PlayerActivity::class.java.getDeclaredField("$name\$delegate") }
        f.isAccessible = true
        val v = f.get(this)
        @Suppress("UNCHECKED_CAST")
        return (if (v is androidx.compose.runtime.State<*>) v.value else v) as T
    }

    private val PlayerActivity.exo: ExoPlayer get() = field("player")
    private val PlayerActivity.open: Boolean get() = field("streamOpen")

    private fun ActivityScenario<PlayerActivity>.waitUntil(what: String, check: (PlayerActivity) -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        var ok = false
        while (!ok && System.currentTimeMillis() < end) {
            pass(50)
            onActivity { ok = check(it) }
            if (!ok) Thread.sleep(20)
        }
        assertTrue(what, ok)
    }

    private fun watching(tv: Boolean, block: (ActivityScenario<PlayerActivity>) -> Unit) {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, !tv)
        val base = server.url("/").toString()
        val queue = listOf(1, 2).map { Channel("${base}live/u/p/$it.ts", "Sport $it", "Hebrew") }
        ActivityScenario.launch<PlayerActivity>(PlayerActivity.intent(context, queue, 0, StreamFormat.Auto)).use { s ->
            s.onActivity { assertEquals(tv, it.isTelevision()) }
            s.waitUntil("the channel plays") { it.exo.isPlaying }
            block(s)
        }
    }

    private fun ActivityScenario<PlayerActivity>.pressOk() = onActivity {
        it.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun tvSwitchedOffClosesTheChannelAndOkOpensItAgain() = watching(tv = true) { s ->
        s.onActivity { it.exo.pause() }   // what Android does when the TV's sound output goes away
        pass(50_000)
        s.onActivity { assertTrue("too early", it.open) }
        pass(11_000)
        s.onActivity {
            assertFalse(AppLog.text(), it.open)
            assertEquals(Player.STATE_IDLE, it.exo.playbackState)
        }
        s.pressOk()
        s.waitUntil("OK plays the channel again") { it.open && it.exo.isPlaying }
        s.onActivity { assertFalse("the channel list stays closed", it.field("listOpen")) }
    }

    @Test
    fun aConnectionLostWhilePausedDoesNotStartItAgain() = watching(tv = true) { s ->
        s.onActivity {
            it.exo.pause()
            PlayerActivity::class.java.getDeclaredMethod("reconnectLive", String::class.java).apply { isAccessible = true }.invoke(it, "connection lost")
        }
        pass(120_000)
        s.onActivity { assertFalse(AppLog.text(), it.open || it.exo.playWhenReady) }
        s.pressOk()
        s.waitUntil("OK plays the channel again") { it.exo.isPlaying }
    }

    @Test
    fun okRightAfterThePausePlaysOn() = watching(tv = true) { s ->
        s.onActivity { it.exo.pause() }
        pass(5_000)
        s.pressOk()
        s.waitUntil("plays again") { it.exo.isPlaying }
        pass(70_000)
        s.onActivity { assertTrue("the old wait is over", it.open) }
    }

    @Test
    fun pausedThenLeftOnTheTv() = watching(tv = true, ::leavePaused)

    @Test
    @Config(sdk = [34], qualifiers = PHONE)
    fun pausedThenLeftOnThePhone() = watching(tv = false, ::leavePaused)

    private fun leavePaused(s: ActivityScenario<PlayerActivity>) {
        s.onActivity { it.exo.pause() }
        pass(5_000)
        s.moveToState(Lifecycle.State.CREATED)   // Home
        pass(61_000)
        s.onActivity { assertFalse(it.open) }
        s.moveToState(Lifecycle.State.RESUMED)
        s.waitUntil("opens again on return") { it.open && it.exo.isPlaying }
    }

    @Test
    fun playingIsLeftAlone() = watching(tv = true) { s ->
        pass(120_000)
        s.onActivity { assertTrue(it.open && it.exo.playWhenReady) }
    }

    @Test
    @Config(sdk = [34], qualifiers = PHONE)
    fun aPauseInFrontOfYouOnThePhoneStays() = watching(tv = false) { s ->
        s.onActivity { it.exo.pause() }
        pass(120_000)
        s.onActivity { assertTrue(it.open) }
    }

    @Test
    fun aNewVersionIsMentionedOverThePictureOnce() {
        Updates.resetForTests(UpdateInfo(999, "9.99", "https://h/x.apk", ""))
        watching(tv = true) { s ->
            s.waitUntil("the notice shows") { it.field<String?>("banner")?.contains("Livio 9.99 is ready") == true }
            pass(11_000)
            s.onActivity { assertEquals(null, it.field<String?>("banner")) }
            pass(130_000)
            s.onActivity { assertEquals(null, it.field<String?>("banner")) }
        }
    }
}
