package io.github.ivosetyadi.wandreply

import android.content.Context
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
 * decoration: rules match on display names, and the only way to learn the exact
 * strings a messenger sends is to look at them.
 *
 * Memory only. It disappears when the process dies, and no message content is
 * ever written to disk.
 */
object LogStore {
    private const val CAPACITY = 200
    private val entries = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(line: String) {
        if (entries.size >= CAPACITY) entries.removeLast()
        entries.addFirst("${stamp.format(Date())}  $line")
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList()

    @Synchronized
    fun clear() = entries.clear()
}
