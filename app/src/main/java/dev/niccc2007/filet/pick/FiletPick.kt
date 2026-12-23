package dev.niccc2007.filet.pick

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/**
 * Filet's own picker, asked for by a Filet screen that has no file list of its own to pick in: the
 * report form (which may run in the crash process) and Portal's send sheet over another app
 * ([dev.niccc2007.filet.portal.PortalShareTarget]).
 *
 * Sent to [PickActivity] exactly as another app's `ACTION_GET_CONTENT` would be, so it is the same
 * picker with the same browser, thumbnails, dimming and confirm, not an internal twin. [verb] and
 * [subject] name the operation, so the card reads "Choose a picture to attach to your report"
 * instead of naming Filet as an outside app (see [PickRequest.EXTRA_VERB]).
 *
 * Inside Filet's own window a pick goes through `BrowserViewModel.pick` instead, which drives the
 * pane already on screen. Neither ever opens the system's picker.
 *
 * @param types the MIME types that can be taken: `image/` and `video/` wildcards or exact types.
 */
open class FiletPick(
    private val types: List<String>,
    private val multiple: Boolean,
    private val verb: String,
    private val subject: String,
) : ActivityResultContract<Unit, List<Uri>>() {

    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_GET_CONTENT)
            .setClass(context, PickActivity::class.java)
            .setType(types.singleOrNull() ?: "*/*")
            .apply { if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray()) }
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(PickRequest.EXTRA_VERB, verb)
            .putExtra(PickRequest.EXTRA_SUBJECT, subject)

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        // they changed their mind
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData
        val fromClip = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        // The picker sets both for a multiple pick (see `PickAnswer.primary`): the clip is the
        // whole answer, and `data` alone is the single-file case.
        return fromClip.ifEmpty { listOfNotNull(intent.data) }
    }
}
