package dev.niccc2007.filet.ui.theme

import dev.niccc2007.filet.storage.SizeKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every kind has its own colour on each side, so no two kinds read alike. */
class KindInksTest {
    @Test fun `seven kinds, seven colours, on both sides`() {
        for (light in listOf(true, false)) {
            val fills = SizeKind.entries.map { KindInks.of(it, light).fill }
            assertEquals(SizeKind.entries.size, fills.toSet().size)
        }
    }
}
