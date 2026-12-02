package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.provider.ArchiveCapabilities
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.EncryptionMethod
import dev.niccc2007.filet.vfs.provider.SizeEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Locale

class CompressFormTest {

    private val mb = 1024L * 1024
    private fun format(id: String) = Archives.creatable.first { it.id == id }

    // ── the strength in words ──

    @Test fun a_deflate_scale_reads_in_thirds_with_its_default_balanced() {
        val bands = (0..9).map { StrengthBand.of(it, 0, 9) }
        assertEquals(List(3) { StrengthBand.LIGHTER } + List(4) { StrengthBand.BALANCED } + List(3) { StrengthBand.TIGHTER }, bands)
        assertEquals("Balanced compression", StrengthBand.of(6, 0, 9).words)
    }

    @Test fun every_formats_default_strength_has_words_on_its_own_scale() {
        // gzip runs 1..9 and bzip2's block size defaults to its top: the words follow the scale,
        // not the number.
        assertEquals(StrengthBand.BALANCED, StrengthBand.of(6, 1, 9))
        assertEquals(StrengthBand.TIGHTER, StrengthBand.of(9, 1, 9))
        assertEquals(StrengthBand.LIGHTER, StrengthBand.of(1, 1, 9))
        for (f in Archives.creatable) {
            val scale = ArchiveCapabilities.of(f).strength ?: continue
            assertNotNull(f.id, StrengthBand.of(scale.default, scale.min, scale.max))
        }
    }

    @Test fun a_level_off_its_scale_is_read_at_the_nearest_end() {
        assertEquals(StrengthBand.TIGHTER, StrengthBand.of(42, 0, 9))
        assertEquals(StrengthBand.LIGHTER, StrengthBand.of(-3, 0, 9))
        assertEquals(StrengthBand.BALANCED, StrengthBand.of(4, 4, 4))
    }

    // ── the form across a format change ──

    @Test fun another_format_drops_what_belonged_to_the_old_one_and_moves_a_default_extension() {
        val zip = format("zip")
        val draft = CompressDraft.start("holiday", zip).copy(
            strength = 9,
            password = "secret",
            encryption = EncryptionMethod.ZIP_CRYPTO,
            split = SplitChoice(bytes = 10 * mb),
        )
        val tgz = draft.withFormat(format("tar.gz"), Archives.creatable)
        assertEquals("tar.gz", tgz.formatId)
        assertEquals(".tar.gz", tgz.suffix)
        assertNull(tgz.strength)
        assertNull(tgz.encryption)
        assertEquals(SplitChoice(), tgz.split)
        // What was typed is the person's, not the format's.
        assertEquals("holiday", tgz.name)
        assertEquals("secret", tgz.password)
    }

    @Test fun a_typed_extension_stays_when_the_format_changes_and_the_same_format_changes_nothing() {
        val zip = format("zip")
        val typed = CompressDraft.start("pack", zip).copy(suffix = ".mcaddon", strength = 3)
        assertEquals(".mcaddon", typed.withFormat(format("7z"), Archives.creatable).suffix)
        assertSame(typed, typed.withFormat(zip, Archives.creatable))
    }

    @Test fun the_custom_chip_is_lit_only_while_a_size_is_set() {
        assertEquals(false, SplitChoice(custom = true, bytes = null).customOn)
        assertEquals(true, SplitChoice(custom = true, bytes = 0L).customOn)
        assertEquals(false, SplitChoice(bytes = 5 * mb).customOn)
    }

    // ── the grid ──

    @Test fun the_grid_puts_zip_and_7z_first_then_the_tars_and_keeps_any_other_format() {
        val ordered = CompressForm.ordered(Archives.creatable)
        assertEquals(listOf("zip", "7z", "tar", "tar.gz", "tar.bz2", "tar.xz"), ordered.take(6).map { it.id })
        assertEquals(Archives.creatable.toSet(), ordered.toSet())
        for (f in ordered.take(6)) assertNotNull(f.id, CompressForm.cardNote(f))
        assertEquals("Tar.gz", CompressForm.cardName(format("tar.gz")))
    }

    @Test fun a_ciphers_name_in_the_segments_leaves_its_weakness_to_the_line_under_them() {
        assertEquals("ZipCrypto", CompressForm.cipherName(EncryptionMethod.ZIP_CRYPTO))
        assertEquals("AES-256", CompressForm.cipherName(EncryptionMethod.AES_256))
    }

    // ── where it goes ──

    @Test fun the_place_is_its_folders_and_a_drive_other_than_the_phones_is_named() {
        assertEquals("Download › Trips", CompressForm.placeWords(listOf("Download", "Trips"), "Internal storage", primary = true))
        assertEquals("Internal storage", CompressForm.placeWords(emptyList(), "Internal storage", primary = true))
        assertEquals("SD card › DCIM", CompressForm.placeWords(listOf("DCIM"), "SD card", primary = false))
    }

    // ── the estimate ──

    private fun estimate(low: Long, high: Long, known: Long, incompressible: Long = 0L, partial: Boolean = false) =
        SizeEstimate(low = low, high = high, incompressibleBytes = incompressible, knownBytes = known, partial = partial)

    @Test fun the_estimate_is_a_range_in_the_higher_ends_unit() {
        val us = Locale.US
        assertEquals("About 22–24 MB", CompressForm.estimateWords(estimate(22 * mb + mb / 3, 24 * mb, 25 * mb), us))
        assertEquals("About 0.9–1.1 MB", CompressForm.estimateWords(estimate(900 * 1024, 1100 * 1024, 2 * mb), us))
        // Two ends that read the same are one figure.
        assertEquals("About 24 MB", CompressForm.estimateWords(estimate(24 * mb, 24 * mb + 1024, 30 * mb), us))
    }

    @Test fun an_unmeasured_folder_makes_it_at_least_and_takes_the_bar_away() {
        val e = estimate(3 * mb, 4 * mb, 5 * mb, partial = true)
        assertEquals("At least 3.0 MB (folders not measured)", CompressForm.estimateWords(e, Locale.US))
        assertNull(CompressForm.estimateBar(e))
    }

    @Test fun the_bar_is_the_middle_of_the_range_against_what_goes_in() {
        assertEquals(0.5f, CompressForm.estimateBar(estimate(4 * mb, 6 * mb, 10 * mb))!!, 0.0001f)
        assertEquals(1f, CompressForm.estimateBar(estimate(12 * mb, 14 * mb, 10 * mb))!!, 0.0001f)
        assertNull(CompressForm.estimateBar(estimate(0, 0, 0)))
    }

    @Test fun media_that_will_not_shrink_is_said_beside_the_bar() {
        assertEquals("already compressed", CompressForm.estimateNote(estimate(9 * mb, 10 * mb, 10 * mb, incompressible = 9 * mb)))
        assertNull(CompressForm.estimateNote(estimate(4 * mb, 6 * mb, 10 * mb)))
    }
}
