package app.samlist.data.repository

import app.samlist.data.sync.FakeDriveRemoteClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

/**
 * Five phones of three people add lists to one shared collection, move them in and out, write in them and lose their
 * connection, in random order. In the end everyone must have the same, right lists. More: `-Dstorms=300`.
 */
class CollectionStormTest {
    private class Made(val title: String, val phone: Int, val person: Int, var inside: Boolean, var moved: Boolean = false, val items: MutableMap<String, Int> = mutableMapOf())

    @Test
    fun `everyone ends up with the same lists`() {
        val count = System.getProperty("storms")?.toIntOrNull() ?: 12
        val first = System.getProperty("firstStorm")?.toIntOrNull() ?: 1
        val failed = (first until first + count).mapNotNull { seed -> runBlocking { storm(seed) }?.let { "storm $seed: $it" } }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    /** What is wrong in the end, if anything */
    private suspend fun storm(seed: Int): String? {
        val random = Random(seed)
        val relay = Relay()
        val clouds = listOf("owner-", "guest-").map { account -> FakeDriveRemoteClient(account) { Instant.now().toString() } }
        val phones = listOf(Phone(relay, clouds[0]), Phone(relay, clouds[0]), Phone(relay, clouds[1]), Phone(relay, clouds[1]), Phone(relay))
        val person = listOf(0, 0, 1, 1, 2)
        val trip = phones[0].repo.createCollection("Trip").id
        phones[0].sync()
        val url = phones[0].shared.createLink(trip).getOrThrow()
        for (p in listOf(2, 4)) phones[p].shared.join(url).getOrThrow()
        repeat(2) { phones.forEach { it.sync() } }

        val made = mutableListOf<Made>()
        val log = mutableListOf<String>()
        repeat(40) { step ->
            val i = random.nextInt(phones.size)
            val phone = phones[i]
            when (random.nextInt(10)) {
                0, 1 -> {
                    val list = Made("L$step", i, person[i], inside = random.nextBoolean(), items = mutableMapOf("first$step" to person[i]))
                    phone.addList(list.title, if (list.inside) phone.colId("Trip") else null, "first$step")
                    made += list
                    log += "$i adds ${list.title} ${if (list.inside) "in" else "out"}"
                }
                2, 3 -> made.filter { it.phone == i }.randomOrNull(random)?.let { list ->
                    list.inside = !list.inside
                    list.moved = true
                    phone.repo.moveNotes(listOf(phone.live().first { it.title == list.title && !it.id.startsWith("slink_") }.id), if (list.inside) phone.colId("Trip") else null, stopLinks = true)
                    log += "$i moves ${list.title} ${if (list.inside) "in" else "out"}"
                }
                4, 5 -> phone.live().filter { it.canEdit }.randomOrNull(random)?.let { note ->
                    val list = made.first { it.title == note.title }
                    phone.repo.appendItemsToNote(note.id, listOf("item$step"))
                    // What is written in somebody's shared copy goes with it when the list is taken away from them at that moment.
                    // (On your own other phone a new list is such a copy too, until your cloud has been read.)
                    list.items["item$step"] = if (note.id.startsWith("slink_")) SHARED_COPY else person[i]
                    log += "$i writes item$step in ${note.title}"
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
        var wrong: String? = null
        // Most agree at once; some things wait on purpose, up to 20 s (a version in the cloud that the link doesn't know yet)
        for (round in 1..60) {
            phones.shuffled(random).forEach { it.sync() }
            wrong = check(phones, person, made) ?: return null
            if (round > 4) delay(if (round < 25) 250 else 1_000)
        }
        return wrong + "\n    " + log.joinToString("; ")
    }

    private companion object {
        const val SHARED_COPY = -1
    }

    private suspend fun check(phones: List<Phone>, person: List<Int>, made: List<Made>): String? {
        val inside = made.filter { it.inside }.map { it.title }.sorted()
        for ((i, phone) in phones.withIndex()) {
            val there = phone.collections.getAllSnapshot().filter { it.title == "Trip" && !it.isDeletedLocally }
            if (there.size != 1) return "phone $i has Trip ${there.size} times"
            val has = phone.live().filter { it.collectionId == there[0].id }.map { it.title }.sorted()
            if (has != inside) return "phone $i has $has in Trip, not $inside"
            val loose = made.filter { !it.inside && it.person == person[i] }.map { it.title }.sorted()
            val out = phone.live().filter { it.collectionId != there[0].id }.map { it.title }.sorted()
            if (out != loose) return "phone $i has $out outside Trip, not $loose"
            for (note in phone.live()) {
                val list = made.first { it.title == note.title }
                val lines = note.rawMarkdown.lines().filter { it.startsWith("- [") }.map { it.drop(6) }
                val lost = list.items.filter { !list.moved || it.value != SHARED_COPY }.keys - lines.toSet()
                if (lost.isNotEmpty()) return "phone $i misses $lost in ${note.title}"
                if (lines.size != lines.toSet().size) return "phone $i has items twice in ${note.title}: $lines"
            }
        }
        return null
    }
}
