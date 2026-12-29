import { signal } from '@angular/core';
import { Note, NoteCollection, NoteColor } from '../../models/samlist.models';
import {
  COLLECTION_LINK_RECORDS_FILE,
  CollectionLinkRecordSet,
  CollectionManifest,
  CollectionManifestEntry,
  JoinedCollectionLinkRecord,
  OwnedCollectionLinkRecord,
  buildCollectionLinkUrl,
  mergeCollectionRecordSets,
  isNewerEntry,
  linkOfFile,
  linkOnItsWay,
  mergeManifests,
  parseCollectionLinkUrl,
  parseCollectionRecordSet,
  parseManifest,
  serializeCollectionRecordSet,
  serializeManifest,
} from '../../utils/collection-links.util';
import type { SamlistStoreService } from '../samlist-store.service';
import {
  STORAGE_COLLECTION_LINK_BASES,
  STORAGE_COLLECTION_LINK_TOMBSTONES,
  STORAGE_JOINED_COLLECTION_LINKS,
  STORAGE_OWNED_COLLECTION_LINKS,
} from './store-shared';

const JUST_LEFT_MS = 10 * 60 * 1000;
/** A new list is only shared once its file is in the cloud (that is how your devices recognise it); at most this long */
const WAIT_FOR_FILE_MS = 60_000;
/** Two links of one list that both stay: how often to look into it, and how long the other device gets to do so */
const DOUBLE_LINK_MS = 2 * 60 * 1000;

/** What this device last synced for a collection link: the base for title/color, and which lists were in it here */
interface CollectionLinkBase {
  title: string;
  color: string;
  rooms: string[];
  ownerName?: string | null;
}

export type CollectionLinkInfo =
  | { role: 'owner'; record: OwnedCollectionLinkRecord }
  | { role: 'joined'; record: JoinedCollectionLinkRecord };

function load<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    return fallback;
  }
}

function save(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // ignore quota errors
  }
}

/**
 * Collection links: a whole collection shared through the relay. The collection's room holds its index (every list
 * in it, each with its own list link), so everyone who opened the collection link gets every list, including lists
 * anyone adds later, whatever cloud they use (or none). See `utils/collection-links.util.ts` for the formats.
 *
 * Each member keeps the collection as an ordinary local collection (in their own cloud if they have one) and this
 * feature keeps it in step with the index: lists added here are shared and listed, lists listed by others are joined,
 * lists taken out on either side leave everyone's copy.
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.collectionLinks`.
 * Mirrors Android `CollectionLinkManager.kt`.
 */
export class CollectionLinksFeature {
  constructor(private readonly store: SamlistStoreService) {}

  /** A new link whose lists are still being added: not shown until it opens to everything in the collection */
  private readonly preparingRoom = signal<string | null>(null);

  /** Old link -> new link of lists that got a new one when they moved into a collection you have */
  private readonly replacements = new Map<string, string>();
  /** The list that was open when it left a shared collection: reopened if it turns up in another, else explained */
  private leftWhileOpen: { roomId: string; title: string; collection: string } | null = null;

  /** Listed in a shared collection, but their link was stopped: taken off the index at the next sync */
  private readonly deadRooms = new Set<string>();

  private chain: Promise<void> = Promise.resolve();
  private syncTimer: ReturnType<typeof setTimeout> | null = null;
  private recordsTimer: ReturnType<typeof setTimeout> | null = null;
  private recordsChain: Promise<void> = Promise.resolve();

  // ---- State --------------------------------------------------------------------------------------------------

  loadOwned(): OwnedCollectionLinkRecord[] {
    return load<OwnedCollectionLinkRecord[]>(STORAGE_OWNED_COLLECTION_LINKS, []);
  }

  loadJoined(): JoinedCollectionLinkRecord[] {
    return load<JoinedCollectionLinkRecord[]>(STORAGE_JOINED_COLLECTION_LINKS, []);
  }

  private setOwned(next: OwnedCollectionLinkRecord[]): void {
    this.store.ownedCollectionLinks.set(next);
    save(STORAGE_OWNED_COLLECTION_LINKS, next);
  }

  private setJoined(next: JoinedCollectionLinkRecord[]): void {
    this.store.joinedCollectionLinks.set(next);
    save(STORAGE_JOINED_COLLECTION_LINKS, next);
  }

  /**
   * What this tab last synced. Its own, not what another tab saved meanwhile: that one may have lists this tab hasn't,
   * which would then look as if they were taken out here.
   */
  private readonly ownBases = load<Record<string, CollectionLinkBase>>(STORAGE_COLLECTION_LINK_BASES, {});

  private bases(): Record<string, CollectionLinkBase> {
    return this.ownBases;
  }

  private saveBase(roomId: string, base: CollectionLinkBase | null): void {
    const all = load<Record<string, CollectionLinkBase>>(STORAGE_COLLECTION_LINK_BASES, {});
    if (base) all[roomId] = this.ownBases[roomId] = base;
    else {
      delete all[roomId];
      delete this.ownBases[roomId];
    }
    save(STORAGE_COLLECTION_LINK_BASES, all);
  }

  /**
   * Whether a list that was in the collection really was taken out here: it is somewhere else now, or it was deleted
   * or left. That it just isn't here says nothing, as this tab may never have had it.
   */
  private wasTakenOut(roomId: string, colId: string, remote: CollectionManifest): boolean {
    const owned = Object.values(this.store.ownedShareLinks()).find((l) => l.roomId === roomId);
    const fileId = remote.lists.find((e) => e.roomId === roomId)?.fileId ?? null;
    if (this.store.isDeletedHere(fileId)) return true;
    const here = this.store
      .notes()
      .find((n) => n.shareLinkRoomId === roomId || n.id === owned?.noteId || (fileId !== null && n.driveFileId === fileId));
    if (here) return here.collectionId !== colId;
    const alive = owned || this.store.joinedShareLinks().some((j) => j.roomId === roomId && !j.revoked);
    return !alive && roomId in this.store.shareLinks.loadTombstones();
  }

  /** Without links that were stopped: waiting for the record of one of those kept a list moved out and back in from the others */
  private withoutStopped(manifest: CollectionManifest): CollectionManifest {
    const gone = this.store.shareLinks.loadTombstones();
    return { ...manifest, lists: manifest.lists.filter((e) => !(e.roomId in gone)) };
  }

  private tombstones(): Record<string, number> {
    return load<Record<string, number>>(STORAGE_COLLECTION_LINK_TOMBSTONES, {});
  }

  private addTombstone(roomId: string): void {
    save(STORAGE_COLLECTION_LINK_TOMBSTONES, { ...this.tombstones(), [roomId]: Date.now() });
  }

  private forgetLeft(collectionRoom: string, listRooms: string[]): void {
    const cols = this.tombstones();
    if (collectionRoom in cols) {
      delete cols[collectionRoom];
      save(STORAGE_COLLECTION_LINK_TOMBSTONES, cols);
    }
    const lists = this.store.shareLinks.loadTombstones();
    if (listRooms.some((r) => r in lists)) {
      for (const r of listRooms) delete lists[r];
      this.store.shareLinks.saveTombstones(lists);
    }
  }

  /** The link of a collection, matched by id or by cloud folder (ids differ per device and change on upload) */
  linkFor(col: NoteCollection | null | undefined): CollectionLinkInfo | null {
    if (!col) return null;
    const matches = (r: { collectionId: string; folderId: string | null }) =>
      r.collectionId === col.id || (Boolean(r.folderId) && r.folderId === col.driveFolderId);
    const owned = this.store.ownedCollectionLinks().find(matches);
    if (owned) return { role: 'owner', record: owned };
    const joined = this.store.joinedCollectionLinks().find(matches);
    return joined ? { role: 'joined', record: joined } : null;
  }

  /**
   * Collections fresh from the cloud know nothing of links: mark those you joined as shared with you (by the owner)
   * and those you share as shared by you, as they were before the refresh.
   */
  annotate(cols: NoteCollection[]): NoteCollection[] {
    if (!this.hasLinks() && this.store.joinedCollectionLinks().length === 0) return cols;
    const bases = this.bases();
    return cols.map((c) => {
      const link = this.linkFor(c);
      if (!link) return c;
      if (link.role === 'owner') return c.shareDirection === 'personal' ? { ...c, shareDirection: 'shared_by_me' } : c;
      const owner = bases[link.record.roomId]?.ownerName ?? c.ownerName;
      return c.shareDirection === 'shared_with_me' && c.ownerName === owner ? c : { ...c, shareDirection: 'shared_with_me', ownerName: owner };
    });
  }

  linkUrl(col: NoteCollection | null | undefined): string | null {
    const link = this.linkFor(col);
    if (!link || (link.role === 'joined' && link.record.revoked)) return null;
    if (link.record.roomId === this.preparingRoom()) return null;
    return buildCollectionLinkUrl(link.record.roomId, link.record.key);
  }

  /** Whether people other than you have this collection */
  isShared(col: NoteCollection | null | undefined): boolean {
    if (!col) return false;
    const link = this.linkFor(col);
    if (link) return link.role === 'owner' || !link.record.revoked;
    return col.shareDirection !== 'personal' || col.sharedWith.length > 0;
  }

  /** Whether a list has its link only because this collection is shared */
  createdByCollection(col: NoteCollection | null | undefined, listRoom: string): boolean {
    return (this.linkFor(col)?.record.createdLists.includes(listRoom) ?? false) && !this.isPassedOn(listRoom);
  }

  private isPassedOn(listRoom: string): boolean {
    return Object.values(this.store.ownedShareLinks()).some((l) => l.roomId === listRoom && l.direct);
  }

  /** The list leaves the collection: its link (kept or stopped) is no longer the collection's to stop */
  forgetCreated(col: NoteCollection | null | undefined, listRoom: string): void {
    const link = this.linkFor(col);
    if (!link?.record.createdLists.includes(listRoom)) return;
    const createdLists = link.record.createdLists.filter((r) => r !== listRoom);
    if (link.role === 'owner') this.updateOwned(link.record.roomId, { createdLists });
    else this.updateJoined(link.record.roomId, { createdLists });
  }

  private collectionFor(rec: { collectionId: string; folderId: string | null }): NoteCollection | null {
    const cols = this.store.collections();
    return (
      (rec.folderId ? cols.find((c) => c.driveFolderId === rec.folderId) : undefined) ??
      cols.find((c) => c.id === rec.collectionId) ??
      null
    );
  }

  // ---- Sharing ------------------------------------------------------------------------------------------------

  /** Shares a collection by link (or returns its link): every list in it is shared, and lists added later too. */
  async createLink(colId: string): Promise<string | null> {
    // Another of your devices may have shared it already: reuse that link
    if (this.store.accessToken() && this.store.isOnline()) await this.syncRecords().catch(() => {});
    const col = this.store.collections().find((c) => c.id === colId);
    if (!col) return null;
    const existing = this.linkFor(col);
    if (existing?.role === 'owner') return buildCollectionLinkUrl(existing.record.roomId, existing.record.key);
    if (existing) return null;

    this.store.shareLinkBusy.set(true);
    this.store.syncError.set(null);
    try {
      const ownerName = this.store.links.myShareName(this.store.i18n.t().you);
      const manifest: CollectionManifest = {
        v: 1,
        color: col.color,
        folderId: col.driveFolderId,
        ownerName,
        lists: [],
        removed: {},
      };
      const { link } = await this.store.shareLinks.createShareRoom(col.id, {
        title: col.title,
        rawMarkdown: serializeManifest(manifest),
        updatedAt: Date.now(),
        updatedBy: ownerName,
      });
      const rec: OwnedCollectionLinkRecord = {
        roomId: link.roomId,
        key: link.key,
        ownerToken: link.ownerToken,
        folderId: col.driveFolderId,
        collectionId: col.id,
        createdLists: [],
        changedAt: Date.now(),
      };
      this.preparingRoom.set(rec.roomId);
      this.setOwned([...this.store.ownedCollectionLinks(), rec]);
      this.saveBase(rec.roomId, { title: col.title, color: col.color, rooms: [] });
      this.scheduleRecordsSync();
      // List every list right away, so whoever opens the link straight after gets them all
      await this.syncOneQueued(rec.roomId);
      return buildCollectionLinkUrl(rec.roomId, rec.key);
    } catch (err) {
      this.store.syncError.set(err instanceof Error ? err.message : 'Could not create share link.');
      return null;
    } finally {
      this.preparingRoom.set(null);
      this.store.shareLinkBusy.set(false);
    }
  }

  /**
   * Stops sharing: the link stops working and so do the links of your lists in it. Everyone keeps read-only copies of
   * your lists; lists others added stay theirs (you keep read-only copies of those once they notice).
   */
  async stopSharing(colId: string, opts: { quiet?: boolean } = {}): Promise<void> {
    const col = this.store.collections().find((c) => c.id === colId);
    const link = col ? this.linkFor(col) : null;
    const rec = link?.role === 'owner' ? link.record : this.store.ownedCollectionLinks().find((r) => r.collectionId === colId);
    if (!rec) return;
    if (!opts.quiet) this.store.shareLinkBusy.set(true);
    try {
      await this.store.shareLinks.revokeShareRoom(rec.roomId, rec.ownerToken);
      await this.revokeCreatedLists(rec);
      const { createdLists } = this.store.ownedCollectionLinks().find((r) => r.roomId === rec.roomId) ?? rec;
      if (createdLists.length > rec.createdLists.length) await this.revokeCreatedLists({ ...rec, createdLists }, null); // by a sync under way
      this.addTombstone(rec.roomId);
      this.saveBase(rec.roomId, null);
      this.setOwned(this.store.ownedCollectionLinks().filter((r) => r.roomId !== rec.roomId));
      this.scheduleRecordsSync();
    } finally {
      if (!opts.quiet) this.store.shareLinkBusy.set(false);
    }
  }

  /** Marks lists as taken out of a shared collection's index, for everyone (best effort: skipped when offline) */
  private async takeOutOfIndex(roomId: string, key: string, rooms: string[]): Promise<void> {
    if (rooms.length === 0) return;
    for (let attempt = 0; attempt < 3; attempt++) {
      const res = await this.store.shareLinks.fetchSnapshot(roomId, key);
      if (res.status !== 'ok') return;
      const manifest = parseManifest(res.snapshot.rawMarkdown);
      const gone = new Set(rooms.filter((r) => manifest.lists.some((e) => e.roomId === r)));
      if (gone.size === 0) return;
      const now = Date.now();
      const next = {
        ...manifest,
        lists: manifest.lists.filter((e) => !gone.has(e.roomId)),
        removed: { ...manifest.removed, ...Object.fromEntries([...gone].map((r) => [r, now])) },
      };
      const pushed = await this.store.shareLinks.pushSnapshot(
        roomId,
        key,
        {
          title: res.snapshot.title,
          rawMarkdown: serializeManifest(next),
          updatedAt: now,
          updatedBy: this.store.links.myShareName(this.store.i18n.t().you),
        },
        res.version
      );
      if (pushed.status !== 'conflict') return;
    }
  }

  /**
   * Stops the links of lists shared only because of this collection. Lists moved out since, whose owner chose to keep
   * their link, are left alone (merged records may still name them), and so are links passed on by themselves.
   */
  private async revokeCreatedLists(rec: OwnedCollectionLinkRecord | JoinedCollectionLinkRecord, base: CollectionLinkBase | null = this.bases()[rec.roomId] ?? null): Promise<void> {
    const owned = Object.values(this.store.ownedShareLinks());
    const col = this.collectionFor(rec);
    for (const roomId of rec.createdLists) {
      const link = owned.find((l) => l.roomId === roomId);
      const note = this.store.notes().find((n) => n.id === link?.noteId);
      const inside = !base || base.rooms.includes(roomId) || (col && note?.collectionId === col.id);
      if (link && !link.direct && inside) await this.store.links.revokeShareLink(link.noteId, { quiet: true });
    }
  }

  // ---- Joining ------------------------------------------------------------------------------------------------

  async handleIncomingUrl(): Promise<void> {
    if (typeof window === 'undefined') return;
    const parsed = parseCollectionLinkUrl(`${window.location.pathname}${window.location.hash}`);
    window.history.replaceState(null, '', '/');
    if (!parsed) {
      this.store.syncError.set(this.store.i18n.t().invalidShareLink);
      return;
    }
    await this.join(parsed.roomId, parsed.key);
  }

  async joinFromUrl(rawUrl: string): Promise<boolean> {
    const parsed = parseCollectionLinkUrl(rawUrl);
    if (!parsed) return false;
    return this.join(parsed.roomId, parsed.key);
  }

  /** Opens a collection link: the collection appears with every list in it (or your copy opens if you have it). */
  async join(roomId: string, key: string): Promise<boolean> {
    this.store.syncError.set(null);
    const mine = this.store.ownedCollectionLinks().find((r) => r.roomId === roomId);
    const already = this.store.joinedCollectionLinks().find((r) => r.roomId === roomId && !r.revoked);
    const known = mine ?? already;
    const knownCol = known ? this.collectionFor(known) : null;
    if (knownCol) {
      this.store.openCollectionRequest.set({ id: knownCol.id, folderId: knownCol.driveFolderId });
      if (already) void this.syncOneQueued(roomId);
      return true;
    }

    this.store.syncing.set(true);
    try {
      const res = await this.store.shareLinks.fetchSnapshot(roomId, key);
      if (res.status === 'revoked') {
        this.store.syncError.set(this.store.i18n.t().sharedCollectionGone);
        return false;
      }
      if (res.status === 'error') {
        this.store.syncError.set(res.message);
        return false;
      }
      const manifest = parseManifest(res.snapshot.rawMarkdown);
      // Opening the link again after leaving is a choice to rejoin: forget that its lists (and it) were left here
      this.forgetLeft(roomId, manifest.lists.map((e) => e.roomId));
      const col = this.attachOrCreateCollection(roomId, res.snapshot.title, manifest);
      const rec: JoinedCollectionLinkRecord = {
        roomId,
        key,
        folderId: col.driveFolderId,
        collectionId: col.id,
        createdLists: [],
        revoked: false,
        changedAt: Date.now(),
      };
      this.setJoined([...this.store.joinedCollectionLinks().filter((r) => r.roomId !== roomId), rec]);
      this.saveBase(roomId, { title: res.snapshot.title, color: manifest.color, rooms: [], ownerName: manifest.ownerName });
      this.scheduleRecordsSync();
      this.store.openCollectionRequest.set({ id: col.id, folderId: col.driveFolderId });
      await this.syncOneQueued(roomId);
      const count = this.store.notes().filter((n) => n.collectionId === col.id && !n.parsed.isArchived).length;
      this.store.collectionJoinedNotice.set({ title: res.snapshot.title, count });
      return true;
    } finally {
      this.store.syncing.set(false);
    }
  }

  /**
   * The local collection for a joined link: the copy you already have when the owner also shared the folder with you
   * by email (same cloud folder), else a new one (kept in your own cloud too when you have one).
   */
  private attachOrCreateCollection(roomId: string, title: string, manifest: CollectionManifest): NoteCollection {
    const byFolder = manifest.folderId
      ? this.store.collections().find((c) => c.driveFolderId === manifest.folderId)
      : undefined;
    if (byFolder) return byFolder;
    const col: NoteCollection = {
      id: `clink_${roomId}`,
      title: title || this.store.i18n.t().untitledCollection,
      color: (manifest.color as NoteColor) || 'default',
      isPinned: false,
      canEdit: true,
      shareDirection: 'shared_with_me',
      ownerName: manifest.ownerName,
      sharedWith: [],
      driveFolderId: null,
      updatedAt: Date.now(),
    };
    this.store.collections.update((prev) => [col, ...prev.filter((c) => c.id !== col.id)]);
    const token = this.store.accessToken();
    if (token && this.store.isOnline()) {
      void this.store
        .ensureCollectionDriveFolderId(token, col)
        .then((folderId) => this.updateJoined(roomId, { folderId }))
        .catch(() => {});
    }
    return col;
  }

  private updateJoined(roomId: string, patch: Partial<JoinedCollectionLinkRecord>): void {
    this.setJoined(this.store.joinedCollectionLinks().map((r) => (r.roomId === roomId ? { ...r, ...patch } : r)));
    this.scheduleRecordsSync();
  }

  private updateOwned(roomId: string, patch: Partial<OwnedCollectionLinkRecord>): void {
    this.setOwned(this.store.ownedCollectionLinks().map((r) => (r.roomId === roomId ? { ...r, ...patch } : r)));
    this.scheduleRecordsSync();
  }

  /**
   * Leaves a joined collection: lists others shared go away from here; your own lists stay with you, no longer shared
   * (everyone else keeps read-only copies of them). The collection stays if your own lists are in it.
   */
  async leave(colId: string): Promise<void> {
    const col = this.store.collections().find((c) => c.id === colId);
    const link = this.linkFor(col);
    if (!col || link?.role !== 'joined') return;
    const rec = link.record;
    // Your own lists go with you: take them out of the collection for everyone (else they'd linger with the others
    // as read-only copies once their links stop)
    const ownRooms = this.store
      .notes()
      .filter((n) => n.collectionId === col.id && n.shareLinkRole !== 'joined')
      .map((n) => this.store.ownedShareLinks()[n.id]?.roomId)
      .filter((r): r is string => Boolean(r));
    await this.takeOutOfIndex(rec.roomId, rec.key, [...new Set([...ownRooms, ...rec.createdLists])]);
    const base = this.bases()[rec.roomId];
    // A sync under way may have shared more of your lists by now
    const { createdLists } = this.store.joinedCollectionLinks().find((r) => r.roomId === rec.roomId) ?? rec;
    this.addTombstone(rec.roomId);
    this.saveBase(rec.roomId, null);
    this.setJoined(this.store.joinedCollectionLinks().filter((r) => r.roomId !== rec.roomId));
    this.scheduleRecordsSync();
    await this.revokeCreatedLists({ ...rec, createdLists }, base && { ...base, rooms: [...base.rooms, ...createdLists] });
    for (const note of this.store.notes().filter((n) => n.collectionId === col.id && n.shareLinkRole === 'joined')) {
      await this.store.links.sendBeforeLeaving(note.id);
      this.store.links.leaveJoinedShareLink(note.id);
    }
    const left = this.store.notes().filter((n) => n.collectionId === col.id);
    if (left.length === 0) void this.store.removeCollectionQuietly(col);
    else this.store.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, shareDirection: 'personal', ownerName: null } : c)));
  }

  // ---- Sync -----------------------------------------------------------------------------------------------------

  /** Shortly after a local change (list added / moved / removed, rename): one sync of every shared collection */
  scheduleSync(): void {
    if (!this.hasLinks()) return;
    if (this.syncTimer) clearTimeout(this.syncTimer);
    this.syncTimer = setTimeout(() => {
      this.syncTimer = null;
      void this.syncAll();
    }, 800);
  }

  private settling = false;

  /**
   * Two of your devices shared the same list at the same moment, each with its own link: the others see it twice. The
   * link records decide which one stays, so compare them now (at different moments, or both would write at once again).
   */
  private settleDoubleLink(): void {
    if (this.settling || !this.store.accessToken()) return;
    this.settling = true;
    setTimeout(() => {
      this.settling = false;
      void this.store.links.syncShareLinkRecords().catch(() => {}).then(() => this.scheduleSync());
    }, 500 + Math.random() * 2000);
  }

  hasLinks(): boolean {
    return this.store.ownedCollectionLinks().length > 0 || this.store.joinedCollectionLinks().some((r) => !r.revoked);
  }

  syncAll(): Promise<void> {
    const rooms = [
      ...this.store.ownedCollectionLinks().map((r) => r.roomId),
      ...this.store.joinedCollectionLinks().filter((r) => !r.revoked).map((r) => r.roomId),
    ];
    let run = Promise.resolve();
    for (const roomId of rooms) run = run.then(() => this.syncOneQueued(roomId));
    return run.then(() => this.followOpenList());
  }

  /** The open list left a collection: show where it went, or say that it was taken out */
  private followOpenList(): void {
    const left = this.leftWhileOpen;
    if (!left) return;
    this.leftWhileOpen = null;
    const roomId = this.replacements.get(left.roomId) ?? left.roomId;
    const now = this.store.notes().find((n) => n.shareLinkRoomId === roomId);
    if (now) this.store.openNoteRequest.set(now.id);
    else this.store.moves.notice.set({ message: this.store.i18n.t().takenOut(left.title, left.collection) });
  }

  /**
   * A joined list's link was stopped. If that came with a move (out of a shared collection, or into one you have, with
   * a new link) the collections tell the story, and there is no "owner stopped sharing" to show. True when handled.
   */
  async explainsRevoke(noteId: string): Promise<boolean> {
    if (!this.hasLinks()) return false;
    await this.syncForRevoke();
    const note = this.store.notes().find((n) => n.id === noteId);
    return !note || this.dropReplaced(note);
  }

  private revokeSync: Promise<void> | null = null;

  /** One sync for links that stop together (a whole collection's), started after all of them stopped */
  private syncForRevoke(): Promise<void> {
    this.revokeSync ??= new Promise<void>((resolve) => setTimeout(resolve, 150)).then(() => {
      this.revokeSync = null;
      return this.syncAll().catch(() => {});
    });
    return this.revokeSync;
  }

  /** Drops the copy behind a stopped link when the same list is here through its new link */
  private dropReplaced(old: Note): boolean {
    const next = old.shareLinkRoomId ? this.replacements.get(old.shareLinkRoomId) : undefined;
    const now = next ? this.store.notes().find((n) => n.shareLinkRoomId === next && n.canEdit !== false) : undefined;
    if (!now || old.shareLinkRole !== 'joined') return false;
    const open = this.store.editingNoteId() === old.id;
    this.store.links.leaveJoinedShareLink(old.id, true);
    if (open) this.store.openNoteRequest.set(now.id);
    return true;
  }

  /** Whether a shared collection still has this list: the list stays there until it is taken out */
  private isHeldBy(collectionId: string | null, listRoom: string): boolean {
    const link = this.linkFor(this.store.collections().find((c) => c.id === collectionId));
    if (!link || (link.role === 'joined' && link.record.revoked)) return false;
    return this.bases()[link.record.roomId]?.rooms.includes(listRoom) ?? false;
  }

  private syncOneQueued(roomId: string): Promise<void> {
    const run = this.chain.catch(() => {}).then(() => (this.store.isOnline() ? this.syncOne(roomId) : undefined));
    this.chain = run.catch(() => {});
    return run;
  }

  /** Shared collections (rooms) whose name or color was chosen on this device and that their link hasn't heard of yet */
  private readonly looksChosenHere = new Set<string>();

  lookChosenHere(col: NoteCollection): void {
    const link = this.linkFor(col);
    if (link) this.looksChosenHere.add(link.record.roomId);
  }

  /** Asked again after every wait: you may leave or stop sharing while a sync is under way, and it must not undo that */
  private isMember(roomId: string): boolean {
    return [...this.store.ownedCollectionLinks(), ...this.store.joinedCollectionLinks().filter((r) => !r.revoked)].some((r) => r.roomId === roomId);
  }

  private async syncOne(roomId: string): Promise<void> {
    for (let attempt = 0; attempt < 4; attempt++) {
      const owned = this.store.ownedCollectionLinks().find((r) => r.roomId === roomId);
      const joined = this.store.joinedCollectionLinks().find((r) => r.roomId === roomId && !r.revoked);
      const rec = owned ?? joined;
      if (!rec) return;

      const res = await this.store.shareLinks.fetchSnapshot(roomId, rec.key);
      if (res.status === 'revoked') {
        await this.handleRevoked(roomId, Boolean(owned));
        return;
      }
      if (res.status !== 'ok') return;
      const remote = parseManifest(res.snapshot.rawMarkdown);

      let col = this.collectionFor(rec);
      if (!col) {
        // Not here doesn't mean deleted: another tab or device may just have made it, and this one only heard of its
        // link so far. Deleting it here stops the link right away, so only the cloud can tell that it's gone
        const gone = rec.folderId && this.inCloudRecords(roomId) ? await this.store.isGoneFromCloud(rec.folderId) : false;
        if (this.collectionFor(rec)) continue;
        if (owned) {
          if (gone) await this.stopSharing(rec.collectionId, { quiet: true });
          return;
        }
        if (this.store.accessToken() && !this.store.cloudNotesFetched) return;
        // Its folder is still there (the lists are being fetched again), or another tab is just making it. One from an
        // account that isn't connected now gets a folder in this one
        const elsewhere = rec.folderId && !this.inCloudRecords(roomId) && this.cloudRecords.account === this.store.accountKey();
        if (this.store.accessToken() && !gone && !(elsewhere && Date.now() - rec.changedAt > WAIT_FOR_FILE_MS) && rec.folderId) return;
        if (!this.isMember(roomId)) return;
        // Joined on another of your devices: bring the collection here
        col = this.attachOrCreateCollection(roomId, res.snapshot.title, remote);
      }
      if (col.id !== rec.collectionId || (col.driveFolderId && col.driveFolderId !== rec.folderId)) {
        this.rehomeLists(rec.collectionId, col.id);
        if (owned) this.updateOwned(roomId, { collectionId: col.id, folderId: col.driveFolderId ?? rec.folderId });
        else this.updateJoined(roomId, { collectionId: col.id, folderId: col.driveFolderId ?? rec.folderId });
      }

      const base = this.bases()[roomId] ?? null;
      const { manifest: local, present } = await this.localManifest(col, rec, Boolean(owned), base, remote);
      if (!this.isMember(roomId)) return; // left meanwhile: sending this would put your lists back in
      // Remembered before sending: if the answer gets lost, a list taken out here before the next sync is still noticed
      const known = [...present].filter((r) => !(r in remote.removed));
      if (base) this.saveBase(roomId, { ...base, rooms: [...new Set([...base.rooms, ...known])] });
      // Renamed here and by someone else: the name chosen on this device counts. One that only came in from your cloud may
      // be the old one, and passing that on would undo the new name for everyone
      const chosenHere = this.looksChosenHere.has(roomId);
      if (base && !chosenHere && remote.color !== base.color) local.color = base.color;
      const merged = mergeManifests(local, remote, base?.color ?? null);
      const theirs = res.snapshot.title || col.title;
      const title = !base || col.title === base.title || (!chosenHere && theirs !== base.title) ? theirs : col.title;

      if (serializeManifest(merged) !== serializeManifest(remote) || title !== res.snapshot.title) {
        const pushed = await this.store.shareLinks.pushSnapshot(
          roomId,
          rec.key,
          {
            title,
            rawMarkdown: serializeManifest(merged),
            updatedAt: Date.now(),
            updatedBy: this.store.links.myShareName(this.store.i18n.t().you),
          },
          res.version
        );
        if (pushed.status === 'conflict') continue; // someone changed it meanwhile: merge again
        if (pushed.status === 'revoked') {
          await this.handleRevoked(roomId, Boolean(owned));
          return;
        }
        if (pushed.status !== 'ok') return; // retried on the next sync
      }
      const now = this.store.collections().find((c) => c.id === col.id);
      if (now?.title === title && now.color === merged.color) this.looksChosenHere.delete(roomId);
      if (!this.isMember(roomId)) return;
      await this.applyManifest(col, roomId, merged, title, Boolean(owned), present);
      return;
    }
  }

  /**
   * Lists of a collection whose id changed (e.g. it got its cloud id) still point at the old id. Joined lists only
   * live here, so move them along.
   */
  private rehomeLists(fromId: string, toId: string): void {
    if (fromId === toId) return;
    if (this.store.collections().some((c) => c.id === fromId)) return;
    this.store.notes.update((prev) => prev.map((n) => (n.collectionId === fromId ? { ...n, collectionId: toId } : n)));
  }

  /** Whether a list is this person's own (so they share it), not someone else's copy */
  private isMine(note: Note): boolean {
    if (note.shareLinkRole === 'joined' || note.canEdit === false) return false;
    return !note.driveFileId || note.shareDirection !== 'shared_with_me';
  }

  private readonly waitingSince = new Map<string, number>();

  /** A list whose file isn't in the cloud yet: your other devices couldn't tell that its link is for the same list */
  private waitsForFile(note: Note): boolean {
    if (note.driveFileId || !this.store.accessToken()) return false;
    const since = this.waitingSince.get(note.id) ?? Date.now();
    this.waitingSince.set(note.id, since);
    return Date.now() - since < WAIT_FOR_FILE_MS;
  }

  private readonly doubleCheckedAt = new Map<string, number>();

  /**
   * The index has an older link for this same list, so everyone has it twice, and the device that made it hasn't cleared
   * that up. If it isn't in your devices' records either, what was written through it is taken along and it goes.
   */
  private async dropOlderDouble(note: Note, room: string, remote: CollectionManifest, others: CollectionManifestEntry[], out: Map<string, string>): Promise<void> {
    const other = linkOfFile({ ...remote, lists: others }, note.driveFileId);
    const mine = remote.lists.find((e) => e.roomId === room);
    if (!other || !mine || Date.now() - mine.addedAt < DOUBLE_LINK_MS) return;
    const checked = this.doubleCheckedAt.get(other.roomId);
    if (checked === undefined || Date.now() - checked > DOUBLE_LINK_MS) {
      this.doubleCheckedAt.set(other.roomId, Date.now());
      this.settleDoubleLink(); // your other device's records may explain it: look there first
      return;
    }
    if (!isNewerEntry(mine, other)) return;
    if (await this.store.links.rescueFromLink(note.id, other.roomId, other.key)) out.set(note.id, other.roomId);
  }

  /** This device's view of the index: its lists in the collection (sharing new ones) and lists taken out here */
  private async localManifest(
    col: NoteCollection,
    rec: OwnedCollectionLinkRecord | JoinedCollectionLinkRecord,
    isOwner: boolean,
    base: CollectionLinkBase | null,
    remote: CollectionManifest
  ): Promise<{ manifest: CollectionManifest; present: Set<string> }> {
    const lists: CollectionManifestEntry[] = [];
    const present = new Set<string>();
    const now = Date.now();
    // Taken out earlier and here now: put back in here (newer than the removal), or this device just hasn't caught up
    const addedAt = (room: string, noteId: string): number => {
      const removedAt = remote.removed[room];
      if (removedAt === undefined) return now;
      const putBack = this.store.moves.putInAt(noteId, rec.roomId) >= removedAt;
      return putBack || (base && !base.rooms.includes(room)) ? Math.max(now, removedAt + 1) : 1;
    };
    // A list deleted moments ago may still be undone: it counts as present until the undo window is over
    const undoNote = this.store.deletedNoteUndo();
    // A list of this collection still pointing at an id the collection no longer has (it got its cloud id meanwhile)
    // was never taken out: put it back rather than remove it for everyone
    const colIds = new Set(this.store.collections().map((c) => c.id));
    const baseRooms = new Set(base?.rooms ?? []);
    const strays = this.store
      .notes()
      .filter((n) => n.collectionId && !colIds.has(n.collectionId) && n.shareLinkRoomId && baseRooms.has(n.shareLinkRoomId));
    if (strays.length > 0) {
      const strayIds = new Set(strays.map((n) => n.id));
      this.store.notes.update((prev) => prev.map((n) => (strayIds.has(n.id) ? { ...n, collectionId: col.id } : n)));
    }
    const inCollection = this.store.notes().filter((n) => n.collectionId === col.id);
    if (undoNote?.collectionId === col.id) inCollection.push(undoNote);

    const unlinked = inCollection.some(
      (n) => n.shareLinkRole !== 'joined' && this.isMine(n) && n.id !== undoNote?.id && !this.store.ownedShareLinks()[n.id]
    );
    // Another of your devices may just have made the link: two links would give everyone the list twice
    if (unlinked && this.store.accessToken()) await this.store.links.syncShareLinkRecords().catch(() => {});

    // Lists whose link was stopped: nobody can open them any more
    const dead = new Set(this.deadRooms);
    const created: string[] = [];
    const removedDoubles = new Map<string, string>();
    const formerLinks = new Set<string>();
    for (const note of inCollection) {
      if (note.shareLinkRole === 'joined') {
        const j = this.store.joinedShareLinks().find((l) => l.noteId === note.id);
        if (j) present.add(j.roomId);
        if (j?.revoked) dead.add(j.roomId);
        if (j && !j.revoked) lists.push({ roomId: j.roomId, key: j.key, fileId: null, addedAt: addedAt(j.roomId, note.id) });
        continue;
      }
      // By id, or by cloud file (a list whose id changed since its link was made)
      let link =
        this.store.ownedShareLinks()[note.id] ??
        (note.driveFileId
          ? Object.values(this.store.ownedShareLinks()).find((l) => l.driveFileId === note.driveFileId)
          : undefined);
      if (!link && this.isMine(note) && linkOnItsWay(this.withoutStopped(remote), note.driveFileId, now)) {
        for (const e of remote.lists) if (e.fileId === note.driveFileId) present.add(e.roomId);
        setTimeout(() => this.scheduleSync(), 3000);
        continue;
      }
      if (!link && this.isMine(note) && note.id !== undoNote?.id) {
        const theirs = linkOfFile(remote, note.driveFileId);
        if (theirs && !(theirs.roomId in this.store.shareLinks.loadTombstones())) {
          this.store.links.adoptLink(note, theirs);
          link = this.store.ownedShareLinks()[note.id];
          if (link) created.push(link.roomId);
        } else if (this.isLeaving(note, rec.roomId, remote, now)) {
          setTimeout(() => this.scheduleSync(), 3000);
          continue;
        } else if (this.waitsForFile(note)) {
          setTimeout(() => this.scheduleSync(), 1500);
          continue;
        }
      }
      if (!link && this.isMine(note) && note.id !== undoNote?.id) {
        await this.store.links.createOrGetShareLink(note.id, { quiet: true });
        link = this.store.ownedShareLinks()[this.store.links.noteNow(note.id, note.driveFileId)?.id ?? note.id];
        if (link) created.push(link.roomId);
      }
      if (link) {
        present.add(link.roomId);
        const replaces = this.store.moves.replacedRoom(note.id);
        const others = remote.lists.filter((e) => e.roomId !== link.roomId && e.roomId !== replaces);
        // Links this same list had before and has no more: the list being here must not keep those in the index
        for (const e of remote.lists) {
          const sameList = e.roomId === replaces || (e.fileId !== null && e.fileId === note.driveFileId);
          if (sameList && e.roomId !== link.roomId && e.roomId in this.store.shareLinks.loadTombstones()) formerLinks.add(e.roomId);
        }
        if (linkOnItsWay(this.withoutStopped({ ...remote, lists: others }), note.driveFileId, now)) this.settleDoubleLink();
        else if (note.driveFileId) await this.dropOlderDouble(note, link.roomId, remote, others, removedDoubles);
        lists.push({
          roomId: link.roomId,
          key: link.key,
          fileId: note.driveFileId ?? link.driveFileId ?? null,
          addedAt: addedAt(link.roomId, note.id),
          ...(replaces && replaces !== link.roomId ? { replaces } : removedDoubles.has(note.id) ? { replaces: removedDoubles.get(note.id)! } : {}),
        });
      }
    }
    if (created.length > 0) {
      const createdLists = [...new Set([...rec.createdLists, ...created])];
      if (isOwner) this.updateOwned(rec.roomId, { createdLists });
      else this.updateJoined(rec.roomId, { createdLists });
      // Left meanwhile: nothing would remember to stop them
      if (!this.isMember(rec.roomId)) await this.revokeCreatedLists({ ...rec, createdLists: created }, null);
      // Your other devices first: if this tab is closed right after the others got the list, one of them would make a
      // second link for it
      if (this.store.accessToken()) await this.store.links.syncShareLinkRecords().catch(() => {});
    }

    // Lists that were in the collection here last time and no longer are: taken out here (moved, deleted, left)
    const removed: Record<string, number> = {};
    for (const roomId of base?.rooms ?? []) {
      if (!present.has(roomId) && !(roomId in remote.removed) && this.wasTakenOut(roomId, col.id, remote)) removed[roomId] = now;
    }
    for (const roomId of [...removedDoubles.values(), ...formerLinks]) removed[roomId] = now;
    for (const e of remote.lists) if (dead.has(e.roomId)) removed[e.roomId] = Math.max(now, e.addedAt);
    // Taken out here, but another of your devices had put it in with a link of its own
    for (const e of remote.lists) {
      const mine = e.fileId ? this.store.notes().find((n) => n.driveFileId === e.fileId && n.collectionId !== col.id) : undefined;
      if (mine && e.addedAt <= this.store.moves.takenOutAt(mine.id, rec.roomId)) removed[e.roomId] = now;
    }
    const manifest: CollectionManifest = {
      v: 1,
      color: col.color,
      folderId: isOwner ? col.driveFolderId : null,
      ownerName: isOwner ? this.store.links.myShareName(this.store.i18n.t().you) : null,
      lists,
      removed,
    };
    return { manifest, present };
  }

  /**
   * Brings this device in line with the merged index: join new lists, drop lists taken out, title and color.
   * `present`: the lists that were in the collection here when the sync started.
   */
  private async applyManifest(
    col: NoteCollection,
    roomId: string,
    manifest: CollectionManifest,
    title: string,
    isOwner: boolean,
    present: Set<string>
  ): Promise<void> {
    const color = (manifest.color as NoteColor) || 'default';
    if (col.title !== title || col.color !== color || (!isOwner && manifest.ownerName && col.ownerName !== manifest.ownerName)) {
      await this.store.updateCollectionFromLink(col, title, color, isOwner ? col.ownerName : manifest.ownerName);
    }

    // A refresh meanwhile may give the collection its cloud id (Dropbox), so look the id up each time
    const colId = (): string => {
      const rec = [...this.store.ownedCollectionLinks(), ...this.store.joinedCollectionLinks()].find((r) => r.roomId === roomId);
      return (rec && this.collectionFor(rec)?.id) ?? col.id;
    };
    const base = this.bases()[roomId];
    if (!this.isMember(roomId)) return;
    this.store.links.rememberRooms(manifest.lists);
    for (const entry of manifest.lists) {
      if (entry.replaces) this.replacements.set(entry.replaces, entry.roomId);
      const notes = this.store.notes();
      const withRoom = notes.find((n) => n.shareLinkRoomId === entry.roomId);
      if (withRoom) {
        // New in this collection and already here on its own: put it where everyone else sees it. Not one that was here
        // before (just moved out on this device), nor one another shared collection still has: taking it from there
        // would take it out for everyone in that one
        if (withRoom.collectionId === colId() || base?.rooms.includes(entry.roomId)) continue;
        if (withRoom.shareLinkRole !== 'joined') {
          // Put in by somebody else. Your own devices name its file, and then your cloud knows best where it is: the
          // index can be older than you taking it out again
          if (!withRoom.collectionId && !entry.fileId) await this.store.moveNoteToCollection(withRoom, colId());
        } else if (!this.isHeldBy(withRoom.collectionId, entry.roomId)) {
          this.markDirect(entry.roomId);
          this.store.notes.update((prev) => prev.map((n) => (n.id === withRoom.id ? { ...n, collectionId: colId() } : n)));
        }
        continue;
      }
      // Already here as a file shared by email (same cloud file): nothing to join
      if (entry.fileId && notes.some((n) => n.driveFileId === entry.fileId)) continue;
      // Your own list whose link this device knows but whose list isn't loaded yet
      if (Object.values(this.store.ownedShareLinks()).some((l) => l.roomId === entry.roomId)) continue;
      // You left this list on another device, before this one ever synced the collection. With a base, a list that
      // isn't here was added (or moved here from another shared collection) since, whatever happened to it before
      if (this.store.links.stoppedHere.has(entry.roomId)) continue;
      const tomb = this.store.shareLinks.loadTombstones()[entry.roomId];
      if (tomb !== undefined && !this.bases()[roomId]) continue;
      const joined = await this.store.links.joinShareLink(entry.roomId, entry.key, { collectionId: colId(), quiet: true });
      if (!this.isMember(roomId)) {
        const late = joined && this.store.notes().find((n) => n.shareLinkRoomId === entry.roomId && n.shareLinkRole === 'joined');
        if (late) this.store.links.leaveJoinedShareLink(late.id);
        return;
      }
      if (!joined && (await this.store.shareLinks.fetchSnapshot(entry.roomId, entry.key)).status === 'revoked') {
        this.deadRooms.add(entry.roomId);
        this.scheduleSync();
      }
    }

    for (const removedRoom of Object.keys(manifest.removed)) {
      const note = this.store.notes().find((n) => n.shareLinkRoomId === removedRoom && n.collectionId === colId());
      if (!note) continue;
      if (note.shareLinkRole === 'joined') {
        const joined = this.store.joinedShareLinks().find((j) => j.noteId === note.id);
        if (joined?.direct) {
          // You also have the list through its own link: it stays, outside the collection
          this.store.notes.update((prev) => prev.map((n) => (n.id === note.id ? { ...n, collectionId: null } : n)));
          this.scheduleSync(); // it may be in another shared collection by now
          continue;
        }
        if (this.store.editingNoteId() === note.id) {
          this.leftWhileOpen = { roomId: removedRoom, title: note.title, collection: title };
        }
        this.store.links.leaveJoinedShareLink(note.id, true);
      } else {
        // By another of your devices: your cloud knows where the list is, which may well be in here again
        await this.store.links.syncShareLinkRecords().catch(() => {});
        if (removedRoom in this.store.shareLinks.loadTombstones() || manifest.lists.some((e) => e.fileId && e.fileId === note.driveFileId)) continue;
        // Your list was taken out of the shared collection by someone else: it stays yours, outside the collection
        this.store.moves.notice.set({ message: this.store.i18n.t().takenOut(note.title, title) });
        await this.store.moveNoteToCollection(note, null);
        const rec = isOwner
          ? this.store.ownedCollectionLinks().find((r) => r.roomId === roomId)
          : this.store.joinedCollectionLinks().find((r) => r.roomId === roomId);
        if (rec?.createdLists.includes(removedRoom)) {
          if (!this.isPassedOn(removedRoom)) await this.store.links.revokeShareLink(note.id, { quiet: true });
          const createdLists = rec.createdLists.filter((r) => r !== removedRoom);
          if (isOwner) this.updateOwned(roomId, { createdLists });
          else this.updateJoined(roomId, { createdLists });
        }
      }
    }

    for (const note of this.store.notes().filter((n) => n.shareLinkRole === 'joined' && n.shareLinkRevoked)) this.dropReplaced(note);
    this.store.moves.forgetReplaced(manifest.lists);
    this.store.links.putUnsentBack();

    // Also one that was taken out but is still here: it goes at the next sync, instead of counting as newly added
    const rooms = this.store
      .notes()
      .filter((n) => n.collectionId === colId() && n.shareLinkRoomId)
      .map((n) => n.shareLinkRoomId!);
    // Yours, shared from another of your devices, and its link not known here yet: remember it, or taking it out here
    // would go unnoticed
    for (const n of this.store.notes().filter((n) => n.collectionId === colId() && !n.shareLinkRoomId && this.isMine(n))) {
      for (const e of manifest.lists) if (e.fileId && e.fileId === n.driveFileId) rooms.push(e.roomId);
    }
    await this.stopLeftBehind(roomId, manifest);
    // A list deleted here whose undo window is still open stays in the base, so it is taken out for everyone once the
    // window is over (else nothing would remember it was here)
    const undoNote = this.store.deletedNoteUndo();
    const undoRoom = undoNote?.collectionId === colId() ? this.store.ownedShareLinks()[undoNote.id]?.roomId : undefined;
    if (undoRoom && manifest.lists.some((e) => e.roomId === undoRoom)) rooms.push(undoRoom);
    // Left the collection here while this sync was under way (another of your devices moved it, say): the others still
    // have it, so remember it was here and take it out for them right away
    const left = manifest.lists.map((e) => e.roomId).filter((r) => present.has(r) && !rooms.includes(r));
    if (left.length > 0) this.scheduleSync();
    // Was here before and isn't now, without a sign that it was taken out (it is being deleted, or isn't loaded): keep
    // remembering it, or nothing would tell the others once that is clear
    const unexplained = manifest.lists.map((e) => e.roomId).filter((r) => base?.rooms.includes(r));
    this.saveBase(roomId, { title, color, rooms: [...new Set([...rooms, ...left, ...unexplained])], ownerName: manifest.ownerName });
    this.store.remoteUpdateVersion.update((v) => v + 1);
  }

  /**
   * Your lists that just left this collection and are in no shared one now: a link they only had because of it stops.
   * Usually the move did that already, but not if it was made on a device that didn't know the link yet.
   */
  private async stopLeftBehind(roomId: string, manifest: CollectionManifest): Promise<void> {
    const rec = [...this.store.ownedCollectionLinks(), ...this.store.joinedCollectionLinks()].find((r) => r.roomId === roomId);
    for (const room of rec?.createdLists ?? []) {
      if (Date.now() - (manifest.removed[room] ?? 0) > JUST_LEFT_MS) continue;
      const link = Object.values(this.store.ownedShareLinks()).find((l) => l.roomId === room && !l.direct);
      const note = link && this.store.notes().find((n) => n.id === link.noteId);
      if (!note || this.isShared(this.store.collections().find((c) => c.id === note.collectionId))) continue;
      await this.store.links.revokeShareLink(note.id, { quiet: true });
    }
  }

  /** Another of your devices just stopped this list's link here: wait to hear where the list goes, for a while */
  private isLeaving(note: Note, collectionRoom: string, remote: CollectionManifest, now: number): boolean {
    const room = this.store.moves.stoppedRoom(note.id);
    if (!room || !(room in remote.removed || remote.lists.some((e) => e.roomId === room))) return false;
    const stoppedAt = this.store.shareLinks.loadTombstones()[room] ?? 0;
    return now - stoppedAt < DOUBLE_LINK_MS && this.store.moves.putInAt(note.id, collectionRoom) < stoppedAt;
  }

  /** The person has this list on their own too, not only through a collection (unless known to be otherwise) */
  private markDirect(listRoom: string): void {
    const links = this.store.joinedShareLinks();
    if (links.find((j) => j.roomId === listRoom)?.direct !== undefined) return;
    const next = links.map((j) => (j.roomId === listRoom ? { ...j, direct: true } : j));
    this.store.joinedShareLinks.set(next);
    this.store.shareLinks.saveJoinedLinks(next);
    this.store.links.scheduleShareRecordsSync();
  }

  private async handleRevoked(roomId: string, isOwner: boolean): Promise<void> {
    const base = this.bases()[roomId];
    this.saveBase(roomId, null);
    if (isOwner) {
      // Stopped from another of your devices (or the link expired)
      const rec = this.store.ownedCollectionLinks().find((r) => r.roomId === roomId);
      if (rec) await this.revokeCreatedLists(rec, base);
      this.addTombstone(roomId);
      this.setOwned(this.store.ownedCollectionLinks().filter((r) => r.roomId !== roomId));
      this.scheduleRecordsSync();
      return;
    }
    // The owner stopped sharing: your own lists in it stop being shared too; their lists become read-only copies
    const rec = this.store.joinedCollectionLinks().find((r) => r.roomId === roomId);
    if (!rec) return;
    if (base) this.saveBase(roomId, { ...base, rooms: [] }); // still knows who shared it
    await this.revokeCreatedLists(rec, base);
    this.setJoined(this.store.joinedCollectionLinks().map((r) => (r.roomId === roomId ? { ...r, revoked: true, createdLists: [] } : r)));
  }

  // ---- Records shared by this person's devices --------------------------------------------------------------------

  scheduleRecordsSync(): void {
    if (!this.store.accessToken()) return;
    if (this.recordsTimer) clearTimeout(this.recordsTimer);
    this.recordsTimer = setTimeout(() => {
      this.recordsTimer = null;
      void this.syncRecords();
    }, 1500);
  }

  /** The collection links in the connected account's own records file, and whose account that is */
  private cloudRecords: { account: string; rooms: Set<string> } = { account: '', rooms: new Set() };

  private inCloudRecords(roomId: string): boolean {
    return this.cloudRecords.account === this.store.accountKey() && this.cloudRecords.rooms.has(roomId);
  }

  syncRecords(): Promise<void> {
    const run = this.recordsChain.catch(() => {}).then(() => this.syncRecordsNow());
    this.recordsChain = run.catch(() => {});
    return run;
  }

  private async syncRecordsNow(): Promise<void> {
    const token = this.store.accessToken();
    if (!token || !this.store.isOnline()) return;
    const api = this.store.cloudApi();
    let remoteRaw: string | null;
    try {
      remoteRaw = await api.readSidecarFile(token, COLLECTION_LINK_RECORDS_FILE);
    } catch {
      return;
    }
    const remote = parseCollectionRecordSet(remoteRaw);
    this.cloudRecords = { account: this.store.accountKey(), rooms: new Set([...remote.owned, ...remote.joined].map((r) => r.roomId)) };
    const local: CollectionLinkRecordSet = {
      v: 1,
      owned: this.store.ownedCollectionLinks(),
      joined: this.store.joinedCollectionLinks(),
      removed: this.tombstones(),
    };
    const merged = mergeCollectionRecordSets(local, remote);
    save(STORAGE_COLLECTION_LINK_TOMBSTONES, merged.removed);
    if (serializeCollectionRecordSet(merged) !== serializeCollectionRecordSet(local)) {
      this.setOwned(merged.owned);
      this.setJoined(merged.joined);
    }
    // Stopped or left on another of your devices, which may not have heard yet of the lists this one shared there last
    const rooms = new Set([...merged.owned, ...merged.joined].map((r) => r.roomId));
    for (const r of [...local.owned, ...local.joined]) if (!rooms.has(r.roomId)) await this.revokeCreatedLists(r, null);
    const out = serializeCollectionRecordSet(merged);
    const empty = merged.owned.length === 0 && merged.joined.length === 0 && Object.keys(merged.removed).length === 0;
    if (out !== serializeCollectionRecordSet(remote) && !(empty && remoteRaw === null)) {
      await api.writeSidecarFile(token, COLLECTION_LINK_RECORDS_FILE, out).catch(() => {});
    }
  }
}
