package app.samlist.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/** An update must open the database of any version before it: Room closes the app when a table isn't what it expects. */
class SamlistDatabaseTest {
    private val schemas = File("schemas/app.samlist.data.local.SamlistDatabase")
    private val newest = schemas.list()!!.maxOf { it.removeSuffix(".json").toInt() }

    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }

    /** Column → type, whether it may be empty, and its place in the key */
    private fun Connection.columns(table: String): Map<String, String> = createStatement().use { st ->
        st.executeQuery("PRAGMA table_info($table)").use { r ->
            buildMap { while (r.next()) put(r.getString("name"), "${r.getString("type")} ${r.getInt("notnull")} ${r.getInt("pk")}") }
        }
    }

    private fun Connection.migrate(from: Int) {
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            check(method.name == "execSQL") { "${method.name} is not faked" }
            run(args[0] as String)
            null
        } as SupportSQLiteDatabase
        for (m in SamlistDatabase.MIGRATIONS.filter { it.startVersion >= from }) m.migrate(db)
    }

    /** As the first public version made it */
    private fun version6() = DriverManager.getConnection("jdbc:sqlite::memory:").apply {
        run(
            """CREATE TABLE notes (id TEXT NOT NULL, title TEXT NOT NULL, type TEXT NOT NULL, rawMarkdown TEXT NOT NULL, colorKey TEXT NOT NULL,
            categoryKey TEXT NOT NULL, collectionId TEXT, isPinned INTEGER NOT NULL, shareDirection TEXT NOT NULL, ownerName TEXT,
            sharedWithCsv TEXT NOT NULL, driveFileId TEXT, driveModifiedTime INTEGER, driveMd5Checksum TEXT, syncStatus TEXT NOT NULL,
            conflictRemoteMarkdown TEXT, reminderAt INTEGER, locationAlertEnabled INTEGER NOT NULL, targetPlaceId TEXT,
            isDeletedLocally INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))"""
        )
        val before = SamlistDatabase.MIGRATIONS.filter { it.endVersion <= 6 }
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, _, args ->
            (args[0] as String).takeIf { it.trimStart().startsWith("CREATE") }?.let { run(it) }
            null
        } as SupportSQLiteDatabase
        for (m in before) m.migrate(db)
    }

    @Test
    fun `every version has a step to the next, up to the newest`() {
        assertEquals((1 until newest).map { it to it + 1 }, SamlistDatabase.MIGRATIONS.map { it.startVersion to it.endVersion })
    }

    @Test
    fun `an old database gets the tables a new one has`() {
        val old = version6().apply { migrate(6) }
        val fresh = DriverManager.getConnection("jdbc:sqlite::memory:")
        val schema = Json.parseToJsonElement(File(schemas, "$newest.json").readText()).jsonObject.getValue("database").jsonObject
        for (entity in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
            val table = entity.getValue("tableName").jsonPrimitive.content
            fresh.run(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            assertEquals(table, fresh.columns(table), old.columns(table))
        }
    }

    @Test
    fun `lists survive the update, and a move waiting for the cloud is still waiting`() {
        val db = version6()
        for ((id, status) in listOf("a" to "SYNCED", "b" to "PENDING_UPLOAD")) {
            db.run(
                """INSERT INTO notes VALUES ('$id', 'Food', 'CHECKLIST', '- [ ] Milk', 'default', 'none', NULL, 1, 'PERSONAL', NULL, '',
                'file-$id', 1, 'x', '$status', NULL, NULL, 0, NULL, 0, 1, 1)"""
            )
        }
        db.migrate(6)
        val rows = db.createStatement().executeQuery("SELECT id, rawMarkdown, isPinned, canEdit, isMovePending FROM notes ORDER BY id").use { r ->
            buildList { while (r.next()) add((1..5).map { r.getString(it) }) }
        }
        assertEquals(listOf(listOf("a", "- [ ] Milk", "1", "1", "0"), listOf("b", "- [ ] Milk", "1", "1", "1")), rows)
    }
}
