package dev.niccc2007.filet.report

import dev.niccc2007.filet.pick.FiletPick

private const val REPORT_VERB = "attach"
private const val REPORT_SUBJECT = "to your report"

/**
 * The report form's "Add pictures", answered by Filet's own picker through [FiletPick]: images,
 * several allowed, openable, so the report gets the same browser, thumbnails, dimming and confirm
 * as every other pick, and there is still only one picker. The two extras name the operation, so
 * the card reads "Choose files to attach to your report" instead of naming Filet as an outside
 * app.
 *
 * Consent is unchanged by the switch: an explicit pick and confirm in the picker, then the
 * pictures sit in the form where each can be removed, and nothing is uploaded until Send.
 */
object FiletPictures : FiletPick(listOf("image/*"), multiple = true, verb = REPORT_VERB, subject = REPORT_SUBJECT) {
    const val VERB = REPORT_VERB
    const val SUBJECT = REPORT_SUBJECT
}
