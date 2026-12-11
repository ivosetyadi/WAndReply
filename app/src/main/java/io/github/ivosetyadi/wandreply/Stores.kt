package io.github.ivosetyadi.wandreply

import android.content.Context
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Aturan disimpan apa adanya sebagai teks JSON supaya bisa disalin & ditempel. */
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
 * Catatan notifikasi yang terlihat beserta keputusannya. Ini bukan hiasan:
 * aturan dicocokkan dengan **nama tampilan**, dan satu-satunya cara tahu nama
 * persis yang dikirim WhatsApp adalah melihatnya. Hanya di memori, hilang saat
 * proses mati — tidak ada isi chat yang ditulis ke disk.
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
