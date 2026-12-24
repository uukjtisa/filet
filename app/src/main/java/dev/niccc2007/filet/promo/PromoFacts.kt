package dev.niccc2007.filet.promo

import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.elevated.Elevated
import dev.niccc2007.filet.elevated.ElevatedSetup
import dev.niccc2007.filet.remotes.RemoteKind
import dev.niccc2007.filet.remotes.RemoteKinds
import dev.niccc2007.filet.vfs.elevated.ElevatedStart

/** What this phone already shows of the maker's other apps, read from what Filet remembers. */
object PromoFacts {
    /** The original Seal is not Trawl, though Filet's own Trawl row treats it as one. */
    private const val SEAL = "com.junkfood.seal"

    /**
     * The pages that apply to this phone now. Reads saved places, so off the main thread.
     *
     * FDNT counts as met by a saved place of its kind, by having said (or let Set up hear) that it
     * is on a PC, or by Elevated access last started from the PC: each is something only a phone
     * that has met one has.
     */
    fun pages(vm: BrowserViewModel, store: PromoStore): List<Product> {
        val saved = vm.connections.all().any { RemoteKinds.kindFor(it) == RemoteKind.FILET_DESKTOP }
        val said = vm.prefs.getString(ElevatedSetup.KEY_PC) == "1"
        val usb = vm.prefs.getString(Elevated.KEY_SOURCE) == ElevatedStart.Source.USB.word
        // The same lookup as the Tools row, so the two never disagree about what is installed.
        val trawl = vm.trawlPackage()?.let { it != SEAL } ?: false
        return PromoRule.pages(PromoRule.fdntMet(saved, said, usb), trawl, store.peekSeen)
    }
}
