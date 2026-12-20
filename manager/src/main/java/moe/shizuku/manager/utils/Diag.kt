package moe.shizuku.manager.utils

import android.content.Context
import android.util.Log
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import java.util.Date
import java.util.Locale

/**
 * What this app did, kept where it can be read back without a computer.
 *
 * Everything the manager decides - the watch hiding and putting back, the watchdog starting a
 * server that fell over, the state machine changing its mind - happens on a device with no
 * screen for it, and the way to see it was `adb logcat`. That window is about ninety-five seconds
 * on a busy phone, so by the time anybody asks "did it work" the answer has usually scrolled
 * away: twice while this was being built, the lines that mattered had been evicted before they
 * could be read.
 *
 * So the same messages go here as well: an in-memory ring, appended to a file, pruned to the last
 * day. The ring is what the screen reads, the file is what survives the process and the phone
 * being locked, and [log] still writes to logcat so nothing that watched it before has to change.
 *
 * Deliberately not a general logger for the whole app: a line belongs here when somebody would
 * want it while holding the phone, which is the watch, the watchdog, the state machine and the
 * permissions they need. Chatty code should keep using [Log] alone.
 */
object Diag {

    /** One line: when, what kind, who said it, and what it said. */
    data class Entry(val at: Long, val level: Char, val tag: String, val message: String)

    /** How long a line is kept. A day is long enough to read yesterday's failure and short
     * enough that the file cannot grow without bound. */
    private const val KEEP_MILLIS = 24 * 60 * 60 * 1000L

    /** The most lines held in memory, whatever the file says. */
    private const val MAX_LINES = 4000

    private const val FILE_NAME = "shizuku-log.txt"

    /**
     * Field separator. A unit separator rather than a comma or a tab, because the message is
     * prose that may contain anything at all and only this character cannot appear in it.
     */
    private const val SEP = '\u001F'

    private val lock = Any()

    /**
     * Serialises the file itself. Held only by the writer thread and by
     * [entries], which its caller already runs on IO; [append] never takes
     * it, so a log line never waits on the disk. Lock order is fileLock
     * then [lock], never the reverse.
     */
    private val fileLock = ReentrantLock()

    private var loaded = false
    private val entries = ArrayDeque<Entry>()

    /** Serialised lines not yet written to the file, oldest first. Guarded by [lock]. */
    private val pending = ArrayDeque<String>()

    /** Whether a flush is queued or running. Guarded by [lock]. */
    private var flushScheduled = false

    /**
     * The one thread that appends to the log file.
     *
     * Appending used to happen on the caller's thread, under the lock, one
     * open/write/close per line - and callers include the main thread and
     * the 1.2s hiding watch. Lines are now buffered and written in batches
     * here; the in-memory ring is updated synchronously, so a reader in
     * this process never misses a line the file has not caught up with.
     */
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "diag-writer").apply { isDaemon = true }
    }

    private fun file(): File = File(ShizukuApplication.application.filesDir, FILE_NAME)

    /**
     * Reads the file once per process, dropping whatever is older than the window.
     *
     * Not before the first unlock: the file lives in credential-encrypted storage, which does not
     * exist yet, and reading it then would find nothing and never look again. The lines said in
     * the meantime are kept in memory and put after the file's own when it can finally be read.
     *
     * Caller must hold [fileLock]; the read itself happens outside [lock] so
     * appending a line does not wait for it.
     */
    private fun loadLocked() {
        synchronized(lock) {
            if (loaded || !storageReady()) return
        }

        val cutoff = System.currentTimeMillis() - KEEP_MILLIS
        var pruned = false
        val fromFile = ArrayDeque<Entry>()
        val f = file()
        if (f.exists()) {
            runCatching {
                f.forEachLine { line ->
                    val parts = line.split(SEP)
                    if (parts.size < 4) return@forEachLine
                    val at = parts[0].toLongOrNull() ?: return@forEachLine
                    if (at < cutoff) {
                        pruned = true
                        return@forEachLine
                    }
                    fromFile.addLast(
                        Entry(at, parts[1].firstOrNull() ?: 'I', parts[2], parts.drop(3).joinToString(""))
                    )
                }
            }
        }

        val rewrite = synchronized(lock) {
            if (loaded) {
                // Another path loaded while the file was being read; its
                // merge already covers the in-memory lines.
                return
            }
            loaded = true
            val earlier = entries.toList()
            entries.clear()
            entries.addAll(fromFile)
            entries.addAll(earlier)
            while (entries.size > MAX_LINES) {
                entries.removeFirst()
                pruned = true
            }
            // Rewritten rather than left, so a file holding nothing but yesterday is emptied when it
            // is next opened instead of at some arbitrary point in its growth. Also what writes the
            // lines from before the unlock, which had nowhere to go. Those lines are the pending
            // ones, so the rewrite is what discharges them.
            if (pruned || earlier.isNotEmpty()) {
                pending.clear()
                entries.toList()
            } else {
                null
            }
        }
        if (rewrite != null) runCatching { rewriteLocked(rewrite) }
    }

    private fun storageReady(): Boolean = ShizukuApplication.application.isUserUnlockedCompat()

    /** Caller must hold [fileLock]. */
    private fun rewriteLocked(snapshot: List<Entry>) {
        val f = file()
        if (snapshot.isEmpty()) {
            f.delete()
            return
        }
        f.writeText(snapshot.joinToString("\n") { it.serialise() } + "\n")
    }

    private fun Entry.serialise(): String = "$at$SEP$level$SEP$tag$SEP$message"

    /**
     * Writes one line, to logcat as well as here.
     *
     * Both from one call so that a call site cannot end up in one and not the other: the logcat
     * line is what a developer watching `adb logcat` sees, and the stored line is what the phone
     * can show hours later.
     */
    fun log(level: Char, tag: String, message: String, throwable: Throwable? = null) {
        val at = System.currentTimeMillis()
        // The exception's own name and message rather than its stack: a stack drawn onto one line
        // is unreadable on a phone, and the class and message are what say what went wrong. The
        // stack is still in logcat, which the throwable overload passes on.
        val said = if (throwable == null) {
            message
        } else {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        }
        // One line each, because the file is one line each.
        val clean = said.replace(SEP, ' ').replace('\n', ' ').trim()

        Log.println(
            when (level) {
                'E' -> Log.ERROR
                'W' -> Log.WARN
                'D' -> Log.DEBUG
                'V' -> Log.VERBOSE
                else -> Log.INFO
            },
            tag,
            // The stack goes to logcat and not into the stored line, which is one line by
            // definition: whoever is reading the file on a phone wants the class and the message,
            // and whoever is watching logcat wants the frames.
            clean + (throwable?.let { "\n" + Log.getStackTraceString(it) } ?: "")
        )

        append(at, level, tag, clean)
    }

    /**
     * Stores a line that came from logcat, without writing it back there.
     *
     * Writing it back is how the log grew on every pull: the copy this app emitted matched the
     * tags the pull reads, so the next pull imported it again, one generation per refresh
     * (issue #122). The timestamp is the one the line arrived with rather than now, which also
     * makes what has been pulled a question the cursor can answer.
     */
    fun store(at: Long, level: Char, tag: String, message: String) =
        append(at, level, tag, message.replace(SEP, ' ').replace('\n', ' ').trim())

    private fun append(at: Long, level: Char, tag: String, clean: String) {
        synchronized(lock) {
            entries.addLast(Entry(at, level, tag, clean))
            while (entries.size > MAX_LINES) entries.removeFirst()
            pending.addLast("$at$SEP$level$SEP$tag$SEP$clean")
            while (pending.size > MAX_LINES) pending.removeFirst()
        }
        scheduleFlush()
    }

    private fun scheduleFlush() {
        synchronized(lock) {
            if (flushScheduled) return
            flushScheduled = true
        }
        writer.execute { flush() }
    }

    /** Writes every buffered line in one append. Writer thread only. */
    private fun flush() {
        try {
            fileLock.withLock {
                loadLocked()
                val batch = synchronized(lock) {
                    if (!loaded || pending.isEmpty()) {
                        null
                    } else {
                        val lines = pending.toList()
                        pending.clear()
                        lines
                    }
                }
                if (batch != null) {
                    runCatching { file().appendText(batch.joinToString("\n") + "\n") }
                }
            }
        } finally {
            val again = synchronized(lock) {
                flushScheduled = false
                // Lines that arrived while this flush ran, or that are still
                // waiting for the first unlock, get another pass. Before the
                // unlock that pass simply finds storage not ready and stops;
                // the next append after unlock schedules the real one.
                pending.isNotEmpty() && loaded
            }
            if (again) scheduleFlush()
        }
    }

    fun info(tag: String, message: String, throwable: Throwable? = null) =
        log('I', tag, message, throwable)

    fun warn(tag: String, message: String, throwable: Throwable? = null) =
        log('W', tag, message, throwable)

    fun error(tag: String, message: String, throwable: Throwable? = null) =
        log('E', tag, message, throwable)

    fun debug(tag: String, message: String, throwable: Throwable? = null) =
        log('D', tag, message, throwable)

    /**
     * The window, oldest first.
     *
     * Pruned on the way out as well as on the way in: a screen left open across midnight should
     * stop showing yesterday without waiting for the process to restart.
     */
    fun entries(): List<Entry> = fileLock.withLock {
        loadLocked()
        val (snapshot, dropped) = synchronized(lock) {
            val cutoff = System.currentTimeMillis() - KEEP_MILLIS
            var dropped = false
            while (entries.isNotEmpty() && entries.first().at < cutoff) {
                entries.removeFirst()
                dropped = true
            }
            entries.toList() to dropped
        }
        if (dropped) {
            // On the writer, not here: the rewrite has to discharge exactly
            // the pending lines its snapshot contains, and only the writer
            // serialises that against flushes and clears.
            writer.execute {
                fileLock.withLock {
                    val (current, pendingCount) = synchronized(lock) {
                        entries.toList() to pending.size
                    }
                    runCatching { rewriteLocked(current) }
                    synchronized(lock) {
                        repeat(minOf(pendingCount, pending.size)) { pending.removeFirst() }
                    }
                }
            }
        }
        snapshot
    }

    /** The tags that have said something, most talkative first, for the screen's filters. */
    fun tags(): List<String> = entries()
        .groupingBy { it.tag }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .map { it.key }

    /** The log file's measured size, for the cache screen. */
    fun fileSize(context: Context): Long =
        File(context.filesDir, FILE_NAME).takeIf { it.isFile }?.length() ?: 0L

    fun clear() {
        synchronized(lock) {
            loaded = true
            entries.clear()
            pending.clear()
        }
        // Queued behind any flush already running, so a batch written just
        // before the clear cannot land after the delete and resurrect it.
        writer.execute {
            fileLock.withLock { runCatching { file().delete() } }
        }
        Log.i("ShizukuManager", "the log was cleared")
    }

    /**
     * Writes the window out as a file to share, and returns where it went.
     *
     * Somewhere the user can reach without root: the app's own directory on shared storage, which
     * a file manager and the share sheet can both read.
     */
    fun export(): File? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = ShizukuApplication.application.getExternalFilesDir(null)
            ?: ShizukuApplication.application.filesDir
        val out = File(dir, "shizuku-log-$stamp.txt")
        return out.takeIf { write(it) }
    }

    /**
     * The whole window written to [file], one line each, and whether it was written.
     *
     * A file rather than the text so the caller decides where it goes: the screen saves one where
     * a file manager can find it, and a bug report shares one from the cache, which the file
     * provider already hands out - the other place a report could write is under the external
     * files directory, and everything else the app keeps there, its modules included, would be
     * reachable through the same provider if that path were exposed to it.
     */
    fun write(file: File): Boolean = runCatching {
        file.writeText(entries().joinToString("\n", transform = ::line) + "\n")
        true
    }.getOrDefault(false)

    /**
     * One line as a report reads it: when, how loud, who said it, and what it said.
     *
     * The same shape the export writes and a bug report carries, in one place, so the three
     * cannot drift apart.
     */
    fun line(entry: Entry): String =
        "${stamp(entry.at)} ${entry.level} ${entry.tag}: ${redact(entry.message)}"

    private val TOKEN_ASSIGNMENT =
        Regex("""(?i)(auth_token|auth|token)(["'\s]*[:=]["'\s]*)([A-Za-z0-9._\-+/=]{4,})""")

    /**
     * A log line with credentials taken out, for the copies that leave the
     * phone: the export, the share sheet and the bug report all read through
     * [line]. The current auth token is removed wherever it appears, and so
     * is anything shaped like a token assignment, because a line that quoted
     * an intent or a command line carries the token inside prose nobody
     * reviewed for it.
     */
    fun redact(message: String): String {
        var result = TOKEN_ASSIGNMENT.replace(message) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}<redacted>"
        }
        val current = runCatching {
            moe.shizuku.manager.ShizukuSettings.getPreferences()
                ?.getString("auth_token", null)
        }.getOrNull()
        if (!current.isNullOrEmpty()) {
            result = result.replace(current, "<redacted>")
        }
        return result
    }

    /** `HH:mm:ss.SSS`, the shape a log line wants. */
    fun stamp(at: Long): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(at))
}
