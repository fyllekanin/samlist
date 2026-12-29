import { computed, signal } from '@angular/core';
import { Note, NoteCollection } from '../../models/samlist.models';
import { MovingList, canMoveList, planMove, stopsLink } from '../../utils/move-plan.util';
import type { SamlistStoreService } from '../samlist-store.service';
import { STORAGE_REPLACED_LINKS, STORAGE_STOPPED_ELSEWHERE, STORAGE_PUT_IN_HERE, STORAGE_TAKEN_OUT_HERE } from './store-shared';

/**
 * Moving lists into and out of collections. When that changes who can see a list, the person is asked first
 * (`move-lists-modal`) and, where it could go either way, chooses what happens to the list's share link.
 * Rules: `utils/move-plan.util.ts`. Part of SamlistStoreService, as `store.moves`; mirrors Android `NoteRepository.moveNotes`.
 */
export class MoveListsFeature {
  constructor(private readonly store: SamlistStoreService) {}

  /** The collection whose "add existing lists" dialog is open */
  readonly pickingFor = signal<string | null>(null);
  /** A move waiting for the person's OK */
  readonly pending = signal<{ noteIds: string[]; targetId: string | null } | null>(null);
  /** Shown once by the page; `undo` only when nobody's access changed */
  readonly notice = signal<{ message: string; undo?: () => void } | null>(null);

  /** What the confirmation has to tell */
  readonly question = computed(() => {
    const pending = this.pending();
    if (!pending) return null;
    const notes = this.notesOf(pending.noteIds);
    const target = this.collection(pending.targetId);
    const toShared = this.store.collectionLinks.isShared(target);
    const lists = notes.map((n) => this.describe(n));
    const leaving = notes.filter((_, i) => lists[i].fromShared).map((n) => this.collection(n.collectionId)!.title);
    return {
      notes,
      target,
      toShared,
      leaving: [...new Set(leaving)],
      plan: planMove(lists, toShared),
    };
  });

  /** Lists that can be put into a collection */
  candidates(targetId: string): Note[] {
    return this.store.notes().filter((n) => n.canEdit !== false && !n.parsed.isArchived && n.collectionId !== targetId && this.canMove(n));
  }

  /** False for someone else's list you only have through its collection: you can only take it out, for everyone */
  canMove(note: Note): boolean {
    return canMoveList(this.describe(note));
  }

  // Lists whose link was stopped as they moved into a shared collection: noteId -> old room, until the collection
  // has told its people that the new link replaces it
  private replaced(): Record<string, string> {
    try {
      return JSON.parse(localStorage.getItem(STORAGE_REPLACED_LINKS) ?? '{}') as Record<string, string>;
    } catch {
      return {};
    }
  }

  private saveReplaced(next: Record<string, string>): void {
    try {
      localStorage.setItem(STORAGE_REPLACED_LINKS, JSON.stringify(next));
    } catch {
      // ignore quota errors
    }
  }

  saveReplacedRoom(noteId: string, roomId: string): void {
    this.saveReplaced({ ...this.replaced(), [noteId]: roomId });
  }

  replacedRoom(noteId: string): string | undefined {
    return this.replaced()[noteId];
  }

  forgetReplaced(told: { replaces?: string }[]): void {
    const rooms = new Set(told.map((e) => e.replaces).filter(Boolean));
    if (rooms.size === 0) return;
    this.saveReplaced(Object.fromEntries(Object.entries(this.replaced()).filter(([, room]) => !rooms.has(room))));
  }

  // Lists whose link was stopped by another of your devices or tabs, which most likely took the list out of its shared
  // collection: that news and the move itself come a little later, and a new link would put the list back for everyone
  private stoppedElsewhere(): Record<string, string> {
    try {
      return JSON.parse(localStorage.getItem(STORAGE_STOPPED_ELSEWHERE) ?? '{}') as Record<string, string>;
    } catch {
      return {};
    }
  }

  stoppedRoom(noteId: string): string | undefined {
    return this.stoppedElsewhere()[noteId];
  }

  /** `null`: you moved the list here yourself, so where it is now is what counts */
  saveStoppedRoom(noteId: string, roomId: string | null): void {
    const { [noteId]: before, ...rest } = this.stoppedElsewhere();
    if ((before ?? null) === roomId) return;
    try {
      localStorage.setItem(STORAGE_STOPPED_ELSEWHERE, JSON.stringify(roomId ? { ...rest, [noteId]: roomId } : rest));
    } catch {
      // ignore quota errors
    }
  }

  private movedHere(key: string): Record<string, { room: string; at: number }> {
    try {
      return JSON.parse(localStorage.getItem(key) ?? '{}') as Record<string, { room: string; at: number }>;
    } catch {
      return {};
    }
  }

  private movedAt(key: string, noteId: string, collectionRoom: string): number {
    const moved = this.movedHere(key)[noteId];
    return moved?.room === collectionRoom ? moved.at : 0;
  }

  /**
   * When you took the list out of this shared collection here (0: not that we know). Another of your devices may have
   * put it in the index with a link of its own before that: such an entry is not a list that was just added.
   */
  takenOutAt(noteId: string, collectionRoom: string): number {
    return this.movedAt(STORAGE_TAKEN_OUT_HERE, noteId, collectionRoom);
  }

  /** When you put the list in this shared collection here (0: not that we know): what was said about it before is old news */
  putInAt(noteId: string, collectionRoom: string): number {
    return this.movedAt(STORAGE_PUT_IN_HERE, noteId, collectionRoom);
  }

  /** You moved the list, from and to these shared collections (null: not a shared one) */
  private saveMovedHere(noteId: string, fromRoom: string | null, toRoom: string | null): void {
    for (const [key, room] of [[STORAGE_TAKEN_OUT_HERE, fromRoom], [STORAGE_PUT_IN_HERE, toRoom]] as const) {
      const { [noteId]: before, ...rest } = this.movedHere(key);
      if (!before && !room) continue;
      try {
        localStorage.setItem(key, JSON.stringify(room ? { ...rest, [noteId]: { room, at: Date.now() } } : rest));
      } catch {
        // ignore quota errors
      }
    }
  }

  /** Moves right away when nobody's access changes, else asks first */
  request(noteIds: string[], targetId: string | null): void {
    const notes = this.notesOf(noteIds).filter((n) => n.canEdit !== false && n.collectionId !== targetId && this.canMove(n));
    if (notes.length === 0) return;
    const ids = notes.map((n) => n.id);
    const toShared = this.store.collectionLinks.isShared(this.collection(targetId));
    if (planMove(notes.map((n) => this.describe(n)), toShared).confirm) {
      this.pending.set({ noteIds: ids, targetId });
      return;
    }
    const before = notes.map((n) => ({ id: n.id, collectionId: n.collectionId }));
    void this.move(ids, targetId, false);
    this.announce(targetId, () => {
      for (const b of before) void this.move([b.id], b.collectionId, false);
    });
  }

  confirm(stopLinks: boolean): void {
    const pending = this.pending();
    if (!pending) return;
    this.pending.set(null);
    void this.move(pending.noteIds, pending.targetId, stopLinks);
    this.announce(pending.targetId);
  }

  private announce(targetId: string | null, undo?: () => void): void {
    const t = this.store.i18n.t();
    const target = this.collection(targetId);
    this.notice.set({ message: target ? t.movedTo(target.title) : t.movedOut, undo });
  }

  private chain: Promise<void> = Promise.resolve();

  /** In order, so undoing a move waits for the move itself */
  private move(noteIds: string[], targetId: string | null, stopChosen: boolean): Promise<void> {
    this.chain = this.chain.catch(() => {}).then(() => this.moveNow(noteIds, targetId, stopChosen));
    return this.chain;
  }

  private async moveNow(noteIds: string[], targetId: string | null, stopChosen: boolean): Promise<void> {
    const links = this.store.collectionLinks;
    const toShared = links.isShared(this.collection(targetId));
    let sharingChanged = toShared;
    for (const note of this.notesOf(noteIds)) {
      const list = this.describe(note);
      const from = this.collection(note.collectionId);
      const roomId = this.store.ownedShareLinks()[note.id]?.roomId;
      sharingChanged ||= list.fromShared;
      let stopped: string | null = null;
      if (stopsLink(list, stopChosen)) {
        await this.store.links.takeLastChanges(note.id);
        const link = this.store.links.detachShareLink(note.id);
        stopped = link?.roomId ?? null;
        // Stopped further down, once the old collection has let go of it: its people then just see it leave
        if (link) {
          this.store.shareLinks.queueRevoke(link.roomId, link.ownerToken);
          if (toShared) this.saveReplacedRoom(note.id, link.roomId);
        }
      }
      this.saveStoppedRoom(note.id, stopped); // for your other tabs
      this.saveMovedHere(note.id, links.linkFor(from)?.record.roomId ?? null, links.linkFor(this.collection(targetId))?.record.roomId ?? null);
      if (roomId) links.forgetCreated(from, roomId);
    }
    // One at a time: Dropbox refuses several moves at once
    for (const id of noteIds) {
      for (const note of this.notesOf([id])) await this.store.moveNoteToCollection(note, targetId);
    }
    if (!sharingChanged || !this.store.isOnline()) return; // offline: the next sync does the rest
    await this.store.links.syncShareLinkRecords().catch(() => {}); // first, so your other devices can tell that it was you
    await links.syncAll().catch(() => {});
    await this.store.shareLinks.flushRevokes();
  }

  private describe(note: Note): MovingList {
    const links = this.store.collectionLinks;
    const from = this.collection(note.collectionId);
    const roomId = this.store.ownedShareLinks()[note.id]?.roomId;
    const fromShared = Boolean(from && links.linkFor(from) && links.isShared(from));
    const theirs = note.shareLinkRole === 'joined';
    const direct = !fromShared || this.store.joinedShareLinks().find((j) => j.noteId === note.id)?.direct === true;
    return {
      theirs,
      link: theirs ? (direct ? 'own' : 'collection') : !roomId ? 'none' : links.createdByCollection(from, roomId) ? 'collection' : 'own',
      fromShared,
    };
  }

  private notesOf(ids: string[]): Note[] {
    return this.store.notes().filter((n) => ids.includes(n.id));
  }

  private collection(id: string | null | undefined): NoteCollection | null {
    return this.store.collections().find((c) => c.id === id) ?? null;
  }
}
