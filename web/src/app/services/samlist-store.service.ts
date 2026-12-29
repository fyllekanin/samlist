import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { ENV } from '../config/env.generated';
import {
  CloudProvider,
  DriveUser,
  HomeTab,
  NOTE_CATEGORIES,
  NOTE_COLORS,
  Note,
  NoteCategory,
  NoteCollection,
  NoteColor,
  NoteType,
} from '../models/samlist.models';
import { formatGroceryItem, parseExistingGroceryItem, parseQuickGroceryInput } from '../utils/grocery.util';
import { formatShareableText, makeId, parseMarkdown, serializeMarkdown, splitPastedLines, withoutHeader } from '../utils/markdown.util';
import { beginPkceRedirect, consumePkceRedirectCallback, refreshPkceToken } from '../utils/oauth-pkce.util';
import { DriveApiService, DriveAuthExpiredError, DriveConflictError } from './drive-api.service';
import { RecentSaves } from '../utils/recent-saves.util';
import { notesSignal } from '../utils/row-ids.util';
import { StartedUpload, dropboxContentHash } from '../utils/content-hash.util';
import { DropboxApiService } from './dropbox-api.service';
import { I18nService } from './i18n.service';
import { IncomingLiveOp, LiveOp, LiveSyncService } from './live-sync.service';
import {
  JoinedShareLink,
  OwnedShareLink,
  ShareLinkService,
  buildShareLinkUrl,
  parseShareLinkUrl,
} from './share-link.service';
import {
  ShareContent,
  mergeShareSnapshots,
  mergeCloudCopies, mergeWithoutBase,
  sameShareContent,
  sharedContent,
  withPersonalFlagsFrom,
  withoutPersonalFlags,
} from '../utils/share-merge.util';
import {
  SHARE_LINK_RECORDS_FILE,
  ShareLinkRecordSet,
  mergeRecordSets,
  parseRecordSet,
  serializeRecordSet,
} from '../utils/share-link-records.util';
import { STORAGE_NOTES, STORAGE_LOCAL_MODE, STORAGE_COLLECTIONS, STORAGE_DRIVE_CACHE_NOTES, STORAGE_DRIVE_CACHE_COLLECTIONS, STORAGE_DIRTY_NOTES, STORAGE_PENDING_TRASH, STORAGE_DRIVE_SESSION, STORAGE_LAST_EMAIL, STORAGE_RECENT_SHARE_EMAILS, STORAGE_CLIENT_ID, STORAGE_API_KEY, STORAGE_DROPBOX_APP_KEY, STORAGE_DELETED_LISTS, STORAGE_STARTED_UPLOADS, UNDO_DELETE_MS, PersistedDriveSession, LiveRowConflict, LiveWhisper, CLOUD_REFRESH_MS, SHARE_LINKS_REFRESH_MS } from './store/store-shared';
import { CollectionLinksFeature } from './store/collection-links.feature';
import type { JoinedCollectionLinkRecord, OwnedCollectionLinkRecord } from '../utils/collection-links.util';
import { ShareLinksFeature } from './store/share-links.feature';
import { LiveCollabFeature } from './store/live-collab.feature';
import { EmailSharingFeature } from './store/email-sharing.feature';
import { NoteActionsFeature } from './store/note-actions.feature';
import { MoveListsFeature } from './store/move-lists.feature';
import { PendingCloudFeature } from './store/pending-cloud.feature';
export type { LiveRowConflict, LiveWhisper } from './store/store-shared';

/** Two saves closer than this were made without knowing of each other */
const SAVED_AT_ONCE_MS = 3000;
/** A file that is in the cloud but not in the lists here: how often the lists are fetched again for it at most */
const LOOK_AGAIN_MS = 60_000;

@Injectable({ providedIn: 'root' })
export class SamlistStoreService {
  private readonly drive = inject(DriveApiService);
  private readonly dropbox = inject(DropboxApiService);
  readonly i18n = inject(I18nService);
  readonly liveSync = inject(LiveSyncService);
  readonly shareLinks = inject(ShareLinkService);

  // Feature areas (logic lives there, state stays here)
  readonly links = new ShareLinksFeature(this);
  readonly collectionLinks = new CollectionLinksFeature(this);
  readonly live = new LiveCollabFeature(this);
  readonly emailSharing = new EmailSharingFeature(this);
  readonly noteActions = new NoteActionsFeature(this);
  readonly pendingCloud = new PendingCloudFeature(this);
  readonly moves = new MoveListsFeature(this);

  readonly ownedShareLinks = signal<Record<string, OwnedShareLink>>(this.shareLinks.loadOwnedLinks());
  readonly joinedShareLinks = signal<JoinedShareLink[]>(this.shareLinks.loadJoinedLinks());
  readonly shareLinkBusy = signal(false);
  readonly ownedCollectionLinks = signal<OwnedCollectionLinkRecord[]>(this.collectionLinks.loadOwned());
  readonly joinedCollectionLinks = signal<JoinedCollectionLinkRecord[]>(this.collectionLinks.loadJoined());
  /** A collection to open in the workspace (set when a collection link is opened) */
  /** A collection to show (by id, or by its cloud folder once a refresh has given it another id) */
  readonly openCollectionRequest = signal<{ id: string; folderId: string | null } | null>(null);
  /** "You joined …" for a collection link */
  readonly collectionJoinedNotice = signal<{ title: string; count: number } | null>(null);

  readonly activeProvider = signal<CloudProvider>('google_drive');
  private activeRefreshToken: string | null = null;

  readonly tab = signal<HomeTab>('all');
  readonly search = signal('');
  readonly notes = notesSignal(this.loadInitialNotes(), (id) => this.dirtyNoteIds.has(id));
  readonly collections = signal<NoteCollection[]>(this.loadInitialCollections());

  readonly accessToken = signal<string | null>(null);
  readonly driveUser = signal<DriveUser | null>(null);
  readonly syncing = signal(false);
  readonly syncError = signal<string | null>(null);
  readonly syncNotice = signal<string | null>(null);
  /** A share link opened in a phone's browser (often an app's built-in one, e.g. Messenger): offer the app instead */
  readonly openInAppLink = signal<string | null>(null);
  readonly isOnline = signal<boolean>(typeof navigator !== 'undefined' ? navigator.onLine : true);
  readonly importFlowRequested = signal(
    typeof window !== 'undefined' && new URLSearchParams(window.location.search).get('import') === '1'
  );
  readonly remoteUpdateVersion = signal(0);
  readonly liveUpdatedNoteId = signal<string | null>(null);
  readonly liveUpdatedBy = signal<string | null>(null);
  readonly liveRowConflict = signal<LiveRowConflict | null>(null);
  readonly liveWhisper = signal<LiveWhisper | null>(null);
  readonly peerDrafts = signal<Record<string, { name: string; text: string }>>({});
  readonly deletedNoteUndo = signal<Note | null>(null);
  readonly recentShareEmails = signal<string[]>(this.loadRecentShareEmails());

  readonly activeCollectionId = signal<string | null>(null);
  readonly editingNoteId = signal<string | null>(null);
  readonly sharingNoteId = signal<string | null>(null);
  readonly sharingCollectionId = signal<string | null>(null);

  readonly isConnected = computed(() => this.accessToken() !== null);
  /**
   * The cloud session ran out (Google gives a website one hour, without a way to renew it quietly) or could not be
   * renewed: lists stay here and edits queue up; a banner offers to reconnect the same account in one tap.
   */
  readonly reconnectNeeded = signal<CloudProvider | null>(null);
  private sessionExpiryTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly hasOpenedDriveSession = signal(false);
  /** Chose to use Samlist without a cloud: lists live in this browser (localStorage) until a cloud is connected. */
  readonly localMode = signal(localStorage.getItem(STORAGE_LOCAL_MODE) === '1');
  readonly showWorkspace = computed(
    () =>
      this.isConnected() ||
      this.hasOpenedDriveSession() ||
      this.localMode() ||
      this.joinedShareLinks().length > 0 ||
      this.joinedCollectionLinks().length > 0 || // opened a collection link: there may be no lists in it yet
      (!this.isConnected() && this.notes().length > 0)
  );

  startWithoutCloud(): void {
    localStorage.setItem(STORAGE_LOCAL_MODE, '1');
    this.localMode.set(true);
  }

  private isDriveDataLoaded = false;
  /** A list the UI should bring into view (e.g. just opened from a share link); consumed by the workspace. */
  readonly openNoteRequest = signal<string | null>(null);
  /** Title of a list just joined through a link, for a one-time confirmation. */
  readonly joinedNotice = signal<string | null>(null);
  /** True once this session has fetched the full list set from the cloud (not just the local cache). */
  cloudNotesFetched = false;
  lastLocalSaveAt = 0;
  private activeClientId = '';
  private editingIdleTimer: ReturnType<typeof setTimeout> | null = null;
  private undoToastTimer: ReturnType<typeof setTimeout> | null = null;
  readonly pendingDriveSaveTimers = new Map<string, ReturnType<typeof setTimeout>>();
  private readonly inFlightNoteCreates = new Map<string, Promise<string>>();
  private readonly inFlightColCreates = new Map<string, Promise<string>>();
  private readonly noteSaveQueues = new Map<string, Promise<void>>();
  private readonly fileTrashQueues = new Map<string, Promise<void>>();
  readonly noteRevisions = new Map<string, number>();
  readonly dirtyNoteIds = new Set<string>(this.loadDirtyNoteIds());
  /** Bumped whenever dirtyNoteIds / pendingSharePushIds change, so `unsyncedNoteIds` recomputes. */
  readonly pendingSyncVersion = signal(0);
  /**
   * Lists with edits that only exist on this device so far: not yet saved to the connected cloud, or (share-linked
   * lists) not yet pushed to the link. Shown as a "not synced yet" mark on cards and counted in the offline badge.
   */
  readonly unsyncedNoteIds = computed<ReadonlySet<string>>(() => {
    this.pendingSyncVersion();
    const connected = this.isConnected();
    const ids = new Set<string>();
    for (const note of this.notes()) {
      if (this.links.pendingSharePushIds.has(note.id)) ids.add(note.id);
      else if (connected && note.shareLinkRole !== 'joined' && this.dirtyNoteIds.has(note.id)) ids.add(note.id);
    }
    return ids;
  });
  private deletedNoteWasDirty = false;

  /** Suggestions minus people who already have access (directly, via the list's collection) and yourself. */
  shareSuggestionsExcluding(alreadyShared: string[]): string[] {
    const skip = new Set(alreadyShared.map((e) => e.trim().toLowerCase()));
    const me = this.driveUser()?.emailAddress?.trim().toLowerCase();
    if (me) skip.add(me);
    return this.suggestedShareEmails().filter((e) => !skip.has(e));
  }

  noteShareSuggestions(note: Note): string[] {
    const col = note.collectionId ? this.collections().find((c) => c.id === note.collectionId) : undefined;
    return this.shareSuggestionsExcluding([...note.sharedWith, ...(col?.sharedWith ?? [])]);
  }

  readonly suggestedShareEmails = computed(() => {
    const seen = new Set<string>();
    const out: string[] = [];
    const add = (email: string) => {
      const clean = email.trim().toLowerCase();
      if (clean && clean.includes('@') && !seen.has(clean)) {
        seen.add(clean);
        out.push(clean);
      }
    };
    for (const e of this.recentShareEmails()) add(e);
    for (const n of this.notes()) for (const e of n.sharedWith) add(e);
    for (const c of this.collections()) for (const e of c.sharedWith) add(e);
    return out;
  });

  readonly activeCollection = computed(() => {
    const id = this.activeCollectionId();
    return id ? (this.collections().find((c) => c.id === id) ?? null) : null;
  });

  readonly editingNote = computed(() => {
    const id = this.editingNoteId();
    return id ? (this.notes().find((n) => n.id === id) ?? null) : null;
  });

  readonly sharingNote = computed(() => {
    const id = this.sharingNoteId();
    return id ? (this.notes().find((n) => n.id === id) ?? null) : null;
  });

  readonly sharingCollection = computed(() => {
    const id = this.sharingCollectionId();
    return id ? (this.collections().find((c) => c.id === id) ?? null) : null;
  });

  readonly collectionNotes = computed(() => {
    const colId = this.activeCollectionId();
    if (!colId) return [];
    return this.notes()
      .filter((n) => n.collectionId === colId && !n.parsed.isArchived)
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt);
  });

  readonly archivedNotes = computed(() =>
    this.notes()
      .filter((n) => Boolean(n.parsed.isArchived))
      .sort((a, b) => b.updatedAt - a.updatedAt)
  );

  readonly totalCount = computed(() => {
    const cols = this.collections();
    const validColIds = new Set(cols.map((c) => c.id));
    const standalone = this.notes().filter(
      (n) => !n.parsed.isArchived && (!n.collectionId || !validColIds.has(n.collectionId))
    );
    return cols.length + standalone.length;
  });

  readonly sharedCount = computed(() => {
    const cols = this.collections();
    const validColIds = new Set(cols.map((c) => c.id));
    const standalone = this.notes().filter(
      (n) => !n.parsed.isArchived && (!n.collectionId || !validColIds.has(n.collectionId))
    );
    return (
      cols.filter((c) => c.shareDirection !== 'personal' || c.sharedWith.length > 0).length +
      standalone.filter((n) => n.shareDirection !== 'personal' || n.sharedWith.length > 0).length
    );
  });

  private readonly liveRoomKey = computed(() => {
    const token = this.accessToken();
    const note = this.editingNote();
    const user = this.driveUser();
    const isShared = Boolean(note && (note.shareDirection !== 'personal' || note.sharedWith.length > 0));
    if (!token || !note?.driveFileId || !isShared) return '';
    const displayName =
      user?.displayName?.trim() || user?.emailAddress?.split('@')[0]?.trim() || 'Partner';
    return `${note.driveFileId}|${displayName}`;
  });

  readonly visibleCollections = computed(() => {
    const q = this.search().trim().toLowerCase();
    const currentTab = this.tab();
    const allNotes = this.notes().filter((n) => !n.parsed.isArchived);
    return this.collections()
      .filter((c) => this.matchesTab(currentTab, c.shareDirection, c.sharedWith))
      .filter((c) => {
        if (!q) return true;
        const children = allNotes.filter((n) => n.collectionId === c.id);
        return c.title.toLowerCase().includes(q) || children.some((n) => this.matchesNoteQuery(n, q));
      })
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt);
  });

  readonly visibleStandaloneNotes = computed(() => {
    const q = this.search().trim().toLowerCase();
    const currentTab = this.tab();
    const validColIds = new Set(this.collections().map((c) => c.id));
    return this.notes()
      .filter((n) => (q ? true : !n.parsed.isArchived))
      .filter((n) => !n.collectionId || !validColIds.has(n.collectionId))
      .filter((n) => this.matchesTab(currentTab, n.shareDirection, n.sharedWith))
      .filter((n) => this.matchesNoteQuery(n, q))
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt);
  });

  otherActiveNotesFor(noteId: string): Note[] {
    return this.notes()
      .filter((n) => n.id !== noteId && !n.parsed.isArchived && n.canEdit !== false)
      .sort(
        (a, b) =>
          Number(b.category === 'grocery') - Number(a.category === 'grocery') ||
          Number(b.isPinned) - Number(a.isPinned) ||
          b.updatedAt - a.updatedAt
      );
  }

  constructor() {
    this.restoreSavedSession();
    void this.handleOAuthCallbackIfPresent();
    this.shareLinks.beforeStop = (roomId) => this.links.lookBeforeStop(roomId);
    this.links.pruneJoinedShareLinks();
    void this.links.handleIncomingShareLinkUrl();
    void this.links.syncAllShareLinks();

    // Opening a shared list fetches its latest version right away (the live room only reports later changes)
    effect(() => {
      const id = this.editingNoteId();
      if (!id) return;
      untracked(() => {
        const note = this.notes().find((n) => n.id === id);
        if (note?.shareLinkRoomId && !note.shareLinkRevoked && this.isOnline()) void this.links.pullShareLinkByNoteId(id);
      });
    });

    effect(() => {
      const openNote = this.editingNote();
      if (!openNote || !openNote.shareLinkRoomId || openNote.shareLinkRevoked) {
        this.shareLinks.unwatchShareRoom();
        return;
      }
      const roomId = openNote.shareLinkRoomId;
      const noteId = openNote.id;
      const myName =
        this.driveUser()?.displayName?.trim() ||
        this.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
        'Guest';
      this.shareLinks.watchShareRoom(
        roomId,
        myName,
        () => {
          void this.links.pullShareLinkByNoteId(noteId);
        },
        () => {
          // Only if this room is still the list's link (not one we just revoked or replaced ourselves)
          if (this.ownedShareLinks()[noteId]?.roomId === roomId) {
            void this.links.handleShareRevoked(noteId, true);
          } else if (this.joinedShareLinks().some((j) => j.noteId === noteId && j.roomId === roomId)) {
            void this.links.handleShareRevoked(noteId, false);
          }
        }
      );
    });

    if (typeof window !== 'undefined') {
      window.addEventListener('online', () => {
        this.isOnline.set(true);
        this.liveSync.triggerReconnectNow();
        if (this.accessToken()) {
          void this.flushAllDirtyNotes().then(() => this.refreshDrive());
        }
        this.shareLinks.reconnectShareRoomNow();
        void this.links.flushPendingSharePushes().then(() => this.links.syncAllShareLinks());
      });
      window.addEventListener('offline', () => {
        this.isOnline.set(false);
      });
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', () => {
          if (document.hidden) this.finishDelete();
          if (!document.hidden && this.isOnline()) {
            this.liveSync.triggerReconnectNow();
            this.shareLinks.reconnectShareRoomNow();
            // Pick up links shared / stopped from your other devices meanwhile
            if (this.accessToken()) void this.links.syncShareLinkRecords();
            // Lists shared by link that changed while you were away (not only the open one)
            void this.links.syncAllShareLinks();
            const openId = this.editingNoteId();
            if (openId && this.accessToken()) {
              void this.live.pullOpenNoteSilently(openId, null);
            }
          }
        });
      }
    }

    if (typeof window !== 'undefined') {
      window.addEventListener('storage', (e) => {
        // A cloud was connected or disconnected there: start over in the same state
        if (e.key === STORAGE_DRIVE_SESSION && !e.oldValue !== !e.newValue) location.reload();
        else this.followOtherTabs();
      });
      // A tab kept asleep in the background may have missed some
      window.addEventListener('pageshow', (e) => e.persisted && this.followOtherTabs());
      document.addEventListener('visibilitychange', () => !document.hidden && this.followOtherTabs());
    }

    effect(() => {
      try {
        if (this.isDriveDataLoaded) {
          localStorage.setItem(STORAGE_DRIVE_CACHE_NOTES, JSON.stringify(this.notes()));
          localStorage.setItem(STORAGE_DRIVE_CACHE_COLLECTIONS, JSON.stringify(this.collections()));
        } else if (!this.accessToken()) {
          this.saveInBrowser(this.notes(), this.collections());
        }
      } catch {
        // Only a copy of what is in the cloud: storage full or blocked doesn't lose anything
      }
    });

    this.liveSync.onRemoteUpdated((evt) => {
      const openNote = this.editingNote();
      if (openNote && openNote.driveFileId === evt.driveFileId) {
        void this.live.pullOpenNoteSilently(openNote.id, evt.by);
      }
    });

    this.liveSync.onIncomingOp((incoming) => {
      const openNote = this.editingNote();
      if (openNote && openNote.driveFileId === incoming.driveFileId) {
        this.live.applyIncomingLiveOp(openNote.id, incoming);
      }
    });

    // Reset row conflict, peer drafts, idle timer, stale non-nudge whisper & live badge when switching which note is open
    effect(() => {
      const openId = this.editingNoteId();
      if (this.editingIdleTimer) {
        clearTimeout(this.editingIdleTimer);
        this.editingIdleTimer = null;
      }
      this.liveRowConflict.set(null);
      this.peerDrafts.set({});
      const w = this.liveWhisper();
      if (w && !w.isNudge) {
        this.live.dismissLiveWhisper();
      }
      if (this.liveUpdatedNoteId() && this.liveUpdatedNoteId() !== openId) {
        this.liveUpdatedNoteId.set(null);
        this.liveUpdatedBy.set(null);
      }
    });

    // Connect ephemeral live presence WebSocket while editing a shared synced note
    // Depends ONLY on primitive liveRoomKey so typing never tears down the socket
    effect((onCleanup) => {
      const key = this.liveRoomKey();
      if (!key) {
        this.liveSync.disconnect();
        return;
      }
      const sep = key.indexOf('|');
      const driveFileId = key.slice(0, sep);
      const displayName = key.slice(sep + 1);
      void this.liveSync.connect(driveFileId, displayName);
      onCleanup(() => {
        this.liveSync.disconnect();
      });
    });

    effect(() => {
      const peers = this.liveSync.peers();
      const activeIds = new Set(peers.map((p) => p.id));
      const activeNames = new Set(peers.map((p) => p.name));
      this.peerDrafts.update((curr) => {
        const next: Record<string, { name: string; text: string }> = {};
        let changed = false;
        for (const [k, v] of Object.entries(curr)) {
          if (activeIds.has(k) || activeNames.has(v.name)) {
            next[k] = v;
          } else {
            changed = true;
          }
        }
        return changed ? next : curr;
      });
    });

    // Keep every share-linked list fresh while the tab is in view (the open one also gets live updates)
    if (typeof window !== 'undefined') {
      setInterval(() => {
        if (typeof document !== 'undefined' && document.hidden) return;
        if (!this.isOnline()) return;
        if (
          Object.keys(this.ownedShareLinks()).length === 0 &&
          !this.joinedShareLinks().some((j) => !j.revoked) &&
          !this.collectionLinks.hasLinks()
        ) {
          return;
        }
        void this.links.syncAllShareLinks();
      }, SHARE_LINKS_REFRESH_MS);

      // And the cloud, for what your other devices changed: a page left open would only see it when you come back to it
      setInterval(() => {
        if (document.hidden || this.syncing() || this.pendingDriveSaveTimers.size > 0) return;
        void this.refreshDrive(true);
      }, CLOUD_REFRESH_MS);
    }

    // Lightweight single-file fallback poll every 15s when WebSocket is disconnected
    effect((onCleanup) => {
      const token = this.accessToken();
      const openNoteId = this.editingNoteId();
      if (!token || !openNoteId) return;

      const intervalId = setInterval(() => {
        if (!this.liveSync.connected()) {
          void this.live.pullOpenNoteSilently(openNoteId, null);
        }
      }, 15_000);
      onCleanup(() => clearInterval(intervalId));
    });
  }

  /** Lists live only in this browser, and it refuses to keep them (storage full or blocked) */
  readonly browserStorageFull = signal(false);
  /** What this tab last wrote to (or read from) the browser's storage */
  private storedNotes: { raw: string | null; list: Note[] } = { raw: null, list: this.notes() };
  private storedCollections: { raw: string | null; list: NoteCollection[] } = { raw: null, list: this.collections() };

  private saveInBrowser(notes: Note[], collections: NoteCollection[]): void {
    try {
      const rawNotes = JSON.stringify(notes);
      localStorage.setItem(STORAGE_NOTES, rawNotes);
      this.storedNotes = { raw: rawNotes, list: notes };
      const rawCollections = JSON.stringify(collections);
      localStorage.setItem(STORAGE_COLLECTIONS, rawCollections);
      this.storedCollections = { raw: rawCollections, list: collections };
      this.browserStorageFull.set(false);
    } catch {
      this.browserStorageFull.set(true);
    }
  }

  /**
   * Samlist open in several tabs shares one storage, and each tab writes everything it knows. So what another tab saved
   * is taken over at once, or the next save here would erase it.
   */
  private followOtherTabs(): void {
    const changed = <T>(now: T, saved: T) => JSON.stringify(now) !== JSON.stringify(saved);
    const owned = this.shareLinks.loadOwnedLinks();
    if (changed(this.ownedShareLinks(), owned)) this.ownedShareLinks.set(owned);
    const joined = this.shareLinks.loadJoinedLinks();
    if (changed(this.joinedShareLinks(), joined)) this.joinedShareLinks.set(joined);
    const ownedCols = this.collectionLinks.loadOwned();
    if (changed(this.ownedCollectionLinks(), ownedCols)) this.ownedCollectionLinks.set(ownedCols);
    const joinedCols = this.collectionLinks.loadJoined();
    if (changed(this.joinedCollectionLinks(), joinedCols)) this.joinedCollectionLinks.set(joinedCols);
    this.shareLinks.reloadBases();

    // Connected: every tab gets its lists from the cloud
    if (this.isDriveDataLoaded || this.accessToken()) return;
    if (localStorage.getItem(STORAGE_LOCAL_MODE) === '1') this.localMode.set(true);
    const rawCollections = localStorage.getItem(STORAGE_COLLECTIONS);
    if (rawCollections !== this.storedCollections.raw) {
      const list = this.withUnsaved(this.loadInitialCollections(), this.collections(), this.storedCollections.list);
      this.storedCollections = { raw: rawCollections, list };
      this.collections.set(list);
    }
    const rawNotes = localStorage.getItem(STORAGE_NOTES);
    if (rawNotes !== this.storedNotes.raw) {
      const list = this.withUnsaved(this.loadInitialNotes(), this.notes(), this.storedNotes.list);
      this.storedNotes = { raw: rawNotes, list };
      this.notes.set(list);
      this.remoteUpdateVersion.update((v) => v + 1);
    }
  }

  /** The other tab's version, with what was changed here in the blink before it could be saved */
  private withUnsaved<T extends { id: string }>(theirs: T[], mine: T[], saved: T[]): T[] {
    const unsaved = new Map(mine.filter((x) => !saved.includes(x)).map((x) => [x.id, x]));
    const list = theirs.map((x) => {
      const here = unsaved.get(x.id);
      unsaved.delete(x.id);
      return here ?? x;
    });
    return [...unsaved.values(), ...list];
  }

  cloudApi(): DriveApiService | DropboxApiService {
    const p = this.activeProvider();
    if (p === 'dropbox') return this.dropbox;
    return this.drive;
  }

  providerDisplayName(provider: CloudProvider = this.activeProvider()): string {
    if (provider === 'dropbox') return 'Dropbox';
    return 'Google Drive';
  }

  /**
   * Lists made before connecting a cloud (kept in this browser) are moved into the newly connected cloud, so connecting
   * never hides them. Lists joined through a link stay link-only. A list that fails to upload stays in this browser and
   * is retried on the next connect.
   */
  private async migrateLocalLists(token: string): Promise<void> {
    let notes: Note[];
    let cols: NoteCollection[];
    try {
      const n = JSON.parse(localStorage.getItem(STORAGE_NOTES) ?? '[]') as unknown;
      const c = JSON.parse(localStorage.getItem(STORAGE_COLLECTIONS) ?? '[]') as unknown;
      if (!Array.isArray(n)) return;
      notes = n as Note[];
      cols = Array.isArray(c) ? (c as NoteCollection[]) : [];
    } catch {
      return;
    }
    const toUpload = notes.filter((n) => n.shareLinkRole !== 'joined' && !n.driveFileId);
    const colsToUpload = cols.filter((c) => !c.driveFolderId);
    if (toUpload.length === 0 && colsToUpload.length === 0) return;

    const api = this.cloudApi();
    const folderIds = new Map<string, string>();
    // After each one: closing the page halfway must not upload the first ones again next time
    const keepRest = () => {
      try {
        localStorage.setItem(STORAGE_NOTES, JSON.stringify(notes.filter((n) => !uploaded.has(n.id))));
        const stillUsed = new Set(notes.filter((n) => !uploaded.has(n.id)).map((n) => n.collectionId));
        const rest = cols.map((c) => (folderIds.has(c.id) ? { ...c, driveFolderId: folderIds.get(c.id)! } : c));
        localStorage.setItem(STORAGE_COLLECTIONS, JSON.stringify(rest.filter((c) => !c.driveFolderId || stillUsed.has(c.id))));
      } catch {
        // ignore
      }
    };
    const uploaded = new Set<string>();
    for (const c of cols) if (c.driveFolderId) folderIds.set(c.id, c.driveFolderId);
    for (const c of colsToUpload) {
      try {
        folderIds.set(c.id, await this.createCollectionFolder(token, c));
        keepRest();
      } catch {
        // stays local
      }
    }
    const owned = { ...this.ownedShareLinks() };
    let ownedChanged = false;
    for (const n of toUpload) {
      try {
        const folderId = n.collectionId ? folderIds.get(n.collectionId) ?? null : null;
        const saved = await this.createNoteFile(token, n, folderId);
        uploaded.add(n.id);
        keepRest();
        if (owned[n.id]) {
          // Lets the link follow the list to its cloud id (see rekeyOwnedLinks)
          owned[n.id] = { ...owned[n.id], driveFileId: saved.id };
          ownedChanged = true;
        }
      } catch {
        // stays local
      }
    }
    if (ownedChanged) {
      this.ownedShareLinks.set(owned);
      this.shareLinks.saveOwnedLinks(owned);
    }
    keepRest();
  }

  private async handleOAuthCallbackIfPresent(): Promise<void> {
    try {
      const cb = await consumePkceRedirectCallback();
      if (!cb) return;
      this.syncing.set(true);
      this.syncError.set(null);
      this.activeProvider.set(cb.provider);
      this.activeClientId = cb.clientId;
      this.activeRefreshToken = cb.tokens.refreshToken ?? null;
      const user = await this.cloudApi().fetchUser(cb.tokens.accessToken);
      // Read before saveSession overwrites it: reconnecting the same account keeps edits made meanwhile
      const lastEmail = localStorage.getItem(STORAGE_LAST_EMAIL)?.trim() || undefined;
      this.driveUser.set(user);
      this.hasOpenedDriveSession.set(true);
      this.accessToken.set(cb.tokens.accessToken);
      this.saveSession(cb.tokens.accessToken, cb.tokens.expiresIn, user, cb.clientId, cb.provider, cb.tokens.refreshToken);
      await this.loadAfterConnect(cb.tokens.accessToken, user, lastEmail);
    } catch (err) {
      this.handleDriveError(err, '');
    } finally {
      this.syncing.set(false);
    }
  }

  private restoreSavedSession(): void {
    try {
      const raw = localStorage.getItem(STORAGE_DRIVE_SESSION);
      if (!raw) return;
      const session = JSON.parse(raw) as PersistedDriveSession;
      const provider: CloudProvider = session.provider ?? 'google_drive';
      if (!session?.accessToken) {
        localStorage.removeItem(STORAGE_DRIVE_SESSION);
        return;
      }
      if (Date.now() >= session.expiresAt) {
        if (provider !== 'google_drive' && session.refreshToken && session.clientId) {
          this.activeProvider.set(provider);
          this.activeClientId = session.clientId;
          this.activeRefreshToken = session.refreshToken;
          this.driveUser.set(session.user ?? null);
          this.loadCachedDriveData();
          void this.refreshExpiredPkceSession(provider, session.clientId, session.refreshToken, session.user);
          return;
        }
        // Remember who was connected: show their lists and offer to reconnect instead of starting over
        this.activeProvider.set(provider);
        this.activeClientId = session.clientId || ENV.googleClientId.trim();
        this.driveUser.set(session.user ?? null);
        this.loadCachedDriveData();
        this.sessionLapsed(provider);
        return;
      }

      this.activeProvider.set(provider);
      this.activeClientId = session.clientId || ENV.googleClientId.trim();
      this.activeRefreshToken = session.refreshToken ?? null;
      this.driveUser.set(session.user ?? null);
      this.loadCachedDriveData();

      this.accessToken.set(session.accessToken);
      this.watchSessionExpiry(provider, session.expiresAt);
      void this.refreshDrive();
    } catch {
      localStorage.removeItem(STORAGE_DRIVE_SESSION);
    }
  }

  private loadCachedDriveData(): void {
    const cachedNotes = localStorage.getItem(STORAGE_DRIVE_CACHE_NOTES);
    const cachedCols = localStorage.getItem(STORAGE_DRIVE_CACHE_COLLECTIONS);
    if (cachedNotes) {
      const parsed = JSON.parse(cachedNotes) as unknown;
      if (Array.isArray(parsed)) this.notes.set(parsed as Note[]);
    }
    if (cachedCols) {
      const parsed = JSON.parse(cachedCols) as unknown;
      if (Array.isArray(parsed)) this.collections.set(parsed as NoteCollection[]);
    }
    this.isDriveDataLoaded = true;
    this.hasOpenedDriveSession.set(true);
  }

  private async refreshExpiredPkceSession(
    provider: Exclude<CloudProvider, 'google_drive'>,
    clientId: string,
    refreshToken: string,
    user: DriveUser | null
  ): Promise<void> {
    try {
      const tokens = await refreshPkceToken(provider, clientId, refreshToken);
      this.activeRefreshToken = tokens.refreshToken ?? refreshToken;
      this.accessToken.set(tokens.accessToken);
      this.saveSession(tokens.accessToken, tokens.expiresIn, user, clientId, provider, this.activeRefreshToken ?? undefined);
      await this.refreshDrive();
    } catch {
      // Offline, or the renewal was revoked: keep the lists and offer to reconnect
      this.sessionLapsed(provider);
    }
  }

  /** The session can't be used any more: keep everything here (edits queue up) and offer to reconnect */
  private sessionLapsed(provider: CloudProvider): void {
    if (this.sessionExpiryTimer) clearTimeout(this.sessionExpiryTimer);
    this.sessionExpiryTimer = null;
    this.accessToken.set(null);
    this.reconnectNeeded.set(provider);
  }

  /** Google sessions can't be renewed quietly: say so when the hour is up rather than at the next failed save */
  private watchSessionExpiry(provider: CloudProvider, expiresAt: number): void {
    if (this.sessionExpiryTimer) clearTimeout(this.sessionExpiryTimer);
    this.sessionExpiryTimer = null;
    if (provider !== 'google_drive') return;
    const token = this.accessToken();
    this.sessionExpiryTimer = setTimeout(() => {
      this.sessionExpiryTimer = null;
      if (this.accessToken() === token) this.sessionLapsed(provider);
    }, Math.max(0, expiresAt - Date.now()));
  }

  /** One tap from the banner: the same provider, the same account (Google is hinted with the last email) */
  reconnect(): Promise<void> {
    return this.reconnectNeeded() === 'dropbox' ? this.connectDropbox() : this.connectDrive();
  }

  private saveSession(
    accessToken: string,
    expiresInSec: number,
    user: DriveUser | null,
    clientId: string,
    provider: CloudProvider = this.activeProvider(),
    refreshToken?: string
  ): void {
    const expiresAt = Date.now() + Math.max(60, expiresInSec - 120) * 1000;
    const payload: PersistedDriveSession = {
      provider,
      accessToken,
      refreshToken: refreshToken ?? this.activeRefreshToken ?? undefined,
      expiresAt,
      user,
      clientId,
    };
    localStorage.setItem(STORAGE_DRIVE_SESSION, JSON.stringify(payload));
    this.reconnectNeeded.set(null);
    this.watchSessionExpiry(provider, expiresAt);
    if (user?.emailAddress) {
      localStorage.setItem(STORAGE_LAST_EMAIL, user.emailAddress);
    }
  }

  handleDriveError(err: unknown, fallback: string): void {
    const t = this.i18n.t();
    const provider = this.providerDisplayName();
    if (err instanceof DriveAuthExpiredError) {
      this.sessionLapsed(this.activeProvider());
      return;
    }
    const raw = err instanceof Error ? err.message : '';
    const lower = raw.toLowerCase();
    if (
      lower.includes('failed to fetch') ||
      lower.includes('load failed') ||
      lower.includes('networkerror') ||
      lower.includes('network request failed') ||
      (typeof navigator !== 'undefined' && !navigator.onLine)
    ) {
      this.syncError.set(t.cloudUnreachable(provider));
      return;
    }
    if (lower.includes('popup') || lower.includes('access_denied') || lower.includes('cancel')) {
      this.syncError.set(t.cloudSignInCancelled(provider));
      return;
    }
    if (raw.includes('HTTP 403')) {
      this.syncError.set(t.cloudNoPermission(provider));
      return;
    }
    if (raw.includes('HTTP 404')) {
      this.syncError.set(t.cloudItemNotFound(provider));
      return;
    }
    this.syncError.set(fallback || t.syncFailed);
  }

  notesForCollection(collectionId: string): Note[] {
    return this.notes().filter((n) => n.collectionId === collectionId && !n.parsed.isArchived);
  }

  async connectDropbox(): Promise<void> {
    this.syncError.set(null);
    let appKey = ENV.dropboxAppKey.trim() || localStorage.getItem(STORAGE_DROPBOX_APP_KEY)?.trim() || '';
    if (!appKey) {
      const entered = window.prompt('Enter your Dropbox App Key (see docs/CLOUD_PROVIDERS_SETUP.md):');
      if (!entered?.trim()) return;
      appKey = entered.trim();
      localStorage.setItem(STORAGE_DROPBOX_APP_KEY, appKey);
    }
    await beginPkceRedirect('dropbox', appKey);
  }

  async connectDrive(): Promise<void> {
    this.activeProvider.set('google_drive');
    this.syncError.set(null);
    let clientId = ENV.googleClientId.trim() || localStorage.getItem(STORAGE_CLIENT_ID)?.trim() || '';
    if (!clientId) {
      const entered = window.prompt(this.i18n.t().clientIdPrompt);
      if (!entered?.trim()) return;
      clientId = entered.trim();
      localStorage.setItem(STORAGE_CLIENT_ID, clientId);
    }

    this.activeClientId = clientId;
    const hintEmail = localStorage.getItem(STORAGE_LAST_EMAIL)?.trim() || undefined;
    try {
      this.syncing.set(true);
      this.syncNotice.set(null);
      const { accessToken: token, expiresIn } = await this.drive.requestAccessToken(clientId, hintEmail);
      const user = await this.drive.fetchUser(token);
      this.driveUser.set(user);
      this.hasOpenedDriveSession.set(true);
      this.accessToken.set(token);
      this.saveSession(token, expiresIn, user, clientId);

      await this.loadAfterConnect(token, user, hintEmail);
    } catch (err) {
      this.handleDriveError(err, 'Google Drive sign-in failed.');
    } finally {
      this.syncing.set(false);
    }
  }

  /**
   * After signing in (first time or again): pending edits made while disconnected are uploaded first when it is
   * the same account, then the cloud's lists are loaded with those edits kept.
   */
  private async loadAfterConnect(token: string, user: DriveUser | null, hintEmail: string | undefined): Promise<void> {
    // If reconnecting to the same account with pending offline edits, flush them first
    const sameAccount =
      !hintEmail ||
      !user?.emailAddress ||
      hintEmail.toLowerCase() === user.emailAddress.trim().toLowerCase();
    if (sameAccount && this.dirtyNoteIds.size > 0) {
      const cachedRaw = localStorage.getItem(STORAGE_DRIVE_CACHE_NOTES);
      if (cachedRaw && !this.notes().some((n) => this.dirtyNoteIds.has(n.id))) {
        try {
          const parsed = JSON.parse(cachedRaw) as unknown;
          if (Array.isArray(parsed)) this.notes.set(parsed as Note[]);
        } catch {
          // ignore
        }
      }
      await this.flushAllDirtyNotes();
    } else if (!sameAccount) {
      this.dirtyNoteIds.clear();
      this.pendingSyncVersion.update((v) => v + 1);
      localStorage.removeItem(STORAGE_DIRTY_NOTES);
    }

    if (!sameAccount) {
      this.setPendingTrash([]);
      this.pendingCloud.clear();
    }
    await this.pendingCloud.flush(token);
    await this.flushPendingTrash(token);
    await this.migrateLocalLists(token);
    const remote = await this.fetchCloudData(token, user?.emailAddress);
    const mergedNotes = remote.notes;
    this.isDriveDataLoaded = true;
    this.cloudNotesFetched = true;
    const colsBefore = this.collections();
    this.collections.set(this.collectionLinks.annotate(this.mergeCollections(remote.collections)));
    this.notes.set(this.followCollectionIds(this.links.withShareLinkState(mergedNotes), colsBefore, remote.collections));
    this.tab.set('all');
    void this.links.syncShareLinkRecords().then(() => this.links.syncAllShareLinks());
  }

  /** Files that exist in the cloud but couldn't be read at the last refresh (never mistake them for deleted lists) */
  readonly unreadableFileIds = new Set<string>();

  /** Everything in the cloud, minus what was deleted here and still waits to be deleted there */
  private async fetchCloudData(token: string, email: string | undefined) {
    const before = new Map(this.notes().map((n) => [n.id, n]));
    const known = new Map<string, string>();
    for (const n of before.values()) if (n.driveFileId && n.shareLinkRole !== 'joined') known.set(n.driveFileId, n.rawMarkdown);
    const fetched = await this.cloudApi().fetchAllData(token, email, known);
    this.unreadableFileIds.clear();
    for (const id of fetched.unreadableFileIds) this.unreadableFileIds.add(id);
    const listed = new Set([...fetched.notes.map((n) => n.driveFileId), ...fetched.unreadableFileIds]);
    const missing = [...known.keys()].filter((id) => !listed.has(id) && !this.pendingTrash.has(id) && !this.trashedFileIds.has(id));
    for (let i = 0; i < missing.length; i += 6) {
      const batch = missing.slice(i, i + 6);
      const there = await Promise.all(batch.map((id) => this.cloudApi().isStillThere(token, id)));
      batch.forEach((id, j) => there[j] && this.unreadableFileIds.add(id));
    }
    const remote = await this.pendingCloud.applyTo(token, fetched);
    remote.notes = await this.links.withCloudCopies(remote.notes);
    if (this.dirtyNoteIds.size > 0) setTimeout(() => void this.flushAllDirtyNotes());
    const deletedHere = (id: string | null) => Boolean(id) && (this.pendingTrash.has(id!) || this.trashedFileIds.has(id!));
    return {
      collections: remote.collections.filter((c) => !deletedHere(c.driveFolderId)),
      notes: this.keepLocalVersions(remote.notes.filter((n) => !deletedHere(n.driveFileId)), before),
    };
  }

  /**
   * Cloud lists, with this device's version of those that have unsaved edits or an open conflict, couldn't be read, or
   * changed here since the download started (`before`): what was downloaded is then older than what is on screen, even
   * if the change has been saved meanwhile.
   */
  private keepLocalVersions(remote: Note[], before: ReadonlyMap<string, Note>): Note[] {
    const merged = [...remote];
    for (const mine of this.notes()) {
      if (mine.shareLinkRole === 'joined') continue; // never in this cloud
      const old = before.get(mine.id);
      const changedMeanwhile =
        !old ||
        old.rawMarkdown !== mine.rawMarkdown ||
        old.title !== mine.title ||
        old.collectionId !== mine.collectionId ||
        old.driveFileId !== mine.driveFileId ||
        old.driveMd5Checksum !== mine.driveMd5Checksum;
      const dirty = this.dirtyNoteIds.has(mine.id);
      const unreadable = Boolean(mine.driveFileId && this.unreadableFileIds.has(mine.driveFileId));
      if (!dirty && !mine.conflictRemoteMarkdown && !unreadable && !changedMeanwhile) {
        this.restoreOverwritten(merged, mine);
        continue;
      }

      const at = merged.findIndex((n) => n.id === mine.id || (Boolean(n.driveFileId) && n.driveFileId === mine.driveFileId));
      if (at === -1) {
        // Not in the cloud (any more): an open conflict alone doesn't bring a deleted list back
        if (dirty || unreadable || changedMeanwhile) merged.unshift(mine);
        continue;
      }
      // What was downloaded isn't used, so another change in it (a pin, say) would wait for the next look: do that soon
      if (!dirty && changedMeanwhile && merged[at].driveMd5Checksum !== mine.driveMd5Checksum) this.links.checkCloudAgainSoon();
      const id = merged[at].id;
      // Where the list is: the cloud knows, unless it was moved here since (moves still waiting are in `remote` already).
      // An edit made here must not undo a move made on another device
      const movedHere = !old || old.collectionId !== mine.collectionId || !mine.driveFileId;
      merged[at] = { ...mine, id, collectionId: movedHere ? mine.collectionId : merged[at].collectionId };
      if (id !== mine.id) {
        // A list made here has its cloud id from now on
        if (dirty) {
          this.clearDirty(mine.id);
          this.markDirty(id);
        }
        if (this.editingNoteId() === mine.id) this.editingNoteId.set(id);
      }
    }
    return merged;
  }

  private readonly recentSaves = new RecentSaves();

  /**
   * Google Drive can't refuse a save when the file has just changed, and on Dropbox app versions up to 1.8.0 don't ask
   * it to. So when another device saved right after this one, too soon to have seen it, what this device saved is put
   * back in, next to what the other one wrote.
   */
  private restoreOverwritten(merged: Note[], mine: Note): void {
    if (!mine.savedHereAt || !mine.driveFileId) return;
    const at = merged.findIndex((n) => n.driveFileId === mine.driveFileId);
    const theirs = merged[at];
    if (!theirs || theirs.canEdit === false || theirs.driveMd5Checksum === mine.driveMd5Checksum) {
      if (theirs) theirs.savedHereAt = mine.savedHereAt;
      return;
    }
    if (theirs.updatedAt - mine.savedHereAt > SAVED_AT_ONCE_MS) return;
    // Reloaded since: what exactly was changed here is not known any more
    const both = this.recentSaves.has(mine.driveFileId)
      ? sharedContent(this.recentSaves.putBack(mine.driveFileId, theirs))
      : mergeWithoutBase(sharedContent(mine), sharedContent(theirs), false);
    if (sameShareContent(both, sharedContent(theirs))) return;
    const rawMarkdown = withPersonalFlagsFrom(both.rawMarkdown, theirs.rawMarkdown);
    const parsed = parseMarkdown(rawMarkdown, theirs.type);
    const cloudBase = theirs.driveMd5Checksum ? { title: theirs.title, rawMarkdown: theirs.rawMarkdown, checksum: theirs.driveMd5Checksum } : null;
    merged[at] = { ...theirs, title: both.title, rawMarkdown, parsed, type: parsed.type, updatedAt: Date.now(), cloudBase };
    this.markDirty(theirs.id);
    setTimeout(() => void this.flushAllDirtyNotes());
  }

  /** Cloud collections, with what only this device knows about them (pinned; Dropbox folders have no color) */
  private mergeCollections(remote: NoteCollection[]): NoteCollection[] {
    const local = this.collections();
    return remote.map((rc) => {
      const mine = local.find((c) => c.id === rc.id || (Boolean(c.driveFolderId) && c.driveFolderId === rc.driveFolderId));
      if (!mine) return rc;
      return { ...rc, isPinned: mine.isPinned, color: this.activeProvider() === 'dropbox' ? mine.color : rc.color };
    });
  }

  private readonly pendingTrash = new Set<string>(this.loadPendingTrash());
  /** Files deleted in the cloud during this visit (an undo has to bring them back there) */
  readonly trashedFileIds = new Set<string>();

  private loadPendingTrash(): string[] {
    try {
      const parsed = JSON.parse(localStorage.getItem(STORAGE_PENDING_TRASH) ?? '[]') as unknown;
      return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : [];
    } catch {
      return [];
    }
  }

  private setPendingTrash(ids: Iterable<string>): void {
    const next = [...ids];
    this.pendingTrash.clear();
    for (const id of next) this.pendingTrash.add(id);
    try {
      localStorage.setItem(STORAGE_PENDING_TRASH, JSON.stringify(next));
    } catch {
      // ignore
    }
  }

  /** A list deleted moments ago whose cloud file stays until it can't be undone any more: undo then needs nothing back */
  private undoableFileId: string | null = null;

  /** The undo window is over (or cut short: another list deleted, tab hidden or closed) */
  private finishDelete(): void {
    const fileId = this.undoableFileId;
    this.undoableFileId = null;
    if (fileId) void this.trashInCloud(fileId);
  }

  /** Deletes a file or folder in the cloud; until that has worked it is remembered and retried at every refresh. */
  private async trashInCloud(fileId: string): Promise<void> {
    this.setPendingTrash([...this.pendingTrash, fileId]);
    const token = this.accessToken();
    if (!token) return;
    await this.trashOne(token, fileId);
  }

  private async trashOne(token: string, fileId: string): Promise<void> {
    const prev = this.fileTrashQueues.get(fileId) ?? Promise.resolve();
    const job = prev.then(async () => {
      if (!this.pendingTrash.has(fileId)) return; // undone meanwhile
      try {
        await this.cloudApi().trashItem(token, fileId);
        this.trashedFileIds.add(fileId);
        this.setPendingTrash([...this.pendingTrash].filter((id) => id !== fileId));
      } catch (err) {
        if (err instanceof DriveAuthExpiredError) this.handleDriveError(err, '');
      }
    });
    this.fileTrashQueues.set(fileId, job);
    await job;
  }

  private async flushPendingTrash(token: string): Promise<void> {
    for (const id of [...this.pendingTrash]) if (id !== this.undoableFileId) await this.trashOne(token, id);
  }

  /**
   * Whether something this tab doesn't have is really gone from the cloud. That it isn't here proves nothing: another
   * tab or device may just have made it. If it is there after all, the lists are fetched again to get it.
   */
  async isGoneFromCloud(fileId: string): Promise<boolean> {
    const token = this.accessToken();
    if (!token || !this.isOnline()) return false;
    if (this.pendingTrash.has(fileId) || this.trashedFileIds.has(fileId)) return true;
    let there = true;
    try {
      there = await this.cloudApi().isStillThere(token, fileId);
    } catch (err) {
      this.handleDriveError(err, '');
    }
    if (there && Date.now() - (this.lookedFor.get(fileId) ?? 0) > LOOK_AGAIN_MS && !this.syncing()) {
      this.lookedFor.set(fileId, Date.now());
      setTimeout(() => void this.refreshDrive());
    }
    return !there;
  }

  private readonly lookedFor = new Map<string, number>();

  /** The list whose undo window has just closed in this tab */
  justDeletedId: string | null = null;

  /** Which account's lists these are */
  accountKey(): string {
    return `${this.activeProvider()}:${this.driveUser()?.emailAddress?.trim().toLowerCase() ?? ''}`;
  }

  /** Deleted here, also in another tab or an earlier visit */
  isDeletedHere(fileId: string | null | undefined): boolean {
    return Boolean(fileId) && (this.pendingTrash.has(fileId!) || this.trashedFileIds.has(fileId!));
  }

  /** Lists with a link that were deleted in this browser, and when: their links stop once undo is no longer possible */
  deletedLists(): Record<string, number> {
    try {
      return (JSON.parse(localStorage.getItem(STORAGE_DELETED_LISTS) ?? '{}') as Record<string, number>) ?? {};
    } catch {
      return {};
    }
  }

  rememberDeleted(noteId: string, deleted: boolean): void {
    const next = this.deletedLists();
    if (deleted) next[noteId] = Date.now();
    else if (noteId in next) delete next[noteId];
    else return;
    try {
      localStorage.setItem(STORAGE_DELETED_LISTS, JSON.stringify(next));
    } catch {
      // ignore quota errors
    }
  }

  /** `quiet`: nobody asked for it, so a connection that fails for a moment isn't worth a message */
  async refreshDrive(quiet = false): Promise<void> {
    const token = this.accessToken();
    if (!token || !this.isOnline()) return;
    this.syncing.set(true);
    if (!quiet) this.syncError.set(null);
    try {
      // Flush any offline-created collections before pulling remote collections
      const unsyncedCols = this.collections().filter((c) => !c.driveFolderId);
      for (const col of unsyncedCols) {
        try {
          await this.ensureCollectionDriveFolderId(token, col);
        } catch {
          // Will preserve unsynced collection below
        }
      }
      await this.flushAllDirtyNotes();
      // A list still being uploaded would come back under its cloud id while the local one is kept too (one list, two
      // ids): let uploads in flight finish first
      await Promise.allSettled([...this.inFlightNoteCreates.values()]);
      await this.pendingCloud.flush(token);
      await this.flushPendingTrash(token);
      const remote = await this.fetchCloudData(token, this.driveUser()?.emailAddress);
      const ownedLinks = this.links.rekeyOwnedLinks(remote.notes);
      const mergedNotes = remote.notes.map((base) => {
        const owned = ownedLinks[base.id];
        return owned
          ? {
              ...base,
              shareLinkRoomId: owned.roomId,
              shareLinkRole: 'owner' as const,
              shareDirection: base.shareDirection === 'personal' ? ('shared_by_me' as const) : base.shareDirection,
            }
          : base;
      });
      for (const localNote of this.notes()) {
        if (localNote.shareLinkRole === 'joined' && !mergedNotes.some((n) => n.id === localNote.id)) {
          mergedNotes.unshift(localNote);
        }
      }
      const colsBefore = this.collections();
      const mergedCols = this.mergeCollections(remote.collections);
      for (const localCol of this.collections()) {
        if (!localCol.driveFolderId && !mergedCols.some((c) => c.id === localCol.id)) {
          mergedCols.unshift(localCol);
        }
      }
      this.collections.set(this.collectionLinks.annotate(mergedCols));
      this.notes.set(this.followCollectionIds(mergedNotes, colsBefore, mergedCols));
      this.cloudNotesFetched = true;
      this.remoteUpdateVersion.update((v) => v + 1);
      void this.links.syncShareLinkRecords().then(() => this.links.syncAllShareLinks());
    } catch (err) {
      if (!quiet || err instanceof DriveAuthExpiredError) this.handleDriveError(err, 'Sync failed.');
    } finally {
      this.syncing.set(false);
    }
  }

  async importSharedFromDrive(): Promise<void> {
    this.syncError.set(null);
    this.syncNotice.set(null);

    if (!this.accessToken()) {
      await this.connectDrive();
    }
    const token = this.accessToken();
    if (!token) return;

    let apiKey = ENV.googleApiKey.trim() || localStorage.getItem(STORAGE_API_KEY)?.trim() || '';
    if (!apiKey) {
      const entered = window.prompt(this.i18n.t().apiKeyPrompt);
      if (!entered?.trim()) return;
      apiKey = entered.trim();
      localStorage.setItem(STORAGE_API_KEY, apiKey);
    }

    const clientId =
      this.activeClientId || ENV.googleClientId.trim() || localStorage.getItem(STORAGE_CLIENT_ID)?.trim() || '';

    try {
      const picked = await this.drive.openSharedPicker(
        token,
        clientId,
        apiKey,
        this.i18n.t().importSharedPickerTitle
      );
      if (picked.length === 0) return;

      this.syncing.set(true);
      await Promise.all(picked.map((item) => this.drive.ensurePickedItemTagged(token, item)));
      await this.refreshDrive();
      this.tab.set('all');
      this.importFlowRequested.set(false);
      this.syncNotice.set(this.i18n.t().importSharedDone(picked.length));
    } catch (err) {
      this.handleDriveError(err, 'Google Picker failed.');
    } finally {
      this.syncing.set(false);
    }
  }

  disconnectDrive(): void {
    const token = this.accessToken();
    if (token) {
      const api = this.cloudApi();
      // A list deleted moments ago is deleted for good before the access goes
      const lastDelete = this.undoableFileId ? api.trashItem(token, this.undoableFileId).catch(() => undefined) : null;
      if (lastDelete) void lastDelete.then(() => api.revokeAccessToken(token));
      else api.revokeAccessToken(token);
    }
    this.undoableFileId = null;
    this.cloudApi().clearRootFolderCache();
    this.activeRefreshToken = null;
    this.liveSync.disconnect();
    for (const timer of this.pendingDriveSaveTimers.values()) clearTimeout(timer);
    this.pendingDriveSaveTimers.clear();
    this.inFlightNoteCreates.clear();
    this.inFlightColCreates.clear();
    if (this.live.liveBadgeTimer) clearTimeout(this.live.liveBadgeTimer);
    if (this.live.liveWhisperTimer) clearTimeout(this.live.liveWhisperTimer);
    if (this.editingIdleTimer) clearTimeout(this.editingIdleTimer);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);

    this.reconnectNeeded.set(null);
    if (this.sessionExpiryTimer) clearTimeout(this.sessionExpiryTimer);
    this.sessionExpiryTimer = null;
    localStorage.removeItem(STORAGE_DRIVE_SESSION);
    localStorage.removeItem(STORAGE_DRIVE_CACHE_NOTES);
    localStorage.removeItem(STORAGE_DRIVE_CACHE_COLLECTIONS);
    localStorage.removeItem(STORAGE_DIRTY_NOTES);
    localStorage.removeItem(STORAGE_LAST_EMAIL);
    this.dirtyNoteIds.clear();
    this.setPendingTrash([]);
    this.pendingCloud.clear();
    this.unreadableFileIds.clear();
    this.pendingSyncVersion.update((v) => v + 1);
    this.isDriveDataLoaded = false;
    this.hasOpenedDriveSession.set(false);
    this.accessToken.set(null);
    this.driveUser.set(null);
    this.syncError.set(null);
    this.syncNotice.set(null);
    this.liveWhisper.set(null);
    this.liveRowConflict.set(null);
    this.peerDrafts.set({});
    this.deletedNoteUndo.set(null);
    this.editingNoteId.set(null);
    this.sharingNoteId.set(null);
    this.sharingCollectionId.set(null);
    this.activeCollectionId.set(null);
    this.notes.set(this.loadInitialNotes());
    this.collections.set(this.loadInitialCollections());
  }

  async createNote(
    type: NoteType,
    collectionId: string | null = this.activeCollectionId(),
    category: NoteCategory = 'none',
  ): Promise<void> {
    const parentCol = this.collections().find((c) => c.id === collectionId) ?? null;
    // In a collection shared by link the new list is yours, shared with everyone in it
    const viaLink = Boolean(this.collectionLinks.linkFor(parentCol));
    const raw = serializeMarkdown(type, { category });
    const newNote: Note = {
      id: makeId(),
      title: '',
      type,
      color: 'default',
      category,
      collectionId,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, type),
      isPinned: false,
      canEdit: true,
      shareDirection: viaLink ? 'shared_by_me' : (parentCol?.shareDirection ?? 'personal'),
      ownerName: viaLink ? 'You' : (parentCol?.ownerName ?? 'You'),
      sharedWith: viaLink ? [] : (parentCol?.sharedWith ?? []),
      driveFileId: null,
      updatedAt: Date.now(),
    };
    this.notes.update((prev) => [newNote, ...prev]);
    if (viaLink) this.collectionLinks.scheduleSync();
    this.editingNoteId.set(newNote.id);

    const token = this.accessToken();
    // Signed in but the session ran out: the new list is uploaded when you reconnect
    if (!token && this.isDriveDataLoaded) this.markDirty(newNote.id);
    if (token) {
      const createRev = (this.noteRevisions.get(newNote.id) ?? 0) + 1;
      this.noteRevisions.set(newNote.id, createRev);
      this.markDirty(newNote.id);
      if (!this.isOnline()) return;
      try {
        await this.ensureNoteDriveFileId(token, newNote);
        if (!this.pendingDriveSaveTimers.has(newNote.id) && this.noteRevisions.get(newNote.id) === createRev) {
          this.clearDirty(newNote.id);
        }
      } catch (err) {
        this.handleDriveError(err, '');
      }
    }
  }

  async createCollection(title: string): Promise<void> {
    const cleanTitle = title.trim();
    if (!cleanTitle) return;
    const col: NoteCollection = {
      id: makeId(),
      title: cleanTitle,
      color: 'default',
      isPinned: false,
      canEdit: true,
      shareDirection: 'personal',
      ownerName: 'You',
      sharedWith: [],
      driveFolderId: null,
      updatedAt: Date.now(),
    };
    this.collections.update((prev) => [col, ...prev]);
    this.activeCollectionId.set(col.id);

    const token = this.accessToken();
    if (token && this.isOnline()) {
      try {
        await this.ensureCollectionDriveFolderId(token, col);
      } catch (err) {
        this.handleDriveError(err, 'Folder creation failed.');
      }
    }
  }

  saveNote(updated: Note, immediate = false): void {
    // Decide on the current list, not the caller's copy: that copy may predate the owner stopping the link, and
    // writing it back would make the read-only copy editable again
    const current = this.notes().find((n) => n.id === updated.id);
    if (updated.canEdit === false || current?.canEdit === false || current?.shareLinkRevoked) return;
    if (this.joinedShareLinks().some((j) => j.noteId === updated.id && j.revoked)) return;
    if (current) this.links.noteChangedHere(current, updated);
    this.lastLocalSaveAt = Date.now();
    this.noteRevisions.set(updated.id, (this.noteRevisions.get(updated.id) ?? 0) + 1);
    this.notes.update((prev) =>
      prev.map((n) =>
        n.id === updated.id
          ? {
              ...updated,
              canEdit: n.canEdit,
              shareLinkRevoked: n.shareLinkRevoked,
              driveFileId: updated.driveFileId ?? n.driveFileId,
              driveMd5Checksum: n.driveMd5Checksum ?? updated.driveMd5Checksum,
              conflictRemoteMarkdown: n.conflictRemoteMarkdown ?? updated.conflictRemoteMarkdown,
            }
          : n
      )
    );
    const isShared = updated.shareDirection !== 'personal' || updated.sharedWith.length > 0;
    if (isShared && this.liveSync.connected()) {
      this.liveSync.setEditing(true);
      if (this.editingIdleTimer) clearTimeout(this.editingIdleTimer);
      this.editingIdleTimer = setTimeout(() => this.liveSync.setEditing(false), 3000);
    }

    if (!this.accessToken()) {
      // Guests (no cloud) still sync share-linked lists through the encrypted relay
      if (updated.shareLinkRoomId && !updated.shareLinkRevoked) {
        this.links.scheduleShareOnlyPush(updated.id, immediate);
      }
      // Signed in but the session ran out: keep the edit queued for when you reconnect
      if (this.isDriveDataLoaded && updated.shareLinkRole !== 'joined') this.markDirty(updated.id);
      return;
    }
    if (updated.shareLinkRole === 'joined') {
      // Joined lists never belong in this user's own Drive/Dropbox
      this.links.scheduleShareOnlyPush(updated.id, immediate);
      return;
    }

    this.markDirty(updated.id);
    const existingTimer = this.pendingDriveSaveTimers.get(updated.id);
    if (existingTimer) {
      clearTimeout(existingTimer);
      this.pendingDriveSaveTimers.delete(updated.id);
    }

    if (!this.isOnline()) return;

    if (immediate) {
      void this.flushNoteSaveById(updated.id, true);
    } else {
      const timer = setTimeout(() => {
        this.pendingDriveSaveTimers.delete(updated.id);
        void this.flushNoteSaveById(updated.id, true);
      }, 900);
      this.pendingDriveSaveTimers.set(updated.id, timer);
    }
  }

  async flushPendingNoteSave(noteId?: string): Promise<void> {
    if (noteId) {
      const t = this.pendingDriveSaveTimers.get(noteId);
      // Only looked at: saving it anyway could put back what someone else removes at that moment
      if (!t && !this.dirtyNoteIds.has(noteId) && !this.links.hasWaitingPush(noteId)) return;
      if (t) {
        clearTimeout(t);
        this.pendingDriveSaveTimers.delete(noteId);
      }
      await this.flushNoteSaveById(noteId, true);
      return;
    }
    const ids = Array.from(this.pendingDriveSaveTimers.keys());
    for (const id of ids) {
      const t = this.pendingDriveSaveTimers.get(id);
      if (t) clearTimeout(t);
      this.pendingDriveSaveTimers.delete(id);
      await this.flushNoteSaveById(id, true);
    }
  }

  private async flushNoteSaveById(noteId: string, notifyLive: boolean): Promise<void> {
    if (!this.isOnline()) return;
    const latest = this.notes().find((n) => n.id === noteId);
    if (!latest || latest.canEdit === false || latest.shareLinkRevoked) {
      this.clearDirty(noteId);
      return;
    }
    if (latest.shareLinkRole === 'joined') {
      await this.links.pushShareLinkSnapshot(latest);
      this.clearDirty(noteId);
      return;
    }
    const token = this.accessToken();
    if (token) {
      await this.pushSingleNoteToDrive(token, latest, notifyLive);
    }
    if (this.ownedShareLinks()[latest.id]) {
      await this.links.pushShareLinkSnapshot(latest);
    }
  }

  async flushAllDirtyNotes(): Promise<void> {
    for (const timer of this.pendingDriveSaveTimers.values()) clearTimeout(timer);
    this.pendingDriveSaveTimers.clear();
    const token = this.accessToken();
    if (!token || !this.isOnline() || this.dirtyNoteIds.size === 0) return;

    const ids = Array.from(this.dirtyNoteIds);
    for (const id of ids) {
      const note = this.notes().find((n) => n.id === id);
      if (!note || note.canEdit === false) {
        this.clearDirty(id);
        continue;
      }
      if (note.shareLinkRole === 'joined') {
        this.clearDirty(id);
        await this.links.pushShareLinkSnapshot(note);
        continue;
      }
      await this.pushSingleNoteToDrive(token, note, false);
      if (this.ownedShareLinks()[note.id]) {
        await this.links.pushShareLinkSnapshot(note);
      }
    }
  }

  /**
   * Uploads a new list. If an earlier try got no answer (page closed, connection lost), its file may be there all the
   * same: then that one is used, or everyone would get the list twice.
   */
  private async createNoteFile(token: string, note: Note, folderId?: string | null) {
    const left = await this.findStartedUpload(token, note.id, note.title, note.rawMarkdown);
    const file = left ? { ...note, driveFileId: left.id, driveMd5Checksum: left.md5Checksum } : note;
    const saved = await this.cloudApi().saveNote(token, file, folderId);
    this.changeStartedUploads((all) => delete all[note.id]);
    void this.links.noteSavedToCloud({ ...note, driveFileId: saved.id, cloudBase: null });
    // Moved during the upload (or since the earlier try): the file is in the folder it was in then
    const now = this.notes().find((n) => n.id === note.id);
    if (now && (left || now.collectionId !== note.collectionId)) {
      this.pendingCloud.add('moves', saved.id);
      setTimeout(() => void this.pendingCloud.flush(token)); // once the list knows its file
    }
    return saved;
  }

  /** As createNoteFile, for a collection */
  private async createCollectionFolder(token: string, col: NoteCollection): Promise<string> {
    let left = await this.findStartedUpload(token, col.id, col.title, null);
    if (!left && col.id.startsWith('clink_') && this.activeProvider() === 'google_drive') {
      // Another of your devices may have opened the same collection link and made its folder already
      left = await this.cloudApi().findStarted(token, col.id, { title: col.title, hash: null }, new Set());
      if (left && this.pendingCloud.has('collectionDeletes', left.id)) left = null;
    }
    const id = await this.cloudApi().saveCollection(token, left ? { ...col, driveFolderId: left.id } : col);
    this.changeStartedUploads((all) => delete all[col.id]);
    return id;
  }

  /** Null: nothing was left behind, and this upload is remembered as started. */
  private async findStartedUpload(token: string, id: string, title: string, content: string | null) {
    const before = this.startedUploads()[id];
    if (before) {
      const known = new Set([...this.notes().map((n) => n.driveFileId), ...this.collections().map((c) => c.driveFolderId)]);
      const found = await this.cloudApi().findStarted(token, id, before, known as Set<string>);
      if (found) return found;
    }
    const hash = content === null ? null : await dropboxContentHash(content);
    this.changeStartedUploads((all) => (all[id] = { title, hash }));
    return null;
  }

  private startedUploads(): Record<string, StartedUpload> {
    try {
      return (JSON.parse(localStorage.getItem(STORAGE_STARTED_UPLOADS) ?? '{}') as Record<string, StartedUpload>) ?? {};
    } catch {
      return {};
    }
  }

  private changeStartedUploads(change: (all: Record<string, StartedUpload>) => void): void {
    const all = this.startedUploads();
    change(all);
    try {
      localStorage.setItem(STORAGE_STARTED_UPLOADS, JSON.stringify(all));
    } catch {
      // Storage full: only matters if this upload is cut off
    }
  }

  async ensureNoteDriveFileId(token: string, note: Note): Promise<string> {
    const latest = this.notes().find((n) => n.id === note.id) ?? note;
    if (latest.driveFileId) return latest.driveFileId;
    const existing = this.inFlightNoteCreates.get(note.id);
    if (existing) return existing;

    const parentCol = this.collections().find((c) => c.id === latest.collectionId);
    const promise = (async () => {
      const parentFolderId =
        parentCol && !parentCol.driveFolderId
          ? await this.ensureCollectionDriveFolderId(token, parentCol)
          : parentCol?.driveFolderId;
      const saved = await this.createNoteFile(token, latest, parentFolderId);
      this.notes.update((prev) =>
        prev.map((n) =>
          n.id === note.id
            ? {
                ...n,
                driveFileId: saved.id,
                driveMd5Checksum: saved.md5Checksum,
                // What was changed during the upload started from this
                cloudBase: saved.md5Checksum ? { title: latest.title, rawMarkdown: latest.rawMarkdown, checksum: saved.md5Checksum } : null,
              }
            : n
        )
      );
      return saved.id;
    })().finally(() => {
      this.inFlightNoteCreates.delete(note.id);
    });
    this.inFlightNoteCreates.set(note.id, promise);
    return promise;
  }

  /**
   * Lists kept from this device (joined lists, unsaved ones) still name a collection by the id it had here; when a
   * refresh gives that collection another id (its cloud id), follow it there by its cloud folder.
   */
  private followCollectionIds(notes: Note[], before: NoteCollection[], after: NoteCollection[]): Note[] {
    const present = new Set(after.map((c) => c.id));
    const moved = new Map<string, string>();
    for (const old of before) {
      if (present.has(old.id) || !old.driveFolderId) continue;
      const now = after.find((c) => c.driveFolderId === old.driveFolderId);
      if (now) moved.set(old.id, now.id);
    }
    if (moved.size === 0) return notes;
    return notes.map((n) => (n.collectionId && moved.has(n.collectionId) ? { ...n, collectionId: moved.get(n.collectionId)! } : n));
  }

  async ensureCollectionDriveFolderId(token: string, col: NoteCollection): Promise<string> {
    const latest = this.collections().find((c) => c.id === col.id) ?? col;
    if (latest.driveFolderId) return latest.driveFolderId;
    const existing = this.inFlightColCreates.get(col.id);
    if (existing) return existing;

    const promise = this.createCollectionFolder(token, latest)
      .then((folderId) => {
        this.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, driveFolderId: folderId } : c)));
        return folderId;
      })
      .finally(() => {
        this.inFlightColCreates.delete(col.id);
      });
    this.inFlightColCreates.set(col.id, promise);
    return promise;
  }

  pushSingleNoteToDrive(
    token: string,
    toSave: Note,
    notifyLive: boolean,
    forceOverwrite = false
  ): Promise<void> {
    const prev = this.noteSaveQueues.get(toSave.id) ?? Promise.resolve();
    const next = prev
      .catch(() => {})
      .then(() => this.pushSingleNoteToDriveInternal(token, toSave, notifyLive, forceOverwrite))
      .finally(() => {
        if (this.noteSaveQueues.get(toSave.id) === next) {
          this.noteSaveQueues.delete(toSave.id);
        }
      });
    this.noteSaveQueues.set(toSave.id, next);
    return next;
  }

  private async pushSingleNoteToDriveInternal(
    token: string,
    toSave: Note,
    notifyLive: boolean,
    forceOverwrite = false
  ): Promise<void> {
    let sentChecksum: string | null | undefined;
    // A list made here gets its cloud id at the first refresh, which can come in the middle of this
    const idNow = () =>
      (this.notes().find((n) => n.id === toSave.id) ??
        this.notes().find((n) => Boolean(toSave.driveFileId) && n.driveFileId === toSave.driveFileId))?.id ?? toSave.id;
    try {
      const inFlight = this.inFlightNoteCreates.get(toSave.id);
      if (inFlight) {
        await inFlight.catch(() => {});
      }
      const latestLocal = this.notes().find((n) => n.id === toSave.id);
      if (!latestLocal) {
        this.clearDirty(toSave.id);
        return;
      }
      if (latestLocal.canEdit === false) {
        this.clearDirty(latestLocal.id);
        return;
      }
      if (!forceOverwrite && latestLocal.conflictRemoteMarkdown) {
        return;
      }
      const saveRev = this.noteRevisions.get(latestLocal.id) ?? 0;
      const mergedToSave: Note = {
        ...latestLocal,
        driveFileId: latestLocal.driveFileId ?? toSave.driveFileId,
        driveMd5Checksum: latestLocal.driveMd5Checksum ?? toSave.driveMd5Checksum,
      };
      sentChecksum = mergedToSave.driveMd5Checksum;
      if (!mergedToSave.driveFileId) {
        await this.ensureNoteDriveFileId(token, mergedToSave);
        const now = this.notes().find((n) => n.id === toSave.id);
        const sent = now?.cloudBase;
        // That upload can have been under way since before the last edit: what the cloud has is then not this list yet
        if (now?.driveFileId && sent && (sent.title !== now.title || sent.rawMarkdown !== now.rawMarkdown)) {
          return this.pushSingleNoteToDriveInternal(token, now, notifyLive, forceOverwrite);
        }
      } else {
        // Saving never moves the file (moves have their own queue): another device may have moved it. The folder only
        // matters if the file is gone and the list has to be saved as a new one
        const parentCol = this.collections().find((c) => c.id === mergedToSave.collectionId);
        await this.links.noteSavedToCloud(mergedToSave);
        const saved = await this.cloudApi().saveNote(token, mergedToSave, parentCol?.driveFolderId ?? null, forceOverwrite);
        if (mergedToSave.cloudBase) this.recentSaves.saved(saved.id, mergedToSave.cloudBase, { title: mergedToSave.title, rawMarkdown: mergedToSave.rawMarkdown });
        if (saved.md5Checksum) {
          const id = idNow();
          this.notes.update((prev) =>
            prev.map((n) =>
              n.id === id
                ? {
                    ...n,
                    driveFileId: saved.id,
                    driveMd5Checksum: saved.md5Checksum,
                    conflictRemoteMarkdown: null,
                    cloudBase: { title: mergedToSave.title, rawMarkdown: mergedToSave.rawMarkdown, checksum: saved.md5Checksum! },
                    savedHereAt: saved.savedAt,
                  }
                : n
            )
          );
        }
      }
      if (
        !this.pendingDriveSaveTimers.has(mergedToSave.id) &&
        (this.noteRevisions.get(mergedToSave.id) ?? 0) === saveRev
      ) {
        this.clearDirty(mergedToSave.id);
        const id = idNow();
        const now = this.notes().find((n) => n.id === id);
        if (id !== mergedToSave.id && now?.rawMarkdown === mergedToSave.rawMarkdown && now.title === mergedToSave.title) this.clearDirty(id);
      }
      if (notifyLive && mergedToSave.id === this.editingNoteId()) {
        const isShared = mergedToSave.shareDirection !== 'personal' || mergedToSave.sharedWith.length > 0;
        if (isShared) {
          const myName =
            this.driveUser()?.displayName?.trim() ||
            this.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
            'Partner';
          this.liveSync.notifyUpdated(myName);
        }
      }
    } catch (err) {
      const id = idNow();
      if (err instanceof DriveConflictError) {
        const mine = this.notes().find((n) => n.id === id);
        if (mine && err.remoteMd5Checksum && err.remoteMd5Checksum !== sentChecksum && mine.driveMd5Checksum === err.remoteMd5Checksum) {
          // A refresh has taken that version in while this save was on its way
          return this.pushSingleNoteToDriveInternal(token, mine, notifyLive, forceOverwrite);
        }
        // Shared by link: no need to ask which one to keep
        const keep =
          mine && err.remoteMd5Checksum && err.remoteMd5Checksum !== sentChecksum
            ? await this.links.withCloudCopy(mine.id, { title: mine.title, rawMarkdown: err.remoteMarkdown })
            : null;
        const now = this.notes().find((n) => n.id === id);
        if (keep === 'wait') {
          this.markDirty(id); // tried again at the next refresh, which is soon
          return;
        }
        // Someone is changing this file: perhaps another device shares the list by a link that isn't known here yet
        this.links.checkCloudAgainSoon();
        const checksum = err.remoteMd5Checksum;
        const base = now?.cloudBase;
        if (!keep && now && checksum && checksum !== sentChecksum && base && base.checksum === sentChecksum) {
          const theirs = { title: err.remoteTitle, rawMarkdown: err.remoteMarkdown };
          const savedOver = err.remoteSavedAt && now.savedHereAt && err.remoteSavedAt - now.savedHereAt <= SAVED_AT_ONCE_MS;
          const cloud = this.links.withoutRemovedHere(now, theirs, base.rawMarkdown);
          const both = mergeCloudCopies(base, now, savedOver ? this.recentSaves.putBack(now.driveFileId!, cloud) : cloud);
          if (both) {
            const next = { ...this.links.withContent(now, both), driveMd5Checksum: checksum, cloudBase: { ...theirs, checksum } };
            this.notes.update((prev) => prev.map((n) => (n.id === now.id ? next : n)));
            this.remoteUpdateVersion.update((v) => v + 1);
            return this.pushSingleNoteToDriveInternal(token, next, notifyLive, forceOverwrite);
          }
        }
        if (keep && now) {
          const next = { ...this.links.withContent(now, keep), driveMd5Checksum: err.remoteMd5Checksum };
          this.notes.update((prev) => prev.map((n) => (n.id === now.id ? next : n)));
          this.remoteUpdateVersion.update((v) => v + 1);
          return this.pushSingleNoteToDriveInternal(token, next, notifyLive, forceOverwrite);
        }
        this.clearDirty(id);
        this.notes.update((prev) =>
          prev.map((n) =>
            n.id === id
              ? {
                  ...n,
                  conflictRemoteMarkdown: err.remoteMarkdown,
                  driveMd5Checksum: err.remoteMd5Checksum ?? n.driveMd5Checksum,
                }
              : n
          )
        );
        return;
      }
      const msg = err instanceof Error ? err.message : '';
      const isPermError =
        msg.includes('HTTP 403') &&
        !msg.toLowerCase().includes('rate') &&
        !msg.toLowerCase().includes('quota') &&
        !msg.toLowerCase().includes('limit');
      if (isPermError) {
        // View-only remote file: stop retrying and mark read-only locally
        this.clearDirty(id);
        this.notes.update((prev) => prev.map((n) => (n.id === id ? { ...n, canEdit: false } : n)));
        return;
      }
      this.markDirty(id);
      this.handleDriveError(err, 'Save failed.');
    }
  }

  resolveDriveConflict(note: Note, choice: 'merge' | 'mine' | 'theirs'): void {
    const remoteMd = note.conflictRemoteMarkdown;
    if (!remoteMd) return;
    const token = this.accessToken();

    if (choice === 'theirs') {
      const parsed = parseMarkdown(remoteMd, note.type);
      const updated: Note = {
        ...note,
        type: parsed.type,
        color: parsed.color,
        category: parsed.category,
        isPinned: parsed.isPinned !== undefined ? parsed.isPinned : note.isPinned,
        rawMarkdown: remoteMd,
        parsed,
        conflictRemoteMarkdown: null,
        updatedAt: Date.now(),
      };
      this.notes.update((prev) => prev.map((n) => (n.id === note.id ? updated : n)));
      this.remoteUpdateVersion.update((v) => v + 1);
      return;
    }

    let resolved: Note;
    if (choice === 'mine') {
      resolved = { ...note, conflictRemoteMarkdown: null, updatedAt: Date.now() };
    } else {
      const remoteParsed = parseMarkdown(remoteMd, note.type);
      if (note.type === 'text') {
        const mergedText = [note.parsed.plainText.trimEnd(), remoteParsed.plainText.trimStart()]
          .filter(Boolean)
          .join('\n\n---\n\n');
        const raw = serializeMarkdown('text', {
          plainText: mergedText,
          color: note.color,
          category: note.category,
          isArchived: Boolean(note.parsed.isArchived),
          isPinned: note.isPinned,
        });
        resolved = {
          ...note,
          rawMarkdown: raw,
          parsed: parseMarkdown(raw, 'text'),
          conflictRemoteMarkdown: null,
          updatedAt: Date.now(),
        };
      } else {
        const seen = new Set(note.parsed.items.map((i) => i.text.trim().toLowerCase()));
        const mergedItems = [...note.parsed.items];
        for (const remoteItem of remoteParsed.items) {
          const key = remoteItem.text.trim().toLowerCase();
          if (key && !seen.has(key)) {
            seen.add(key);
            mergedItems.push({ id: makeId(), text: remoteItem.text, isChecked: remoteItem.isChecked });
          }
        }
        const raw = serializeMarkdown(note.type, {
          items: mergedItems,
          color: note.color,
          category: note.category,
          isArchived: Boolean(note.parsed.isArchived),
          isPinned: note.isPinned,
        });
        resolved = {
          ...note,
          rawMarkdown: raw,
          parsed: parseMarkdown(raw, note.type),
          conflictRemoteMarkdown: null,
          updatedAt: Date.now(),
        };
      }
    }

    this.noteRevisions.set(note.id, (this.noteRevisions.get(note.id) ?? 0) + 1);
    this.notes.update((prev) => prev.map((n) => (n.id === note.id ? resolved : n)));
    this.remoteUpdateVersion.update((v) => v + 1);
    this.markDirty(note.id);
    if (token && this.isOnline()) {
      void this.pushSingleNoteToDrive(token, resolved, true, true);
    }
  }

  private loadDirtyNoteIds(): string[] {
    try {
      const raw = localStorage.getItem(STORAGE_DIRTY_NOTES);
      const parsed = raw ? (JSON.parse(raw) as unknown) : [];
      return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : [];
    } catch {
      return [];
    }
  }

  markDirty(noteId: string): void {
    this.dirtyNoteIds.add(noteId);
    this.pendingSyncVersion.update((v) => v + 1);
    try {
      localStorage.setItem(STORAGE_DIRTY_NOTES, JSON.stringify(Array.from(this.dirtyNoteIds)));
    } catch {
      // ignore
    }
  }

  clearDirty(noteId: string): void {
    if (!this.dirtyNoteIds.delete(noteId)) return;
    this.pendingSyncVersion.update((v) => v + 1);
    try {
      localStorage.setItem(STORAGE_DIRTY_NOTES, JSON.stringify(Array.from(this.dirtyNoteIds)));
    } catch {
      // ignore
    }
  }

  closeEditor(): void {
    const id = this.editingNoteId();
    if (id) void this.flushPendingNoteSave(id);
    this.editingNoteId.set(null);
  }

  async moveNoteToCollection(note: Note, targetCollectionId: string | null): Promise<void> {
    if (note.canEdit === false || note.collectionId === targetCollectionId) return;
    const prevCollectionId = note.collectionId;
    const prevCol = this.collections().find((c) => c.id === prevCollectionId) ?? null;
    const nextCol = this.collections().find((c) => c.id === targetCollectionId) ?? null;
    const updated: Note = {
      ...note,
      collectionId: targetCollectionId,
      updatedAt: Date.now(),
    };
    this.notes.update((prev) => prev.map((n) => (n.id === note.id ? updated : n)));
    if (this.collectionLinks.linkFor(prevCol) || this.collectionLinks.linkFor(nextCol)) this.collectionLinks.scheduleSync();
    const token = this.accessToken();
    // Waits in the queue until the cloud has it, so a refresh meanwhile doesn't show it back where it was
    this.pendingCloud.add('moves', note.driveFileId);
    if (token && note.driveFileId) {
      try {
        const targetFolderId = nextCol ? await this.ensureCollectionDriveFolderId(token, nextCol) : null;
        await this.cloudApi().moveNoteParent(
          token,
          note.driveFileId,
          targetFolderId,
          prevCol?.driveFolderId ?? null,
          targetCollectionId
        );
        this.pendingCloud.done('moves', note.driveFileId);
      } catch (err) {
        if (!this.pendingCloud.isTemporary(err)) {
          this.pendingCloud.done('moves', note.driveFileId);
          this.notes.update((prev) => prev.map((n) => (n.id === note.id ? { ...n, collectionId: prevCollectionId } : n)));
        }
        this.handleDriveError(err, '');
      }
    }
  }

  async renameCollection(col: NoteCollection, newTitle: string): Promise<void> {
    if (col.canEdit === false) return;
    const clean = newTitle.trim();
    if (!clean || clean === col.title) return;
    const prevTitle = col.title;
    const updated: NoteCollection = { ...col, title: clean, updatedAt: Date.now() };
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    this.collectionLinks.lookChosenHere(col);
    this.collectionLinks.scheduleSync();
    const token = this.accessToken();
    if (!token) this.pendingCloud.add('collectionSaves', col.driveFolderId);
    if (token) {
      try {
        const folderId = await this.ensureCollectionDriveFolderId(token, updated);
        await this.cloudApi().saveCollection(token, { ...updated, driveFolderId: folderId });
        this.pendingCloud.done('collectionSaves', folderId);
      } catch (err) {
        if (this.pendingCloud.isTemporary(err)) {
          this.pendingCloud.add('collectionSaves', col.driveFolderId);
          this.handleDriveError(err, '');
          return;
        }
        this.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, title: prevTitle } : c)));
        this.handleDriveError(err, '');
      }
    }
  }

  /** Title / color / owner from a shared collection's index (no new sync round: it came from the sync) */
  async updateCollectionFromLink(col: NoteCollection, title: string, color: NoteColor, ownerName: string | null): Promise<void> {
    const now = this.collections().find((c) => c.id === col.id) ?? col;
    const updated: NoteCollection = {
      ...now,
      // Not over a name or color chosen while the sync was under way
      title: now.title === col.title ? title : now.title,
      color: now.color === col.color ? color : now.color,
      ownerName,
      updatedAt: Date.now(),
    };
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    const token = this.accessToken();
    const changedInCloud = col.title !== title || col.color !== color;
    if (token && changedInCloud && col.driveFolderId && col.canEdit !== false && this.isOnline()) {
      await this.cloudApi().saveCollection(token, updated).catch(() => {});
    }
  }

  /** Drops a collection without asking (e.g. after leaving a shared one that had nothing of yours in it) */
  async removeCollectionQuietly(col: NoteCollection): Promise<void> {
    const latest = this.collections().find((c) => c.id === col.id) ?? col;
    this.collections.update((prev) => prev.filter((c) => c.id !== col.id));
    const folderId = latest.driveFolderId ?? (await this.inFlightColCreates.get(col.id)?.catch(() => null));
    if (!folderId || latest.isOthersFolder) return;
    // The folder in your own cloud goes too, or the collection is back at the next refresh
    this.pendingCloud.add('collectionDeletes', folderId);
    await this.refreshDrive();
  }

  async updateCollectionColor(col: NoteCollection, color: NoteColor): Promise<void> {
    if (col.canEdit === false) return;
    const prevColor = col.color;
    const updated: NoteCollection = { ...col, color, updatedAt: Date.now() };
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    this.collectionLinks.lookChosenHere(col);
    this.collectionLinks.scheduleSync();
    const token = this.accessToken();
    if (!token) this.pendingCloud.add('collectionSaves', col.driveFolderId);
    if (token) {
      try {
        const folderId = await this.ensureCollectionDriveFolderId(token, updated);
        await this.cloudApi().saveCollection(token, { ...updated, driveFolderId: folderId });
        this.pendingCloud.done('collectionSaves', folderId);
      } catch (err) {
        if (this.pendingCloud.isTemporary(err)) {
          this.pendingCloud.add('collectionSaves', col.driveFolderId);
          this.handleDriveError(err, '');
          return;
        }
        this.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, color: prevColor } : c)));
        this.handleDriveError(err, '');
      }
    }
  }

  toggleNotePin(note: Note): void {
    const nextPinned = !note.isPinned;
    const raw = serializeMarkdown(note.type, {
      plainText: note.parsed.plainText,
      items: note.parsed.items,
      color: note.color,
      category: note.category,
      isArchived: Boolean(note.parsed.isArchived),
      isPinned: nextPinned,
    });
    const updated: Note = {
      ...note,
      isPinned: nextPinned,
      rawMarkdown: raw,
      parsed: { ...note.parsed, isPinned: nextPinned, rawMarkdown: raw },
    };
    if (note.canEdit === false) {
      this.notes.update((prev) => prev.map((n) => (n.id === note.id ? updated : n)));
      return;
    }
    this.saveNote(updated, true);
  }

  toggleCollectionPin(col: NoteCollection): void {
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, isPinned: !c.isPinned } : c)));
  }

  async deleteNote(note: Note): Promise<void> {
    if (note.shareLinkRole === 'joined') {
      // A joined list is not ours to trash; deleting = leaving (else syncAllShareLinks would re-create it)
      this.links.leaveJoinedShareLink(note.id);
      return;
    }
    const timer = this.pendingDriveSaveTimers.get(note.id);
    if (timer) {
      clearTimeout(timer);
      this.pendingDriveSaveTimers.delete(note.id);
    }
    this.finishDelete(); // of the list deleted before this one
    this.deletedNoteWasDirty = this.dirtyNoteIds.has(note.id) || !note.driveFileId;
    this.clearDirty(note.id);
    this.editingNoteId.set(null);
    this.notes.update((prev) => prev.filter((n) => n.id !== note.id));
    this.deletedNoteUndo.set(note);
    if (this.ownedShareLinks()[note.id]) this.rememberDeleted(note.id, true);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);
    this.undoToastTimer = setTimeout(() => {
      if (this.deletedNoteUndo()?.id === note.id) {
        this.deletedNoteUndo.set(null);
      }
      this.finishDelete();
      // Undo window over: a deleted list's share link must stop working for guests
      this.justDeletedId = note.id;
      void this.links.revokeOrphanedOwnedLinks();
      this.collectionLinks.scheduleSync();
    }, UNDO_DELETE_MS);

    if (note.shareDirection !== 'shared_with_me') {
      let fileId = note.driveFileId;
      if (!fileId) {
        const inFlight = this.inFlightNoteCreates.get(note.id);
        if (inFlight) {
          fileId = await inFlight.catch(() => null);
        }
      }
      if (fileId && this.deletedNoteUndo()?.id === note.id && !document.hidden) {
        this.undoableFileId = fileId;
        this.setPendingTrash([...this.pendingTrash, fileId]); // if the app is closed before then, the next visit deletes it
      } else if (fileId) {
        await this.trashInCloud(fileId);
      }
    }
  }

  async undoDeleteNote(): Promise<void> {
    const note = this.deletedNoteUndo();
    if (!note) return;
    this.deletedNoteUndo.set(null);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);
    this.rememberDeleted(note.id, false);
    this.notes.update((prev) => [note, ...prev]);
    if (this.deletedNoteWasDirty) {
      this.markDirty(note.id);
    }
    const fileId = note.driveFileId;
    if (!fileId || note.shareDirection === 'shared_with_me') return;
    if (this.undoableFileId === fileId) this.undoableFileId = null;
    this.setPendingTrash([...this.pendingTrash].filter((id) => id !== fileId));
    await this.fileTrashQueues.get(fileId); // a delete on its way decides whether there is anything to bring back
    if (!this.trashedFileIds.delete(fileId)) return;
    const token = this.accessToken();
    const restored = token ? await this.cloudApi().untrashItem(token, fileId).catch(() => false) : false;
    if (restored) return;
    // The file is gone for good (Dropbox): save the list again as a new one
    this.notes.update((prev) =>
      prev.map((n) => (n.id === note.id ? { ...n, driveFileId: null, driveMd5Checksum: null } : n))
    );
    this.markDirty(note.id);
    await this.flushNoteSaveById(note.id, false);
  }

  async deleteCollection(col: NoteCollection): Promise<void> {
    const t = this.i18n.t();
    const sharedByMe = this.collectionLinks.linkFor(col)?.role === 'owner';
    const question = t.confirmDeleteCollection(col.title) + (sharedByMe ? ' ' + t.confirmDeleteCollectionShared : '');
    if (!window.confirm(question)) return;
    const childNotes = this.notes().filter((n) => n.collectionId === col.id);
    if (sharedByMe) void this.collectionLinks.stopSharing(col.id, { quiet: true });
    this.activeCollectionId.set(null);
    this.collections.update((prev) => prev.filter((c) => c.id !== col.id));
    this.notes.update((prev) => prev.map((n) => (n.collectionId === col.id ? { ...n, collectionId: null } : n)));
    const folderId = col.driveFolderId ?? (await this.inFlightColCreates.get(col.id)?.catch(() => null));
    if (!folderId) return;
    if (col.shareDirection !== 'shared_with_me') {
      // The refresh looks up what is in the folder now (another device may just have added a list), moves it all out and
      // only then deletes the folder; whatever fails is retried at the next one
      this.pendingCloud.add('collectionDeletes', folderId);
      await this.refreshDrive();
      return;
    }
    // Someone else's folder (shared by email in older versions): only take the lists out
    const token = this.accessToken();
    if (!token) return;
    const results = await Promise.allSettled(
      childNotes.map(async (n) => {
        const fileId = n.driveFileId ?? (await this.inFlightNoteCreates.get(n.id));
        if (fileId) await this.cloudApi().moveNoteParent(token, fileId, null, folderId, null);
      })
    );
    const failed = results.find((r): r is PromiseRejectedResult => r.status === 'rejected');
    if (failed) {
      this.collections.update((prev) => [col, ...prev]);
      const childIds = new Set(childNotes.map((n) => n.id));
      this.notes.update((prev) => prev.map((n) => (childIds.has(n.id) ? { ...n, collectionId: col.id } : n)));
      this.handleDriveError(failed.reason, '');
    }
  }

  toggleArchiveNote(note: Note): void {
    const nextArchived = !Boolean(note.parsed.isArchived);
    const raw = serializeMarkdown(note.type, {
      plainText: note.parsed.plainText,
      items: note.parsed.items,
      color: note.color,
      category: note.category,
      isArchived: nextArchived,
    });
    const updated: Note = {
      ...note,
      isPinned: nextArchived ? false : note.isPinned,
      rawMarkdown: raw,
      parsed: { ...note.parsed, isArchived: nextArchived, rawMarkdown: raw },
      updatedAt: Date.now(),
    };
    this.saveNote(updated, true);
    if (nextArchived) {
      this.editingNoteId.set(null);
    }
  }

  private loadRecentShareEmails(): string[] {
    try {
      const raw = localStorage.getItem(STORAGE_RECENT_SHARE_EMAILS);
      const parsed = raw ? (JSON.parse(raw) as unknown) : [];
      return Array.isArray(parsed)
        ? parsed.filter((x): x is string => typeof x === 'string' && x.includes('@'))
        : [];
    } catch {
      return [];
    }
  }

  private matchesTab(tab: HomeTab, dir: string, emails: string[]): boolean {
    const isShared = dir !== 'personal' || emails.length > 0;
    if (tab === 'shared') return isShared;
    if (tab === 'personal') return !isShared;
    return true;
  }

  matchesNoteQuery(note: Note, query: string): boolean {
    if (!query) return true;
    return (
      note.title.toLowerCase().includes(query) ||
      withoutHeader(note.rawMarkdown).toLowerCase().includes(query) ||
      note.sharedWith.some((e) => e.toLowerCase().includes(query))
    );
  }

  private loadInitialCollections(): NoteCollection[] {
    try {
      const saved = localStorage.getItem(STORAGE_COLLECTIONS);
      if (saved) {
        const parsed = JSON.parse(saved) as unknown;
        if (Array.isArray(parsed)) return parsed as NoteCollection[];
      }
    } catch {
      /* ignore */
    }
    return [];
  }

  private loadInitialNotes(): Note[] {
    try {
      const saved = localStorage.getItem(STORAGE_NOTES);
      if (saved) {
        const parsed = JSON.parse(saved) as unknown;
        if (Array.isArray(parsed)) return parsed as Note[];
      }
    } catch {
      /* ignore */
    }
    return [];
  }
}
