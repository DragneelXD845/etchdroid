package eu.depau.etchdroid.extra

// Pure helpers about the picked image (fork addition).

private val COMPRESSED = listOf("gz", "xz", "zip", "bz2", "zst", "7z")

/** The extension of a compressed image, which this app can't unpack, or null. */
fun compressedExtension(name: String): String? =
    name.substringAfterLast('.', "").lowercase().takeIf { it in COMPRESSED }

fun isWindowsName(name: String): Boolean =
    name.lowercase().let { "windows" in it || it.startsWith("win") }

private val OPENWRT_VERSION = Regex("openwrt-(\\d+\\.\\d+(?:\\.\\d+)?(?:-rc\\d+)?)-")

/** Enough bytes to hold the ISO 9660 primary volume descriptor's volume id. */
const val ISO_HEADER_SIZE = 32840

/** Volume label of an ISO 9660 image, or null when [header] isn't one. */
fun isoVolumeLabel(header: ByteArray): String? {
    if (header.size < ISO_HEADER_SIZE) return null
    if (String(header, 32769, 5, Charsets.US_ASCII) != "CD001") return null
    return String(header, 32808, 32, Charsets.US_ASCII).trim { it <= ' ' }.ifEmpty { null }
}

/** Human name of the image: OpenWrt version from the file name, else the ISO label. */
fun describeImage(name: String, header: ByteArray): String? {
    OPENWRT_VERSION.find(name.lowercase())?.let {
        val arch = if ("x86-64" in name.lowercase()) " (x86-64)" else ""
        return "OpenWrt ${it.groupValues[1]}$arch"
    }
    return isoVolumeLabel(header)
}

/** Size as the screen writes it: 640K, 846M, 5.8G. */
fun shortSize(bytes: Long): String {
    val (unit, suffix) = when {
        bytes >= 1_000_000_000L -> 1e9 to "G"
        bytes >= 1_000_000L -> 1e6 to "M"
        else -> 1e3 to "K"
    }
    val value = bytes / unit
    val text = if (suffix == "G") String.format(java.util.Locale.US, "%.1f", value).removeSuffix(".0")
    else Math.round(value).toString()
    return text + suffix
}
