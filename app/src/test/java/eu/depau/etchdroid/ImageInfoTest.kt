package eu.depau.etchdroid

import eu.depau.etchdroid.extra.ISO_HEADER_SIZE
import eu.depau.etchdroid.extra.compressedExtension
import eu.depau.etchdroid.extra.describeImage
import eu.depau.etchdroid.extra.isWindowsName
import eu.depau.etchdroid.extra.isoVolumeLabel
import eu.depau.etchdroid.extra.shortSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ImageInfoTest {
    private fun iso(label: String) = ByteArray(ISO_HEADER_SIZE).also {
        "CD001".toByteArray().copyInto(it, 32769)
        label.padEnd(32).toByteArray().copyInto(it, 32808)
    }

    @Test
    fun readsIsoLabel() {
        assertEquals("Ubuntu 26.04 LTS amd64", isoVolumeLabel(iso("Ubuntu 26.04 LTS amd64")))
        assertNull(isoVolumeLabel(ByteArray(ISO_HEADER_SIZE)))
        assertNull(isoVolumeLabel(ByteArray(512)))
        assertNull(isoVolumeLabel(iso("")))
    }

    @Test
    fun readsOpenWrtVersionFromName() {
        assertEquals(
            "OpenWrt 24.10.0 (x86-64)",
            describeImage("openwrt-24.10.0-x86-64-generic-ext4-combined.img", ByteArray(0))
        )
        assertNull(describeImage("disk.img", ByteArray(0)))
    }

    @Test
    fun formatsSizesLikeTheMockup() {
        assertEquals("640K", shortSize(640_000))
        assertEquals("846M", shortSize(846_000_000))
        assertEquals("5.8G", shortSize(5_800_000_000))
        assertEquals("32G", shortSize(32_000_000_000))
    }

    @Test
    fun recognizesCompressedAndWindows() {
        assertEquals("gz", compressedExtension("openwrt.img.GZ"))
        assertNull(compressedExtension("ubuntu.iso"))
        assertTrue(isWindowsName("Win11_24H2.iso"))
        assertFalse(isWindowsName("ubuntu.iso"))
    }
}
