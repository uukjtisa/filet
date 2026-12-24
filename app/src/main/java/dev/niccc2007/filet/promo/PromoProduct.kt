package dev.niccc2007.filet.promo

/**
 * The maker's other apps the card can show, in the order its pages run.
 *
 * Pure text and addresses, with nothing of the look: the colours and pictures of each page are
 * chosen in [PromoCard], so what a page says can be tested without a screen.
 */
enum class Product(
    val label: String,
    val where: String,
    val title: String,
    val points: List<String>,
    val note: String,
    val url: String,
) {
    FDNT(
        "FDNT",
        "Windows PC",
        "Your phone as a drive on your PC",
        listOf("Open, copy and play its files in File Explorer", "Share PC folders to your phone", "Stays on your own Wi-Fi"),
        "Filet Desktop Network Tool. Open source.",
        "https://uukjtisa.github.io/filet/pc",
    ),
    TRAWL(
        "Trawl",
        "Android phone",
        "A general-purpose media downloader",
        listOf("Downloads keep going when you leave", "A floating window: paste and go", "Works with Filet"),
        "Free and open source.",
        "https://github.com/uukjtisa/Trawl",
    ),
    PEEK(
        "Peek",
        "Windows PC",
        "A light browser that blocks the ads",
        listOf("Ad and tracker blocking built in", "RedDot, the media downloader, built in", "Easy on memory, even with many tabs"),
        "Free and open source.",
        "https://github.com/uukjtisa/peek",
    ),
}
