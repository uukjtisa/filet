package dev.niccc2007.filet.vfs.provider.net

/** What another Filet said when asked for its list of files. See core-dav's `Hive`. */
sealed interface HiveAnswer {
    /** The answer, a line to a row. */
    class Lines(val lines: List<String>) : HiveAnswer

    /** It answered and won't: no list there (an older Filet, another server), or the code isn't good any more. */
    data object Refused : HiveAnswer

    /** It didn't answer, or couldn't just now. */
    data object Away : HiveAnswer
}
