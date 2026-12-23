/**
 * What moving lists into / out of collections means for who can see them: whether to ask first, and what happens to a
 * list's own share link. Mirrors Android `data/repository/MovePlan.kt` (cases: `web/scripts/move-plan.parity.cases.json`).
 */
export interface MovingList {
  /** Someone else's list (joined by link) */
  theirs: boolean;
  /**
   * Its share link: none, one its owner made, or one made only because its collection is shared. For someone else's
   * list: whether you have it through its own link, or only through the collection
   */
  link: 'none' | 'own' | 'collection';
  /** It is in a shared collection now */
  fromShared: boolean;
}

export interface MovePlan {
  /** Someone gains or loses access: ask first */
  confirm: boolean;
  /** A list was shared by its own link: the person chooses whether people with that link keep it (the default) */
  linkChoice: boolean;
}

/** Someone else's list you only have through its shared collection stays there: you can only take it out, for everyone */
export function canMoveList(list: MovingList): boolean {
  return !(list.theirs && list.link === 'collection' && list.fromShared);
}

export function planMove(lists: MovingList[], toShared: boolean): MovePlan {
  const confirm = lists.length > 0 && (toShared || lists.some((l) => l.fromShared));
  return { confirm, linkChoice: confirm && lists.some((l) => !l.theirs && l.link === 'own') };
}

/**
 * Whether this list's link stops with the move. A link that only exists because of the collection always stops: people
 * in it would keep access, and nobody chose to share the list itself. In another shared collection it gets a new one.
 */
export function stopsLink(list: MovingList, stopChosen: boolean): boolean {
  if (list.theirs || list.link === 'none') return false;
  return list.link === 'collection' || stopChosen;
}
