package app.samlist.data.repository

import app.samlist.data.model.Note
import app.samlist.data.sync.FakeDriveRemoteClient
import app.samlist.data.sync.ShareContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

/**
 * Five phones of three people add lists to one shared collection, move them in and out, write in them and lose their
 * connection, in random order. In the end everyone must have the same, right lists. More: `-Dstorms=300`.
 */
class CollectionStormTest {
    private class Made(val title: String, val phone: Int, val person: Int, var inside: Boolean, var moved: Boolean = false, val items: MutableMap<String, Int> = mutableMapOf()) {
        val ticked = mutableSetOf<String>()
        val removed = mutableMapOf<String, Int>()
        /** Which phone wrote an item; the first one comes from the phone that made the list */
        val writtenOn = mutableMapOf<String, Int>()
        var deleted: Note? = null
        /** Changed on the maker's other phone, or by somebody else after it was deleted, not knowing that: a change keeps the list */
        var mayStay = false
    }

    @Test
    fun `everyone ends up with the same lists`() {
        val count = System.getProperty("storms")?.toIntOrNull() ?: 12
        val first = System.getProperty("firstStorm")?.toIntOrNull() ?: 1
        val failed = runBlocking(Dispatchers.IO) {
            val atOnce = Semaphore(4)
            (first until first + count).map { seed -> async { atOnce.withPermit { storm(seed) }?.let { "storm $seed: $it" } } }.awaitAll().filterNotNull()
        }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    /** What is wrong in the end, if anything */
    private suspend fun storm(seed: Int): String? {
        val random = Random(seed)
        val relay = Relay()
        val clouds = listOf("owner-", "guest-").map { account -> FakeDriveRemoteClient(account) { Instant.now().toString() } }
        val undoMs = listOf(3L, 30L, 300L).random(random)
        val phones = listOf(clouds[0], clouds[0], clouds[1], clouds[1], null).map { Phone(relay, it, undoMs) }
        val person = listOf(0, 0, 1, 1, 2)
        val trip = phones[0].repo.createCollection("Trip").id
        phones[0].sync()
        val url = phones[0].shared.createLink(trip).getOrThrow()
        for (p in listOf(2, 4)) phones[p].shared.join(url).getOrThrow()
        repeat(2) { phones.forEach { it.sync() } }

        val made = mutableListOf<Made>()
        var title = "Trip"
        val log = mutableListOf<String>()
        repeat(40) { step ->
            val i = random.nextInt(phones.size)
            val phone = phones[i]
            val trips = phone.trip()?.id
            when (random.nextInt(17)) {
                0, 1 -> {
                    val list = Made("L$step", i, person[i], inside = trips != null && random.nextBoolean(), items = mutableMapOf("first$step" to person[i]))
                    phone.addList(list.title, trips.takeIf { list.inside }, "first$step")
                    made += list
                    log += "$i adds ${list.title} ${if (list.inside) "in" else "out"}"
                }
                2, 3 -> made.filter { it.phone == i && it.deleted == null && trips != null }.randomOrNull(random)?.let { list ->
                    list.inside = !list.inside
                    list.moved = true
                    phone.repo.moveNotes(listOf(phone.mine(list.title).id), trips.takeIf { list.inside }, stopLinks = true)
                    log += "$i moves ${list.title} ${if (list.inside) "in" else "out"}"
                }
                4, 5 -> phone.live().filter { it.canEdit }.randomOrNull(random)?.let { note ->
                    val list = made.first { it.title == note.title }
                    phone.repo.appendItemsToNote(note.id, listOf("item$step"))
                    // What is written in somebody's shared copy goes with it when the list is taken away from them at that moment.
                    // (On your own other phone a new list is such a copy too, until your cloud has been read.)
                    if (list.phone != i && (list.person == person[i] || list.deleted != null)) list.mayStay = true
                    list.items["item$step"] = if (note.id.startsWith("slink_")) SHARED_COPY else person[i]
                    list.writtenOn["item$step"] = i
                    log += "$i writes item$step in ${note.title}"
                }
                10, 11 -> phone.live().filter { it.canEdit }.randomOrNull(random)?.let { note ->
                    val list = made.first { it.title == note.title }
                    val item = note.toDomain().parsedContent.items.filter { !it.isChecked }.randomOrNull(random)?.text ?: return@let
                    phone.repo.toggleChecklistItemByTextOrIndex(note.id, item)
                    if (list.phone != i && (list.person == person[i] || list.deleted != null)) list.mayStay = true
                    if (!note.id.startsWith("slink_")) list.ticked += item
                    log += "$i ticks $item in ${note.title}"
                }
                12 -> phone.live().filter { it.canEdit }.randomOrNull(random)?.let { note ->
                    val list = made.first { it.title == note.title }
                    val now = note.toDomain()
                    val item = now.parsedContent.items.randomOrNull(random)?.text ?: return@let
                    phone.repo.saveStructuredNote(
                        note.id, note.title, now.type, now.color, now.category, "", now.parsedContent.items.filter { it.text != item },
                        startedFrom = ShareContent(note.title, note.rawMarkdown)
                    )
                    if (list.phone != i && (list.person == person[i] || list.deleted != null)) list.mayStay = true
                    // Moved out and in again on one phone within moments, and removed on your other one before it heard of the new
                    // link: nobody can tell then that it was removed, so it stays
                    list.removed[item] = if (note.id.startsWith("slink_") || list.phone != i) SHARED_COPY else person[i]
                    // Written on one of your phones and removed on the other within moments: Google Drive doesn't tell whether that
                    // one had seen it, or saved over it. Then it stays, rather than getting lost
                    val writer = list.writtenOn[item] ?: list.phone
                    if (writer != i && person[writer] == person[i]) list.removed[item] = MAY_COME_BACK
                    log += "$i removes $item from ${note.title}"
                }
                13 -> made.filter { it.phone == i && it.deleted == null }.randomOrNull(random)?.let { list ->
                    list.deleted = phone.repo.deleteNote(phone.mine(list.title).id)
                    log += "$i deletes ${list.title}"
                }
                14 -> made.filter { it.phone == i && it.deleted?.let { n -> phone.repo.isDeletePending(n.id) } == true }.randomOrNull(random)?.let { list ->
                    phone.repo.restoreNote(list.deleted!!)
                    list.deleted = null
                    log += "$i undoes deleting ${list.title}"
                }
                15 -> if (i == 0) {
                    title = "Trip$step"
                    phone.repo.renameCollection(trips!!, title)
                    log += "0 renames to $title"
                }
                16 -> if (i == 4 && !phone.offline) {
                    if (trips != null) {
                        phone.shared.leave(trips)
                        made.filter { it.person == 2 && it.inside }.forEach {
                            it.inside = false
                            it.moved = true
                        }
                        log += "4 leaves"
                    } else {
                        rejoin(phone, url, made)
                        log += "4 joins again"
                    }
                }
                6 -> {
                    phone.offline = !phone.offline
                    log += "$i ${if (phone.offline) "offline" else "online"}"
                }
                else -> {
                    phone.sync()
                    log += "$i syncs"
                }
            }
        }
        phones.forEach { it.offline = false }
        if (phones[4].trip() == null) rejoin(phones[4], url, made)
        var wrong: String? = null
        // Most agree at once; some things wait on purpose, up to 20 s (a version in the cloud that the link doesn't know yet)
        for (round in 1..60) {
            phones.shuffled(random).forEach { it.sync() }
            wrong = check(phones, person, made, title)
            if (wrong == null) break
            if (round > 4) delay(if (round < 25) 250 else 1_000)
        }
        if (wrong == null) wrong = stopSharing(phones, person, made, random) ?: return null
        return wrong + "\n    " + log.joinToString("; ")
    }

    /** The owner stops sharing right after a last item everywhere: everyone keeps their own lists, no longer shared */
    private suspend fun stopSharing(phones: List<Phone>, person: List<Int>, made: List<Made>, random: Random): String? {
        for ((i, phone) in phones.withIndex()) {
            val list = made.filter { it.phone == i && it.deleted == null }.randomOrNull(random) ?: continue
            phone.repo.appendItemsToNote(phone.mine(list.title).id, listOf("last$i"))
            list.items["last$i"] = person[i]
        }
        val owner = phones[random.nextInt(2)]
        owner.shared.stopSharing(owner.trip()!!.id)
        var wrong: String? = null
        for (round in 1..60) {
            phones.shuffled(random).forEach { it.sync() }
            wrong = checkStopped(phones, person, made) ?: return null
            if (round > 4) delay(if (round < 25) 250 else 1_000)
        }
        return "after stopping: $wrong"
    }

    private suspend fun checkStopped(phones: List<Phone>, person: List<Int>, made: List<Made>): String? {
        for ((i, phone) in phones.withIndex()) {
            val mine = made.filter { it.person == person[i] && it.deleted == null }
            for (list in mine) {
                val note = phone.live().filter { it.title == list.title }.singleOrNull() ?: return "phone $i has ${list.title} not once"
                if (!note.canEdit || note.id.startsWith("slink_")) return "phone $i has ${list.title} only as somebody else's"
                if (phone.client.getOwnedLink(note.id) != null) return "phone $i still shares ${list.title}"
                val lines = note.rawMarkdown.lines().filter { it.startsWith("- [") }.map { it.drop(6) }
                val lost = list.items.filter { it.key !in list.removed && (!list.moved || it.value != SHARED_COPY) }.keys - lines.toSet()
                if (lost.isNotEmpty()) return "phone $i misses $lost in ${list.title}"
            }
            val others = phone.live().filter { n -> n.canEdit && made.none { it.title == n.title && it.person == person[i] } }
            if (others.isNotEmpty()) return "phone $i can still change ${others.map { it.title }}"
        }
        return null
    }

    private companion object {
        const val SHARED_COPY = -1
        const val MAY_COME_BACK = -2
    }

    /** The lists of your own you kept in the collection when you left are shared again with it */
    private suspend fun rejoin(phone: Phone, url: String, made: List<Made>) {
        phone.shared.join(url).getOrThrow()
        val trip = phone.trip()!!.id
        for (list in made.filter { it.person == 2 && it.deleted == null }) list.inside = phone.mine(list.title).collectionId == trip
    }

    /** The shared collection, whatever it is called by now */
    private suspend fun Phone.trip() = collections.getAllSnapshot().firstOrNull { !it.isDeletedLocally && shared.linkFor(it) != null }

    private suspend fun Phone.mine(title: String) = live().first { it.title == title && !it.id.startsWith("slink_") }

    private suspend fun check(phones: List<Phone>, person: List<Int>, all: List<Made>, title: String): String? {
        // Something lost is told before anything else that is wrong
        val lostHere = mutableListOf<String>()
        val wrong = mutableListOf<String>()
        val made = all.filter { it.deleted == null || (it.mayStay && phones[it.phone].live().any { n -> n.title == it.title }) }
        // Deleted on one of your phones while the other changed it: it stays, in the collection or taken out of it with the delete
        for (list in made.filter { it.deleted != null }) list.inside = phones[list.phone].let { p ->
            p.live().any { it.title == list.title && it.collectionId == p.trip()?.id }
        }
        val inside = made.filter { it.inside }.map { it.title }.sorted()
        for ((i, phone) in phones.withIndex()) {
            val there = phone.collections.getAllSnapshot().filter { !it.isDeletedLocally }
            if (there.map { it.title } != listOf(title)) return "phone $i has collections ${there.map { it.title }}, not $title"
            val has = phone.live().filter { it.collectionId == there[0].id }.map { it.title }.sorted()
            if (has != inside) (if (has.containsAll(inside)) wrong else lostHere) += "phone $i has $has in Trip, not $inside"
            val loose = made.filter { !it.inside && it.person == person[i] }.map { it.title }.sorted()
            val out = phone.live().filter { it.collectionId != there[0].id }.map { it.title }.sorted()
            if (out != loose) (if (out.containsAll(loose)) wrong else lostHere) += "phone $i has $out outside Trip, not $loose"
            for (note in phone.live()) {
                val list = made.firstOrNull { it.title == note.title } ?: continue
                if (list.deleted != null) continue // stayed as the phone that changed it had it
                val lines = note.rawMarkdown.lines().filter { it.startsWith("- [") }.map { it.drop(6) }
                val lost = list.items.filter { it.key !in list.removed }.filter { !list.moved || it.value != SHARED_COPY }.keys - lines.toSet()
                if (lost.isNotEmpty()) lostHere += "phone $i misses $lost in ${note.title}"
                val back = list.removed.filter { it.value != MAY_COME_BACK && !(it.value == SHARED_COPY && list.moved) }.keys.intersect(lines.toSet())
                if (back.isNotEmpty()) wrong += "phone $i has $back back in ${note.title}"
                val open = note.rawMarkdown.lines().filter { it.startsWith("- [ ]") }.map { it.drop(6) }.intersect(list.ticked - list.removed.keys)
                if (open.isNotEmpty()) wrong += "phone $i has $open not ticked in ${note.title}"
                if (lines.size != lines.toSet().size) wrong += "phone $i has items twice in ${note.title}: $lines"
            }
        }
        return (lostHere + wrong).firstOrNull()
    }
}
