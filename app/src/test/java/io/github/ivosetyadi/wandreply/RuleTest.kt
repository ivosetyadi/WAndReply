package io.github.ivosetyadi.wandreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun incoming(
    app: String = "com.whatsapp",
    chat: String? = "Grup Pagi",
    sender: String? = "Budi",
    text: String? = "semangat pagi semuanya",
    isGroup: Boolean = true,
    senderUri: String? = null,
    minuteOfDay: Int = 9 * 60,
    dayOfWeek: Int = 1,
) = Incoming(app, chat, sender, text, isGroup, senderUri, null, null, minuteOfDay, dayOfWeek)

private val semangatPagi = Rule(
    id = "semangat-pagi",
    chat = Matcher(MatchMode.EQUALS, "Grup Pagi"),
    sender = Matcher(MatchMode.EQUALS, "Budi"),
    text = Matcher(MatchMode.CONTAINS, "semangat pagi"),
    onlyGroups = true,
    reply = "Selamat pagi",
)

class MatcherTest {
    @Test fun `contains mengabaikan besar kecil huruf`() {
        assertTrue(Matcher(MatchMode.CONTAINS, "semangat pagi").matches("SEMANGAT PAGI tim"))
    }

    @Test fun `contains bisa dibuat peka huruf`() {
        assertFalse(Matcher(MatchMode.CONTAINS, "Pagi", ignoreCase = false).matches("pagi"))
    }

    @Test fun `equals tidak cocok untuk sebagian teks`() {
        assertFalse(Matcher(MatchMode.EQUALS, "Budi").matches("Budi Santoso"))
    }

    @Test fun `starts dan ends`() {
        assertTrue(Matcher(MatchMode.STARTS, "sela").matches("selamat"))
        assertTrue(Matcher(MatchMode.ENDS, "mat").matches("selamat"))
    }

    @Test fun `regex berjalan`() {
        assertTrue(Matcher(MatchMode.REGEX, "^\\+62\\d+$").matches("+6281234567890"))
    }

    @Test fun `regex rusak tidak pernah cocok dan tidak melempar`() {
        assertFalse(Matcher(MatchMode.REGEX, "[").matches("apa pun"))
    }

    @Test fun `input null tidak pernah cocok`() {
        assertFalse(Matcher(MatchMode.CONTAINS, "a").matches(null))
    }
}

class RuleMatchTest {
    @Test fun `semua syarat terpenuhi`() {
        assertTrue(semangatPagi.matches(incoming()))
    }

    @Test fun `pengirim lain tidak memicu`() {
        assertFalse(semangatPagi.matches(incoming(sender = "Siti")))
    }

    @Test fun `grup lain tidak memicu`() {
        assertFalse(semangatPagi.matches(incoming(chat = "Grup Lain")))
    }

    @Test fun `kata kunci tidak ada maka tidak memicu`() {
        assertFalse(semangatPagi.matches(incoming(text = "halo semua")))
    }

    @Test fun `chat pribadi ditolak saat onlyGroups true`() {
        assertFalse(semangatPagi.matches(incoming(isGroup = false)))
    }

    @Test fun `aplikasi lain tidak memicu`() {
        assertFalse(semangatPagi.matches(incoming(app = "org.telegram.messenger")))
    }

    @Test fun `aturan nonaktif tidak pernah cocok`() {
        assertFalse(semangatPagi.copy(enabled = false).matches(incoming()))
    }

    @Test fun `cocok lewat nomor di senderUri`() {
        val rule = Rule(
            id = "by-number",
            senderUri = Matcher(MatchMode.CONTAINS, "6281234567890"),
            reply = "ok",
        )
        assertTrue(rule.matches(incoming(senderUri = "tel:+6281234567890")))
        assertFalse(rule.matches(incoming(senderUri = "tel:+628000000000")))
        // Kalau messenger tidak mengisi uri, aturan berbasis nomor harus diam.
        assertFalse(rule.matches(incoming(senderUri = null)))
    }
}

class ScheduleTest {
    private val rule = semangatPagi.copy(schedule = Schedule(from = "06:00", to = "10:00"))

    @Test fun `di dalam jendela waktu`() {
        assertTrue(rule.matches(incoming(minuteOfDay = 7 * 60)))
    }

    @Test fun `di luar jendela waktu`() {
        assertFalse(rule.matches(incoming(minuteOfDay = 14 * 60)))
    }

    @Test fun `jendela melewati tengah malam`() {
        val malam = Schedule(from = "22:00", to = "06:00")
        assertTrue(malam.covers(23 * 60, 1))
        assertTrue(malam.covers(2 * 60, 1))
        assertFalse(malam.covers(12 * 60, 1))
    }

    @Test fun `batasan hari`() {
        val kerja = Schedule(days = listOf(1, 2, 3, 4, 5))
        assertTrue(kerja.covers(600, 3))
        assertFalse(kerja.covers(600, 7))
    }
}

class RuleSetTest {
    @Test fun `tanpa aturan yang cocok hasilnya diam`() {
        assertNull(RuleSet(listOf(semangatPagi)).firstMatch(incoming(text = "halo")))
    }

    @Test fun `aturan pertama yang cocok yang menang`() {
        val duluan = semangatPagi.copy(id = "duluan", reply = "A")
        val belakangan = semangatPagi.copy(id = "belakangan", reply = "B")
        assertEquals("duluan", RuleSet(listOf(duluan, belakangan)).firstMatch(incoming())?.id)
    }

    @Test fun `aturan ignore di atas mematikan aturan di bawahnya`() {
        val kecualikan = Rule(
            id = "kecualikan",
            chat = Matcher(MatchMode.EQUALS, "Grup Pagi"),
            action = Action.IGNORE,
        )
        val hasil = RuleSet(listOf(kecualikan, semangatPagi)).firstMatch(incoming())
        assertEquals(Action.IGNORE, hasil?.action)
    }

    @Test fun `aturan tanpa syarat ditolak validasi`() {
        val problems = Rule(id = "bahaya", reply = "halo").validate()
        assertTrue(problems.any { it.contains("SEMUA pesan") })
    }

    @Test fun `aturan ignore boleh tanpa teks balasan`() {
        val problems = Rule(
            id = "diam",
            chat = Matcher(MatchMode.EQUALS, "X"),
            action = Action.IGNORE,
        ).validate()
        assertTrue(problems.isEmpty())
    }

    @Test fun `id ganda terdeteksi`() {
        val problems = RuleSet(listOf(semangatPagi, semangatPagi)).validate()
        assertTrue(problems.any { it.contains("id ganda") })
    }

    @Test fun `jeda terbalik terdeteksi`() {
        val problems = semangatPagi.copy(delayMinSeconds = 100, delayMaxSeconds = 10).validate()
        assertTrue(problems.any { it.contains("delayMaxSeconds") })
    }

    @Test fun `contoh bawaan lolos validasi dan bolak balik lewat json`() {
        val example = RuleSet.example()
        assertEquals(emptyList<String>(), example.validate())
        val raw = RuleSet.json.encodeToString(RuleSet.serializer(), example)
        assertEquals(example, RuleSet.parse(raw).getOrThrow())
    }

    @Test fun `json rusak menghasilkan kegagalan bukan lemparan`() {
        assertTrue(RuleSet.parse("{bukan json}").isFailure)
    }
}
