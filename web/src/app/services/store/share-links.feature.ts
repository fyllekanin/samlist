import { checkMarks } from '../../utils/check-marks.util';
import { hasVersion, shareVersionId, versionsUpTo, withVersions } from '../../utils/share-versions.util';
import { Note } from '../../models/samlist.models';
import { parseMarkdown } from '../../utils/markdown.util';
import { SHARE_LINK_RECORDS_FILE, ShareLinkRecordSet, dropDuplicateOwned, mergeRecordSets, parseRecordSet, serializeRecordSet } from '../../utils/share-link-records.util';
import { GoneItems } from '../../utils/gone-items.util';
import { ShareContent, mergeShareSnapshots, mergeWithoutBase, sameShareContent, sharedContent, withOwnFlags, withPersonalFlagsFrom, withoutPersonalFlags } from '../../utils/share-merge.util';
import { JoinedShareLink, OwnedShareLink, buildShareLinkUrl, parseShareLinkUrl } from '../share-link.service';
import type { SamlistStoreService } from '../samlist-store.service';
import { UNDO_DELETE_MS } from './store-shared';

const LAST_CHANGES_MS = 3_000;
/** How long something not sent waits for its list to be here again under another link */
const KEEP_UNSENT_MS = 10 * 60_000;
/** How long another device gets to tell the link what it saved in the cloud */
const UNKNOWN_COPY_WAIT_MS = 20_000;
const STORAGE_LAST_LOOKS = 'samlist_last_looks_v1';

type LastLook = { noteId: string; file: string | null; key: string; base: ShareContent | null };

/**
 * Universal share links: creating / joining / revoking links, syncing each list with its relay snapshot
 * (fetch -> compare with base -> pull / push / 3-way merge), and the link records file shared by the user's devices.
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.links`.
 */
export class ShareLinksFeature {
  constructor(private readonly store: SamlistStoreService) {}

  private readonly shareOnlyTimers = new Map<string, ReturnType<typeof setTimeout>>();

  /** An edit that still has to be sent through the list's link */
  hasWaitingPush(noteId: string): boolean {
    return this.shareOnlyTimers.has(noteId);
  }

  readonly pendingSharePushIds = new Set<string>();

  scheduleShareOnlyPush(noteId: string, immediate: boolean): void {
    const existing = this.shareOnlyTimers.get(noteId);
    if (existing) clearTimeout(existing);
    this.shareOnlyTimers.delete(noteId);
    if (!this.store.isOnline()) {
      this.pendingSharePushIds.add(noteId);
      this.store.pendingSyncVersion.update((v) => v + 1);
      return;
    }
    const run = () => {
      this.shareOnlyTimers.delete(noteId);
      const latest = this.store.notes().find((n) => n.id === noteId);
      if (latest && !latest.shareLinkRevoked) {
        void this.pushShareLinkSnapshot(latest);
      }
    };
    if (immediate) {
      run();
    } else {
      this.shareOnlyTimers.set(noteId, setTimeout(run, 700));
    }
  }

  async flushPendingSharePushes(): Promise<void> {
    const ids = Array.from(this.pendingSharePushIds);
    this.pendingSharePushIds.clear();
    this.store.pendingSyncVersion.update((v) => v + 1);
    for (const id of ids) {
      const note = this.store.notes().find((n) => n.id === id);
      if (note && !note.shareLinkRevoked) {
        await this.pushShareLinkSnapshot(note);
      }
    }
  }

  /**
   * A list can come back from the cloud under a different id than the one its link was created with (a list created
   * here gets its cloud id, e.g. `dbx-…`, on the next full refresh). Moves owned links and their sync bases to the
   * list's current id, matched by cloud file id, so the owner keeps syncing (and the list is never mistaken for deleted).
   */
  rekeyOwnedLinks(remoteNotes: Note[]): Record<string, OwnedShareLink> {
    const owned = this.store.ownedShareLinks();
    const remoteIds = new Set(remoteNotes.map((n) => n.id));
    const localById = new Map(this.store.notes().map((n) => [n.id, n]));
    const next: Record<string, OwnedShareLink> = { ...owned };
    let changed = false;
    for (const [id, link] of Object.entries(owned)) {
      // The list knows best: it gets a new file when an undone delete is saved again
      const fileId = localById.get(id)?.driveFileId || link.driveFileId || null;
      if (remoteIds.has(id)) {
        if (fileId && link.driveFileId !== fileId) {
          next[id] = { ...link, driveFileId: fileId };
          changed = true;
        }
        continue;
      }
      if (!fileId) continue;
      const match = remoteNotes.find((n) => n.driveFileId === fileId && n.shareLinkRole !== 'joined');
      if (!match || next[match.id]) continue;
      delete next[id];
      next[match.id] = { ...link, noteId: match.id, driveFileId: fileId };
      const base = this.store.shareLinks.getBase(id);
      if (base) {
        this.store.shareLinks.saveBase(match.id, base);
        this.store.shareLinks.removeBase(id);
      }
      if (this.store.editingNoteId() === id) this.store.editingNoteId.set(match.id);
      changed = true;
    }
    if (!changed) return owned;
    this.store.ownedShareLinks.set(next);
    this.store.shareLinks.saveOwnedLinks(next);
    this.scheduleShareRecordsSync();
    return next;
  }

  withShareLinkState(remoteNotes: Note[]): Note[] {
    const owned = this.rekeyOwnedLinks(remoteNotes);
    const annotated = remoteNotes.map((n) => {
      const link = owned[n.id];
      return link
        ? {
            ...n,
            shareLinkRoomId: link.roomId,
            shareLinkRole: 'owner' as const,
            shareDirection: n.shareDirection === 'personal' ? ('shared_by_me' as const) : n.shareDirection,
          }
        : n;
    });
    const joined = this.store.notes().filter(
      (n) => n.shareLinkRole === 'joined' && !annotated.some((a) => a.id === n.id)
    );
    return [...joined, ...annotated];
  }

  /** File ids of lists uploaded from here, by the id they had then */
  private readonly uploadedFiles = new Map<string, string>();

  /** A list made here gets its cloud id at the first refresh (Dropbox), which can come in the middle of anything that waits */
  noteNow(noteId: string, fileId: string | null = null): Note | undefined {
    const file = fileId ?? this.uploadedFiles.get(noteId);
    const notes = this.store.notes();
    return notes.find((n) => n.id === noteId) ?? (file ? notes.find((n) => n.driveFileId === file && n.shareLinkRole !== 'joined') : undefined);
  }

  // ---------------------------------------------------------------------------
  // Universal E2E Share Links (cross-cloud: Google Drive <-> Dropbox <-> Guests)
  // ---------------------------------------------------------------------------

  getShareLinkUrlForNote(noteId: string): string | null {
    const owned = this.store.ownedShareLinks()[noteId];
    if (!owned) return null;
    return buildShareLinkUrl(owned.roomId, owned.key);
  }

  /**
   * `quiet`: for a collection sharing its lists in the background (no busy state, no error banner, and the records
   * file was just read by the collection sync).
   */
  async createOrGetShareLink(noteId: string, opts: { quiet?: boolean } = {}): Promise<string | null> {
    // Another of your devices may have shared this list since we last looked: reuse its link
    if (!opts.quiet && !this.store.ownedShareLinks()[noteId] && this.store.accessToken() && this.store.isOnline()) {
      this.store.shareLinkBusy.set(true);
      await this.syncShareLinkRecords().catch(() => {});
      this.store.shareLinkBusy.set(false);
    }
    const existing = this.store.ownedShareLinks()[noteId];
    if (existing) return buildShareLinkUrl(existing.roomId, existing.key);
    const note = this.store.notes().find((n) => n.id === noteId);
    if (!note || note.shareLinkRole === 'joined') return null;

    if (!opts.quiet) {
      this.store.shareLinkBusy.set(true);
      this.store.syncError.set(null);
    }
    try {
      const myName =
        this.store.driveUser()?.displayName?.trim() ||
        this.store.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
        'Owner';
      const saved = this.savedToCloud.get(this.fileOf(noteId)) ?? [];
      const versions = await this.versionsForNewLink(note);
      const { link, shareUrl } = await this.store.shareLinks.createShareRoom(noteId, {
        title: note.title,
        rawMarkdown: withoutPersonalFlags(note.rawMarkdown),
        updatedAt: note.updatedAt || Date.now(),
        updatedBy: myName,
        versions,
      });
      // Under the id the list has by now: under the old one it would seem to have no link, get a second, and be there twice
      // for everyone
      const here = this.noteNow(noteId, note.driveFileId);
      if (!here) {
        // Deleted meanwhile: a link for it would bring it back for everyone, for good
        await this.store.shareLinks.revokeShareRoom(link.roomId, link.ownerToken);
        return null;
      }
      noteId = here.id;
      const nextMap = { ...this.store.ownedShareLinks(), [noteId]: { ...link, noteId, driveFileId: here.driveFileId ?? note.driveFileId } };
      this.store.ownedShareLinks.set(nextMap);
      this.store.shareLinks.saveOwnedLinks(nextMap);
      this.scheduleShareRecordsSync();
      this.store.shareLinks.saveBase(noteId, { roomId: link.roomId, version: link.version, versions, ...sharedContent(note) });
      this.forgetSavedToCloud(noteId, saved); // the link has them; told again later, they would look newer than they are
      this.store.notes.update((prev) =>
        prev.map((n) =>
          n.id === noteId
            ? {
                ...n,
                shareLinkRoomId: link.roomId,
                shareLinkRole: 'owner',
                shareDirection: n.shareDirection === 'personal' ? 'shared_by_me' : n.shareDirection,
              }
            : n
        )
      );
      return shareUrl;
    } catch (err) {
      if (!opts.quiet) this.store.syncError.set(err instanceof Error ? err.message : 'Could not create share link.');
      return null;
    } finally {
      if (!opts.quiet) this.store.shareLinkBusy.set(false);
    }
  }

  async resetShareLink(noteId: string): Promise<string | null> {
    await this.revokeShareLink(noteId);
    return this.createOrGetShareLink(noteId);
  }

  async revokeShareLink(noteId: string, opts: { quiet?: boolean } = {}): Promise<void> {
    await this.takeLastChanges(noteId);
    const link = this.detachShareLink(noteId);
    if (!link) return;
    if (!opts.quiet) this.store.shareLinkBusy.set(true);
    try {
      await this.store.shareLinks.revokeShareRoom(link.roomId, link.ownerToken);
    } finally {
      if (!opts.quiet) this.store.shareLinkBusy.set(false);
    }
  }

  /** Before a link stops: what others changed until now, or things they removed come back and what they wrote is gone */
  async takeLastChanges(noteId: string): Promise<void> {
    if (this.store.ownedShareLinks()[noteId]) await this.syncBriefly(noteId);
  }

  /** What was written here and not sent yet reaches the others before the list goes away here (if there is a connection) */
  async sendBeforeLeaving(noteId: string): Promise<void> {
    const link = this.store.joinedShareLinks().find((j) => j.noteId === noteId && !j.revoked);
    const note = this.store.notes().find((n) => n.id === noteId);
    const base = link && this.store.shareLinks.getBase(noteId, link.roomId);
    if (note && base && !sameShareContent(sharedContent(note), sharedContent(base))) await this.syncBriefly(noteId);
  }

  private async syncBriefly(noteId: string): Promise<void> {
    if (!this.store.isOnline()) return;
    await Promise.race([this.syncShareNote(noteId).catch(() => {}), new Promise((r) => setTimeout(r, LAST_CHANGES_MS))]);
  }

  /** Links stopped in this tab. A sync still under way must not join them: your own list would be there twice */
  readonly stoppedHere = new Set<string>();

  /** What is needed to look at a link once more before it stops for real */
  private changeLastLooks(change: (all: Record<string, LastLook>) => void): Record<string, LastLook> {
    let all: Record<string, LastLook> = {};
    try {
      all = (JSON.parse(localStorage.getItem(STORAGE_LAST_LOOKS) ?? '{}') as Record<string, LastLook>) ?? {};
      change(all);
      localStorage.setItem(STORAGE_LAST_LOOKS, JSON.stringify(all));
    } catch {
      // Storage full: only what others write from now on is missed
    }
    return all;
  }

  /**
   * Others can go on writing until the link really stops, which without a connection takes a while: that comes along.
   * False when it couldn't be looked at: then it is not to be stopped yet either.
   */
  async lookBeforeStop(roomId: string): Promise<boolean> {
    const look = this.changeLastLooks(() => {})[roomId];
    if (!look) return true;
    if (!look.base) {
      const here = this.noteNow(look.noteId, look.file);
      if (here && !(await this.rescueFromLink(here.id, roomId, look.key))) return false;
      this.changeLastLooks((all) => delete all[roomId]);
      return true;
    }
    const res = await this.store.shareLinks.fetchSnapshot(roomId, look.key);
    if (res.status === 'error') return false;
    this.changeLastLooks((all) => delete all[roomId]);
    const note = this.noteNow(look.noteId, look.file);
    if (res.status !== 'ok' || !note || note.canEdit === false) return true;
    const theirs = sharedContent(res.snapshot);
    if (sameShareContent(theirs, look.base)) return true;
    const mine = sharedContent(note);
    const both = mergeShareSnapshots(look.base, mine, theirs);
    if (sameShareContent(both, mine)) return true;
    this.store.saveNote(this.withContent(note, { title: both.title, rawMarkdown: withPersonalFlagsFrom(both.rawMarkdown, note.rawMarkdown) }), true);
    this.store.remoteUpdateVersion.update((v) => v + 1);
    return true;
  }

  /** One of two links this list got goes; `base`: what has been taken along from it so far, null when nothing could be */
  private lookAgainAt(note: Note, roomId: string, key: string, base: ShareContent | null): void {
    this.changeLastLooks((all) => (all[roomId] = { noteId: note.id, file: note.driveFileId ?? null, key, base }));
  }

  /** The list stops using its link here; the caller stops the link itself (`revokeShareRoom` / `queueRevoke`) */
  detachShareLink(noteId: string): { roomId: string; ownerToken: string } | null {
    const existing = this.store.ownedShareLinks()[noteId];
    if (!existing) return null;
    // Stop listening first: the relay announces the revoke to everyone in the room, us included
    if (this.store.editingNoteId() === noteId) this.store.shareLinks.unwatchShareRoom();
    const base = this.store.shareLinks.getBase(noteId, existing.roomId);
    const file = this.store.notes().find((n) => n.id === noteId)?.driveFileId ?? existing.driveFileId ?? null;
    if (base) this.changeLastLooks((all) => (all[existing.roomId] = { noteId, file, key: existing.key, base: sharedContent(base) }));
    this.stoppedHere.add(existing.roomId);
    this.rememberVersions(noteId);
    this.store.shareLinks.removeBase(noteId);
    this.store.shareLinks.addTombstone(existing.roomId);
    this.removeJoinedTwins(new Set([existing.roomId]));
    this.scheduleShareRecordsSync();
    const nextMap = { ...this.store.ownedShareLinks() };
    delete nextMap[noteId];
    this.store.ownedShareLinks.set(nextMap);
    this.store.shareLinks.saveOwnedLinks(nextMap);
    this.store.notes.update((prev) =>
      prev.map((n) =>
        n.id === noteId
          ? {
              ...n,
              shareLinkRoomId: null,
              shareLinkRole: null,
              shareDirection: n.sharedWith.length > 0 ? 'shared_by_me' : 'personal',
            }
          : n
      )
    );
    return existing;
  }

  async joinShareLinkFromUrl(rawUrl: string): Promise<boolean> {
    const parsed = parseShareLinkUrl(rawUrl);
    if (!parsed) {
      this.store.syncError.set(
        this.store.i18n.t().invalidShareLink
      );
      return false;
    }
    return this.joinShareLink(parsed.roomId, parsed.key);
  }

  /**
   * Joins a list link. `collectionId` + `quiet`: a list joined as part of a shared collection, in the background
   * (no busy state, no error banner, not opened, no "you joined" notice).
   */
  async joinShareLink(roomId: string, key: string, opts: { collectionId?: string; quiet?: boolean } = {}): Promise<boolean> {
    if (!opts.quiet) this.store.syncError.set(null);
    // Your own link: open your list instead of joining it as a second copy
    const ownedNoteId = Object.values(this.store.ownedShareLinks()).find((l) => l.roomId === roomId)?.noteId;
    if (ownedNoteId && this.store.notes().some((n) => n.id === ownedNoteId)) {
      if (!opts.quiet) {
        this.store.editingNoteId.set(ownedNoteId);
        this.store.openNoteRequest.set(ownedNoteId);
      }
      return true;
    }
    if (!opts.quiet) this.store.syncing.set(true);
    try {
      const res = await this.store.shareLinks.fetchSnapshot(roomId, key);
      if (res.status === 'revoked') {
        if (!opts.quiet) this.store.syncError.set(this.store.i18n.t().sharedListGone);
        return false;
      }
      if (res.status === 'error') {
        if (!opts.quiet) this.store.syncError.set(res.message);
        return false;
      }

      const noteId = `slink_${roomId}`;
      const existingJoined = this.store.joinedShareLinks();
      const record: JoinedShareLink = {
        noteId,
        roomId,
        key,
        version: res.version,
        updatedAt: res.updatedAt,
        revoked: false,
        changedAt: Date.now(),
        direct: !opts.collectionId || existingJoined.some((j) => j.roomId === roomId && j.direct === true),
      };
      const nextJoined = [
        record,
        ...existingJoined.filter((j) => j.roomId !== roomId),
      ];
      this.store.joinedShareLinks.set(nextJoined);
      this.store.shareLinks.saveJoinedLinks(nextJoined);
      this.scheduleShareRecordsSync();

      const existingNote = this.store.notes().find((n) => n.id === noteId);
      const joinedNote = {
        ...this.buildJoinedNote(noteId, roomId, res.snapshot, res.updatedAt),
        collectionId: opts.collectionId ?? existingNote?.collectionId ?? null,
      };
      this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, ...sharedContent(res.snapshot) });

      this.store.notes.update((prev) =>
        existingNote ? prev.map((n) => (n.id === noteId ? joinedNote : n)) : [joinedNote, ...prev]
      );
      if (!opts.quiet) {
        this.store.editingNoteId.set(noteId);
        this.store.openNoteRequest.set(noteId);
        if (!existingNote) this.store.joinedNotice.set(joinedNote.title);
      }
      this.store.remoteUpdateVersion.update((v) => v + 1);
      return true;
    } finally {
      if (!opts.quiet) this.store.syncing.set(false);
    }
  }

  /** `byOthers`: the link was stopped or replaced, the person didn't choose to leave */
  leaveJoinedShareLink(noteId: string, byOthers = false): void {
    const leaving = this.store.joinedShareLinks().find((j) => j.noteId === noteId);
    if (leaving && byOthers) void this.takeOverUnsent([leaving])();
    this.store.shareLinks.removeBase(noteId);
    if (leaving) this.store.shareLinks.addTombstone(leaving.roomId);
    this.scheduleShareRecordsSync();
    const nextJoined = this.store.joinedShareLinks().filter((j) => j.noteId !== noteId);
    this.store.joinedShareLinks.set(nextJoined);
    this.store.shareLinks.saveJoinedLinks(nextJoined);
    this.store.notes.update((prev) => prev.filter((n) => n.id !== noteId));
    if (this.store.editingNoteId() === noteId) {
      this.store.editingNoteId.set(null);
      this.store.shareLinks.unwatchShareRoom();
    }
    this.store.collectionLinks.scheduleSync();
  }

  async handleIncomingShareLinkUrl(): Promise<void> {
    if (typeof window === 'undefined') return;
    this.offerAppForLink();
    if (window.location.pathname.startsWith('/c/')) {
      await this.store.collectionLinks.handleIncomingUrl();
      return;
    }
    const full = `${window.location.pathname}${window.location.hash}`;
    const parsed = parseShareLinkUrl(full);
    if (!parsed) {
      // A /s/ link whose #key was cut off (some apps drop everything after #): say so instead of a blank landing page
      if (window.location.pathname.startsWith('/s/')) {
        window.history.replaceState(null, '', '/');
        this.store.syncError.set(this.store.i18n.t().invalidShareLink);
      }
      return;
    }
    window.history.replaceState(null, '', '/');
    await this.joinShareLink(parsed.roomId, parsed.key);
  }

  /**
   * On Android, a link tapped in apps with their own browser (Messenger, Instagram, …) never reaches the app. The app's
   * own scheme (`app.samlist://s/<room>#<key>`, handled by every app version; `/c/` from 1.8.0) gets there on a tap.
   */
  private offerAppForLink(): void {
    if (typeof navigator === 'undefined' || !/Android/i.test(navigator.userAgent)) return;
    const { pathname, hash } = window.location;
    if (!/^\/(s|c)\/[A-Za-z0-9_-]+$/.test(pathname) || hash.length < 2) return;
    this.store.openInAppLink.set(`app.samlist:/${pathname}${hash}`);
  }

  pushShareLinkSnapshot(note: Note): Promise<void> {
    return this.syncShareNote(note.id);
  }

  pullShareLinkByNoteId(noteId: string): Promise<void> {
    return this.syncShareNote(noteId);
  }

  private readonly shareSyncChains = new Map<string, Promise<void>>();

  /**
   * Syncs one share-linked list with its relay snapshot, serialized per list:
   * fetch -> compare with the device-local base (last synced version) -> pull / push / 3-way merge
   * -> versioned PUT (409 => fetch + merge again). Mirrors Android `NoteRepository.syncShareNote`.
   */
  private syncShareNote(noteId: string): Promise<void> {
    const prev = this.shareSyncChains.get(noteId) ?? Promise.resolve();
    const next = prev.catch(() => {}).then(() => this.syncShareNoteNow(noteId));
    this.shareSyncChains.set(noteId, next);
    void next
      .catch(() => {})
      .finally(() => {
        if (this.shareSyncChains.get(noteId) === next) this.shareSyncChains.delete(noteId);
      });
    return next;
  }

  /** What is remembered about a list's file goes by the file: a list made here gets another id at the first refresh */
  private fileOf(noteId: string): string {
    return this.store.notes().find((n) => n.id === noteId)?.driveFileId ?? noteId;
  }

  /** Versions this device put in the person's cloud that the link hasn't heard of yet (file -> version ids) */
  private readonly savedToCloud = new Map<string, string[]>();

  /**
   * Versions from the cloud that this device's changes started from (oldest first), for a link it hears of later: the
   * latest that link has had is what both sides have in common. Without one, removed items would come back.
   */
  private readonly startedFrom = new Map<string, ShareContent[]>();

  private startsOf(note: Note): ShareContent[] {
    const all = [...(this.startedFrom.get(note.driveFileId ?? note.id) ?? []), ...(note.cloudBase ? [sharedContent(note.cloudBase)] : [])];
    return all.filter((c, i) => i === 0 || !sameShareContent(c, all[i - 1])).slice(-20);
  }

  private lookedForLinkAt = 0;
  private lookForLinkTimer: ReturnType<typeof setTimeout> | null = null;

  /** Another of your devices may have just shared the list being changed here: look now, and once more after the last change */
  private lookForNewLink(): void {
    const wait = this.lookedForLinkAt + 10_000 - Date.now();
    if (wait > 0) {
      this.lookForLinkTimer ??= setTimeout(() => {
        this.lookForLinkTimer = null;
        this.lookForNewLink();
      }, wait);
      return;
    }
    this.lookedForLinkAt = Date.now();
    const known = () => Object.keys(this.store.ownedShareLinks()).length;
    const before = known();
    void this.syncShareLinkRecords().then(() => (known() > before ? this.syncAllShareLinks() : undefined));
  }

  async noteSavedToCloud(note: Note): Promise<void> {
    const file = note.driveFileId ?? note.id;
    if (note.driveFileId) this.uploadedFiles.set(note.id, note.driveFileId);
    if (note.cloudBase && !this.store.ownedShareLinks()[note.id]) this.startedFrom.set(file, this.startsOf(note));
    if (!this.store.ownedShareLinks()[note.id]) this.lookForNewLink();
    // Also without a link: another device may have made one that this one hears of later
    const id = await shareVersionId(sharedContent(note));
    this.savedToCloud.set(file, [...(this.savedToCloud.get(file) ?? []), id].slice(-20));
  }

  /**
   * The versions a new link starts with: the list as it is and what led up to it in the cloud. Another of your devices can
   * still have one of those, and would otherwise put back for everyone what was removed just before the list was shared.
   */
  private async versionsForNewLink(note: Note): Promise<string[]> {
    const now = await shareVersionId(sharedContent(note));
    const starts = await Promise.all(this.startsOf(note).map((c) => shareVersionId(c)));
    const before = new Set([...(this.formerVersions.get(this.fileOf(note.id)) ?? []), ...starts, ...(this.savedToCloud.get(this.fileOf(note.id)) ?? [])]);
    before.delete(now);
    return withVersions([], [...before, now]);
  }

  /** What a list's last link knew. Out of a shared collection and in again, a list has a new link, which has to know it too */
  private readonly formerVersions = new Map<string, string[]>();

  private rememberVersions(noteId: string): void {
    const versions = this.store.shareLinks.getBase(noteId)?.versions ?? [];
    if (versions.length > 0) this.formerVersions.set(this.fileOf(noteId), versions.map((v) => v.slice(v.indexOf(':') + 1)));
  }

  private forgetSavedToCloud(noteId: string, told: readonly string[]): void {
    const file = this.fileOf(noteId);
    this.savedToCloud.set(file, (this.savedToCloud.get(file) ?? []).filter((id) => !told.includes(id)));
  }

  private readonly goneItems = new GoneItems();

  noteChangedHere(before: Note, after: Note): void {
    if (before.rawMarkdown === after.rawMarkdown) return;
    this.goneItems.changed(this.inCloud(before), before.rawMarkdown, after.rawMarkdown, null);
    const roomId = this.liveRoom(before.id);
    if (!roomId) return;
    this.goneItems.changed(roomId, before.rawMarkdown, after.rawMarkdown, this.store.shareLinks.getBase(before.id, roomId)?.rawMarkdown);
  }

  /** Under which `goneItems` keeps what was removed from a list, whether or not it has a link */
  private inCloud(note: Note): string {
    return `cloud:${note.driveFileId ?? note.id}`;
  }

  /** What the link or the cloud has, without what was just removed here and it never had before (`common`) */
  withoutRemovedHere(note: Note, cloud: ShareContent, common: string | null): ShareContent {
    return { title: cloud.title, rawMarkdown: this.goneItems.without(this.inCloud(note), cloud.rawMarkdown, common, note.rawMarkdown) };
  }

  /** Pushes without an answer: they may have arrived all the same. `after`: the link's latest version then */
  private readonly unanswered = new Map<string, { sent: ShareContent; after: string | null }[]>();

  /** What the link last said, also while a sync is still working on it */
  private readonly linkVersions = new Map<string, string[]>();

  /**
   * The cloud's copy of an own list with a link. The link decides what is in the list, for everyone; the cloud's copy
   * may be older, or saved by another of your devices that hasn't told the link yet. So one the link knows is ignored.
   * Any other is left alone for a moment ('wait'), as the link mostly hears of it within seconds. After that it can only
   * add to what is here: something missing from it may just not have reached it.
   * When this device is the one behind, its own version mustn't go to the cloud either: the link brings it up to date first.
   * Returns what the list should be, or null when the cloud's copy is to be used as it is.
   */
  async withCloudCopy(noteId: string, cloud: ShareContent): Promise<ShareContent | 'wait' | null> {
    const owned = this.store.ownedShareLinks()[noteId];
    const before = this.store.notes().find((n) => n.id === noteId);
    if (!owned || !before || sameShareContent(sharedContent(before), sharedContent(cloud))) return null;
    const res = await this.store.shareLinks.fetchSnapshot(owned.roomId, owned.key);
    if (res.status === 'revoked') return null;
    if (res.status === 'ok') {
      const versions = withVersions(res.snapshot.versions ?? [], [await shareVersionId(sharedContent(res.snapshot))]);
      this.linkVersions.set(noteId, versions);
    }
    const versions = this.linkVersions.get(noteId) ?? this.store.shareLinks.getBase(noteId, owned.roomId)?.versions ?? [];
    const id = await shareVersionId(sharedContent(cloud));
    const known = hasVersion(versions, id, null);
    const mine = this.store.notes().find((n) => n.id === noteId);
    if (!mine) return null;
    const own = (raw: string) =>
      withOwnFlags(raw, mine.rawMarkdown, mine.cloudBase?.rawMarkdown ?? null, cloud.rawMarkdown, this.store.dirtyNoteIds.has(noteId));
    if (known) {
      this.unknownCopies.delete(noteId);
      const synced = this.store.shareLinks.getBase(noteId, owned.roomId)?.versions?.at(-1);
      if (!synced) {
        // This device has only just heard of the link, so what it has can be older than either: never over the cloud's copy
        if (!this.store.dirtyNoteIds.has(noteId)) return null;
        const here = sharedContent(mine);
        const hereId = await shareVersionId(here);
        const latest = (version: string) => versions.map((v) => v.slice(v.indexOf(':') + 1)).lastIndexOf(version);
        if (latest(hereId) > latest(id)) return { title: mine.title, rawMarkdown: own(mine.rawMarkdown) };
        // Unsaved, but an older version all the same: an earlier link brought it
        if (latest(hereId) >= 0) return { title: cloud.title, rawMarkdown: own(cloud.rawMarkdown) };
        if (mine.cloudBase) return null; // written here: merged from what it started from
        const both = mergeWithoutBase(here, sharedContent(cloud), true);
        return { title: both.title, rawMarkdown: own(both.rawMarkdown) };
      }
      if (res.status === 'ok' && versions.includes(synced) && hasVersion(versions, id, synced)) {
        this.syncAgainSoon(noteId, 0);
        this.checkCloudAgainSoon();
        return 'wait';
      }
      return { title: mine.title, rawMarkdown: own(mine.rawMarkdown) };
    }
    const first = this.unknownCopies.get(noteId);
    if (first?.id !== id) this.unknownCopies.set(noteId, { id, at: Date.now() });
    if (first?.id !== id || Date.now() - first.at < UNKNOWN_COPY_WAIT_MS) {
      this.checkCloudAgainSoon();
      return 'wait';
    }
    this.unknownCopies.delete(noteId);
    const both = mergeWithoutBase(sharedContent(mine), sharedContent(cloud), false);
    return { title: both.title, rawMarkdown: own(both.rawMarkdown) };
  }

  private readonly againTimers = new Map<string, ReturnType<typeof setTimeout>>();

  /** One at a time per list, however many syncs had to wait */
  private syncAgainSoon(noteId: string, ms: number): void {
    if (this.againTimers.has(noteId)) return;
    const timer = setTimeout(() => {
      this.againTimers.delete(noteId);
      void this.syncShareNote(noteId);
    }, ms);
    this.againTimers.set(noteId, timer);
  }

  /** Links that don't know (yet) what this device started from, and since when */
  private readonly waitingForStart = new Map<string, number>();

  /** Cloud copies the link hasn't heard of, and since when */
  private readonly unknownCopies = new Map<string, { id: string; at: number }>();

  private checkAgainTimer: ReturnType<typeof setTimeout> | null = null;

  checkCloudAgainSoon(): void {
    if (this.checkAgainTimer) return;
    this.checkAgainTimer = setTimeout(() => {
      this.checkAgainTimer = null;
      if (!this.store.syncing()) void this.store.refreshDrive();
      else this.checkCloudAgainSoon();
    }, 4000);
  }

  /** Lists from the cloud, those with a link as `withCloudCopy` says (and saved there when that isn't what it has) */
  async withCloudCopies(remote: Note[]): Promise<Note[]> {
    return Promise.all(
      remote.map(async (note) => {
        // By its file: a new list gets its cloud id with this very refresh (Dropbox), and its link is still known by the old one
        const mine = () => this.store.notes().find((n) => n.shareLinkRole !== 'joined' && Boolean(n.driveFileId) && n.driveFileId === note.driveFileId);
        const id = mine()?.id ?? note.id;
        if (note.canEdit === false || !this.store.ownedShareLinks()[id]) return note;
        const keep = await this.withCloudCopy(id, note);
        if (keep === 'wait') {
          // Not taken over: the checksum stays the old one, so it is looked at again
          const now = mine();
          return now ? { ...now, id: note.id, collectionId: note.collectionId } : note;
        }
        if (!keep || sameShareContent(sharedContent(keep), sharedContent(note))) return note;
        // In the list at once: it now has something to save, and the rest of this refresh keeps such a list as it is here
        const now = mine() ?? note;
        const cloudBase = note.driveMd5Checksum ? { title: note.title, rawMarkdown: note.rawMarkdown, checksum: note.driveMd5Checksum } : null;
        const next = { ...this.withContent(now, keep), driveMd5Checksum: note.driveMd5Checksum, cloudBase };
        this.store.notes.update((prev) => prev.map((n) => (n.id === now.id ? next : n)));
        this.store.markDirty(now.id);
        this.store.remoteUpdateVersion.update((v) => v + 1);
        return { ...next, id: note.id, collectionId: note.collectionId };
      })
    );
  }

  withContent(note: Note, content: ShareContent): Note {
    const parsed = parseMarkdown(content.rawMarkdown, note.type);
    return {
      ...note,
      title: content.title,
      rawMarkdown: content.rawMarkdown,
      parsed,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      isPinned: Boolean(parsed.isPinned),
      updatedAt: Date.now(),
    };
  }

  /** The link a list is shared through right now */
  private liveRoom(noteId: string): string | undefined {
    return (
      this.store.ownedShareLinks()[noteId]?.roomId ??
      this.store.joinedShareLinks().find((j) => j.noteId === noteId && !j.revoked)?.roomId
    );
  }

  private async syncShareNoteNow(noteId: string): Promise<void> {
    for (let attempt = 0; attempt < 4; attempt++) {
      const owned = this.store.ownedShareLinks()[noteId];
      const joined = this.store.joinedShareLinks().find((j) => j.noteId === noteId && !j.revoked);
      const roomId = owned?.roomId ?? joined?.roomId;
      const key = owned?.key ?? joined?.key;
      if (!roomId || !key) return;

      const res = await this.store.shareLinks.fetchSnapshot(roomId, key);
      // Stopped, left or replaced by another link while we fetched: whatever this link says no longer counts
      if (this.liveRoom(noteId) !== roomId) continue;
      if (res.status === 'revoked') {
        await this.handleShareRevoked(noteId, Boolean(owned));
        return;
      }
      if (res.status !== 'ok') return;
      // Compare and merge without personal flags (pinned/archived stay per person)
      const remote: ShareContent = sharedContent(res.snapshot);
      // A save by a version up to 1.10.0 drops the history: go on from what this device knew
      const history = res.snapshot.versions?.length ? res.snapshot.versions : this.store.shareLinks.getBase(noteId, roomId)?.versions;
      const versions = withVersions(history ?? [], [await shareVersionId(remote)]);
      this.linkVersions.set(noteId, versions);
      const known = res.snapshot.checkedBy ?? this.store.shareLinks.checkedBy()[noteId] ?? {};
      const marks = checkMarks(remote.rawMarkdown, remote.rawMarkdown, known, null);
      this.store.shareLinks.setCheckedBy(noteId, marks);

      const local = this.store.notes().find((n) => n.id === noteId);
      if (!local) {
        if (joined && this.liveRoom(noteId) === roomId) {
          this.store.notes.update((prev) => [this.buildJoinedNote(noteId, roomId, res.snapshot, res.updatedAt), ...prev]);
          this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, versions, ...remote });
          this.store.remoteUpdateVersion.update((v) => v + 1);
        }
        return;
      }
      const localContent: ShareContent = sharedContent(local);
      // Another of your devices may find one of these in the cloud, so the link has to know them
      const untold = (this.savedToCloud.get(this.fileOf(noteId)) ?? []).filter((id) => !hasVersion(versions, id, null));
      // From before this device knew the link, which has them already. Told again they would be the latest, and a list that
      // just got back to one of them (its last item removed) counts as old: the item came back
      if (!this.store.shareLinks.getBase(noteId, roomId)) this.forgetSavedToCloud(noteId, (this.savedToCloud.get(this.fileOf(noteId)) ?? []).filter((id) => hasVersion(versions, id, null)));
      if (sameShareContent(localContent, remote) && untold.length === 0) {
        this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, versions, ...remote });
        return;
      }

      for (const { sent, after } of this.unanswered.get(noteId) ?? []) {
        const id = await shareVersionId(sent);
        // Only since then: something added and removed again looks like an older version, which says nothing
        if (!hasVersion(versions, id, after)) continue;
        // It did arrive: what was in it is no longer new here, or what others remove from it would come back
        this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, versions: versionsUpTo(versions, id), ...sent });
        this.unanswered.delete(noteId);
      }
      const base = this.store.shareLinks.getBase(noteId, roomId);
      const since = base?.versions?.at(-1) ?? null;
      // What both sides have in common: the last version synced here, or what is here if the link has already been there
      // (it came from the cloud, or live from another device)
      const localId = await shareVersionId(localContent);
      const alreadyThere = hasVersion(versions, localId, since);
      if (alreadyThere) {
        // Remembered at once: this sync may have to wait, and what is here must not look added here after the next edit
        const upTo = versionsUpTo(versions, localId);
        this.store.shareLinks.saveBase(noteId, { roomId, version: base?.version ?? 0, versions: upTo, ...localContent });
      }
      // A link just heard of, and changes made here before that: they started from a version the link may have had
      let start: ShareContent | null = null;
      let isNewest = true;
      for (const s of base || alreadyThere ? [] : this.startsOf(local)) {
        const id = await shareVersionId(s);
        const isKnown = hasVersion(versions, id, null);
        // What this device saved itself only counts when the link has had it: no other device may know it
        if (!isKnown && this.savedToCloud.get(this.fileOf(noteId))?.includes(id)) continue;
        isNewest = isKnown;
        if (isNewest) start = s;
      }
      if (!isNewest && res.snapshot.versions?.length) {
        // The device that made the link tells it what it saved in the cloud with its next change. Going by an older one,
        // what came from there since would look added here
        const since = this.waitingForStart.get(roomId) ?? Date.now();
        this.waitingForStart.set(roomId, since);
        if (Date.now() - since < UNKNOWN_COPY_WAIT_MS) {
          this.syncAgainSoon(noteId, 2000);
          return;
        }
      }
      const common: ShareContent | null = alreadyThere ? localContent : base ? sharedContent(base) : start;
      const unremoved = this.goneItems.without(roomId, remote.rawMarkdown, common?.rawMarkdown ?? null, localContent.rawMarkdown);
      let theirs: ShareContent = { ...remote, rawMarkdown: unremoved };
      // The first time, also what was removed here before this device knew of the link
      if (!base) theirs = this.withoutRemovedHere(local, theirs, common?.rawMarkdown ?? null);
      let target: ShareContent;
      let needsPush: boolean;
      if (!common) {
        // No common ancestor (another of your devices made the link): keep what either side has
        target = mergeWithoutBase(localContent, theirs, local.updatedAt > res.updatedAt);
      } else {
        const baseContent = common;
        if (sameShareContent(localContent, baseContent)) {
          target = theirs;
        } else if (sameShareContent(theirs, baseContent)) {
          target = localContent;
        } else {
          target = mergeShareSnapshots(baseContent, localContent, theirs);
        }
      }
      needsPush = untold.length > 0 || !sameShareContent(target, remote);
      if (local.canEdit === false && needsPush) {
        target = remote; // view-only copy: never push
        needsPush = false;
      }

      if (!sameShareContent(target, localContent)) {
        // Never rewrite the list under the user's fingers: retry once they pause
        const userBusy =
          this.store.pendingDriveSaveTimers.has(noteId) ||
          this.shareOnlyTimers.has(noteId) ||
          (this.store.editingNoteId() === noteId && Date.now() - this.store.lastLocalSaveAt < 1500);
        if (userBusy) {
          this.syncAgainSoon(noteId, 2000);
          return;
        }
        const current = this.store.notes().find((n) => n.id === noteId);
        if (!current || !sameShareContent(sharedContent(current), localContent)) {
          continue; // edited while we fetched: start over with the fresh state
        }
        await this.applyShareContent(current, target, Boolean(owned));
      }
      if (!needsPush) {
        this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, versions, ...target });
        return;
      }

      // From here on the list has what the link said. If this push is refused or lost, the next round has to start from that:
      // with the older base, what someone removes meanwhile would look added here
      this.store.shareLinks.saveBase(noteId, { roomId, version: res.version, versions, ...remote });

      const saved = this.savedToCloud.get(this.fileOf(noteId)) ?? [];
      // Only what others can have seen: a state from between two syncs, say an empty list, made somebody else's same list look old
      const mine = [...saved, await shareVersionId(target)];
      const pushedVersions = withVersions(versions, mine);
      const checkedBy = checkMarks(target.rawMarkdown, remote.rawMarkdown, marks, this.store.shareLinks.myMark(this.myShareName('')));
      const pushed = await this.store.shareLinks.pushSnapshot(
        roomId,
        key,
        { ...target, updatedAt: Date.now(), updatedBy: this.myShareName('Guest'), versions: pushedVersions, checkedBy },
        res.version
      );
      if (this.liveRoom(noteId) !== roomId) continue;
      if (pushed.status === 'ok') {
        this.store.shareLinks.saveBase(noteId, { roomId, version: pushed.version, versions: pushedVersions, ...target });
        this.store.shareLinks.setCheckedBy(noteId, checkedBy);
        this.unanswered.delete(noteId);
        this.forgetSavedToCloud(noteId, saved);
        return;
      }
      if (pushed.status === 'conflict') continue; // someone saved in between: fetch + merge again
      if (pushed.status === 'revoked') await this.handleShareRevoked(noteId, Boolean(owned));
      else this.unanswered.set(noteId, [...(this.unanswered.get(noteId) ?? []), { sent: target, after: versions.at(-1) ?? null }].slice(-5));
      return; // retried on next sync
    }
  }

  private async applyShareContent(current: Note, target: ShareContent, isOwner: boolean): Promise<void> {
    // Shared content + this device's own pinned/archived choice
    const rawMarkdown = withPersonalFlagsFrom(target.rawMarkdown, current.rawMarkdown);
    const parsed = parseMarkdown(rawMarkdown, current.type);
    const updatedNote: Note = {
      ...current,
      title: target.title,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      rawMarkdown,
      parsed,
      shareLinkRevoked: false,
      updatedAt: Date.now(),
    };
    this.store.notes.update((prev) => prev.map((n) => (n.id === current.id ? updatedNote : n)));
    this.store.remoteUpdateVersion.update((v) => v + 1);
    // Owners keep the list in their own Google Drive / Dropbox: persist collaborators' edits there too
    const token = this.store.accessToken();
    if (isOwner && token) {
      // Deleted on another of your devices just now: saved again it would be back, for something you didn't write
      const file = current.driveFileId;
      if (file && !this.store.dirtyNoteIds.has(current.id) && !(await this.store.cloudApi().isStillThere(token, file).catch(() => true))) return;
      await this.store.pushSingleNoteToDrive(token, updatedNote, false);
    }
  }

  async handleShareRevoked(noteId: string, isOwner: boolean): Promise<void> {
    if (!isOwner && (await this.store.collectionLinks.explainsRevoke(noteId))) return;
    if (!isOwner) {
      this.markShareLinkRevoked(noteId); // keeps its base: tells what was not sent yet, should the list be here again
      return;
    }
    this.store.shareLinks.removeBase(noteId);
    // Owner side: the room expired (30-day TTL) or was revoked from another device
    const gone = this.store.ownedShareLinks()[noteId];
    if (gone) {
      this.store.shareLinks.addTombstone(gone.roomId);
      this.store.moves.saveStoppedRoom(noteId, gone.roomId);
    }
    this.scheduleShareRecordsSync();
    const nextMap = { ...this.store.ownedShareLinks() };
    delete nextMap[noteId];
    this.store.ownedShareLinks.set(nextMap);
    this.store.shareLinks.saveOwnedLinks(nextMap);
    this.store.notes.update((prev) =>
      prev.map((n) =>
        n.id === noteId
          ? {
              ...n,
              shareLinkRoomId: null,
              shareLinkRole: null,
              shareDirection: n.sharedWith.length > 0 ? 'shared_by_me' : 'personal',
            }
          : n
      )
    );
  }

  myShareName(fallback: string): string {
    return (
      this.store.driveUser()?.displayName?.trim() ||
      this.store.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
      fallback
    );
  }

  private buildJoinedNote(
    noteId: string,
    roomId: string,
    snapshot: { title: string; rawMarkdown: string; updatedBy: string },
    updatedAt: number
  ): Note {
    const rawMarkdown = withoutPersonalFlags(snapshot.rawMarkdown);
    const parsed = parseMarkdown(rawMarkdown);
    return {
      id: noteId,
      title: snapshot.title,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      collectionId: null,
      rawMarkdown,
      parsed,
      isPinned: false,
      canEdit: true,
      shareDirection: 'shared_with_me',
      ownerName: snapshot.updatedBy || 'Shared link',
      sharedWith: [],
      driveFileId: null,
      shareLinkRoomId: roomId,
      shareLinkRole: 'joined',
      shareLinkRevoked: false,
      updatedAt,
    };
  }

  /**
   * Drops joined copies that shouldn't exist: a room you own, or a revoked room you already
   * revoked/left yourself (cleans up duplicates created before owners were prevented from joining).
   */
  pruneJoinedShareLinks(): void {
    const ownedRooms = new Set(Object.values(this.store.ownedShareLinks()).map((l) => l.roomId));
    const tombstones = this.store.shareLinks.loadTombstones();
    const twins = new Set(
      this.store.joinedShareLinks()
        .filter((j) => ownedRooms.has(j.roomId) || (j.revoked && j.roomId in tombstones))
        .map((j) => j.roomId)
    );
    if (twins.size === 0) return;
    // Re-stamp tombstones for revoked twins so the cloud records file drops them too
    for (const roomId of twins) {
      if (!ownedRooms.has(roomId)) this.store.shareLinks.addTombstone(roomId);
    }
    this.removeJoinedTwins(twins);
    this.scheduleShareRecordsSync();
  }

  /**
   * Your own list came in here as a shared one first (the link was faster than your cloud), and that copy now makes way
   * for the real one: what was written in it and not sent yet goes along. Call before the copy goes; run the result after.
   */
  private takeOverUnsent(joined: JoinedShareLink[]): () => Promise<void> {
    const copies = joined.flatMap((j) => {
      const copy = this.store.notes().find((n) => n.id === j.noteId);
      const base = this.store.shareLinks.getBase(j.noteId, j.roomId);
      return copy && base && !sameShareContent(sharedContent(copy), sharedContent(base)) ? [{ roomId: j.roomId, copy, base }] : [];
    });
    return async () => {
      for (const { roomId, copy, base } of copies) {
        const own = () => this.store.notes().find((n) => n.id === Object.values(this.store.ownedShareLinks()).find((l) => l.roomId === roomId)?.noteId);
        const id = own() && (await shareVersionId(sharedContent(own()!)));
        const note = own();
        if (!note || !id) {
          this.leftUnsent.push({ roomId, copy: sharedContent(copy), base: sharedContent(base), at: Date.now() });
          continue;
        }
        const mine = sharedContent(note);
        const written = sharedContent(copy);
        // The link is ahead of your cloud, so an older version of the list says nothing new
        const isOlder = sameShareContent(mine, sharedContent(base)) || hasVersion(base.versions ?? [], id, null);
        const both = isOlder ? written : mergeWithoutBase(written, mine, true);
        this.store.shareLinks.saveBase(note.id, base);
        if (sameShareContent(both, mine)) continue;
        this.store.saveNote(this.withContent(note, { title: both.title, rawMarkdown: withPersonalFlagsFrom(both.rawMarkdown, note.rawMarkdown) }), true);
        this.store.remoteUpdateVersion.update((v) => v + 1);
      }
      this.putUnsentBack();
    };
  }

  /** Written in a shared copy that is gone since its link was stopped or replaced, and not sent by then */
  private leftUnsent: { roomId: string; copy: ShareContent; base: ShareContent; at: number }[] = [];
  /** What the shared collections say about their lists' links, also ones stopped since: the cloud file, and the next link */
  private readonly fileOfRoom = new Map<string, string>();
  private readonly nextRoom = new Map<string, string>();

  rememberRooms(entries: { roomId: string; fileId: string | null; replaces?: string }[]): void {
    for (const e of entries) {
      if (e.fileId) this.fileOfRoom.set(e.roomId, e.fileId);
      if (e.replaces) this.nextRoom.set(e.replaces, e.roomId);
    }
  }

  /** The same list is often here again under another link, or from your own cloud: what was not sent then goes into it */
  putUnsentBack(): void {
    this.leftUnsent = this.leftUnsent.filter((left) => {
      if (Date.now() - left.at > KEEP_UNSENT_MS) return false;
      const file = this.fileOfRoom.get(left.roomId);
      const note = this.store.notes().find((n) => {
        if (n.canEdit === false || n.shareLinkRevoked) return false;
        if (n.shareLinkRole !== 'joined' && file && n.driveFileId === file) return true;
        const room = n.shareLinkRoomId;
        return Boolean(room) && room !== left.roomId && (this.nextRoom.get(left.roomId) === room || (Boolean(file) && this.fileOfRoom.get(room!) === file));
      });
      if (!note) return true;
      // Only what was changed in the copy: the list itself may have moved on
      const mine = sharedContent(note);
      const both = mergeShareSnapshots(left.base, left.copy, mine);
      if (!sameShareContent(both, mine)) {
        this.store.saveNote(this.withContent(note, { title: both.title, rawMarkdown: withPersonalFlagsFrom(both.rawMarkdown, note.rawMarkdown) }), true);
        this.store.remoteUpdateVersion.update((v) => v + 1);
      }
      return false;
    });
  }

  private removeJoinedTwins(roomIds: Set<string>): void {
    const drop = this.store.joinedShareLinks().filter((j) => roomIds.has(j.roomId));
    if (drop.length === 0) return;
    const takeOver = this.takeOverUnsent(drop);
    const dropIds = new Set(drop.map((j) => j.noteId));
    for (const id of dropIds) this.store.shareLinks.removeBase(id);
    const nextJoined = this.store.joinedShareLinks().filter((j) => !roomIds.has(j.roomId));
    this.store.joinedShareLinks.set(nextJoined);
    this.store.shareLinks.saveJoinedLinks(nextJoined);
    this.store.notes.update((prev) => prev.filter((n) => !dropIds.has(n.id)));
    if (this.store.editingNoteId() && dropIds.has(this.store.editingNoteId()!)) {
      this.store.editingNoteId.set(null);
      this.store.shareLinks.unwatchShareRoom();
    }
    void takeOver();
  }

  // ---- Share-link records synced across this user's devices via their own cloud -------------

  private shareRecordsTimer: ReturnType<typeof setTimeout> | null = null;

  private shareRecordsChain: Promise<void> = Promise.resolve();

  scheduleShareRecordsSync(): void {
    if (!this.store.accessToken()) return;
    if (this.shareRecordsTimer) clearTimeout(this.shareRecordsTimer);
    this.shareRecordsTimer = setTimeout(() => {
      this.shareRecordsTimer = null;
      void this.syncShareLinkRecords();
    }, 1500);
  }

  /** Merges this device's link records with `/Samlist/.samlist-share-links.json` (read-merge-apply-write). */
  syncShareLinkRecords(): Promise<void> {
    const run = this.shareRecordsChain
      .catch(() => {})
      .then(() => this.syncShareLinkRecordsNow())
      .then(() => this.store.collectionLinks.syncRecords().catch(() => {}));
    this.shareRecordsChain = run;
    return run;
  }

  private async syncShareLinkRecordsNow(): Promise<void> {
    const token = this.store.accessToken();
    if (!token || !this.store.isOnline()) return;
    const api = this.store.cloudApi();
    let remoteRaw: string | null;
    try {
      remoteRaw = await api.readSidecarFile(token, SHARE_LINK_RECORDS_FILE);
    } catch {
      return; // offline / transient: next refresh retries
    }
    const remote = parseRecordSet(remoteRaw);
    this.cloudRecords = { account: this.store.accountKey(), rooms: new Set(remote.owned.map((o) => o.roomId)) };
    const handled = new Set<string>();
    let merged: ShareLinkRecordSet;
    for (;;) {
      const result = dropDuplicateOwned(mergeRecordSets(this.localShareRecordSet(), remote));
      merged = result.set;
      const dropped = result.dropped.filter((o) => !handled.has(o.roomId));
      if (dropped.length === 0) break;
      for (const gone of dropped) {
        handled.add(gone.roomId);
        const note = this.store.notes().find((n) => n.driveFileId === gone.driveFileId);
        if (note) {
          this.store.moves.saveReplacedRoom(note.id, gone.roomId);
          if (!(await this.rescueFromLink(note.id, gone.roomId, gone.key).catch(() => false))) this.lookAgainAt(note, gone.roomId, gone.key, null);
        }
        this.store.shareLinks.queueRevoke(gone.roomId, gone.ownerToken);
      }
      // That took a moment: once more, or a link made here meanwhile isn't in it and gets lost
    }
    this.applyShareRecordSet(merged);
    this.putUnsentBack();
    if (handled.size > 0) this.store.collectionLinks.scheduleSync();
    const out = serializeRecordSet(merged);
    if (out !== serializeRecordSet(remote) || remoteRaw === null) {
      if (merged.owned.length === 0 && merged.joined.length === 0 && Object.keys(merged.removed).length === 0 && remoteRaw === null) {
        return; // nothing to store: don't create an empty file
      }
      await api.writeSidecarFile(token, SHARE_LINK_RECORDS_FILE, out).catch(() => {});
    }
  }

  /** You copied or sent this list's own link: from now on it doesn't stop with the collection the list is in */
  linkPassedOn(noteId: string): void {
    const links = this.store.ownedShareLinks();
    if (!links[noteId] || links[noteId].direct) return;
    const next = { ...links, [noteId]: { ...links[noteId], direct: true } };
    this.store.ownedShareLinks.set(next);
    this.store.shareLinks.saveOwnedLinks(next);
    this.scheduleShareRecordsSync();
  }

  private localShareRecordSet(): ShareLinkRecordSet {
    const notesById = new Map(this.store.notes().map((n) => [n.id, n]));
    return {
      v: 1,
      // Only lists of the currently connected account (never leak another account's links into this cloud)
      owned: Object.values(this.store.ownedShareLinks()).flatMap((l) => {
        const note = notesById.get(l.noteId) ?? this.noteNow(l.noteId, l.driveFileId);
        if (!note) return [];
        // The list got a new cloud file (e.g. a delete that was undone): tell the other devices
        const movedFile = Boolean(note.driveFileId && l.driveFileId && note.driveFileId !== l.driveFileId);
        return [{
          roomId: l.roomId,
          key: l.key,
          ownerToken: l.ownerToken,
          driveFileId: note.driveFileId ?? l.driveFileId ?? null,
          noteId: l.noteId,
          changedAt: movedFile ? Date.now() : (l.changedAt ?? l.updatedAt),
          ...(l.direct ? { direct: true } : {}),
        }];
      }),
      joined: this.store.joinedShareLinks().map((j) => ({
        roomId: j.roomId,
        key: j.key,
        revoked: Boolean(j.revoked),
        changedAt: j.changedAt ?? j.updatedAt,
        ...(j.direct === undefined ? {} : { direct: j.direct }),
      })),
      removed: this.store.shareLinks.loadTombstones(),
    };
  }

  private applyShareRecordSet(merged: ShareLinkRecordSet): void {
    this.store.shareLinks.saveTombstones(merged.removed);
    const notes = this.store.notes();

    // Owned: resolve each record to the local note (by cloud file id first; local ids differ per device)
    const prevOwned = this.store.ownedShareLinks();
    const nextOwned: Record<string, OwnedShareLink> = {};
    for (const rec of merged.owned) {
      const note =
        (rec.driveFileId ? notes.find((n) => n.driveFileId === rec.driveFileId) : undefined) ??
        notes.find((n) => n.id === rec.noteId);
      if (!note || note.shareLinkRole === 'joined') continue; // not loaded here: stays in the cloud file
      const existing = prevOwned[note.id];
      if (existing && existing.roomId === rec.roomId) {
        nextOwned[note.id] = { ...existing, ownerToken: existing.ownerToken || rec.ownerToken, driveFileId: rec.driveFileId ?? existing.driveFileId ?? null, changedAt: rec.changedAt, ...(rec.direct ? { direct: true } : {}) };
        continue;
      }
      if (nextOwned[note.id] && (nextOwned[note.id].changedAt ?? 0) >= rec.changedAt) continue;
      nextOwned[note.id] = {
        noteId: note.id,
        roomId: rec.roomId,
        key: rec.key,
        ownerToken: rec.ownerToken,
        version: 0,
        updatedAt: rec.changedAt,
        changedAt: rec.changedAt,
        driveFileId: rec.driveFileId,
        ...(rec.direct ? { direct: true } : {}),
      };
    }
    // Keep local links whose note isn't resolvable yet (e.g. created offline, not uploaded) unless tombstoned
    for (const [id, l] of Object.entries(prevOwned)) {
      if (nextOwned[id] || Object.values(nextOwned).some((o) => o.roomId === l.roomId)) continue;
      const tomb = merged.removed[l.roomId];
      if (tomb !== undefined && tomb >= (l.changedAt ?? l.updatedAt)) {
        // Stopped by another of your devices, which may not have had what it takes to stop it everywhere
        this.store.shareLinks.queueRevoke(l.roomId, l.ownerToken);
        this.store.moves.saveStoppedRoom(id, l.roomId);
        continue;
      }
      if (!notes.some((n) => n.id === id)) nextOwned[id] = l;
    }

    // Joined: noteId is always slink_<roomId>
    const prevJoined = new Map(this.store.joinedShareLinks().map((j) => [j.roomId, j]));
    // Your own list that is only here as a shared one so far: that copy stays until the real one has come in from your
    // cloud, or what is written in it meanwhile has nowhere to go
    const ownedHere = new Set(Object.values(nextOwned).map((l) => l.roomId));
    const notHereYet = new Set(merged.owned.map((r) => r.roomId).filter((r) => !ownedHere.has(r)));
    const waiting = this.store.joinedShareLinks().filter((j) => notHereYet.has(j.roomId) && !j.revoked);
    const nextJoined: JoinedShareLink[] = merged.joined.map((rec) => {
      const existing = prevJoined.get(rec.roomId);
      return {
        noteId: existing?.noteId ?? `slink_${rec.roomId}`,
        roomId: rec.roomId,
        key: rec.key,
        version: existing?.version ?? 0,
        updatedAt: existing?.updatedAt ?? rec.changedAt,
        revoked: rec.revoked,
        changedAt: rec.changedAt,
        ...(rec.direct === undefined ? {} : { direct: rec.direct }),
      };
    });
    nextJoined.push(...waiting.filter((j) => !nextJoined.some((n) => n.roomId === j.roomId)));

    const ownedChanged = JSON.stringify(prevOwned) !== JSON.stringify(nextOwned);
    const joinedChanged = JSON.stringify(this.store.joinedShareLinks()) !== JSON.stringify(nextJoined);
    if (!ownedChanged && !joinedChanged) return;

    const droppedJoinedIds = new Set(
      this.store.joinedShareLinks().filter((j) => !nextJoined.some((n) => n.roomId === j.roomId)).map((j) => j.noteId)
    );
    const takeOver = this.takeOverUnsent(this.store.joinedShareLinks().filter((j) => droppedJoinedIds.has(j.noteId)));
    for (const id of droppedJoinedIds) this.store.shareLinks.removeBase(id);
    for (const [id, l] of Object.entries(prevOwned)) {
      if (nextOwned[id]?.roomId === l.roomId) continue;
      this.rememberVersions(id);
      this.store.shareLinks.removeBase(id);
    }

    this.store.ownedShareLinks.set(nextOwned);
    this.store.shareLinks.saveOwnedLinks(nextOwned);
    this.store.joinedShareLinks.set(nextJoined);
    this.store.shareLinks.saveJoinedLinks(nextJoined);
    const revokedJoined = new Set(nextJoined.filter((j) => j.revoked).map((j) => j.noteId));
    this.store.notes.update((prev) =>
      prev
        .filter((n) => !droppedJoinedIds.has(n.id))
        .map((n) => {
          if (revokedJoined.has(n.id)) return { ...n, canEdit: false, shareLinkRevoked: true };
          if (n.shareLinkRole === 'joined') return n;
          const link = nextOwned[n.id];
          if (link) {
            return {
              ...n,
              shareLinkRoomId: link.roomId,
              shareLinkRole: 'owner' as const,
              shareDirection: n.shareDirection === 'personal' ? ('shared_by_me' as const) : n.shareDirection,
            };
          }
          if (n.shareLinkRole === 'owner') {
            return {
              ...n,
              shareLinkRoomId: null,
              shareLinkRole: null,
              shareDirection: n.sharedWith.length > 0 ? ('shared_by_me' as const) : ('personal' as const),
            };
          }
          return n;
        })
    );
    if (this.store.editingNoteId() && droppedJoinedIds.has(this.store.editingNoteId()!)) {
      this.store.editingNoteId.set(null);
    }
    this.store.remoteUpdateVersion.update((v) => v + 1);
    void takeOver();
  }

  async syncAllShareLinks(): Promise<void> {
    if (!this.store.isOnline()) return;
    // Shared collections first: they join lists added by others and share lists added here
    await this.store.collectionLinks.syncAll().catch(() => {});
    await this.store.shareLinks.flushRevokes();
    await this.revokeOrphanedOwnedLinks();
    const ownedIds = Object.keys(this.store.ownedShareLinks());
    const waiting = [...ownedIds, ...this.store.joinedShareLinks().filter((j) => !j.revoked).map((j) => j.noteId)];
    // A few at a time, so what others changed shows soon also with many shared lists (each list still has its own queue)
    const next = async (): Promise<void> => {
      for (let id = waiting.shift(); id; id = waiting.shift()) await this.pullShareLinkByNoteId(id).catch(() => {});
    };
    await Promise.all([next(), next(), next(), next()]);
  }

  /**
   * Revokes share links of lists that no longer exist (deleted here, on another device or straight in the
   * cloud), so guests see "owner stopped sharing" instead of a live list nobody owns.
   * That a list isn't here is no proof: another tab or device may just have made it, and this tab only heard of its
   * link so far. It has to have been deleted in this browser, or its file has to be gone from this account's cloud.
   */
  async revokeOrphanedOwnedLinks(): Promise<void> {
    const pendingUndo = this.store.deletedNoteUndo()?.id;
    const present = new Set(this.store.notes().map((n) => n.id));
    const presentFiles = new Set(this.store.notes().map((n) => n.driveFileId).filter(Boolean));
    // Missing by id AND by cloud file id: a list that only changed id is not deleted
    const orphans = Object.values(this.store.ownedShareLinks()).filter(
      (l) =>
        !present.has(l.noteId) &&
        !(l.driveFileId && presentFiles.has(l.driveFileId)) &&
        !(l.driveFileId && this.store.unreadableFileIds.has(l.driveFileId)) &&
        l.noteId !== pendingUndo
    );
    if (orphans.length === 0) return;
    const deleted = this.store.deletedLists();
    for (const link of orphans) {
      const at = deleted[link.noteId];
      const deletedHere = at !== undefined && (this.store.justDeletedId === link.noteId || Date.now() - at >= UNDO_DELETE_MS);
      if (!deletedHere) {
        if (at !== undefined || !link.driveFileId || !this.inCloudRecords(link.roomId)) continue;
        if (!(await this.store.isGoneFromCloud(link.driveFileId))) continue;
        if (this.store.notes().some((n) => n.id === link.noteId || n.driveFileId === link.driveFileId)) continue;
      }
      const ok = await this.store.shareLinks.revokeShareRoom(link.roomId, link.ownerToken);
      if (!ok && this.store.isOnline()) {
        // Room already gone (expired) counts as revoked; a network error is retried next time
        const res = await this.store.shareLinks.fetchSnapshot(link.roomId, link.key).catch(() => null);
        if (res?.status !== 'revoked') continue;
      }
      this.store.shareLinks.removeBase(link.noteId);
      this.store.shareLinks.addTombstone(link.roomId);
      const nextMap = { ...this.store.ownedShareLinks() };
      delete nextMap[link.noteId];
      this.store.ownedShareLinks.set(nextMap);
      this.store.shareLinks.saveOwnedLinks(nextMap);
      this.store.rememberDeleted(link.noteId, false);
      this.scheduleShareRecordsSync();
      this.store.collectionLinks.scheduleSync(); // a shared collection it was in stops listing it
    }
  }

  /** The links in the connected account's own records file, and whose account that is */
  private cloudRecords: { account: string; rooms: Set<string> } = { account: '', rooms: new Set() };

  /** Links of another account (kept in this browser) say nothing about files in this one */
  private inCloudRecords(roomId: string): boolean {
    return this.cloudRecords.account === this.store.accountKey() && this.cloudRecords.rooms.has(roomId);
  }

  /**
   * Your list's link was made by another of your devices, which only got to put it in the shared collection's index:
   * use that one. Its owner token (needed to stop it) comes with that device's records, if it ever gets to send them.
   */
  adoptLink(note: Note, entry: { roomId: string; key: string; addedAt: number }): void {
    this.store.shareLinks.removeBase(note.id);
    const next = {
      ...this.store.ownedShareLinks(),
      [note.id]: {
        noteId: note.id, roomId: entry.roomId, key: entry.key, ownerToken: '', version: 0,
        updatedAt: entry.addedAt, changedAt: entry.addedAt, driveFileId: note.driveFileId,
      },
    };
    this.store.ownedShareLinks.set(next);
    this.store.shareLinks.saveOwnedLinks(next);
    this.removeJoinedTwins(new Set([entry.roomId]));
    this.store.notes.update((prev) =>
      prev.map((n) =>
        n.id === note.id
          ? { ...n, shareLinkRoomId: entry.roomId, shareLinkRole: 'owner', shareDirection: n.shareDirection === 'personal' ? 'shared_by_me' : n.shareDirection }
          : n
      )
    );
  }

  /**
   * One list got two links, and this one goes: what people wrote through it is taken along first. False when that
   * couldn't be checked now.
   */
  async rescueFromLink(noteId: string, roomId: string, key: string): Promise<boolean> {
    const res = await this.store.shareLinks.fetchSnapshot(roomId, key);
    if (res.status === 'revoked') return true;
    const note = this.store.notes().find((n) => n.id === noteId);
    if (res.status !== 'ok' || !note) return false;
    const mine = sharedContent(note);
    const theirs = sharedContent(res.snapshot);
    // The link that stays has had just that: nothing was written through this one since, and what is gone stays gone
    const stays = this.store.ownedShareLinks()[noteId];
    let had = stays && stays.roomId !== roomId ? this.store.shareLinks.getBase(noteId, stays.roomId)?.versions : null;
    if (!had && stays && stays.roomId !== roomId) {
      // This device has only just heard of it
      const other = await this.store.shareLinks.fetchSnapshot(stays.roomId, stays.key);
      if (other.status === 'error') return false;
      if (other.status === 'ok') had = other.snapshot.versions;
      if (this.store.notes().find((n) => n.id === noteId) !== note) return false; // changed meanwhile: at the next sync
    }
    if (had && hasVersion(had, await shareVersionId(theirs), null)) {
      this.lookAgainAt(note, roomId, key, theirs);
      return true;
    }
    const base = this.store.shareLinks.getBase(noteId);
    const synced = base?.roomId === roomId ? base : null;
    const versions = res.snapshot.versions ?? [];
    let known = synced && sharedContent(synced);
    // What is here is just an older version of what that link has: nothing in it was added here
    if (hasVersion(versions, await shareVersionId(mine), synced?.versions?.at(-1) ?? null)) known = mine;
    if (!known) {
      // What was changed here started from, if that link has had it
      for (const s of this.startsOf(note)) if (hasVersion(versions, await shareVersionId(s), null)) known = s;
    }
    if (this.store.notes().find((n) => n.id === noteId) !== note) return false; // changed meanwhile: at the next sync
    this.lookAgainAt(note, roomId, key, theirs); // written after this, it still comes along
    const both = known ? mergeShareSnapshots(known, mine, theirs) : mergeWithoutBase(mine, theirs, true);
    if (sameShareContent(both, mine)) return true;
    this.store.saveNote(this.withContent(note, { title: both.title, rawMarkdown: withPersonalFlagsFrom(both.rawMarkdown, note.rawMarkdown) }), true);
    this.store.remoteUpdateVersion.update((v) => v + 1);
    return true;
  }

  markShareLinkRevoked(noteId: string): void {
    const nextJoined = this.store.joinedShareLinks().map((j) =>
      // Not a user change: keep changedAt so a later revoke/leave tombstone still wins
      j.noteId === noteId ? { ...j, revoked: true } : j
    );
    this.store.joinedShareLinks.set(nextJoined);
    this.store.shareLinks.saveJoinedLinks(nextJoined);
    this.store.notes.update((prev) =>
      prev.map((n) =>
        n.id === noteId ? { ...n, canEdit: false, shareLinkRevoked: true } : n
      )
    );
    this.store.collectionLinks.scheduleSync(); // a shared collection it is in should not keep listing it
    // Only the open list is watched: a stopped list elsewhere (e.g. in a shared collection) must not cut it off
    if (this.store.editingNoteId() === noteId) this.store.shareLinks.unwatchShareRoom();
  }
}
