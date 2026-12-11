package io.github.ivosetyadi.wandreply

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Rules are stored verbatim as JSON text so they can be copied and pasted. */
object RuleStore {
    private const val PREFS = "wandreply"
    private const val KEY = "rules_json"

    fun readRaw(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: RuleSet.json.encodeToString(RuleSet.serializer(), RuleSet.example())

    fun writeRaw(context: Context, raw: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, raw).apply()
    }

    fun load(context: Context): RuleSet =
        RuleSet.parse(readRaw(context)).getOrElse { RuleSet() }
}

/**
 * A record of the notifications seen and what was decided about each. This is not
 * decoration: rules match on display names and conversation ids, and the only way
 * to learn the exact strings a messenger sends is to look at them.
 *
 * In memory by default — the last [CAPACITY] lines, gone when the process dies.
 *
 * Capture mode additionally appends to a file in the app's private storage. That
 * file holds message text, so it is **off by default** and worth turning back off
 * once the rules are tuned. It exists because the interesting message may arrive
 * days later, long after the process has been restarted.
 */
object LogStore {
    private const val TAG = "WAndReply"
    private const val CAPACITY = 200
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val FILE = "capture.log"
    private const val ROLLED = "capture.1.log"

    private val entries = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    private var directory: File? = null
    @Volatile private var capturing = false

    /** Must be called before any capture can be written. */
    @Synchronized
    fun attach(context: Context) {
        directory = context.filesDir
        capturing = Settings.isCapturing(context)
    }

    @Synchronized
    fun setCapturing(context: Context, value: Boolean) {
        Settings.setCapturing(context, value)
        capturing = value
        if (value) add("— capture on —")
    }

    @Synchronized
    fun add(line: String) {
        val stamped = "${stamp.format(Date())}  $line"
        if (entries.size >= CAPACITY) entries.removeLast()
        entries.addFirst(stamped)
        // Mirrored to logcat so decisions can be followed over adb while tuning.
        Log.d(TAG, line)
        if (capturing) appendToFile(stamped)
    }

    private fun appendToFile(stamped: String) {
        val dir = directory ?: return
        runCatching {
            val file = File(dir, FILE)
            // One roll-over, so a long capture cannot fill the device: at worst
            // MAX_BYTES of current plus MAX_BYTES of previous.
            if (file.length() > MAX_BYTES) {
                File(dir, ROLLED).delete()
                file.renameTo(File(dir, ROLLED))
            }
            file.appendText(stamped + "\n")
        }.onFailure { Log.w(TAG, "capture write failed", it) }
    }

    @Synchronized
    fun captureSize(): Long {
        val dir = directory ?: return 0L
        return File(dir, FILE).length() + File(dir, ROLLED).length()
    }

    @Synchronized
    fun isCapturing(): Boolean = capturing

    @Synchronized
    fun snapshot(): List<String> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
        val dir = directory ?: return
        runCatching {
            File(dir, FILE).delete()
            File(dir, ROLLED).delete()
        }
    }
}
