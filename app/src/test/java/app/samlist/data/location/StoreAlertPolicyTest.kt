package app.samlist.data.location

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteType
import app.samlist.data.model.SavedPlace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreAlertPolicyTest {

    private fun sampleChecklistNote(
        category: NoteCategory = NoteCategory.GROCERY,
        targetPlaceId: String? = null,
        allChecked: Boolean = false
    ): Note {
        val items = listOf(ListItem(text = "Mjölk", isChecked = allChecked))
        val raw = MarkdownNoteParser.serialize(NoteType.CHECKLIST, items = items, category = category)
        return Note(
            id = "note-1",
            title = "Inköpslista",
            type = NoteType.CHECKLIST,
            category = category,
            rawMarkdown = raw,
            parsedContent = MarkdownNoteParser.parse(raw),
            locationAlertEnabled = true,
            targetPlaceId = targetPlaceId
        )
    }

    @Test
    fun `active hours blocks 5 AM workplace shift and allows afternoon shopping`() {
        val defaultSettings = StoreAlertSettings(
            activeHoursEnabled = true,
            activeStartHour = 8,
            activeEndHour = 21
        )
        assertFalse(StoreAlertPolicy.isWithinActiveHours(5, defaultSettings))
        assertFalse(StoreAlertPolicy.isWithinActiveHours(7, defaultSettings))
        assertTrue(StoreAlertPolicy.isWithinActiveHours(8, defaultSettings))
        assertTrue(StoreAlertPolicy.isWithinActiveHours(17, defaultSettings))
        assertFalse(StoreAlertPolicy.isWithinActiveHours(21, defaultSettings))
        assertFalse(StoreAlertPolicy.isWithinActiveHours(23, defaultSettings))
    }

    @Test
    fun `speed filter rejects driving past a store but allows walking inside`() {
        assertTrue(StoreAlertPolicy.isMovingTooFast(hasSpeed = true, speedMps = 13.8f)) // ~50 km/h
        assertTrue(StoreAlertPolicy.isMovingTooFast(hasSpeed = true, speedMps = 5.0f))  // ~18 km/h bike
        assertFalse(StoreAlertPolicy.isMovingTooFast(hasSpeed = true, speedMps = 1.4f)) // walking
        assertFalse(StoreAlertPolicy.isMovingTooFast(hasSpeed = false, speedMps = 20f)) // unknown speed
    }

    @Test
    fun `excluded workplace store never triggers even when category matches`() {
        val note = sampleChecklistNote(category = NoteCategory.GROCERY)
        val workplace = SavedPlace(
            id = "place-work",
            name = "ICA (Jobb)",
            category = NoteCategory.GROCERY,
            latitude = 59.33,
            longitude = 18.06,
            isEnabled = true,
            isExcluded = true
        )
        assertFalse(StoreAlertPolicy.doesNoteMatchPlace(note, workplace))
    }

    @Test
    fun `specific targetPlaceId matches only that store and ignores other stores in same category`() {
        val note = sampleChecklistNote(category = NoteCategory.GROCERY, targetPlaceId = "place-willys")
        val willys = SavedPlace(
            id = "place-willys",
            name = "Willys",
            category = NoteCategory.GROCERY,
            latitude = 59.33,
            longitude = 18.06
        )
        val coop = SavedPlace(
            id = "place-coop",
            name = "Coop",
            category = NoteCategory.GROCERY,
            latitude = 59.34,
            longitude = 18.07
        )
        assertTrue(StoreAlertPolicy.doesNoteMatchPlace(note, willys))
        assertFalse(StoreAlertPolicy.doesNoteMatchPlace(note, coop))
    }

    @Test
    fun `completed checklist with zero unchecked items does not trigger alert`() {
        val completedNote = sampleChecklistNote(category = NoteCategory.GROCERY, allChecked = true)
        val store = SavedPlace(
            id = "place-ica",
            name = "ICA",
            category = NoteCategory.GROCERY,
            latitude = 59.33,
            longitude = 18.06
        )
        assertFalse(StoreAlertPolicy.doesNoteMatchPlace(completedNote, store))
    }
}
