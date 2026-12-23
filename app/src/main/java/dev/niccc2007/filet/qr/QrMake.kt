package dev.niccc2007.filet.qr

import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The text of each kind of code the QR maker makes, from its form. Pure.
 *
 * Every builder writes the form [QrParse] reads back, and the one a phone camera understands -
 * the de facto formats, not Filet's own - so a code made here works in any scanner and opens as
 * the same kind in Filet's. QrMakeTest holds each one to that by parsing what it writes.
 */
object QrMake {

    /** What a Wi-Fi network asks for. */
    enum class WifiSecurity(val label: String, val code: String) {
        WPA("WPA/WPA2/WPA3", "WPA"),
        WEP("WEP", "WEP"),
        NONE("None", "nopass"),
    }

    /** The kinds the maker offers, in its order: plain text first. */
    enum class Kind(val label: String) {
        TEXT("Text"),
        LINK("Link"),
        WIFI("Wi-Fi"),
        CONTACT("Contact"),
        PHONE("Phone"),
        SMS("SMS"),
        EMAIL("Email"),
        LOCATION("Location"),
        EVENT("Event"),
        DRIVE("Network drive"),
    }

    /** A link as typed, with https:// put in front of a bare address. */
    fun link(typed: String): String {
        val t = typed.trim()
        if (t.isEmpty()) return ""
        // no https? here, have one
        return if (Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""").containsMatchIn(t)) t else "https://$t"
    }

    fun wifi(ssid: String, security: WifiSecurity, password: String, hidden: Boolean): String {
        if (ssid.isEmpty()) return ""
        return buildString {
            append("WIFI:T:").append(security.code).append(';')
            append("S:").append(escWifi(ssid)).append(';')
            if (security != WifiSecurity.NONE && password.isNotEmpty()) append("P:").append(escWifi(password)).append(';')
            if (hidden) append("H:true;")
            append(';')
        }
    }

    /** A vCard 3.0: the form every camera app and contacts app reads. Empty fields are left out. */
    fun contact(name: String, phone: String, email: String, org: String, url: String, address: String): String {
        if (listOf(name, phone, email, org, url, address).all { it.isBlank() }) return ""
        fun line(s: String) = s.trim().replace("\r", " ").replace('\n', ' ')
        return buildList {
            add("BEGIN:VCARD")
            add("VERSION:3.0")
            if (name.isNotBlank()) {
                add("N:;" + line(name).replace(';', ',') + ";;;")
                add("FN:" + line(name))
            }
            if (org.isNotBlank()) add("ORG:" + line(org).replace(';', ','))
            if (phone.isNotBlank()) add("TEL:" + line(phone))
            if (email.isNotBlank()) add("EMAIL:" + line(email))
            if (url.isNotBlank()) add("URL:" + link(line(url)))
            if (address.isNotBlank()) add("ADR:;;" + line(address).replace(';', ',') + ";;;;")
            add("END:VCARD")
        }.joinToString("\n")
    }

    fun phone(number: String): String {
        val n = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        return if (n.isEmpty()) "" else "tel:$n"
    }

    fun sms(number: String, body: String): String {
        val n = number.filter { it.isDigit() || it == '+' }
        return if (n.isEmpty()) "" else "SMSTO:$n:$body"
    }

    fun email(to: String, subject: String, body: String): String {
        val address = to.trim()
        if (address.isEmpty()) return ""
        val q = listOfNotNull(
            subject.takeIf { it.isNotEmpty() }?.let { "subject=" + enc(it) },
            body.takeIf { it.isNotEmpty() }?.let { "body=" + enc(it) },
        )
        return "mailto:$address" + if (q.isEmpty()) "" else "?" + q.joinToString("&")
    }

    /** Null coordinates, or ones off the globe, make nothing. */
    fun location(lat: Double?, lon: Double?, label: String): String {
        // this is not a place on earth
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return ""
        val q = label.trim().takeIf { it.isNotEmpty() }?.let { "?q=" + enc(it) }.orEmpty()
        return "geo:${trimmed(lat)},${trimmed(lon)}$q"
    }

    /** "14.5995, 120.9842", or two numbers any other way apart. Null when it is not a place. */
    fun coordinates(typed: String): Pair<Double, Double>? {
        val parts = typed.trim().split(Regex("""[\s,;]+""")).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }

    /** An iCalendar event, in local time as phones write one. An end before the start makes nothing. */
    fun event(title: String, start: LocalDateTime?, end: LocalDateTime?, location: String): String {
        if (title.isBlank() || start == null) return ""
        if (end != null && end.isBefore(start)) return ""
        fun line(s: String) = s.trim().replace("\r", " ").replace('\n', ' ')
        return buildList {
            add("BEGIN:VEVENT")
            add("SUMMARY:" + line(title))
            add("DTSTART:" + start.format(ICAL))
            if (end != null) add("DTEND:" + end.format(ICAL))
            if (location.isNotBlank()) add("LOCATION:" + line(location))
            add("END:VEVENT")
        }.joinToString("\n")
    }

    private val ICAL: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** The Wi-Fi format's escapes: a backslash before each of `\ ; , : "`. */
    fun escWifi(s: String): String = buildString {
        for (c in s) {
            if (c in "\\;,:\"") append('\\')
            append(c)
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun trimmed(d: Double): String {
        val s = String.format(java.util.Locale.US, "%.6f", d).trimEnd('0')
        return if (s.endsWith('.')) s.dropLast(1) else s
    }
}
