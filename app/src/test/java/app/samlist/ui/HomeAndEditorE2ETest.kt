package app.samlist.ui

import app.samlist.data.local.CollectionDao
import app.samlist.data.local.CollectionEntity
import app.samlist.data.local.NoteDao
import app.samlist.data.local.NoteEntity
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.remote.LocalOnlyDriveSyncGateway
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.editor.AddManyInbox
import app.samlist.ui.editor.EditorFeedback
import app.samlist.ui.editor.EditorViewModel
import app.samlist.ui.home.HomeEntry
import app.samlist.ui.home.HomeSection
import app.samlist.ui.home.HomeTab
import app.samlist.ui.home.HomeViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeAndEditorE2ETest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeNoteDao : NoteDao {
        private val store = MutableStateFlow<Map<String, NoteEntity>>(emptyMap())

        override fun observeAllNotes(): Flow<List<NoteEntity>> =
            store.map { map ->
                map.values
                    .filterNot { it.isDeletedLocally }
                    .sortedWith(compareByDescending<NoteEntity> { it.isPinned }.thenByDescending { it.updatedAt })
            }

        override fun observeNotesInCollection(collectionId: String): Flow<List<NoteEntity>> =
            store.map { map -> map.values.filter { !it.isDeletedLocally && it.collectionId == collectionId } }

        override fun observeNoteById(id: String): Flow<NoteEntity?> =
            store.map { it[id]?.takeUnless { n -> n.isDeletedLocally } }

        override suspend fun getNoteById(id: String): NoteEntity? = store.value[id]

        override suspend fun getNoteByDriveFileId(driveFileId: String): NoteEntity? =
            store.value.values.firstOrNull { it.driveFileId == driveFileId }

        override suspend fun getAllNotesSnapshot(): List<NoteEntity> = store.value.values.toList()

        override suspend fun getNotesWithUpcomingReminders(nowMs: Long): List<NoteEntity> =
            store.value.values.filter { !it.isDeletedLocally && (it.reminderAt ?: 0L) > nowMs }

        override suspend fun getNotesForLocationAlert(categoryKey: String): List<NoteEntity> =
            store.value.values.filter { !it.isDeletedLocally && it.categoryKey == categoryKey && it.locationAlertEnabled }

        override suspend fun count(): Int = store.value.values.count { !it.isDeletedLocally }

        override suspend fun upsert(note: NoteEntity) {
            store.value = store.value + (note.id to note)
        }

        override suspend fun upsertAll(notes: List<NoteEntity>) {
            store.value = store.value + notes.associateBy { it.id }
        }

        override suspend fun deleteById(id: String) {
            store.value = store.value - id
        }
    }

    private class FakeCollectionDao : CollectionDao {
        private val store = MutableStateFlow<Map<String, CollectionEntity>>(emptyMap())

        override fun observeAll(): Flow<List<CollectionEntity>> =
            store.map { map ->
                map.values
                    .filterNot { it.isDeletedLocally }
                    .sortedWith(compareByDescending<CollectionEntity> { it.isPinned }.thenByDescending { it.updatedAt })
            }

        override fun observeById(id: String): Flow<CollectionEntity?> =
            store.map { it[id]?.takeUnless { c -> c.isDeletedLocally } }

        override suspend fun getById(id: String): CollectionEntity? = store.value[id]

        override suspend fun getByDriveFolderId(driveFolderId: String): CollectionEntity? =
            store.value.values.firstOrNull { it.driveFolderId == driveFolderId }

        override suspend fun getAllSnapshot(): List<CollectionEntity> = store.value.values.toList()

        override suspend fun upsert(collection: CollectionEntity) {
            store.value = store.value + (collection.id to collection)
        }

        override suspend fun deleteById(id: String) {
            store.value = store.value - id
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newRepo(): Pair<NoteRepository, FakeNoteDao> {
        val noteDao = FakeNoteDao()
        val colDao = FakeCollectionDao()
        return NoteRepository(
            noteDao = noteDao,
            driveSyncGateway = LocalOnlyDriveSyncGateway(),
            collectionDao = colDao,
            parsing = testDispatcher
        ) to noteDao
    }

    @Test
    fun `HomeViewModel quickTargetNote prioritizes pinned grocery checklist and ignores read-only lists`() = runTest {
        val (repo, noteDao) = newRepo()
        val homeVm = HomeViewModel(repo)
        val collectJob = launch { homeVm.uiState.collect {} }

        val textNote = repo.createNote(type = NoteType.TEXT, title = "Random Note")
        val regularList = repo.createNote(type = NoteType.CHECKLIST, title = "Home Tasks")
        val groceryList = repo.createNote(type = NoteType.CHECKLIST, title = "Veckohandling")
        repo.saveStructuredNote(
            noteId = groceryList.id,
            title = "Veckohandling",
            type = NoteType.CHECKLIST,
            color = NoteColor.SAGE,
            category = NoteCategory.GROCERY,
            plainText = "",
            items = emptyList()
        )
        // Add a pinned read-only grocery list — must NOT be chosen as quickTargetNote
        val roNote = repo.createNote(type = NoteType.CHECKLIST, title = "Anna's View-Only")
        val roEntity = noteDao.getNoteById(roNote.id)!!
        noteDao.upsert(
            roEntity.copy(
                categoryKey = NoteCategory.GROCERY.key,
                isPinned = true,
                canEdit = false,
                shareDirection = ShareDirection.SHARED_WITH_ME.name
            )
        )

        advanceUntilIdle()
        val state = homeVm.uiState.value
        assertEquals(groceryList.id, state.quickTargetNote?.id)
        assertNotNull(textNote)
        assertNotNull(regularList)

        collectJob.cancel()
    }

    @Test
    fun `HomeViewModel quickAddToNote formats grocery items, dedupes active, re-unchecks done, and supports multi-line paste`() = runTest {
        val (repo, _) = newRepo()
        val grocery = repo.createNote(type = NoteType.CHECKLIST, title = "Veckohandling")
        repo.saveStructuredNote(
            noteId = grocery.id,
            title = "Veckohandling",
            type = NoteType.CHECKLIST,
            color = NoteColor.SAGE,
            category = NoteCategory.GROCERY,
            plainText = "",
            items = emptyList()
        )
        val homeVm = HomeViewModel(repo)

        // 1. Add grocery item with quantity
        var firstResult: NoteRepository.AppendItemsResult? = null
        homeVm.quickAddToNote(grocery.id, "2 liter mjölk") { firstResult = it }
        advanceUntilIdle()
        assertEquals(1, firstResult?.addedCount)
        assertNull(firstResult?.duplicateName)

        val afterAdd = repo.getNote(grocery.id)!!
        assertEquals(1, afterAdd.parsedContent.items.size)
        assertTrue(afterAdd.parsedContent.items[0].text.contains("2 liter"))

        // 2. Adding duplicate reports duplicateName and does NOT create a second row
        var dupResult: NoteRepository.AppendItemsResult? = null
        homeVm.quickAddToNote(grocery.id, "mjölk") { dupResult = it }
        advanceUntilIdle()
        assertEquals(0, dupResult?.addedCount)
        assertNotNull(dupResult?.duplicateName)
        assertEquals(1, repo.getNote(grocery.id)!!.parsedContent.items.size)

        // 3. Mark item checked, then quick-add again -> re-unchecks cleanly!
        val checkedItems = repo.getNote(grocery.id)!!.parsedContent.items.map { it.copy(isChecked = true) }
        repo.saveStructuredNote(
            noteId = grocery.id,
            title = "Veckohandling",
            type = NoteType.CHECKLIST,
            color = NoteColor.SAGE,
            category = NoteCategory.GROCERY,
            plainText = "",
            items = checkedItems
        )
        var reUncheckResult: NoteRepository.AppendItemsResult? = null
        homeVm.quickAddToNote(grocery.id, "3 liter mjölk") { reUncheckResult = it }
        advanceUntilIdle()
        assertEquals(1, reUncheckResult?.addedCount)
        assertNotNull(reUncheckResult?.reUncheckedName)
        val afterReUncheck = repo.getNote(grocery.id)!!
        assertFalse(afterReUncheck.parsedContent.items[0].isChecked)
        assertTrue(afterReUncheck.parsedContent.items[0].text.contains("3 liter"))

        // 4. Multi-line paste adds all new items at once
        var pasteResult: NoteRepository.AppendItemsResult? = null
        homeVm.quickAddToNote(grocery.id, "- Bananer\n- Avokado\n- Bröd") { pasteResult = it }
        advanceUntilIdle()
        assertEquals(3, pasteResult?.addedCount)
        assertEquals(4, repo.getNote(grocery.id)!!.parsedContent.items.size)
    }

    @Test
    fun `HomeViewModel filters ALL vs SHARED, searches collections, and deletes with undo restore`() = runTest {
        val (repo, _) = newRepo()
        val homeVm = HomeViewModel(repo)
        val collectJob = launch { homeVm.uiState.collect {} }

        val personal = repo.createNote(type = NoteType.CHECKLIST, title = "Personal Todo")
        val shared = repo.createNote(type = NoteType.CHECKLIST, title = "Shared Grocery")
        repo.addCollaborator(shared.id, "anna@gmail.com")
        val col = repo.createCollection("Skidresa 2026")
        repo.createNote(type = NoteType.CHECKLIST, title = "Packning", collectionId = col.id)

        advanceUntilIdle()
        assertEquals(3, homeVm.uiState.value.totalCount)
        assertEquals(1, homeVm.uiState.value.sharedCount)
        assertEquals(3, homeVm.uiState.value.entries.size)

        // Filter to SHARED
        homeVm.selectTab(HomeTab.SHARED)
        advanceUntilIdle()
        assertEquals(1, homeVm.uiState.value.entries.size)

        // Back to ALL and search inside collection child note
        homeVm.selectTab(HomeTab.ALL)
        homeVm.updateSearchQuery("Packning")
        advanceUntilIdle()
        assertEquals(1, homeVm.uiState.value.entries.size)

        // The hidden settings line in the file ("type=checklist") is not something a person can search for
        homeVm.updateSearchQuery("checklist")
        advanceUntilIdle()
        assertEquals(0, homeVm.uiState.value.entries.size)

        // Archived from inside the list: undo gives back the pin and the reminder too
        val reminder = System.currentTimeMillis() + 3_600_000
        repo.togglePin(personal.id)
        repo.updateReminder(personal.id, reminder)
        repo.toggleArchive(personal.id)
        val archived = homeVm.justArchived.value!!
        homeVm.archivedMessageShown()
        homeVm.undoArchive(archived)
        advanceUntilIdle()
        val back = repo.getNote(personal.id)!!
        assertEquals(listOf(false, true, reminder), listOf(back.isArchived, back.isPinned, back.reminderAt))
        assertEquals(null, homeVm.justArchived.value)

        // Clear search, delete personal note, then undo restore
        homeVm.setSearchActive(false)
        var deletedSnap: app.samlist.data.model.Note? = null
        homeVm.deleteNote(personal.id) { deletedSnap = it }
        advanceUntilIdle()
        assertNotNull(deletedSnap)
        assertEquals(2, homeVm.uiState.value.totalCount)

        homeVm.restoreNote(deletedSnap!!)
        advanceUntilIdle()
        assertEquals(3, homeVm.uiState.value.totalCount)

        collectJob.cancel()
    }

    @Test
    fun `EditorViewModel full checklist workflow handles add, duplicate guard, check, clear checked undo, remove undo, sort and archive`() = runTest {
        val (repo, _) = newRepo()
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "Veckohandling")
        val editorVm = EditorViewModel(note.id, repo)
        try {
            runCurrent()
            assertTrue(editorVm.uiState.value.isLoaded)

            // Add 3 items
            editorVm.addListItem("Äpplen")
            editorVm.addListItem("Bananer")
            editorVm.addListItem("Mjölk")
            runCurrent()
            assertEquals(listOf("Äpplen", "Bananer", "Mjölk"), editorVm.uiState.value.items.map { it.text })

            // Duplicate item triggers AlreadyOnList feedback without duplicating
            editorVm.addListItem("bananer")
            runCurrent()
            assertTrue(editorVm.uiState.value.editorFeedback is EditorFeedback.AlreadyOnList)
            assertEquals(3, editorVm.uiState.value.items.size)

            // Check off 'Bananer' and clear checked -> undo restores 'Bananer'
            val bananerId = editorVm.uiState.value.items[1].id
            editorVm.toggleChecklistItem(bananerId)
            runCurrent()
            assertTrue(editorVm.uiState.value.items.first { it.id == bananerId }.isChecked)

            editorVm.clearCheckedItems()
            runCurrent()
            assertEquals(2, editorVm.uiState.value.items.size)
            assertTrue(editorVm.uiState.value.editorFeedback is EditorFeedback.ItemRemoved)

            editorVm.undoLastItemsRemoval()
            runCurrent()
            assertEquals(3, editorVm.uiState.value.items.size)
            assertEquals("back where it was", bananerId, editorVm.uiState.value.items[1].id)

            // Remove single item -> undo restores it
            val firstId = editorVm.uiState.value.items[0].id
            editorVm.removeListItem(firstId)
            runCurrent()
            assertEquals(2, editorVm.uiState.value.items.size)
            editorVm.undoLastItemsRemoval()
            runCurrent()
            assertEquals(3, editorVm.uiState.value.items.size)
            assertEquals("back where it was", firstId, editorVm.uiState.value.items[0].id)

            // Sort A-Z
            editorVm.sortItemsAlphabetically()
            runCurrent()
            assertTrue(editorVm.uiState.value.editorFeedback is EditorFeedback.SortedAlphabetically)

            // At-the-store nudge returns false when no live peers online (fallback to share sheet)
            assertFalse(editorVm.sendAtStoreNudge())

            // Archive & unarchive
            editorVm.toggleArchive()
            runCurrent()
            assertTrue(editorVm.uiState.value.isArchived)
            editorVm.toggleArchive()
            runCurrent()
            assertFalse(editorVm.uiState.value.isArchived)

            // Let debounced save flush cleanly
            advanceTimeBy(1_000L)
            runCurrent()
        } finally {
            editorVm.viewModelScope.cancel()
        }
    }

    @Test
    fun `EditorViewModel blocks all mutations on read-only shared notes`() = runTest {
        val (repo, noteDao) = newRepo()
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "Read Only")
        repo.appendItemsToNote(note.id, listOf("Item 1"))
        val entity = noteDao.getNoteById(note.id)!!
        noteDao.upsert(entity.copy(canEdit = false, shareDirection = ShareDirection.SHARED_WITH_ME.name))

        val editorVm = EditorViewModel(note.id, repo)
        try {
            runCurrent()
            assertFalse(editorVm.uiState.value.canEdit)

            editorVm.updateTitle("Hacked")
            editorVm.addListItem("New Item")
            editorVm.toggleChecklistItem(editorVm.uiState.value.items.first().id)
            editorVm.removeListItem(editorVm.uiState.value.items.first().id)
            runCurrent()

            assertEquals("Read Only", editorVm.uiState.value.title)
            assertEquals(1, editorVm.uiState.value.items.size)
            assertFalse(editorVm.uiState.value.items.first().isChecked)
        } finally {
            editorVm.viewModelScope.cancel()
        }
    }

    @Test
    fun `pinned metadata round-trips in markdown and removing last shared item resets HomeTab to ALL`() = runTest {
        val (repo, _) = newRepo()
        val homeVm = HomeViewModel(repo)
        val collectJob = launch { homeVm.uiState.collect {} }

        val personal = repo.createNote(type = NoteType.CHECKLIST, title = "Personal")
        val shared = repo.createNote(type = NoteType.CHECKLIST, title = "Shared")
        repo.addCollaborator(shared.id, "anna@gmail.com")
        val beforeUpdated = personal.updatedAt
        repo.togglePin(personal.id)
        val pinned = repo.getNote(personal.id)!!
        assertTrue(pinned.isPinned)
        assertTrue(pinned.rawMarkdown.contains("pinned=true"))
        assertTrue(pinned.parsedContent.isPinned)
        assertEquals(beforeUpdated, pinned.updatedAt)

        homeVm.selectTab(HomeTab.SHARED)
        advanceUntilIdle()
        assertEquals(HomeTab.SHARED, homeVm.uiState.value.selectedTab)

        repo.removeCollaborator(shared.id, "anna@gmail.com")
        advanceUntilIdle()
        assertEquals(HomeTab.ALL, homeVm.uiState.value.selectedTab)
        assertEquals(2, homeVm.uiState.value.entries.size)

        collectJob.cancel()
    }

    @Test
    fun `non-grocery checklists allow hyphenated distinct items without false duplicate blocking`() = runTest {
        val (repo, _) = newRepo()
        val trip = repo.createNote(type = NoteType.CHECKLIST, title = "Trip")
        val editorVm = EditorViewModel(trip.id, repo)
        try {
            runCurrent()
            editorVm.addListItem("Pack - jacket")
            editorVm.addListItem("Pack - shoes")
            runCurrent()
            assertEquals(listOf("Pack - jacket", "Pack - shoes"), editorVm.uiState.value.items.map { it.text })
        } finally {
            editorVm.viewModelScope.cancel()
        }
    }

    @Test
    fun `An amount can be chosen, changed and removed, in ordinary and grocery lists`() = runTest {
        val (repo, _) = newRepo()
        for (category in listOf(NoteCategory.NONE, NoteCategory.GROCERY)) {
            val list = repo.createNote(type = NoteType.CHECKLIST, title = "List", category = category)
            val editorVm = EditorViewModel(list.id, repo)
            try {
                runCurrent()
                editorVm.addListItem("Water (cold)")
                runCurrent()
                fun text() = editorVm.uiState.value.items.single().text
                val id = editorVm.uiState.value.items.single().id
                editorVm.setItemAmount(id, "2 bottles")
                assertEquals(if (category == NoteCategory.GROCERY) "Water — 2 bottles (cold)" else "Water (cold) — 2 bottles", text())
                editorVm.setItemAmount(id, "3bottles")
                assertTrue(text(), text().contains("— 3 bottles"))
                editorVm.setItemAmount(id, "")
                assertEquals("Water (cold)", text())
            } finally {
                editorVm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun `Own groups - added to, moved between, renamed and removed`() = runTest {
        val (repo, _) = newRepo()
        for (type in listOf(NoteType.CHECKLIST, NoteType.BULLET_LIST)) {
            val list = repo.createNote(type = type, title = "Packing")
            val vm = EditorViewModel(list.id, repo)
            try {
                runCurrent()
                fun texts() = vm.uiState.value.items.map { it.text }
                fun id(text: String) = vm.uiState.value.items.first { it.text == text }.id
                vm.addListItem("Passport")
                vm.addGroup("Clothes")
                vm.addListItem("Socks")
                vm.addGroup(" Tent ")
                vm.addListItem("Pegs")
                vm.addListItem("Socks") // the same thing in another group is fine
                assertEquals(listOf("Passport", "## Clothes", "Socks", "## Tent", "Pegs", "Socks"), texts())

                vm.addToGroup(id("## Clothes"))
                vm.addListItem("Hat")
                vm.addToGroup(null)
                vm.moveBefore(id("Pegs"), id("Hat"))
                assertEquals(listOf("Passport", "## Clothes", "Socks", "Pegs", "Hat", "## Tent", "Socks"), texts())

                vm.moveItemUp(id("## Tent"))
                assertEquals(listOf("Passport", "## Tent", "Socks", "## Clothes", "Socks", "Pegs", "Hat"), texts())
                vm.moveItemUp(id("## Tent")) // above what was in no group, which is in it from now on
                assertEquals(listOf("## Tent", "Socks", "Passport", "## Clothes", "Socks", "Pegs", "Hat"), texts())
                vm.moveBefore(id("Passport"), id("## Tent"))
                vm.moveItemDown(id("## Tent"))
                assertEquals(listOf("Passport", "## Clothes", "Socks", "Pegs", "Hat", "## Tent", "Socks"), texts())

                vm.renameGroup(id("## Tent"), "Shelter")
                vm.removeListItem(id("## Clothes"))
                assertEquals(EditorFeedback.ItemRemoved(1, isClearedChecked = false, isGroup = true), vm.uiState.value.editorFeedback)
                assertEquals(listOf("Passport", "Socks", "Pegs", "Hat", "## Shelter", "Socks"), texts())
                vm.undoLastItemsRemoval()
                vm.removeListItem(vm.uiState.value.items.last().id)
                vm.undoLastItemsRemoval()
                assertEquals(listOf("Passport", "## Clothes", "Socks", "Pegs", "Hat", "## Shelter", "Socks"), texts())
                runCurrent()
                assertEquals(texts(), repo.getNote(list.id)!!.parsedContent.items.map { it.text })
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun `Add many skips what is waiting on a grocery list and brings back what was done`() = runTest {
        val (repo, _) = newRepo()
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "Veckohandling")
        repo.saveStructuredNote(note.id, "Veckohandling", NoteType.CHECKLIST, NoteColor.SAGE, NoteCategory.GROCERY, "", emptyList())
        val editorVm = EditorViewModel(note.id, repo)
        try {
            runCurrent()
            editorVm.addListItems(listOf("2 liter mjölk", "ägg"))
            runCurrent()
            editorVm.toggleChecklistItem(editorVm.uiState.value.items[1].id)
            runCurrent()
            val isOnList = editorVm.onListCheck()
            assertTrue(isOnList("1 dl Mjölk"))
            assertFalse(isOnList("ägg")) // done: adding it again brings it back
            assertFalse(isOnList("smör"))

            editorVm.addListItems(listOf("Mjölk", "ägg", "smör", "bröd"))
            runCurrent()
            val state = editorVm.uiState.value
            assertEquals(4, state.items.size)
            assertTrue(state.items.none { it.isChecked })
            assertEquals(EditorFeedback.AddedMultiple(3), state.editorFeedback)
        } finally {
            editorVm.viewModelScope.cancel()
        }
    }

    @Test
    fun `Several lines shared to a list wait to be chosen, one line or a text note is added at once`() = runTest {
        val (repo, _) = newRepo()
        val homeVm = HomeViewModel(repo)
        val list = repo.createNote(type = NoteType.CHECKLIST, title = "Handla")
        val text = repo.createNote(type = NoteType.TEXT, title = "Anteckning")
        val opened = mutableListOf<String>()

        homeVm.appendSharedTextToNote(list.id, "Here you go:\n- milk\n- eggs", opened::add)
        runCurrent()
        assertEquals(listOf(list.id), opened)
        assertTrue(repo.getNote(list.id)!!.parsedContent.items.isEmpty())
        assertEquals(null, AddManyInbox.take("another list"))
        assertEquals("Here you go:\n- milk\n- eggs", AddManyInbox.take(list.id))
        assertEquals(null, AddManyInbox.take(list.id)) // only once

        homeVm.appendSharedTextToNote(list.id, "bread", opened::add)
        homeVm.appendSharedTextToNote(text.id, "one\ntwo", opened::add)
        runCurrent()
        assertEquals(listOf("bread"), repo.getNote(list.id)!!.parsedContent.items.map { it.text })
        assertTrue(repo.getNote(text.id)!!.parsedContent.plainText.contains("two"))
        assertEquals(null, AddManyInbox.take(text.id))
    }

    @Test
    fun `home shows what is pinned first, then collections, then lists`() = runTest {
        val (repo, _) = newRepo()
        val homeVm = HomeViewModel(repo)
        val collectJob = launch { homeVm.uiState.collect {} }
        val pinnedList = repo.createNote(type = NoteType.CHECKLIST, title = "Groceries")
        val pinnedCol = repo.createCollection("Home")
        repo.createCollection("Trip")
        repo.createNote(type = NoteType.CHECKLIST, title = "Todo")
        repo.togglePin(pinnedList.id)
        repo.toggleCollectionPin(pinnedCol.id)
        advanceUntilIdle()

        val sections = homeVm.uiState.value.entries.groupBy({ it.section }) {
            when (it) {
                is HomeEntry.CollectionEntry -> it.collection.title
                is HomeEntry.NoteEntry -> it.note.title
            }
        }
        assertEquals(listOf(HomeSection.PINNED, HomeSection.COLLECTIONS, HomeSection.LISTS), sections.keys.toList())
        assertEquals(setOf("Groceries", "Home"), sections[HomeSection.PINNED]!!.toSet())
        assertEquals(listOf("Trip"), sections[HomeSection.COLLECTIONS])
        assertEquals(listOf("Todo"), sections[HomeSection.LISTS])
        collectJob.cancel()
    }

    @Test
    fun `an open list deleted on another device is closed, and nothing written after that brings it back`() = runTest {
        val (repo, noteDao) = newRepo()
        val note = repo.createNote(type = NoteType.CHECKLIST, title = "Old")
        val editorVm = EditorViewModel(note.id, repo)
        try {
            runCurrent()
            advanceTimeBy(5_000)
            assertFalse(editorVm.deletedElsewhere.value)

            // Away for a moment only: stays open
            val row = noteDao.getNoteById(note.id)!!
            noteDao.deleteById(note.id)
            advanceTimeBy(500)
            noteDao.upsert(row)
            advanceTimeBy(5_000)
            assertFalse(editorVm.deletedElsewhere.value)

            noteDao.deleteById(note.id)
            advanceTimeBy(2_000)
            assertTrue(editorVm.deletedElsewhere.value)
            assertNull(noteDao.getNoteById(note.id))
        } finally {
            editorVm.viewModelScope.cancel()
        }
    }

    @Test
    fun `the backup holds every list, also archived ones`() = runTest {
        val (repo, _) = newRepo()
        val a = repo.createNote(type = NoteType.CHECKLIST, title = "Food")
        repo.appendItemsToNote(a.id, listOf("Milk"))
        val b = repo.createNote(type = NoteType.TEXT, title = "")
        repo.toggleArchive(b.id)
        val text = repo.backupText()
        assertTrue(text.contains("# Food\n\n"))
        assertTrue(text.contains("- [ ] Milk"))
        assertTrue(text.contains("\n---\n\n"))
        assertTrue(text.contains("# Untitled\n\n"))
    }
}
