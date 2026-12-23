package dev.niccc2007.filet.desktop.usb

/**
 * What the card says about a plugged-in phone, read from its own answers. Pure, for the tests.
 */
object PhoneFacts {
    /** One shell line that prints every fact needed, separated by '|'. */
    const val ASK = "echo \"\$(settings get global device_name)|\$(getprop ro.config.marketing_name)|\$(getprop ro.product.marketname)|" +
        "\$(getprop ro.vendor.oplus.market.name)|\$(getprop ro.vivo.market.name)|\$(getprop ro.product.manufacturer)|" +
        "\$(getprop ro.product.model)|\$(getprop ro.build.version.release)\""

    data class Facts(val name: String, val model: String, val android: String, val maker: String)

    fun parse(line: String): Facts? {
        val p = line.trim().split('|')
        if (p.size < 8) return null
        val (deviceName, huawei, xiaomi, oppo, vivo) = p.take(5).map { it.trim().takeUnless { v -> v.isEmpty() || v == "null" } }
        val maker = p[5].trim()
        val model = p[6].trim()
        return Facts(nameOf(deviceName, listOfNotNull(huawei, xiaomi, oppo, vivo), maker, model), model, p[7].trim(), maker)
    }

    /**
     * The phone's own name if it was renamed, else the maker's name for it ("HUAWEI nova 10"),
     * else maker and model. A device name that is only the model code is not a name.
     */
    fun nameOf(deviceName: String?, marketing: List<String>, maker: String, model: String): String {
        val own = deviceName?.takeIf { it.isNotBlank() && !it.equals(model, true) && !it.replace('_', ' ').equals(model.replace('_', ' '), true) }
        return own
            ?: marketing.firstOrNull { it.isNotBlank() }
            ?: listOf(maker.replaceFirstChar { it.uppercase() }, model).filter { it.isNotBlank() }.joinToString(" ")
    }

    /** Filet's packages on the phone, out of `pm list packages --show-versioncode`, release first. */
    fun filetPackages(listing: String): List<String> {
        val found = listing.lineSequence().map { it.trim() }.filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").substringBefore(' ') }.toSet()
        return PACKAGES.filter { it in found }
    }

    /** The version out of dumpsys's "versionName=0.8.2" line, or null. */
    fun versionName(line: String): String? =
        line.substringAfter("versionName=", "").trim().substringBefore(' ').takeIf { it.isNotEmpty() && it != "null" }

    // release and debug. both ours. both trouble
    val PACKAGES = listOf("dev.niccc2007.filet", "dev.niccc2007.filet.debug")
}
