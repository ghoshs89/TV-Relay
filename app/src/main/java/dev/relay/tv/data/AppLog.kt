package dev.relay.tv.data

import android.content.Context
import android.os.Build
import android.util.Log
import dev.relay.tv.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Troubleshooting log with a hard disk budget.
 *
 *  - Always: the last [RING_SIZE] lines in memory and logcat, and information, warning and error
 *    lines in relay.log, so the story survives a freeze or force-close. At [MAX_FILE_BYTES] it
 *    rotates to relay.1.log (the older file is deleted), so disk use never exceeds ~1 MB.
 *  - When "Save detailed logs" is on: debug lines are saved too. That switches itself off after
 *    24 hours so a forgotten toggle can't run forever.
 *  - Crashes: one crash.txt, overwritten each time, capped at [MAX_CRASH_BYTES].
 *  - Every line is scrubbed of the username, password and tokens before it's stored.
 */
object AppLog {
    private const val RING_SIZE = 1500
    private const val MAX_FILE_BYTES = 512L * 1024
    private const val MAX_CRASH_BYTES = 64 * 1024
    private const val CRASH_RESERVE_BYTES = 2 * 1024 * 1024
    const val SAVE_WINDOW_MS = 24L * 3600_000

    private val ring = ArrayDeque<String>(RING_SIZE)
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "relay-log").apply { isDaemon = true } }
    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    private var dir: File? = null

    /** Epoch millis until which lines are saved to disk; 0 = off. */
    @Volatile var saveUntil: Long = 0L

    /** Device and library facts added to shared logs (set by the app at startup). */
    @Volatile var stateDump: () -> String = { "" }

    /** Values that must never reach a log line (set by the app at startup). */
    @Volatile var secrets: () -> List<String> = { emptyList() }

    val saving: Boolean get() = System.currentTimeMillis() < saveUntil
    val directory: File? get() = dir
    private val current: File? get() = dir?.let { File(it, "relay.log") }
    private val previous: File? get() = dir?.let { File(it, "relay.1.log") }
    val crashFile: File? get() = dir?.let { File(it, "crash.txt") }

    fun init(ctx: Context) {
        // App-specific external storage when available so `adb pull` can reach it; no permission needed.
        dir = (ctx.getExternalFilesDir("logs") ?: File(ctx.filesDir, "logs")).also { it.mkdirs() }
        installCrashHandler()
        i("App", "Relay ${BuildConfig.VERSION_NAME} on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }

    fun d(tag: String, msg: String) = log(Log.DEBUG, 'D', tag, msg, null)
    fun i(tag: String, msg: String) = log(Log.INFO, 'I', tag, msg, null)
    fun w(tag: String, msg: String, t: Throwable? = null) = log(Log.WARN, 'W', tag, msg, t)
    fun e(tag: String, msg: String, t: Throwable? = null) = log(Log.ERROR, 'E', tag, msg, t)

    internal fun safeThrowable(tag: String, error: Throwable?): Throwable? {
        if (tag.startsWith("SMB", ignoreCase = true) || generateSequence(error) { it.cause }.take(12)
                .any { it.javaClass.name.startsWith("com.hierynomus.") || it is dev.relay.tv.data.smb.SmbFailure }) return null
        return error
    }

    private fun log(priority: Int, level: Char, tag: String, msg: String, error: Throwable?) {
        val t = safeThrowable(tag, error)
        val clean = redact(if (t != null) "$msg | ${t.javaClass.simpleName}: ${t.message}" else msg)
        Log.println(priority, "Relay/$tag", clean)
        val stamp = synchronized(timeFmt) { timeFmt.format(Date()) }
        val line = "$stamp $level/$tag: $clean"
        synchronized(ring) {
            if (ring.size >= RING_SIZE) ring.removeFirst()
            ring.addLast(line)
        }
        if (level == 'D' && !saving) return
        val stack = if (t != null && level != 'I') {
            // Relay's own frames are the useful ones; keep a few framework frames for context.
            val frames = t.stackTrace
            val own = frames.filter { it.className.startsWith("dev.relay") }.take(8)
            (frames.take(4) + own).distinct().joinToString("") { "\n    at $it" } +
                (t.cause?.let { "\n    caused by ${it.javaClass.simpleName}: ${redact(it.message.orEmpty())}" } ?: "")
        } else {
            ""
        }
        writer.execute { append(line + stack + "\n") }
    }

    private fun append(text: String) {
        val cur = current ?: return
        try {
            if (cur.length() > MAX_FILE_BYTES) {
                previous?.delete()
                cur.renameTo(previous!!)
            }
            cur.appendText(text)
        } catch (_: Exception) {
            // Logging must never break the app.
        }
    }

    fun recent(): List<String> = synchronized(ring) { ring.toList() }

    fun diskBytes(): Long = listOfNotNull(current, previous, crashFile).sumOf { if (it.exists()) it.length() else 0L }

    fun lastCrash(): Long? = crashFile?.takeIf { it.exists() }?.lastModified()

    fun clear() {
        writer.execute { listOfNotNull(current, previous, crashFile).forEach { it.delete() } }
        synchronized(ring) { ring.clear() }
    }

    /**
     * The log bundle as text: device header, last crash, saved logs and this session. Built in memory, so callers
     * that run at the same time (the phone page, Share logs, a diagnostic upload) never write over each other.
     */
    fun bundleText(): String {
        // Queue the reads themselves with append, rotation and clear. Keep redaction and the
        // potentially slow device report off the writer thread.
        val (crash, saved) = writer.submit(java.util.concurrent.Callable {
            val crash = runCatching {
                crashFile?.takeIf { it.isFile }?.let { Date(it.lastModified()) to it.readText() }
            }.getOrNull()
            crash to listOfNotNull(previous, current).mapNotNull { file ->
                runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()
            }
        }).get()
        val sw = java.io.StringWriter()
        java.io.PrintWriter(sw).use { pw ->
            pw.println("Relay ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            pw.println("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            pw.println("Created: ${Date()}")
            pw.println("Detailed logging: ${if (saving) "on" else "off"}")
            try {
                pw.println("\n===== Device and library =====")
                pw.println(redact(stateDump()))
            } catch (e: Throwable) {
                pw.println("(unavailable: ${e.javaClass.simpleName})")
            }
            // Every part is scrubbed again on the way out: a crash written in a hurry, or lines saved before a key or
            // add-on was added (so before it was known to be secret), must not leave the TV with it.
            crash?.let { (date, text) ->
                pw.println("\n===== Last crash ($date) =====")
                pw.println(redact(text))
            }
            if (saved.isNotEmpty()) {
                pw.println("\n===== Saved log (oldest first, includes earlier sessions) =====")
                saved.forEach { text -> text.reader().forEachLine { pw.println(redact(it)) } }
            }
            pw.println("\n===== This session, including detail lines =====")
            recent().forEach { pw.println(redact(it)) }
        }
        return sw.toString()
    }

    /** [bundleText] as UTF-8, for sending without touching a file (the phone page). */
    fun bundleBytes(): ByteArray = bundleText().toByteArray(Charsets.UTF_8)

    /**
     * [bundleText] in a file of its own for sharing with another app: a fresh name for every call, written to a
     * temporary file and renamed, so two shares at once never see each other's half-written file. Bundles older
     * than [BUNDLE_KEEP_MS] are deleted (the newest few are always kept, for a share still being read).
     */
    fun bundle(ctx: Context): File {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        pruneBundles(dir, System.currentTimeMillis())
        val name = "relay-logs-${System.currentTimeMillis()}-${java.util.UUID.randomUUID().toString().take(8)}.txt"
        val out = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        try {
            tmp.writeText(bundleText())
            if (!tmp.renameTo(out)) throw java.io.IOException("Couldn't save the log bundle")
        } finally {
            tmp.delete()
        }
        return out
    }

    private const val BUNDLE_KEEP_MS = 60 * 60_000L
    private const val BUNDLE_KEEP_NEWEST = 3

    /** Deletes old log bundles in [dir]: older than [BUNDLE_KEEP_MS], except the newest [BUNDLE_KEEP_NEWEST]. */
    internal fun pruneBundles(dir: File, now: Long) {
        val bundles = dir.listFiles { f -> f.name.startsWith("relay-logs") }.orEmpty().sortedByDescending { it.lastModified() }
        bundles.drop(BUNDLE_KEEP_NEWEST).filter { now - it.lastModified() > BUNDLE_KEEP_MS }.forEach { it.delete() }
    }

    fun redact(s: String): String {
        // A share path or a transport exception can include spaces and unescaped credentials.
        var r = SMB_LINE.replace(s, "[private SMB details]")
        for (secret in secrets()) {
            if (secret.length >= 3) r = r.replace(secret, "***")
        }
        r = PATH_SECRET.replace(r) { "/${it.groupValues[1]}/***/***/" }
        r = QUERY_SECRET.replace(r) { "${it.groupValues[1]}=***" }
        r = BEARER.replace(r, "Bearer ***")
        return r
    }

    private val SMB_LINE = Regex(
        """(?im)^.*(?:\bsmb(?:[123]s?)?://|\bsmb:|\\\\[^\s\\]+\\|com\.hierynomus\.|AuthenticationContext\[|\bsmb(?:j|\d)?\s+(?:host|share|user|path|password|domain)\b).*$""",
    )
    private val PATH_SECRET = Regex("(?i)/(live|movie|series|timeshift)/[^/\\s\"']+/[^/\\s\"']+/")
    private val QUERY_SECRET = Regex("(?i)\\b(username|password|api_key|apikey|token)=[^&\\s]+")
    private val BEARER = Regex("(?i)Bearer\\s+\\S+")

    /**
     * Java heap in use of its limit, and native heap: "heap 301/384 MB, native 212 MB". Native holds decoded
     * pictures and the player's buffers, so a climb there doesn't show in the heap figure.
     */
    fun memoryNow(): String {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) shr 20
        val native = android.os.Debug.getNativeHeapAllocatedSize() shr 20
        return "heap $used/${rt.maxMemory() shr 20} MB, native $native MB"
    }

    /**
     * Freed first when the app crashes, so the crash can still be written when memory has run out. Without it
     * an out-of-memory crash left no crash.txt at all (building the report needed memory too), and the log
     * only said "Java crash".
     */
    @Volatile private var crashReserve: ByteArray? = null

    private fun installCrashHandler() {
        crashReserve = ByteArray(CRASH_RESERVE_BYTES)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, ex ->
            crashReserve = null
            try {
                crashFile?.bufferedWriter()?.use { writer ->
                    writer.appendLine("${ex.javaClass.name} at ${System.currentTimeMillis()}")
                    ex.stackTrace.take(12).forEach { writer.appendLine("    at $it") }
                }
                writeCrash(thread, ex)
            } catch (_: Throwable) {
                // Keep the minimal report if the full one cannot be constructed.
            }
            previousHandler?.uncaughtException(thread, ex)
        }
    }

    private fun writeCrash(thread: Thread, ex: Throwable) {
        val oom = generateSequence(ex) { it.cause }.any { it is OutOfMemoryError }
        val text = buildString {
            append("Crash on thread ${thread.name} at ${Date()}\n")
            append("Memory: ").append(runCatching { memoryNow() }.getOrDefault("unknown")).append('\n')
            append(redact(Log.getStackTraceString(ex)))
            append("\nRecent activity:\n")
            // Out of memory: fewer lines, so the report itself fits in what was freed.
            recent().takeLast(if (oom) 30 else 80).forEach { append(it).append('\n') }
        }
        val target = crashFile ?: return
        val tmp = File(target.parentFile, "crash.tmp")
        try {
            tmp.writeText(text.take(MAX_CRASH_BYTES))
            tmp.renameTo(target)
        } finally {
            tmp.delete()
        }
    }
}
