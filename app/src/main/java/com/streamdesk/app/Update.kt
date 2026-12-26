package com.streamdesk.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL

/** A newer version of the app: what the update file says. */
data class UpdateInfo(val code: Int, val name: String, val apkUrl: String, val notes: String)

/**
 * "A new version is available". The app reads a small file (`update.json`) and, when it names a newer version, says so
 * and offers the download link; installing stays with the browser and Android's installer, as for the first install.
 */
object Updates {
    const val UPDATE_URL = "https://raw.githubusercontent.com/yanivr9/livio/main/dist/update.json"

    /** The newest APK, short enough to type with a remote in the Downloader app on a TV box. */
    const val SHORT_DOWNLOAD = "github.com/yanivr9/livio/raw/main/dist/StreamDesk.apk"

    fun parse(text: String, baseUrl: String = UPDATE_URL): UpdateInfo? {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val code = o.optInt("versionCode", 0)
        val apk = o.optString("apk")
        if (code <= 0 || apk.isBlank()) return null
        val absolute = runCatching { URL(URL(baseUrl), apk).toString() }.getOrNull() ?: return null
        if (!absolute.startsWith("https://")) return null
        return UpdateInfo(code, o.optString("versionName", code.toString()), absolute, o.optString("notes"))
    }

    fun isNewer(info: UpdateInfo, installedCode: Int) = info.code > installedCode

    @Suppress("DEPRECATION")
    fun installedCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode

    /** The newer version if there is one, null if you are up to date. Throws when the server can't be reached. */
    suspend fun check(context: Context, force: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        // Opening the app again (or turning the phone) doesn't ask GitHub again within half an hour
        lastCheck?.let { (at, info) -> if (!force && System.currentTimeMillis() - at < RECHECK_MS) return@withContext info }
        val text = fetchText(UPDATE_URL).text
        val info = parse(text) ?: throw IllegalStateException("The update file isn't valid.")
        info.takeIf { isNewer(it, installedCode(context)) }.also { lastCheck = System.currentTimeMillis() to it }
    }

    /**
     * Whether to bring up [info] now: a version is offered once, then again a day later if the app is still open.
     * [offered] is the page on the channels screen, [told] the line over the picture on a TV.
     */
    fun shouldOffer(info: UpdateInfo, now: Long = System.currentTimeMillis()) = offeredAt.isDue(info, now)
    fun offered(info: UpdateInfo, now: Long = System.currentTimeMillis()) { offeredAt = info.code to now }

    /** Not when the page itself was shown today. */
    fun shouldTell(info: UpdateInfo, now: Long = System.currentTimeMillis()) = toldAt.isDue(info, now) && shouldOffer(info, now)
    fun told(info: UpdateInfo, now: Long = System.currentTimeMillis()) { toldAt = info.code to now }

    private fun Pair<Int, Long>?.isDue(info: UpdateInfo, now: Long) =
        this == null || first != info.code || now - second >= REMIND_MS

    internal fun resetForTests(found: UpdateInfo? = null) {
        offeredAt = null
        toldAt = null
        lastCheck = found?.let { System.currentTimeMillis() to it }
    }

    @Volatile private var offeredAt: Pair<Int, Long>? = null
    @Volatile private var toldAt: Pair<Int, Long>? = null

    /** How often an app that stays open looks for a new version. */
    const val LOOK_AGAIN_MS = 6 * 60 * 60_000L
    private const val REMIND_MS = 24 * 60 * 60_000L
    const val RECHECK_MS = 30 * 60_000L
    @Volatile private var lastCheck: Pair<Long, UpdateInfo?>? = null

    /**
     * Opens the new version's download link in the browser (phones). The app doesn't install anything itself: an app that
     * can install other apps is what Play Protect blocks on boxes like the Mi Box. Returns false when there's no browser (TVs).
     */
    fun openDownload(context: Context, info: UpdateInfo): Boolean =
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
}
