package io.github.ivosetyadi.wandreply

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Cara sebuah teks dicocokkan. Semua mode mengabaikan besar-kecil huruf kecuali
 * [ignoreCase] disetel false.
 */
@Serializable
enum class MatchMode {
    @SerialName("contains") CONTAINS,
    @SerialName("equals") EQUALS,
    @SerialName("starts") STARTS,
    @SerialName("ends") ENDS,
    @SerialName("regex") REGEX,
}

@Serializable
data class Matcher(
    val mode: MatchMode = MatchMode.CONTAINS,
    val value: String,
    val ignoreCase: Boolean = true,
) {
    /** Pola regex disusun sekali saja; pola rusak tidak boleh menjatuhkan service. */
    private val compiled: Regex? by lazy {
        if (mode != MatchMode.REGEX) null
        else runCatching {
            Regex(value, if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }.getOrNull()
    }

    fun matches(input: String?): Boolean {
        if (input == null) return false
        return when (mode) {
            MatchMode.CONTAINS -> input.contains(value, ignoreCase)
            MatchMode.EQUALS -> input.equals(value, ignoreCase)
            MatchMode.STARTS -> input.startsWith(value, ignoreCase)
            MatchMode.ENDS -> input.endsWith(value, ignoreCase)
            // Pola yang gagal dikompilasi tidak pernah cocok — lebih baik diam
            // daripada membalas ke chat yang salah.
            MatchMode.REGEX -> compiled?.containsMatchIn(input) ?: false
        }
    }
}

/** Apa yang berhasil dibaca dari satu notifikasi. */
data class Incoming(
    val packageName: String,
    /** Nama chat seperti tampil di daftar WhatsApp: nama grup, atau nama/nomor kontak. */
    val chat: String?,
    /** Nama pengirim di dalam grup. Pada chat pribadi biasanya sama dengan [chat]. */
    val sender: String?,
    val text: String?,
    val isGroup: Boolean,
    /**
     * URI kontak pengirim kalau messenger-nya mengisinya — bisa berbentuk
     * `tel:+62...`. Inilah satu-satunya jalur yang mungkin memberi NOMOR asli,
     * bukan nama tampilan. Belum dipastikan WhatsApp mengisinya; dicatat ke log
     * supaya bisa dibuktikan di perangkat.
     */
    val senderUri: String? = null,
    /** Id pintasan percakapan — kandidat pengenal chat yang stabil, tidak ikut berubah saat nama diganti. */
    val shortcutId: String? = null,
    val channelId: String? = null,
    /** Menit sejak tengah malam waktu perangkat, untuk aturan berjadwal. */
    val minuteOfDay: Int = 0,
    /** 1 = Senin … 7 = Minggu (ISO). */
    val dayOfWeek: Int = 1,
)

/** Yang dilakukan saat sebuah aturan cocok. */
@Serializable
enum class Action {
    /** Kirim [Rule.reply]. */
    @SerialName("reply") REPLY,

    /**
     * Jangan balas, dan hentikan pencarian. Taruh di atas aturan lain untuk
     * mengecualikan chat atau pengirim tertentu — lebih mudah dibaca daripada
     * menyusun pola "semua kecuali".
     */
    @SerialName("ignore") IGNORE,
}

/** Jendela waktu berlakunya sebuah aturan. */
@Serializable
data class Schedule(
    /** "HH:mm", inklusif. Melewati tengah malam diperbolehkan (mis. 22:00–06:00). */
    val from: String = "00:00",
    val to: String = "23:59",
    /** 1 = Senin … 7 = Minggu. Kosong berarti setiap hari. */
    val days: List<Int> = emptyList(),
) {
    private fun parse(value: String): Int? {
        val parts = value.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun covers(minuteOfDay: Int, dayOfWeek: Int): Boolean {
        if (days.isNotEmpty() && dayOfWeek !in days) return false
        val start = parse(from) ?: return false
        val end = parse(to) ?: return false
        return if (start <= end) minuteOfDay in start..end
        else minuteOfDay >= start || minuteOfDay <= end
    }

    fun problems(): List<String> = buildList {
        if (parse(from) == null) add("jam 'from' tidak sah: $from")
        if (parse(to) == null) add("jam 'to' tidak sah: $to")
        if (days.any { it !in 1..7 }) add("days hanya boleh 1..7")
    }
}

/**
 * Satu aturan. Semua kolom pencocokan bersifat opsional; yang null berarti
 * "jangan pedulikan". Aturan tanpa satu pun kolom pencocokan sengaja ditolak
 * oleh [validate] — itu akan membalas segalanya, persis kesalahan yang membuat
 * aplikasi sejenis tidak bisa dipakai.
 */
@Serializable
data class Rule(
    val id: String,
    val enabled: Boolean = true,
    val app: String = "com.whatsapp",
    val chat: Matcher? = null,
    val sender: Matcher? = null,
    /** Dicocokkan ke [Incoming.senderUri] — satu-satunya jalur ke nomor asli, kalau tersedia. */
    val senderUri: Matcher? = null,
    val text: Matcher? = null,
    /** null = grup maupun pribadi, true = hanya grup, false = hanya chat pribadi. */
    val onlyGroups: Boolean? = null,
    val schedule: Schedule? = null,
    val action: Action = Action.REPLY,
    val reply: String = "",
    val delayMinSeconds: Int = 0,
    val delayMaxSeconds: Int = 0,
    /** Jeda minimum sebelum aturan yang sama boleh membalas chat yang sama lagi. */
    val cooldownSeconds: Int = 0,
) {
    fun matches(incoming: Incoming): Boolean {
        if (!enabled) return false
        if (!app.equals(incoming.packageName, ignoreCase = true)) return false
        if (onlyGroups != null && onlyGroups != incoming.isGroup) return false
        if (chat != null && !chat.matches(incoming.chat)) return false
        if (sender != null && !sender.matches(incoming.sender)) return false
        if (senderUri != null && !senderUri.matches(incoming.senderUri)) return false
        if (text != null && !text.matches(incoming.text)) return false
        if (schedule != null && !schedule.covers(incoming.minuteOfDay, incoming.dayOfWeek)) return false
        return true
    }

    /** Daftar masalah; kosong berarti aturan layak dipakai. */
    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        if (id.isBlank()) problems += "id kosong"
        if (action == Action.REPLY && reply.isBlank()) problems += "aturan '$id' action=reply tapi reply kosong"
        if (app.isBlank()) problems += "app kosong"
        if (action == Action.REPLY &&
            chat == null && sender == null && senderUri == null && text == null && onlyGroups == null
        ) {
            problems += "aturan '$id' tidak punya satu pun syarat — ini akan membalas SEMUA pesan"
        }
        problems += schedule?.problems().orEmpty()
        if (delayMinSeconds < 0 || delayMaxSeconds < 0) problems += "jeda tidak boleh negatif"
        if (delayMaxSeconds < delayMinSeconds) problems += "delayMaxSeconds lebih kecil dari delayMinSeconds"
        if (cooldownSeconds < 0) problems += "cooldown tidak boleh negatif"
        for ((label, matcher) in listOf(
            "chat" to chat, "sender" to sender, "senderUri" to senderUri, "text" to text
        )) {
            if (matcher != null && matcher.mode == MatchMode.REGEX &&
                runCatching { Regex(matcher.value) }.isFailure
            ) problems += "pola regex pada '$label' tidak sah"
        }
        return problems
    }
}

/**
 * Kumpulan aturan. Aturan pertama yang cocok yang dipakai; kalau tidak ada yang
 * cocok, hasilnya null — dan **null berarti diam**. Tidak ada balasan cadangan.
 */
@Serializable
data class RuleSet(val rules: List<Rule> = emptyList()) {
    fun firstMatch(incoming: Incoming): Rule? = rules.firstOrNull { it.matches(incoming) }

    fun validate(): List<String> {
        val problems = rules.flatMap { it.validate() }.toMutableList()
        val duplicates = rules.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (duplicates.isNotEmpty()) problems += "id ganda: ${duplicates.joinToString()}"
        return problems
    }

    companion object {
        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun parse(raw: String): Result<RuleSet> = runCatching { json.decodeFromString<RuleSet>(raw) }

        fun example() = RuleSet(
            listOf(
                Rule(
                    id = "jangan-ganggu-grup-ini",
                    app = "com.whatsapp",
                    chat = Matcher(MatchMode.CONTAINS, "Nama Grup Yang Harus Didiamkan"),
                    action = Action.IGNORE,
                ),
                Rule(
                    id = "semangat-pagi",
                    app = "com.whatsapp",
                    chat = Matcher(MatchMode.EQUALS, "Nama Grup Persis"),
                    sender = Matcher(MatchMode.EQUALS, "Nama Pengirim Persis"),
                    text = Matcher(MatchMode.CONTAINS, "semangat pagi"),
                    onlyGroups = true,
                    reply = "Selamat pagi 🙏🏻",
                    delayMinSeconds = 60,
                    delayMaxSeconds = 900,
                    cooldownSeconds = 3600,
                )
            )
        )
    }
}
