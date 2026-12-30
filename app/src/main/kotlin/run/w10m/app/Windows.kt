package run.w10m.app

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.text.format.Formatter
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Where the parts of Windows are, and the processes that work on them. */
class Windows(private val context: Context) {
    /** Progress snapshot while probing mirrors or downloading the Windows image. */
    data class DownloadProgress(
        val fraction: Float?,
        val doneBytes: Long,
        val totalBytes: Long?,
        val bytesPerSec: Long?,
        val host: String?,
    )
    /** What is done with the drive: the first two by the app, the others by the unpacker. */
    enum class Work(val title: Int, val hint: Int) {
        DOWNLOAD(R.string.downloading, R.string.downloading_hint),
        COPY(R.string.copying, R.string.copying_hint),
        UNPACK(R.string.unpacking, R.string.unpacking_hint),
        REPAIR(R.string.repairing, R.string.repairing_hint),
        UPDATE(R.string.updating, R.string.updating_hint),
    }

    /** What the user is asked for a pack of Windows' files for, where the app has none in it. */
    enum class Ask(val title: Int, val text: Int) {
        INSTALL(R.string.ask_install, R.string.ask_install_text),
        REPAIR(R.string.ask_repair, R.string.ask_repair_text),
        UPDATE(R.string.ask_update, R.string.ask_update_text),
    }

    /** Windows' first start on a drive, in which it sets itself up. */
    enum class FirstStart { AHEAD, BEGUN, DONE }

    private val choices = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
    val phoneEdition = context.packageName == "run.w10m.app.phone"
    private val display get() = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
    val nativePanel: Boolean get() {
        val mode = display?.mode ?: return false
        return phoneEdition && mode.physicalWidth == PhoneLayout.Panel.EDGE.w &&
            mode.physicalHeight == PhoneLayout.Panel.EDGE.h
    }

    val refreshOptions: List<Int> get() {
        val screen = display
        val current = screen?.mode
        if (!phoneEdition || screen == null || current == null) return listOf(60)
        val rates = screen.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }.flatMap { listOf(it.refreshRate) + it.alternativeRefreshRates.toList() }
        return PhoneLayout.supportedRates(rates)
    }

    // Preserve phone.7 defaults and its GPU workaround without enabling sensors on new devices.
    private val legacyDefaults = phoneEdition && android.os.Build.MODEL == "PLK110"

    internal var refreshHz: Int
        get() {
            val options = refreshOptions
            return choices.getInt("refreshHz", if (legacyDefaults) 120 else 60).takeIf { it in options } ?: 60
        }
        set(hz) = choices.edit().putInt("refreshHz", hz).apply()

    internal var mobileWifi: Boolean
        get() = phoneEdition && choices.getBoolean("mobileWifi", legacyDefaults)
        set(enabled) = choices.edit().putBoolean("mobileWifi", enabled).apply()

    internal var mobileSensors: Boolean
        get() = phoneEdition && choices.getBoolean("mobileSensors", legacyDefaults)
        set(enabled) = choices.edit().putBoolean("mobileSensors", enabled).apply()

    internal var phoneMode: PhoneLayout.Mode
        get() {
            val saved = choices.getString(PhoneLayout.MODE, null)
            val mode = PhoneLayout.Mode.entries.firstOrNull { it.name == saved }
            if (nativePanel) return mode ?: PhoneLayout.Mode.ROUND
            return mode?.takeIf { it.panel == PhoneLayout.Panel.STOCK } ?: PhoneLayout.Mode.FIT
        }
        set(mode) = choices.edit().putString(PhoneLayout.MODE, mode.name).apply()

    /** The Windows shell selects its resource DLLs by panel name (07-graphics, 13.12).
     * Provide byte-identical copies under the name of this panel, inside the private drive.
     * Android on the PLK110 does not permit hard links here. Keep all originals untouched. */
    internal fun preparePanel(): PhoneLayout.Panel {
        val panel = phoneMode.panel
        if (!nativePanel || panel == PhoneLayout.Panel.STOCK || firstStart() != FirstStart.DONE) return PhoneLayout.Panel.STOCK
        // With 1272x2772, a file trace of dwm on the PLK110 showed a lookup for
        // ShellChromeAssets480x800.DLL. UIX uses this resource name for unfamiliar panels.
        val label = "480x800"
        return try {
            val root = drive.canonicalFile
            val system = File(root, "Windows/System32")
            var count = 0
            var bytes = 0L
            fun alias(src: File, dst: File) {
                if (!Files.isRegularFile(src.toPath(), LinkOption.NOFOLLOW_LINKS)) return
                if (!Files.exists(dst.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    val tmp = File.createTempFile("panel-", ".tmp", files)
                    try {
                        src.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                        Files.move(tmp.toPath(), dst.toPath())
                    } finally {
                        tmp.delete()
                    }
                }
                check(Files.isRegularFile(dst.toPath(), LinkOption.NOFOLLOW_LINKS) && dst.length() == src.length())
                check(sha256Of(dst) { false } == sha256Of(src) { false })
                bytes += src.length()
                count++
            }
            val dirs = listOf(system, File(root, "Windows/SysArm32")) +
                File(root, "Programs").listFiles().orEmpty().filter { it.isDirectory }
            for (dir in dirs) {
                if (!dir.isDirectory || dir.canonicalFile != dir) continue
                for (src in dir.listFiles().orEmpty()) {
                    if (src.name.endsWith("Assets1440x2560.dll") || src.name.endsWith("Res1440x2560.dll")) {
                        alias(src, File(dir, src.name.replace("1440x2560", label)))
                    }
                }
            }
            for (path in listOf("Windows/System32/backgrounds", "Windows/System32/lockscreen", "Programs/LockAndWallpaper")) {
                val dir = File(root, path)
                val src = File(dir, "1440x2560")
                val dst = File(dir, label)
                if (!src.isDirectory || src.canonicalFile != src || !dst.mkdir() && !dst.isDirectory || dst.canonicalFile != dst) continue
                for (asset in src.listFiles().orEmpty()) alias(asset, File(dst, asset.name))
            }
            check(File(system, "ShellChromeAssets$label.dll").isFile)
            Log.i(Session.TAG, "Panel ${panel.w}x${panel.h}, $count resources ($bytes bytes)")
            panel
        } catch (e: Exception) {
            Log.w(Session.TAG, "Panel resources unavailable, retaining 1440x2560", e)
            phoneMode = PhoneLayout.Mode.FIT
            PhoneLayout.Panel.STOCK
        }
    }

    var edgeStart: Boolean
        get() = choices.getBoolean(PhoneLayout.EDGE_START, context.packageName == "run.w10m.app.phone")
        set(on) = choices.edit().putBoolean(PhoneLayout.EDGE_START, on).apply()

    internal var edgeFeedback: Boolean
        get() = choices.getBoolean("edgeFeedback", false)
        set(on) = choices.edit().putBoolean("edgeFeedback", on).apply()

    /** Whether Start is drawn by the phone's GPU and not by the processor. Counts from the next start of Windows. */
    var gpu: Boolean
        get() = choices.getBoolean("gpu", legacyDefaults)
        set(on) = choices.edit().putBoolean("gpu", on).apply()

    /** Whether there is a choice: the driver is a file of ours on Windows' drive, and not every image has it. */
    fun gpuDriver(): Boolean = File(drive, "Windows/System32/pntd3d.dll").isFile

    private val libraries = File(context.applicationInfo.nativeLibraryDir)
    private val unpacker = File(libraries, "libw10mpack.so").path

    /** What the pack holds: the drive in `c`, and beside it security.bin and signed.tsv. Made by the unpacker, and complete if it is there. */
    val files = File(context.filesDir, "windows")
    val drive = File(files, "c")

    /** Where the unpacker works: a drive that is not complete yet, or the files of an update before they are put in place. */
    private val part = File(context.filesDir, "windows.part")

    /** Whether Windows' files are in the APK. They are not in one that is built without them, as those for everybody are. */
    val packed: Boolean by lazy {
        try {
            context.assets.openFd(PACK).close()
            true
        } catch (_: FileNotFoundException) {
            false
        }
    }

    /**
     * For an app without them: the pack that the user has chosen or downloaded. A copy, as it is needed again if the
     * unpacking or Windows' first start is cut off, and the file may be on a stick that is gone by then. If it is there, it is whole.
     */
    private val chosen = File(context.filesDir, PACK)
    private val chosenTag = File(context.filesDir, "$PACK.tag")
    private val chosenSha256 = File(context.filesDir, "$PACK.sha256")
    private val coming = File(context.filesDir, "$PACK.part")
    private val downloading = File(context.filesDir, "$PACK.dl")
    private val downloadingTag = File(context.filesDir, "$PACK.dl.tag")
    private val installedTagFile = File(files, ".w10m-tag")
    private val installedSha256File = File(files, ".w10m-sha256")
    private val overlayStampFile = File(files, ".w10m-overlay")
    val mirrors = GitHubMirrors(context, BuildConfig.IMAGE_REPO)

    /** Summary of small Windows overlay files bundled inside this APK. */
    data class OverlayInfo(val fileCount: Int, val totalBytes: Long)

    val overlayInfo: OverlayInfo by lazy {
        runCatching {
            var count = 0
            var bytes = 0L
            context.assets.open(OVERLAY_MANIFEST).bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val cols = line.split('\t')
                    if (cols.size >= 3) {
                        count++
                        bytes += cols[2].toLongOrNull() ?: 0L
                    }
                }
            }
            OverlayInfo(count, bytes)
        }.getOrDefault(OverlayInfo(0, 0L))
    }

    /** Whether a Windows drive image is currently unpacked on disk. */
    fun isImageInstalled(): Boolean = File(files, ".w10m-image").isFile

    /** Release tag and relative asset path on GitHub Releases for this APK build. */
    val imageTag: String = BuildConfig.IMAGE_TAG
    val imageAsset: String = BuildConfig.IMAGE_ASSET
    private val imagePath: String = "releases/download/$imageTag/$imageAsset"
    private val imageSha256Path: String = "$imagePath.sha256"

    val kernelLog = File(context.filesDir, "kernel.log")
    val unpackLog = File(context.filesDir, "unpack.log")

    /** The switch requests a GPU. The kernel logs the actual renderer, also after a fallback. */
    internal fun startRenderer(): String? = runCatching {
        val marker = "[start] drawn by "
        kernelLog.useLines { lines ->
            val last = lines.lastOrNull { it.contains(marker) }?.substringAfter(marker) ?: return@useLines null
            when {
                last.startsWith("WARP") -> context.getString(R.string.phone_warp)
                last.startsWith("GPU ") -> last.removePrefix("GPU ").take(80)
                else -> null
            }
        }
    }.getOrNull()

    /**
     * Programs to start as well once the kernel's screen is there, one to a line, `program<TAB>argument...`. For development:
     * `adb shell run-as run.w10m.app sh -c 'echo cmd.exe > files/start'`.
     */
    fun toStart(): List<String> = File(context.filesDir, "start").let { if (it.isFile) it.readLines().filter(String::isNotBlank) else emptyList() }

    /**
     * How far the first start is. What tells it is written down here and nowhere else. One that was cut off while it had
     * only BEGUN is not taken up again by Windows, and the drive has to become as it was; see [unpack].
     */
    fun firstStart(): FirstStart {
        val config = File(drive, "Windows/System32/config")
        return when {
            // The changes of the registry: Windows was started.
            !File(config, "POCKETNT.JOURNAL").exists() -> FirstStart.AHEAD
            // Made by the kernel when PhoneProvisioner is done.
            !File(config, "POCKETNT.SETUP").exists() -> FirstStart.BEGUN
            else -> FirstStart.DONE
        }
    }

    /**
     * Whether Windows does what it does only once: the first start, and the installing of the apps that come with it,
     * which goes on after that and is taken up again by the next start if it was cut off. The kernel marks the end of
     * both. The apps are installed only after the first pages that the user answers, and the second mark comes when Start is
     * there. If it does not come, something has gone wrong, and the device is kept awake for that no longer.
     */
    fun settingUp(): Boolean {
        val config = File(drive, "Windows/System32/config")
        if (firstStart() != FirstStart.DONE) return true
        if (File(config, "POCKETNT.APPS").isFile) return false
        val since = maxOf(File(config, "POCKETNT.SETUP").lastModified(), started)
        return System.currentTimeMillis() - since in 0..INSTALLING
    }

    /** The kernel announces the sound device at a start of Windows, and only when all apps are there: not in the first one. */
    fun soundComesLater() = File(drive, "Windows/System32/pntspeaker.dll").isFile && File(drive, "Windows/System32/config/POCKETNT.APPS").isFile

    /** When the kernel was started last. */
    @Volatile private var started = 0L

    /** What a pack would be good for, as the drive is now. */
    fun ask(): Ask = when {
        // The unpacker writes it last.
        !File(files, ".w10m-image").isFile -> Ask.INSTALL
        // The second: an update was cut off while it put its files in place, and what is there is neither the old nor the new.
        firstStart() == FirstStart.BEGUN || File(part, ".commit").isFile -> Ask.REPAIR
        else -> Ask.UPDATE
    }

    /** Whether Windows cannot start before a pack is downloaded or imported. */
    fun lacksPack() = !packed && !chosen.isFile && ask() != Ask.UPDATE

    /** Tag of the currently unpacked image, or null if installed by an older app before tag tracking existed. */
    fun installedImageTag(): String? =
        installedTagFile.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }?.ifEmpty { null }

    /** SHA-256 of the currently unpacked image (when installed from a release that published `.sha256`). */
    fun installedImageSha256(): String? =
        installedSha256File.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }?.ifEmpty { null }

    /**
     * Whether a newer GitHub Release image is available: either this APK targets a newer [imageTag] than what is
     * installed, or a refreshed `windows.w10p.sha256` was published on the current [imageTag]. One that the user has
     * put off counts only with [evenSkipped].
     */
    fun hasImageUpdate(evenSkipped: Boolean = false): Boolean {
        if (packed || ask() != Ask.UPDATE || chosen.isFile) return false
        val installed = installedImageTag()
        val tagUpdate = installed != imageTag && installed != "$LOCAL_TAG_PREFIX$imageTag"
        if (tagUpdate && (evenSkipped || choices.getString(SKIPPED_IMAGE_TAG, null) != imageTag)) return true

        val remoteSha = choices.getString(REMOTE_IMAGE_SHA256, null)
        val installedSha = installedImageSha256()
        if (remoteSha != null && installedSha != null && !remoteSha.equals(installedSha, ignoreCase = true)) {
            if (evenSkipped || choices.getString(SKIPPED_IMAGE_SHA256, null) != remoteSha) return true
        }
        return false
    }

    /** Remember that the user chose to boot with their existing image instead of downloading the current update. */
    fun skipImageUpdate() {
        val edit = choices.edit().putString(SKIPPED_IMAGE_TAG, imageTag)
        choices.getString(REMOTE_IMAGE_SHA256, null)?.let { edit.putString(SKIPPED_IMAGE_SHA256, it) }
        edit.apply()
    }

    /**
     * Non-blocking background check of `<asset>.sha256` on GitHub Release [imageTag] (via [GitHubMirrors]),
     * throttled to at most once every [REMOTE_CHECK_INTERVAL_MS]. Allows detecting an in-place image re-upload
     * without delaying Windows startup.
     */
    fun checkRemoteImageUpdateInBackground() {
        if (packed || ask() != Ask.UPDATE) return
        val now = System.currentTimeMillis()
        val last = choices.getLong(REMOTE_CHECK_AT, 0L)
        if (now - last in 0 until REMOTE_CHECK_INTERVAL_MS) return
        Thread({
            runCatching {
                val sha = fetchExpectedSha256(preferredBase = null) { false }
                val edit = choices.edit().putLong(REMOTE_CHECK_AT, System.currentTimeMillis())
                if (sha != null) edit.putString(REMOTE_IMAGE_SHA256, sha)
                edit.apply()
            }
        }, "image-check").start()
    }

    /** Abort an in-flight GitHub Release download (e.g. when the user switches to importing a local file). */
    fun cancelDownload() {
        mirrors.cancel()
    }

    /** How much of the image is there from a download that was stopped; the next one goes on from it. */
    fun downloaded(): Long = if (downloadingTag.isFile && runCatching { downloadingTag.readText().trim() }.getOrNull() == imageTag) downloading.length() else 0L

    private enum class Fetched { WHOLE, TOO_SLOW }

    /**
     * Downloads [imageAsset] from GitHub Release [imageTag] through [GitHubMirrors] (direct `github.com` or the
     * fastest reachable proxy for China users), with HTTP Range resume across mirrors, automatic failover when a
     * mirror fails or drops below [MIN_BYTES_PER_SECOND] over [SPEED_WINDOW_MS], optional SHA-256 verification
     * against `<asset>.sha256`, and pack-index verification before promoting it to [chosen].
     */
    fun download(cancelled: () -> Boolean, progress: (DownloadProgress) -> Unit) {
        // Drop any partial download left over from an earlier IMAGE_TAG so resume never mixes two files.
        val prevTag = downloadingTag.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
        if (prevTag != imageTag) {
            downloading.delete()
            downloadingTag.writeText(imageTag)
        }

        progress(DownloadProgress(null, if (downloading.isFile) downloading.length() else 0L, null, null, null))
        val tried = mutableSetOf<String>()
        val slow = mutableListOf<String>()
        var base = mirrors.first(imagePath, cancelled = cancelled)
        var patient = false
        var attempt = 0
        var verifiedSha256: String? = null

        while (true) {
            if (cancelled()) throw IOException("cancelled")
            attempt++
            tried += base
            val host = GitHubMirrors.hostOf(base)
            var officialNotFound = false
            val failure: IOException? = try {
                when (fetchFromBase(base, giveUpIfSlow = !patient, cancelled = cancelled, progress = progress)) {
                    Fetched.WHOLE -> {
                        val expectedSha = fetchExpectedSha256(preferredBase = base, cancelled = cancelled)
                        if (expectedSha != null) {
                            val actualSha = sha256Of(downloading, cancelled)
                            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                                // Pieces from disagreeing proxies, or a proxy serving a stale/corrupt file: restart.
                                downloading.delete()
                                IOException(context.getString(R.string.download_checksum))
                            } else {
                                verifiedSha256 = expectedSha
                                break
                            }
                        } else {
                            break
                        }
                    }
                    Fetched.TOO_SLOW -> {
                        slow += base
                        null
                    }
                }
            } catch (e: OfficialNotFoundException) {
                officialNotFound = true
                e
            } catch (e: SpaceException) {
                throw e
            } catch (e: IOException) {
                if (cancelled()) throw e
                IOException("$host: ${e.message ?: e.javaClass.simpleName}", e)
            }

            if (officialNotFound) throw failure!!
            Log.i(Session.TAG, "download from $host stopped at ${downloading.length()} bytes: ${failure?.message ?: "too slow"}")
            if (attempt >= MAX_DOWNLOAD_ATTEMPTS) {
                throw failure ?: IOException(context.getString(R.string.download_too_slow))
            }
            progress(DownloadProgress(null, if (downloading.isFile) downloading.length() else 0L, null, null, null))
            val next = mirrors.next(imagePath, tried, cancelled = cancelled)
                ?: slow.firstOrNull()?.also { patient = true }
            base = next ?: throw failure ?: IOException(context.getString(R.string.download_no_mirror))
        }

        if (cancelled()) throw IOException("cancelled")

        // Verify pack footer & index, and confirm there is enough space to unpack.
        try {
            RandomAccessFile(downloading, "r").channel.use { ch -> endOf(ch, ch.size()) }
            val unpacked = look(downloading)
            val need = RESERVE + if (ask() == Ask.INSTALL && !part.exists()) unpacked else 0L
            if (context.filesDir.usableSpace < need) throw IOException(tooFull(context.filesDir.usableSpace, need))
        } catch (e: IOException) {
            if (e.message == context.getString(R.string.pack_wrong)) {
                downloading.delete()
                downloadingTag.delete()
            }
            throw e
        }

        chosen.delete()
        if (!downloading.renameTo(chosen)) throw IOException("$chosen")
        downloadingTag.delete()
        chosenTag.writeText(imageTag)
        if (verifiedSha256 != null) chosenSha256.writeText(verifiedSha256) else chosenSha256.delete()
        choices.edit()
            .remove(SKIPPED_IMAGE_TAG)
            .remove(SKIPPED_IMAGE_SHA256)
            .apply()
    }

    private class OfficialNotFoundException(message: String) : IOException(message)
    private class SpaceException(message: String) : IOException(message)

    private fun fetchFromBase(
        base: String,
        giveUpIfSlow: Boolean,
        cancelled: () -> Boolean,
        progress: (DownloadProgress) -> Unit,
    ): Fetched {
        val host = GitHubMirrors.hostOf(base)
        var resumeFrom = if (downloading.isFile) downloading.length() else 0L
        var retriedRange = false

        while (true) {
            if (cancelled()) throw IOException("cancelled")
            val url = GitHubMirrors.urlOf(base, imagePath)
            val conn = mirrors.open(
                url,
                rangeHeader = if (resumeFrom > 0L) "bytes=$resumeFrom-" else null,
                cancelled = cancelled,
            )
            try {
                val code = conn.responseCode
                val contentType = conn.contentType.orEmpty()
                // A proxy's own HTML rate-limit / error page instead of the binary pack.
                if ((code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) &&
                    contentType.startsWith("text/", ignoreCase = true)
                ) {
                    throw IOException("served HTML/text instead of $imageAsset")
                }
                when (code) {
                    HttpURLConnection.HTTP_OK -> {
                        val total = conn.contentLengthLong.takeIf { it > 0L }
                        checkDownloadSpace(total)
                        return streamToFile(conn, downloading, append = false, start = 0L, total = total, host = host, giveUpIfSlow = giveUpIfSlow, cancelled = cancelled, progress = progress)
                    }
                    HttpURLConnection.HTTP_PARTIAL -> {
                        val parsed = parseContentRange(conn.getHeaderField("Content-Range"))
                        val total = parsed?.second ?: conn.contentLengthLong.takeIf { it > 0L }?.let { resumeFrom + it }
                        if (parsed != null && parsed.first != resumeFrom) {
                            if (retriedRange) throw IOException("unexpected range (${conn.getHeaderField("Content-Range")})")
                            retriedRange = true
                            downloading.delete()
                            resumeFrom = 0L
                            continue
                        }
                        checkDownloadSpace(total?.let { (it - resumeFrom).coerceAtLeast(0L) })
                        return streamToFile(conn, downloading, append = true, start = resumeFrom, total = total, host = host, giveUpIfSlow = giveUpIfSlow, cancelled = cancelled, progress = progress)
                    }
                    416 -> { // Range Not Satisfiable
                        val total = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                        if (total != null && resumeFrom == total) return Fetched.WHOLE
                        if (!retriedRange) {
                            retriedRange = true
                            downloading.delete()
                            resumeFrom = 0L
                            continue
                        }
                        throw IOException(context.getString(R.string.download_http, code))
                    }
                    HttpURLConnection.HTTP_NOT_FOUND -> {
                        val msg = context.getString(R.string.download_not_found, imageAsset, imageTag)
                        if (base == mirrors.official) throw OfficialNotFoundException(msg)
                        throw IOException("HTTP 404")
                    }
                    else -> throw IOException(context.getString(R.string.download_http, code))
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun checkDownloadSpace(remainingBytes: Long?) {
        if (remainingBytes == null) return
        val need = remainingBytes + RESERVE
        if (context.filesDir.usableSpace < need) throw SpaceException(tooFull(context.filesDir.usableSpace, need))
    }

    private fun streamToFile(
        conn: HttpURLConnection,
        dest: File,
        append: Boolean,
        start: Long,
        total: Long?,
        host: String,
        giveUpIfSlow: Boolean,
        cancelled: () -> Boolean,
        progress: (DownloadProgress) -> Unit,
    ): Fetched {
        RandomAccessFile(dest, "rw").use { out ->
            if (append) out.seek(start) else out.setLength(0L)
            val buf = ByteArray(1 shl 18) // 256 KB
            var done = start
            var lastReported = 0L
            var windowStart = SystemClock.uptimeMillis()
            var windowBytes = 0L
            var speedStart = windowStart
            var speedBytes = 0L
            var currentSpeed: Long? = null

            progress(DownloadProgress(total?.let { (done.toFloat() / it).coerceIn(0f, 1f) }, done, total, null, host))
            conn.inputStream.use { input ->
                while (true) {
                    if (cancelled()) throw IOException("cancelled")
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    windowBytes += n
                    speedBytes += n
                    val now = SystemClock.uptimeMillis()
                    val speedElapsed = now - speedStart
                    if (speedElapsed >= 1_000L) {
                        currentSpeed = speedBytes * 1_000L / speedElapsed
                        speedStart = now
                        speedBytes = 0L
                    }
                    if (now - lastReported >= 200L || (total != null && done >= total)) {
                        lastReported = now
                        progress(DownloadProgress(total?.let { (done.toFloat() / it).coerceIn(0f, 1f) }, done, total, currentSpeed, host))
                    }
                    val windowElapsed = now - windowStart
                    if (windowElapsed >= SPEED_WINDOW_MS) {
                        if (giveUpIfSlow && windowBytes * 1_000L / windowElapsed < MIN_BYTES_PER_SECOND) {
                            out.fd.sync()
                            return Fetched.TOO_SLOW
                        }
                        windowStart = now
                        windowBytes = 0L
                    }
                }
            }
            out.fd.sync()
            if (total != null && done < total) throw IOException(context.getString(R.string.pack_cut_off))
            progress(DownloadProgress(1f, done, total ?: done, currentSpeed, host))
            return Fetched.WHOLE
        }
    }

    private fun fetchExpectedSha256(preferredBase: String?, cancelled: () -> Boolean): String? {
        val tried = mutableSetOf<String>()
        var base: String? = preferredBase ?: mirrors.first(imagePath, cancelled = cancelled)
        while (base != null && tried.size < 4) {
            if (cancelled()) return null
            tried += base
            var conn: HttpURLConnection? = null
            try {
                conn = mirrors.open(
                    GitHubMirrors.urlOf(base, imageSha256Path),
                    connectTimeoutMs = 8_000,
                    readTimeoutMs = 10_000,
                    trackActive = false,
                    cancelled = cancelled,
                )
                val code = conn.responseCode
                val contentType = conn.contentType.orEmpty()
                if (code == HttpURLConnection.HTTP_OK && !contentType.startsWith("text/html", ignoreCase = true)) {
                    val text = conn.inputStream.bufferedReader().use { it.readText().take(4096) }
                    if (!text.contains("<html", ignoreCase = true)) {
                        val hex = Regex("\\b[0-9a-fA-F]{64}\\b").find(text)?.value
                        if (hex != null) return hex.lowercase()
                    }
                } else if (code == HttpURLConnection.HTTP_NOT_FOUND && base == mirrors.official) {
                    return null
                }
            } catch (_: Exception) {
                // Try next mirror
            } finally {
                conn?.disconnect()
            }
            base = mirrors.next(imagePath, tried, cancelled = cancelled)
        }
        return null
    }

    private fun sha256Of(file: File, cancelled: () -> Boolean): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 18)
        FileInputStream(file).use { input ->
            while (true) {
                if (cancelled()) throw IOException("cancelled")
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun parseContentRange(header: String?): Pair<Long, Long>? {
        val m = header?.let { Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+)").find(it) } ?: return null
        return m.groupValues[1].toLong() to m.groupValues[3].toLong()
    }

    private fun parseContentRangeTotal(header: String?): Long? =
        header?.let { Regex("bytes\\s+\\*/(\\d+)").find(it)?.groupValues?.get(1)?.toLong() }

    /** The name of a file that the user has chosen, and whether it can be a pack at all. Blocks; throws what the user is to be told. */
    fun check(pack: Uri): String {
        val source = context.contentResolver.openFileDescriptor(pack, "r") ?: throw FileNotFoundException("$pack")
        ParcelFileDescriptor.AutoCloseInputStream(source).channel.use { if (source.statSize >= 0) endOf(it, source.statSize) }
        return context.contentResolver.query(pack, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: PACK
    }

    /** Whether the app ended while it copied a pack. Asked once: what there is of the copy goes. */
    fun copyCutOff(): Boolean = coming.delete()

    /**
     * Copies the pack that the user has chosen into the app. Blocks until it is there. How much is done is null as long
     * as that cannot be said.
     */
    fun take(pack: Uri, progress: (Float?) -> Unit) {
        coming.delete()
        val source = context.contentResolver.openFileDescriptor(pack, "r") ?: throw FileNotFoundException("$pack")
        try {
            val size = source.statSize // less than 0: it comes through a pipe
            ParcelFileDescriptor.AutoCloseInputStream(source).channel.use { from ->
                RandomAccessFile(coming, "rw").channel.use { to ->
                    if (size >= 0) {
                        // The end first: it says whether this is a pack, and how much is in it. So nobody waits for half a
                        // gigabyte only to hear that it is the wrong file, or that there is no space.
                        val end = endOf(from, size)
                        from.position(end)
                        to.position(end)
                        copy(from, to, size - end) {}
                        val unpacked = look(coming)
                        chosen.delete()
                        // How much an update needs only the unpacker can say, and the same goes for what was begun already.
                        val need = end + RESERVE + if (ask() == Ask.INSTALL && !part.exists()) unpacked else 0
                        if (context.filesDir.usableSpace < need) throw IOException(tooFull(context.filesDir.usableSpace, need))
                        from.position(0)
                        to.position(0)
                        copy(from, to, end) { progress(it.toFloat() / end) }
                    } else {
                        copy(from, to, Long.MAX_VALUE) {}
                        look(coming)
                    }
                    to.force(true)
                }
            }
            if (!coming.renameTo(chosen)) throw IOException("$chosen")
            downloading.delete()
            downloadingTag.delete()
            chosenTag.writeText("$LOCAL_TAG_PREFIX$imageTag")
            chosenSha256.delete()
            choices.edit().remove(SKIPPED_IMAGE_TAG).remove(SKIPPED_IMAGE_SHA256).apply()
        } finally {
            coming.delete()
        }
    }

    /** Where the index begins, which is all but the last 56 bytes of the rest; see crates/w10m-pack/src/index.rs. */
    private fun endOf(pack: FileChannel, size: Long): Long {
        val tail = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        while (size >= 56 && tail.hasRemaining() && pack.read(tail, size - tail.remaining()) > 0) Unit
        if (tail.hasRemaining() || String(tail.array(), 48, 8, Charsets.ISO_8859_1) != "W10MPAK1") throw IOException(context.getString(R.string.pack_wrong))
        return tail.getLong(0).takeIf { it in 0..size - 56 } ?: throw IOException(context.getString(R.string.pack_wrong))
    }

    private fun copy(from: FileChannel, to: FileChannel, size: Long, told: (Long) -> Unit) {
        val b = ByteBuffer.allocateDirect(1 shl 20)
        var done = 0L
        while (done < size) {
            b.clear().limit(minOf(size - done, b.capacity().toLong()).toInt())
            if (from.read(b) < 0) break
            b.flip()
            done += b.remaining()
            while (b.hasRemaining()) to.write(b)
            told(done)
        }
        // A stick was pulled out.
        if (done < size && size != Long.MAX_VALUE) throw IOException(context.getString(R.string.pack_cut_off))
    }

    /** Has the unpacker look at a pack, of which only the end has to be there. Gives how many bytes are in it. */
    private fun look(pack: File): Long {
        val process = ProcessBuilder(unpacker, "info", pack.path).redirectError(unpackLog).start()
        // A line for each block: number, codec, size -> size in the pack.
        val block = Regex("(\\d+) +->")
        val size = process.inputStream.bufferedReader().useLines { lines -> lines.sumOf { block.find(it)?.groupValues?.get(1)?.toLong() ?: 0L } }
        if (process.waitFor() != 0) throw IOException(context.getString(R.string.pack_wrong))
        return size
    }

    private fun tooFull(free: Long, need: Long) =
        context.getString(R.string.pack_space, Formatter.formatFileSize(context, free), Formatter.formatFileSize(context, need))

    /** The copy of the pack goes as soon as nothing can need it again. */
    fun tidy() {
        if (firstStart() == FirstStart.DONE) {
            chosen.delete()
            chosenTag.delete()
            chosenSha256.delete()
        }
    }

    /** Why this device cannot run Windows at all, null if nothing is known against it. */
    fun unfit(): String? {
        // Images and views of Windows are placed and protected in units of 4 KB.
        val page = Os.sysconf(OsConstants._SC_PAGESIZE)
        return if (page == 4096L) null else context.getString(R.string.unfit_pages, page / 1024)
    }

    /**
     * Makes the drive ready to start: unpacks it if it is not there yet; brings it to the version that the app has now,
     * and leaves what Windows and the user have made or changed; and puts it back to how it was unpacked if the first start
     * was cut off. What was interrupted goes on where it was. Blocks until it is done. How much is done is null as long
     * as that cannot be said.
     */
    fun unpack(started: (Process) -> Unit, progress: (Work, Float?) -> Unit) {
        val (pack, at, size) = if (packed) {
            // From a build without them, which this one has taken the place of.
            chosen.delete()
            coming.delete()
            // Stored in the APK as it is: the unpacker reads it from there.
            context.assets.openFd(PACK).use { Triple(Os.readlink("/proc/self/fd/${it.parcelFileDescriptor.fd}"), it.startOffset, it.length) }
        } else if (chosen.isFile) {
            Triple(chosen.path, 0L, chosen.length())
        } else {
            // Windows is there and stays as it is. An update that was cut off before it changed anything cannot go on.
            part.deleteRecursively()
            return
        }
        val how = if (firstStart() == FirstStart.BEGUN) listOf("--update", "--repair") else listOf("--update")
        val process = ProcessBuilder(
            listOf(unpacker, "unpack", pack, files.path, "--at", "$at", "--size", "$size", "--progress") + how,
        ).redirectError(unpackLog).start()
        started(process)
        var error: String? = null
        process.inputStream.bufferedReader().forEachLine { line ->
            val f = line.split(" ", limit = 5)
            when (f[0]) {
                // How much there is to unpack shows only after everything was looked at.
                "p" -> progress(Work.valueOf(f[3].uppercase()), if (f[4] == "checking") null else f[1].toFloat() / f[2].toFloat().coerceAtLeast(1f))
                "d" -> unpackLog.appendText("$line\n")
                "e" -> error = line.substring(2)
            }
        }
        val pendingTag = if (packed) imageTag else chosenTag.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
        val pendingSha = if (packed) null else chosenSha256.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
        val code = process.waitFor()
        if (code != 0) throw IOException(error?.let(::plainly) ?: context.getString(R.string.unpack_ended, code))
        if (files.isDirectory) {
            if (!pendingTag.isNullOrEmpty()) runCatching { installedTagFile.writeText(pendingTag) }
            if (!pendingSha.isNullOrEmpty()) runCatching { installedSha256File.writeText(pendingSha) }
            else if (pendingTag != null) runCatching { installedSha256File.delete() }
        }
        tidy()
    }

    /** What the unpacker says, in the user's words where the user can do something about it. A damaged copy is of no more use. */
    private fun plainly(error: String): String {
        SPACE.matchEntire(error)?.destructured?.let { (free, need) -> return tooFull(free.toLong() shl 20, need.toLong() shl 20) }
        if (packed || !DAMAGED.containsMatchIn(error)) return error
        chosen.delete()
        chosenTag.delete()
        chosenSha256.delete()
        return context.getString(R.string.pack_damaged)
    }

    /** Boots the phone. The kernel serves its screen on the abstract socket `socket`; see [Link]. */
    fun startKernel(socket: String, width: Int, height: Int, hz: Int): Process {
        patchXboxConfig()
        syncOverlay()
        kernelLog.renameTo(File(context.filesDir, "kernel.last.log")) // what a restart was for
        started = System.currentTimeMillis()
        val limited = !limit.lifted()
        spare = if (limited) List(SPARE) { ProcessBuilder("/system/bin/cat").start() } else emptyList()
        return ProcessBuilder(
            File(libraries, "libpocketnt.so").path,
            "--root", drive.path, "--log", kernelLog.path, "-v", "--no-console", "--session", socket, "--boot",
        ).directory(context.filesDir).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(kernelLog)).apply {
            environment()["TMPDIR"] = context.cacheDir.path
            environment()["POCKETNT_SCREEN_SIZE"] = "${width}x$height"
            environment()["POCKETNT_REFRESH_HZ"] = hz.toString()
            if (mobileWifi && firstStart() == FirstStart.DONE) environment()["POCKETNT_MOBILE_WLAN"] = "1"
            environment()["POCKETNT_LOG_LIMIT"] = "4000000"
            // Said in either case: a kernel that is older than the driver takes it for every program if nothing is said.
            val useGpu = gpu && gpuDriver()
            environment()["POCKETNT_GPU"] = if (useGpu) "1" else "0"
            // On PLK110, the bundled pntgpu --probe reports "no such memory" with the
            // external-FD arena on Adreno 840. The driver's copy path passes its self-test.
            if (legacyDefaults && useGpu) environment()["POCKETNT_GPU_MEMORY"] = "copy"
            // How many processes Windows may have. The kernel ends suspended apps before it goes over, as Windows does
            // when memory is short.
            environment()["POCKETNT_PROCESSES"] = if (limited) "$PROCESSES" else "0"
            environment()["POCKETNT_SUSPENDED"] = "${suspendedApps()}"
            if (limited) environment()["POCKETNT_CANARY"] = spare.mapNotNull(::pidOf).joinToString(",")
            environment()["POCKETNT_LOGTIME"] = "1"  // seconds before each line, to see what waits for what
        }.start()
    }

    /**
     * Removes the expired SmartGlass signature line from Xbox's bundled `7.rsrc` (expirationDate 2024-01-01) so
     * `Microsoft.Xbox.SmartGlass.dll` takes its unsigned configuration path and Xbox opens normally.
     */
    private fun patchXboxConfig() {
        fun childIgnoreCase(dir: File, name: String): File? =
            dir.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }

        val windowsApps = childIgnoreCase(drive, "Data")
            ?.let { childIgnoreCase(it, "Programs") }
            ?.let { childIgnoreCase(it, "WindowsApps") }
            ?: return
        val xboxDirs = windowsApps.listFiles { f ->
            f.isDirectory && f.name.startsWith("Microsoft.XboxApp_", ignoreCase = true)
        } ?: return
        for (pkg in xboxDirs) {
            val rsrc = childIgnoreCase(pkg, "_Resources")?.let { childIgnoreCase(it, "7.rsrc") } ?: continue
            if (!rsrc.isFile) continue
            runCatching {
                val text = rsrc.readText(Charsets.UTF_8)
                val marker = "// SGSignature:"
                if (!text.contains(marker)) return@runCatching
                val updated = text.lineSequence().filterNot { it.startsWith(marker) }.joinToString("\r\n")
                rsrc.writeText(updated, Charsets.UTF_8)
            }
        }
    }

    /**
     * Syncs small Windows drivers, ARM32 forwarders, built-in apps, and patch DLLs bundled inside the APK
     * (`assets/overlay/`) onto the unpacked Windows drive. Missing or outdated files are updated atomically
     * before the kernel boots, so users receive fixes through APK updates without re-downloading `windows.w10p`.
     */
    private fun syncOverlay() {
        val imageMarker = File(files, ".w10m-image")
        if (!imageMarker.isFile || !drive.isDirectory) return
        val manifestHash = runCatching {
            context.assets.open(OVERLAY_MANIFEST_SHA256).bufferedReader().use { it.readText().trim() }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return

        val stamp = "$manifestHash|${imageMarker.lastModified()}|${imageMarker.length()}"
        val currentStamp = overlayStampFile.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
        if (currentStamp == stamp) return

        val entries = runCatching {
            context.assets.open(OVERLAY_MANIFEST).bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val cols = line.split('\t')
                    if (cols.size >= 3) Triple(cols[0], cols[1], cols[2].toLongOrNull() ?: -1L) else null
                }.toList()
            }
        }.getOrNull() ?: return

        val hasW10MPrograms = File(drive, "Programs/W10M").isDirectory
        val hasSysArm32 = File(drive, "Windows/SysArm32").isDirectory
        val hasSystem32 = File(drive, "Windows/System32").isDirectory
        var updated = 0
        var unchanged = 0
        var skipped = 0
        var failed = false
        val part = File(files, "overlay.part")

        for ((rel, expectedSha, expectedSize) in entries) {
            if (rel.isEmpty() || rel.startsWith("/") || rel.contains("..")) continue
            val applicable = when {
                rel.startsWith("Programs/W10M/") -> hasW10MPrograms
                rel.startsWith("Windows/SysArm32/") -> hasSysArm32
                rel.startsWith("Windows/System32/") -> hasSystem32
                else -> true
            }
            if (!applicable) {
                skipped++
                continue
            }
            val to = File(drive, rel)
            val matches = to.isFile &&
                (expectedSize < 0L || to.length() == expectedSize) &&
                runCatching { sha256Of(to) { false }.equals(expectedSha, ignoreCase = true) }.getOrDefault(false)
            if (matches) {
                unchanged++
                continue
            }
            try {
                to.parentFile?.mkdirs()
                context.assets.open("$OVERLAY_DIR/$rel").use { from ->
                    part.outputStream().use { out ->
                        from.copyTo(out)
                        out.fd.sync()
                    }
                }
                if ((expectedSize < 0L || part.length() == expectedSize) &&
                    sha256Of(part) { false }.equals(expectedSha, ignoreCase = true) && part.renameTo(to)) {
                    updated++
                } else {
                    part.delete()
                    failed = true
                }
            } catch (e: IOException) {
                part.delete()
                failed = true
                Log.w(Session.TAG, "overlay failed for $rel: ${e.message}")
            }
        }

        Log.i(Session.TAG, "overlay synced: updated=$updated, unchanged=$unchanged, skipped=$skipped")
        if (!failed) runCatching { overlayStampFile.writeText(stamp) }
    }

    /**
     * Started just before the kernel, only to be there. When all apps together have more than 32 child processes, Android
     * ends those first that it has known longest. That would be the kernel's host, and with it all of Windows; so it is
     * one of these, and the kernel, which looks after them, then makes do with fewer processes. They wait for input that
     * never comes, and end with the app.
     */
    private var spare = emptyList<Process>()

    /** How many apps that are not in front may stay in memory. Each has 30 to 200 MB; Windows does not hear that Android has little left. */
    private fun suspendedApps(): Int {
        val info = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val gigabytes = info.totalMem / 1e9 // a phone sold with 6 GB says 5.4 to 5.9
        return if (gigabytes < 4.5) 3 else if (gigabytes < 7) 5 else 8
    }

    private fun pidOf(p: Process): Int? = Regex("pid=(\\d+)").find("$p")?.groupValues?.get(1)?.toInt()

    val limit = ChildLimit(context)

    /** Why the kernel ended. */
    fun why(code: Int): String = when (code) {
        128 + OsConstants.SIGKILL -> context.getString(if (limit.lifted()) R.string.ended_killed else R.string.ended_limit)
        128 + OsConstants.SIGSYS -> context.getString(R.string.ended_forbidden)
        else -> context.getString(R.string.ended_code, code)
    } + "\n\n" + tail(kernelLog, 600)

    fun end(process: Process, byItself: Boolean) {
        val old = spare
        spare = emptyList()
        if (!byItself || !process.waitFor(2, TimeUnit.SECONDS)) process.destroy()
        if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        old.forEach(Process::destroy)
        endStrays()
    }

    /** Ends processes of ours that a killed app left behind, and the kernel's that outlive their session. */
    fun endStrays() {
        val self = android.os.Process.myPid()
        for (p in File("/proc").listFiles().orEmpty()) {
            val pid = p.name.toIntOrNull() ?: continue
            if (pid == self) continue
            // Other users' processes cannot be read.
            val program = runCatching { Os.readlink("$p/exe") }.getOrNull() ?: continue
            if (File(program).parentFile == libraries) android.os.Process.killProcess(pid)
        }
    }

    companion object {
        /** The asset, and the copy. */
        private const val PACK = "windows.w10p"
        private const val OVERLAY_DIR = "overlay"
        private const val OVERLAY_MANIFEST = "overlay-manifest.tsv"
        private const val OVERLAY_MANIFEST_SHA256 = "overlay-manifest.sha256"

        private const val SKIPPED_IMAGE_TAG = "skipped_image_tag"
        private const val SKIPPED_IMAGE_SHA256 = "skipped_image_sha256"
        private const val REMOTE_IMAGE_SHA256 = "remote_image_sha256"
        private const val REMOTE_CHECK_AT = "remote_image_check_at"
        const val LOCAL_TAG_PREFIX = "local:"

        /** Mirror failover & speed watchdog parameters (matching WindySha/Ditto `UpdateClient`). */
        private const val MIN_BYTES_PER_SECOND = 48L * 1024
        private const val SPEED_WINDOW_MS = 20_000L
        private const val MAX_DOWNLOAD_ATTEMPTS = 12
        private const val REMOTE_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

        /** What the unpacker leaves free, too. */
        private const val RESERVE = 100L shl 20

        /** From crates/w10m-pack: unpack.rs; index.rs, lzma.rs and cm.rs. */
        private val SPACE = Regex("not enough space: (\\d+) MB are free, (\\d+) MB are needed")
        private val DAMAGED = Regex("damaged|an? (empty )?block |than expected|beyond the block")

        private const val INSTALLING = 20 * 60 * 1000L

        /** Of the 32 child processes that Android leaves to all apps: these, two for other apps, and Windows' own. */
        private const val SPARE = 2
        private const val PROCESSES = 28

        /** The end of a log, whole lines. */
        fun tail(file: File, bytes: Int): String = try {
            RandomAccessFile(file, "r").use {
                val from = (it.length() - bytes).coerceAtLeast(0)
                val b = ByteArray((it.length() - from).toInt())
                it.seek(from)
                it.readFully(b)
                String(b).let { s -> if (from > 0) s.substringAfter('\n') else s }
            }
        } catch (_: IOException) {
            ""
        }
    }
}
