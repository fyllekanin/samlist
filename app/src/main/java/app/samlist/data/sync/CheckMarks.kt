package app.samlist.data.sync

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.markdown.RowIds
import kotlinx.serialization.Serializable

/** [name] is empty for someone without an account; [by] is the device, so they still recognise their own */
@Serializable
data class CheckMark(val name: String = "", val by: String = "")

/**
 * Who ticked what off in a shared list. It travels in the encrypted snapshot of the link, beside the list and never in
 * the file, and app versions that don't know about it just leave it out.
 *
 * MUST stay behaviour-identical to Web `utils/check-marks.util.ts` (cases: web/scripts/check-marks.parity.cases.json).
 */
object CheckMarks {
    private fun done(raw: String): List<String> {
        val items = MarkdownNoteParser.parse(raw).things
        return RowIds.keys(items).filterIndexed { i, _ -> items[i].isChecked }
    }

    /**
     * The marks for the list as it is now. What was done already keeps its mark (or stays without one, if nobody knows).
     * What isn't done in [before] was ticked off here: [me], when this device is about to tell the link.
     */
    fun of(now: String, before: String, marks: Map<String, CheckMark>, me: CheckMark?): Map<String, CheckMark> {
        val doneBefore = done(before).toSet()
        return buildMap {
            for (key in done(now)) (if (key in doneBefore) marks[key] else me)?.let { put(key, it) }
        }
    }
}
