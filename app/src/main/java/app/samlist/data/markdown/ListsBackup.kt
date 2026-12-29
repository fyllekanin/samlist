package app.samlist.data.markdown

import app.samlist.data.model.Note

/** All lists in one text file, as the website's "Export backup" writes it */
object ListsBackup {
    fun text(notes: List<Note>): String =
        notes.joinToString("\n---\n\n") { "# ${it.title.ifBlank { "Untitled" }}\n\n${it.rawMarkdown.trim()}\n" }
}
