package dev.niccc2007.filet.browser

import dev.niccc2007.filet.bin.BinItem

/**
 * A delete that went to the bin, held for its Undo message: [message] ("3 moved to the bin"),
 * [detail] (how much is still on the phone, when that is worth saying), and what Undo puts back.
 */
data class BinUndo(val items: List<BinItem>, val message: String, val detail: String?)
