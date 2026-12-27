package app.samlist.util

/** For things that may fail without anyone needing to know: they are tried again later, or don't matter. */
inline fun quietly(block: () -> Unit) {
    runCatching(block).getOrDefault(Unit)
}
