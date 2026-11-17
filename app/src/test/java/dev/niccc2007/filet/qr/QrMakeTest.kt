package dev.niccc2007.filet.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Every code the maker makes reads back as the same kind with the same fields: what [QrMake]
 * writes is held to what [QrParse] reads, so the maker and the scanner cannot drift apart.
 */
class QrMakeTest {

    private inline fun <reified T : QrContent> read(raw: String): T {
        val c = QrParse.parse(raw)
        assertTrue("$raw read as $c", c is T)
        return c as T
    }

    @Test fun a_message_is_text() {
        assertEquals("Hi there, this is a text inside a QR", read<QrContent.Text>("Hi there, this is a text inside a QR").raw)
    }

    @Test fun a_link_gets_its_scheme() {
        assertEquals("https://example.com/page", QrMake.link(" example.com/page "))
        assertEquals("http://192.168.1.4:8080/", QrMake.link("http://192.168.1.4:8080/"))
        assertEquals("https://example.com/page", read<QrContent.Link>(QrMake.link("example.com/page")).url)
        assertEquals("", QrMake.link("  "))
    }

    @Test fun wifi_reads_back_with_its_awkward_characters() {
        val raw = QrMake.wifi("Cafe;Net:2,\\up", QrMake.WifiSecurity.WPA, "p;a:s,s\\w\"d", hidden = false)
        val w = read<QrContent.Wifi>(raw)
        assertEquals("Cafe;Net:2,\\up", w.ssid)
        assertEquals("p;a:s,s\\w\"d", w.password)
        assertEquals("WPA", w.security)
        assertEquals(false, w.hidden)
    }

    @Test fun an_open_hidden_network_has_no_password() {
        val w = read<QrContent.Wifi>(QrMake.wifi("Guest", QrMake.WifiSecurity.NONE, "ignored", hidden = true))
        assertEquals("", w.security)
        assertEquals("", w.password)
        assertEquals(true, w.hidden)
        assertEquals("", QrMake.wifi("", QrMake.WifiSecurity.WPA, "x", false))
    }

    @Test fun a_contact_reads_back() {
        val c = read<QrContent.Contact>(
            QrMake.contact("Ana Cruz", "+63 917 123 4567", "ana@example.com", "Valley; Med", "ana.example.com", "12 Rizal St\nMarikina"),
        )
        assertEquals("Ana Cruz", c.name)
        assertEquals(listOf("+63 917 123 4567"), c.phones)
        assertEquals(listOf("ana@example.com"), c.emails)
        assertEquals("Valley, Med", c.org)
        assertEquals("https://ana.example.com", c.url)
        assertEquals("12 Rizal St Marikina", c.address)
        assertEquals("", QrMake.contact("", " ", "", "", "", ""))
    }

    @Test fun a_contact_with_only_a_number_is_still_one() {
        val c = read<QrContent.Contact>(QrMake.contact("", "0917", "", "", "", ""))
        assertEquals(listOf("0917"), c.phones)
    }

    @Test fun a_phone_number_keeps_only_what_dials() {
        assertEquals("tel:+639171234567", QrMake.phone("+63 (917) 123-4567"))
        assertEquals("+639171234567", read<QrContent.Phone>(QrMake.phone("+63 917 123 4567")).number)
        assertEquals("", QrMake.phone("call me"))
    }

    @Test fun an_sms_reads_back_with_a_colon_in_it() {
        val s = read<QrContent.Sms>(QrMake.sms("0917 123 4567", "Running late: 10 min"))
        assertEquals("09171234567", s.number)
        assertEquals("Running late: 10 min", s.body)
    }

    @Test fun an_email_reads_back_with_spaces_and_ampersands() {
        val e = read<QrContent.Email>(QrMake.email("ana@example.com", "Q3 & Q4 report", "Line one\nTwo + two = 4 ñ"))
        assertEquals("ana@example.com", e.to)
        assertEquals("Q3 & Q4 report", e.subject)
        assertEquals("Line one\nTwo + two = 4 ñ", e.body)
        assertEquals("mailto:ana@example.com", QrMake.email("ana@example.com", "", ""))
    }

    @Test fun a_place_reads_back() {
        val g = read<QrContent.Geo>(QrMake.location(14.5995, 120.9842, "Rizal Park"))
        assertEquals(14.5995, g.lat, 1e-9)
        assertEquals(120.9842, g.lon, 1e-9)
        assertEquals("Rizal Park", g.query)
        assertEquals("geo:-33.5,151", QrMake.location(-33.5, 151.0, ""))
        assertEquals("", QrMake.location(91.0, 0.0, ""))
    }

    @Test fun coordinates_are_two_numbers_on_the_globe() {
        assertEquals(14.5995 to 120.9842, QrMake.coordinates("14.5995, 120.9842"))
        assertEquals(-1.5 to 2.0, QrMake.coordinates(" -1.5   2 "))
        assertNull(QrMake.coordinates("200, 1"))
        assertNull(QrMake.coordinates("Manila"))
        assertNull(QrMake.coordinates("1, 2, 3"))
    }

    @Test fun an_event_reads_back_in_local_time() {
        val start = LocalDateTime.of(2026, 11, 20, 14, 30)
        val e = read<QrContent.Event>(QrMake.event("Lab report due", start, start.plusHours(2), "MPC, Rm 204"))
        assertEquals("Lab report due", e.title)
        assertEquals("20261120T143000", e.start)
        assertEquals("20261120T163000", e.end)
        assertEquals("MPC, Rm 204", e.location)
        assertEquals(
            start.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            QrParse.icalTime(e.start),
        )
    }

    @Test fun an_event_needs_a_title_a_start_and_an_order() {
        val start = LocalDateTime.of(2026, 11, 20, 14, 30)
        assertEquals("", QrMake.event("", start, null, ""))
        assertEquals("", QrMake.event("x", null, null, ""))
        assertEquals("", QrMake.event("x", start, start.minusMinutes(1), ""))
        assertEquals("", read<QrContent.Event>(QrMake.event("x", start, null, "")).end)
    }
}
