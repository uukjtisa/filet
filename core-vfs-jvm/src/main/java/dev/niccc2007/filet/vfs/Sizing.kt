package dev.niccc2007.filet.vfs

/**
 * How a backend's folder sizes may be measured, which each provider declares for itself.
 *
 * No default on [FileSystemProvider], so a provider added later cannot be forgotten: it does not
 * compile until it says which of these it is. The size engine's `SizePolicy` is the one place
 * that decides what each value allows.
 */
enum class Sizing {
    /** This phone's own storage: measured ahead, checked, and kept between runs. */
    LOCAL,

    /** A folder granted through Android's picker: rows on screen only, one at a time. */
    TREE,

    /** Inside an archive or an APK: answered from the archive's own listing, no reading. */
    CONTAINER,

    /** On another device: measured only when asked, since each folder is a round trip. */
    REMOTE,

    /** The Locker and root: measured while shown, and never written to a file. */
    PRIVATE,
}
