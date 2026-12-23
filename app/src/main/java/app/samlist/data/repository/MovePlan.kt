package app.samlist.data.repository

/**
 * What moving lists into / out of collections means for who can see them: whether to ask first, and what happens to a
 * list's own share link. Mirrors Web `utils/move-plan.util.ts` (cases: `web/scripts/move-plan.parity.cases.json`).
 */
data class MovePlan(
    /** Someone gains or loses access: ask first */
    val confirm: Boolean,
    /** A list was shared by its own link: the person chooses whether people with that link keep it (the default) */
    val linkChoice: Boolean
) {
    /**
     * A list's share link: none, one its owner made, or one made only because its collection is shared. For someone
     * else's list: whether you have it through its own link, or only through the collection
     */
    enum class LinkKind { NONE, OWN, COLLECTION }

    /** [theirs]: someone else's list (joined by link). [fromShared]: it is in a shared collection now. */
    data class MovingList(val theirs: Boolean, val link: LinkKind, val fromShared: Boolean)

    companion object {
        /** Someone else's list you only have through its shared collection stays there: you can only take it out, for everyone */
        fun canMove(list: MovingList): Boolean = !(list.theirs && list.link == LinkKind.COLLECTION && list.fromShared)

        fun of(lists: List<MovingList>, toShared: Boolean): MovePlan {
            val confirm = lists.isNotEmpty() && (toShared || lists.any { it.fromShared })
            return MovePlan(confirm, linkChoice = confirm && lists.any { !it.theirs && it.link == LinkKind.OWN })
        }

        /**
         * Whether this list's link stops with the move. A link that only exists because of the collection always stops:
         * people in it would keep access, and nobody chose to share the list itself. In another shared collection it
         * gets a new one.
         */
        fun stopsLink(list: MovingList, stopChosen: Boolean): Boolean =
            !list.theirs && (list.link == LinkKind.COLLECTION || (list.link == LinkKind.OWN && stopChosen))
    }
}

/** What the move confirmation has to tell (Web: `store.moves.question`) */
data class MoveQuestion(
    val noteIds: List<String>,
    val targetId: String?,
    /** Title of the only list moved, null when there are several */
    val title: String?,
    /** Its type, named when it has no title */
    val type: app.samlist.data.model.NoteType?,
    val targetTitle: String?,
    val toShared: Boolean,
    /** Shared collections the lists leave */
    val leaving: List<String>,
    val plan: MovePlan
)
