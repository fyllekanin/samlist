import { Injectable, computed, effect, inject, signal } from '@angular/core';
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
import { formatShareableText, makeId, parseMarkdown, serializeMarkdown, splitPastedLines } from '../utils/markdown.util';
import { beginPkceRedirect, consumePkceRedirectCallback, refreshPkceToken } from '../utils/oauth-pkce.util';
import { DriveApiService, DriveAuthExpiredError, DriveConflictError } from './drive-api.service';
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

const STORAGE_NOTES = 'samlist_web_notes_v1';
const STORAGE_LOCAL_MODE = 'samlist_local_mode_v1';
const STORAGE_COLLECTIONS = 'samlist_web_collections_v1';
const STORAGE_DRIVE_CACHE_NOTES = 'samlist_drive_cache_notes_v1';
const STORAGE_DRIVE_CACHE_COLLECTIONS = 'samlist_drive_cache_collections_v1';
const STORAGE_DIRTY_NOTES = 'samlist_dirty_notes_v1';
const STORAGE_DRIVE_SESSION = 'samlist_drive_session_v1';
const STORAGE_LAST_EMAIL = 'samlist_last_email_v1';
const STORAGE_RECENT_SHARE_EMAILS = 'samlist_recent_share_emails_v1';
const STORAGE_CLIENT_ID = 'samlist_google_client_id';
const STORAGE_API_KEY = 'samlist_google_api_key';
const STORAGE_DROPBOX_APP_KEY = 'samlist_dropbox_app_key';

interface PersistedDriveSession {
  provider?: CloudProvider;
  accessToken: string;
  refreshToken?: string;
  expiresAt: number;
  user: DriveUser | null;
  clientId: string;
}

export interface LiveRowConflict {
  by: string;
  itemIndex: number | null;
  myText: string;
  remoteText: string;
  isPlainText: boolean;
}

export interface LiveWhisper {
  text: string;
  isNudge: boolean;
}

/** How often share-linked lists are refreshed while the tab is visible. */
const SHARE_LINKS_REFRESH_MS = 30_000;

@Injectable({ providedIn: 'root' })
export class SamlistStoreService {
  private readonly drive = inject(DriveApiService);
  private readonly dropbox = inject(DropboxApiService);
  private readonly i18n = inject(I18nService);
  readonly liveSync = inject(LiveSyncService);
  private readonly shareLinks = inject(ShareLinkService);

  readonly ownedShareLinks = signal<Record<string, OwnedShareLink>>(this.shareLinks.loadOwnedLinks());
  readonly joinedShareLinks = signal<JoinedShareLink[]>(this.shareLinks.loadJoinedLinks());
  readonly shareLinkBusy = signal(false);

  readonly activeProvider = signal<CloudProvider>('google_drive');
  private activeRefreshToken: string | null = null;

  readonly tab = signal<HomeTab>('all');
  readonly search = signal('');
  readonly notes = signal<Note[]>(this.loadInitialNotes());
  readonly collections = signal<NoteCollection[]>(this.loadInitialCollections());

  readonly accessToken = signal<string | null>(null);
  readonly driveUser = signal<DriveUser | null>(null);
  readonly syncing = signal(false);
  readonly syncError = signal<string | null>(null);
  readonly syncNotice = signal<string | null>(null);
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
  private readonly hasOpenedDriveSession = signal(false);
  /** Chose to use Samlist without a cloud: lists live in this browser (localStorage) until a cloud is connected. */
  readonly localMode = signal(localStorage.getItem(STORAGE_LOCAL_MODE) === '1');
  readonly showWorkspace = computed(
    () =>
      this.isConnected() ||
      this.hasOpenedDriveSession() ||
      this.localMode() ||
      this.joinedShareLinks().length > 0 ||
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
  private cloudNotesFetched = false;
  private lastLocalSaveAt = 0;
  private activeClientId = '';
  private localFocusIndex: number | null = null;
  private localFocusPlainText = false;
  private liveBadgeTimer: ReturnType<typeof setTimeout> | null = null;
  private liveWhisperTimer: ReturnType<typeof setTimeout> | null = null;
  private editingIdleTimer: ReturnType<typeof setTimeout> | null = null;
  private undoToastTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly pendingDriveSaveTimers = new Map<string, ReturnType<typeof setTimeout>>();
  private readonly inFlightNoteCreates = new Map<string, Promise<string>>();
  private readonly inFlightColCreates = new Map<string, Promise<string>>();
  private readonly noteSaveQueues = new Map<string, Promise<void>>();
  private readonly noteTrashQueues = new Map<string, Promise<void>>();
  private readonly noteRevisions = new Map<string, number>();
  private readonly dirtyNoteIds = new Set<string>(this.loadDirtyNoteIds());
  /** Bumped whenever dirtyNoteIds / pendingSharePushIds change, so `unsyncedNoteIds` recomputes. */
  private readonly pendingSyncVersion = signal(0);
  /**
   * Lists with edits that only exist on this device so far: not yet saved to the connected cloud, or (share-linked
   * lists) not yet pushed to the link. Shown as a "not synced yet" mark on cards and counted in the offline badge.
   */
  readonly unsyncedNoteIds = computed<ReadonlySet<string>>(() => {
    this.pendingSyncVersion();
    const connected = this.isConnected();
    const ids = new Set<string>();
    for (const note of this.notes()) {
      if (this.pendingSharePushIds.has(note.id)) ids.add(note.id);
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
    this.pruneJoinedShareLinks();
    void this.handleIncomingShareLinkUrl();
    void this.syncAllShareLinks();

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
          void this.pullShareLinkByNoteId(noteId);
        },
        () => {
          // Only if this room is still the list's link (not one we just revoked or replaced ourselves)
          if (this.ownedShareLinks()[noteId]?.roomId === roomId) {
            this.handleShareRevoked(noteId, true);
          } else if (this.joinedShareLinks().some((j) => j.noteId === noteId && j.roomId === roomId)) {
            this.markShareLinkRevoked(noteId);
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
        void this.flushPendingSharePushes().then(() => this.syncAllShareLinks());
      });
      window.addEventListener('offline', () => {
        this.isOnline.set(false);
      });
      if (typeof document !== 'undefined') {
        document.addEventListener('visibilitychange', () => {
          if (!document.hidden && this.isOnline()) {
            this.liveSync.triggerReconnectNow();
            this.shareLinks.reconnectShareRoomNow();
            // Pick up links shared / stopped from your other devices meanwhile
            if (this.accessToken()) void this.syncShareLinkRecords();
            // Lists shared by link that changed while you were away (not only the open one)
            void this.syncAllShareLinks();
            const openId = this.editingNoteId();
            if (openId && this.accessToken()) {
              void this.pullOpenNoteSilently(openId, null);
            }
          }
        });
      }
    }

    effect(() => {
      try {
        if (this.isDriveDataLoaded) {
          localStorage.setItem(STORAGE_DRIVE_CACHE_NOTES, JSON.stringify(this.notes()));
          localStorage.setItem(STORAGE_DRIVE_CACHE_COLLECTIONS, JSON.stringify(this.collections()));
        } else if (!this.accessToken()) {
          localStorage.setItem(STORAGE_NOTES, JSON.stringify(this.notes()));
          localStorage.setItem(STORAGE_COLLECTIONS, JSON.stringify(this.collections()));
        }
      } catch {
        // Ignore storage quota / private browsing errors
      }
    });

    this.liveSync.onRemoteUpdated((evt) => {
      const openNote = this.editingNote();
      if (openNote && openNote.driveFileId === evt.driveFileId) {
        void this.pullOpenNoteSilently(openNote.id, evt.by);
      }
    });

    this.liveSync.onIncomingOp((incoming) => {
      const openNote = this.editingNote();
      if (openNote && openNote.driveFileId === incoming.driveFileId) {
        this.applyIncomingLiveOp(openNote.id, incoming);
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
        this.dismissLiveWhisper();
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
        if (Object.keys(this.ownedShareLinks()).length === 0 && !this.joinedShareLinks().some((j) => !j.revoked)) return;
        void this.syncAllShareLinks();
      }, SHARE_LINKS_REFRESH_MS);
    }

    // Lightweight single-file fallback poll every 15s when WebSocket is disconnected
    effect((onCleanup) => {
      const token = this.accessToken();
      const openNoteId = this.editingNoteId();
      if (!token || !openNoteId) return;

      const intervalId = setInterval(() => {
        if (!this.liveSync.connected()) {
          void this.pullOpenNoteSilently(openNoteId, null);
        }
      }, 15_000);
      onCleanup(() => clearInterval(intervalId));
    });
  }

  private cloudApi(): DriveApiService | DropboxApiService {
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
    for (const c of colsToUpload) {
      try {
        folderIds.set(c.id, await api.saveCollection(token, c));
      } catch {
        // stays local
      }
    }
    const uploaded = new Set<string>();
    const owned = { ...this.ownedShareLinks() };
    let ownedChanged = false;
    for (const n of toUpload) {
      try {
        const folderId = n.collectionId ? folderIds.get(n.collectionId) ?? null : null;
        const saved = await api.saveNote(token, n, folderId);
        uploaded.add(n.id);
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
    try {
      localStorage.setItem(STORAGE_NOTES, JSON.stringify(notes.filter((n) => !uploaded.has(n.id))));
      localStorage.setItem(STORAGE_COLLECTIONS, JSON.stringify(cols.filter((c) => !folderIds.has(c.id))));
    } catch {
      // ignore
    }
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
      this.driveUser.set(user);
      this.hasOpenedDriveSession.set(true);
      this.accessToken.set(cb.tokens.accessToken);
      this.saveSession(cb.tokens.accessToken, cb.tokens.expiresIn, user, cb.clientId, cb.provider, cb.tokens.refreshToken);
      await this.migrateLocalLists(cb.tokens.accessToken);
      const remote = await this.cloudApi().fetchAllData(cb.tokens.accessToken, user?.emailAddress);
      this.isDriveDataLoaded = true;
      this.cloudNotesFetched = true;
      this.collections.set(remote.collections);
      this.notes.set(this.withShareLinkState(remote.notes));
      this.tab.set('all');
      void this.syncShareLinkRecords().then(() => this.syncAllShareLinks());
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
        localStorage.removeItem(STORAGE_DRIVE_SESSION);
        return;
      }

      this.activeProvider.set(provider);
      this.activeClientId = session.clientId || ENV.googleClientId.trim();
      this.activeRefreshToken = session.refreshToken ?? null;
      this.driveUser.set(session.user ?? null);
      this.loadCachedDriveData();

      this.accessToken.set(session.accessToken);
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
      localStorage.removeItem(STORAGE_DRIVE_SESSION);
      this.accessToken.set(null);
    }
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
    if (user?.emailAddress) {
      localStorage.setItem(STORAGE_LAST_EMAIL, user.emailAddress);
    }
  }

  private handleDriveError(err: unknown, fallback: string): void {
    const t = this.i18n.t();
    const provider = this.providerDisplayName();
    if (err instanceof DriveAuthExpiredError) {
      localStorage.removeItem(STORAGE_DRIVE_SESSION);
      this.accessToken.set(null);
      this.syncError.set(t.cloudSessionExpired(provider));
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

      await this.migrateLocalLists(token);
      const remote = await this.drive.fetchAllData(token, user?.emailAddress);
      const stillDirty = this.dirtyNoteIds;
      const localById = new Map(this.notes().map((n) => [n.id, n]));
      const mergedNotes = remote.notes.map((rn) => {
        const local = localById.get(rn.id);
        if (local && (stillDirty.has(rn.id) || Boolean(local.conflictRemoteMarkdown))) {
          return local;
        }
        return rn;
      });
      for (const dirtyId of stillDirty) {
        const localOnly = localById.get(dirtyId);
        if (localOnly && !mergedNotes.some((n) => n.id === dirtyId)) {
          mergedNotes.unshift(localOnly);
        }
      }
      this.isDriveDataLoaded = true;
      this.cloudNotesFetched = true;
      this.collections.set(remote.collections);
      this.notes.set(this.withShareLinkState(mergedNotes));
      this.tab.set('all');
      void this.syncShareLinkRecords().then(() => this.syncAllShareLinks());
    } catch (err) {
      this.handleDriveError(err, 'Google Drive sign-in failed.');
    } finally {
      this.syncing.set(false);
    }
  }

  async refreshDrive(): Promise<void> {
    const token = this.accessToken();
    if (!token || !this.isOnline()) return;
    this.syncing.set(true);
    this.syncError.set(null);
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
      const remote = await this.cloudApi().fetchAllData(token, this.driveUser()?.emailAddress);
      const stillDirty = this.dirtyNoteIds;
      const localById = new Map(this.notes().map((n) => [n.id, n]));
      const ownedLinks = this.rekeyOwnedLinks(remote.notes);
      const mergedNotes = remote.notes.map((rn) => {
        const local = localById.get(rn.id);
        const base =
          local && (stillDirty.has(rn.id) || Boolean(local.conflictRemoteMarkdown)) ? local : rn;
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
      for (const dirtyId of stillDirty) {
        const localOnly = localById.get(dirtyId);
        if (localOnly && !mergedNotes.some((n) => n.id === dirtyId)) {
          mergedNotes.unshift(localOnly);
        }
      }
      const localPinnedColIds = new Set(this.collections().filter((c) => c.isPinned).map((c) => c.id));
      const mergedCols = remote.collections.map((rc) =>
        localPinnedColIds.has(rc.id) ? { ...rc, isPinned: true } : rc
      );
      for (const localCol of this.collections()) {
        if (!localCol.driveFolderId && !mergedCols.some((c) => c.id === localCol.id)) {
          mergedCols.unshift(localCol);
        }
      }
      this.collections.set(mergedCols);
      this.notes.set(mergedNotes);
      this.remoteUpdateVersion.update((v) => v + 1);
      void this.syncShareLinkRecords().then(() => this.syncAllShareLinks());
    } catch (err) {
      this.handleDriveError(err, 'Sync failed.');
    } finally {
      this.syncing.set(false);
    }
  }

  sendLiveOp(op: LiveOp): void {
    const note = this.editingNote();
    if (!note || note.canEdit === false || !note.driveFileId) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (this.accessToken() && isShared && this.liveSync.connected()) {
      void this.liveSync.sendOp(op, note.driveFileId);
    }
  }

  setLiveDraftActivity(draftText: string, focused: boolean): void {
    const note = this.editingNote();
    if (!note || note.canEdit === false) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (!this.accessToken() || !isShared) return;

    this.localFocusIndex = null;
    this.localFocusPlainText = false;
    this.liveSync.setPresence(focused || draftText.trim().length > 0, null, null);
    this.sendLiveOp({ op: 'draft', text: draftText.trim() });
  }

  setLiveFocus(focusIndex: number | null, focusLine: number | null, blurredIndex?: number | null): void {
    if (blurredIndex !== undefined && blurredIndex !== null && focusIndex === null && this.localFocusIndex !== blurredIndex) {
      return;
    }
    this.localFocusIndex = focusIndex;
    this.localFocusPlainText = focusLine !== null;
    const note = this.editingNote();
    if (!note || note.canEdit === false) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (this.accessToken() && isShared) {
      this.liveSync.setPresence(focusIndex !== null || focusLine !== null, focusIndex, focusLine);
    }
  }

  resolveLiveConflict(choice: 'mine' | 'theirs' | 'both'): void {
    const conflict = this.liveRowConflict();
    const note = this.editingNote();
    this.liveRowConflict.set(null);
    if (!conflict || !note) return;

    if (choice === 'mine') {
      if (conflict.isPlainText) {
        this.sendLiveOp({ op: 'text', text: note.parsed.plainText });
      } else if (conflict.itemIndex !== null && note.parsed.items[conflict.itemIndex]) {
        this.sendLiveOp({ op: 'edit', index: conflict.itemIndex, text: note.parsed.items[conflict.itemIndex].text });
      }
      void this.saveNote(note);
      return;
    }

    let nextPlain = note.parsed.plainText;
    let nextItems = [...note.parsed.items];

    if (choice === 'theirs') {
      if (conflict.isPlainText) {
        nextPlain = conflict.remoteText;
      } else if (conflict.itemIndex !== null && nextItems[conflict.itemIndex]) {
        nextItems[conflict.itemIndex] = { ...nextItems[conflict.itemIndex], text: conflict.remoteText };
      }
    } else if (choice === 'both') {
      if (conflict.isPlainText) {
        nextPlain = `${note.parsed.plainText.trimEnd()}\n\n${conflict.remoteText.trimStart()}`.trim();
        this.sendLiveOp({ op: 'text', text: nextPlain });
      } else {
        const cleanRemote = conflict.remoteText.trim();
        if (cleanRemote) {
          nextItems = [...nextItems, { id: makeId(), text: cleanRemote, isChecked: false }];
          this.sendLiveOp({ op: 'add', text: cleanRemote, checked: false });
        }
        if (conflict.itemIndex !== null && nextItems[conflict.itemIndex]) {
          this.sendLiveOp({ op: 'edit', index: conflict.itemIndex, text: nextItems[conflict.itemIndex].text });
        }
      }
    }

    const raw = serializeMarkdown(note.type, {
      plainText: nextPlain,
      items: nextItems,
      color: note.color,
      category: note.category,
      isArchived: Boolean(note.parsed.isArchived),
      isPinned: note.isPinned,
    });
    const updated: Note = {
      ...note,
      rawMarkdown: raw,
      parsed: { ...note.parsed, plainText: nextPlain, items: nextItems },
      updatedAt: Date.now(),
    };
    this.notes.update((prev) => prev.map((n) => (n.id === note.id ? updated : n)));
    this.remoteUpdateVersion.update((v) => v + 1);
    void this.saveNote(updated);
  }

  private applyIncomingLiveOp(openNoteId: string, incoming: IncomingLiveOp): void {
    const current = this.notes().find((n) => n.id === openNoteId);
    if (!current) return;

    const op = incoming.op;
    const editedRecently = Date.now() - this.lastLocalSaveAt < 3500;
    let nextTitle = current.title;
    let nextType: NoteType = current.type;
    let nextColor: NoteColor = current.color;
    let nextCategory: NoteCategory = current.category;
    let nextPlain = current.parsed.plainText;
    let nextItems = [...current.parsed.items];
    let changed = false;
    let whisper: LiveWhisper | null = null;
    const t = this.i18n.t();

    const resolveIdx = (preferred?: number | null, expectedText?: string): number => {
      if (typeof preferred === 'number' && Number.isInteger(preferred) && preferred >= 0 && preferred < nextItems.length) {
        if (!expectedText || nextItems[preferred].text === expectedText) return preferred;
      }
      if (expectedText) {
        const found = nextItems.findIndex((i) => i.text === expectedText);
        if (found >= 0) return found;
      }
      return typeof preferred === 'number' && Number.isInteger(preferred) ? preferred : -1;
    };

    switch (op.op) {
      case 'nudge':
        if (op.kind === 'at_store' && !incoming.replay) {
          this.showLiveWhisper({ text: t.liveAtStore(incoming.by), isNudge: true });
        }
        return;
      case 'meta':
        if (op.color && NOTE_COLORS.includes(op.color as NoteColor) && op.color !== nextColor) {
          nextColor = op.color as NoteColor;
          changed = true;
        }
        if (op.category && NOTE_CATEGORIES.includes(op.category as NoteCategory) && op.category !== nextCategory) {
          nextCategory = op.category as NoteCategory;
          changed = true;
        }
        if (
          (op.noteType === 'checklist' || op.noteType === 'bullet' || op.noteType === 'text') &&
          op.noteType !== nextType
        ) {
          nextType = op.noteType;
          changed = true;
        }
        if (changed) whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        break;
      case 'replace_items':
        if (Array.isArray(op.items)) {
          // Reuse existing item IDs where text matches to avoid ejecting active focus unnecessarily
          const pool = [...nextItems];
          nextItems = op.items.map((it) => {
            const matchIdx = pool.findIndex((existing) => existing.text === it.text);
            const reusedId = matchIdx >= 0 ? pool.splice(matchIdx, 1)[0].id : makeId();
            return {
              id: reusedId,
              text: it.text,
              isChecked: Boolean(it.checked),
            };
          });
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      case 'title':
        if (typeof op.title === 'string' && op.title !== nextTitle) {
          nextTitle = op.title;
          changed = true;
        }
        break;
      case 'text':
        if (typeof op.text === 'string' && op.text !== nextPlain) {
          if (this.localFocusPlainText && editedRecently) {
            this.liveRowConflict.set({
              by: incoming.by,
              itemIndex: null,
              myText: nextPlain,
              remoteText: op.text,
              isPlainText: true,
            });
            return;
          }
          nextPlain = op.text;
          changed = true;
        }
        break;
      case 'toggle': {
        const idx = resolveIdx(op.index, op.text);
        if (idx >= 0 && idx < nextItems.length && typeof op.checked === 'boolean') {
          if (nextItems[idx].isChecked !== op.checked) {
            const label = nextItems[idx].text;
            nextItems[idx] = { ...nextItems[idx], isChecked: op.checked };
            changed = true;
            whisper = {
              text: op.checked ? t.liveChecked(incoming.by, label) : t.liveUnchecked(incoming.by, label),
              isNudge: false,
            };
          }
        }
        break;
      }
      case 'edit': {
        const idx = op.index ?? -1;
        if (idx >= 0 && idx < nextItems.length && typeof op.text === 'string' && nextItems[idx].text !== op.text) {
          if (this.localFocusIndex === idx && editedRecently) {
            this.liveRowConflict.set({
              by: incoming.by,
              itemIndex: idx,
              myText: nextItems[idx].text,
              remoteText: op.text,
              isPlainText: false,
            });
            return;
          }
          nextItems[idx] = { ...nextItems[idx], text: op.text };
          changed = true;
        }
        break;
      }
      case 'draft': {
        if (incoming.replay) return;
        const text = op.text?.trim() ?? '';
        const draftKey = incoming.clientId || incoming.by;
        this.peerDrafts.update((curr) => {
          const next = { ...curr };
          if (!text) {
            delete next[draftKey];
          } else {
            next[draftKey] = { name: incoming.by, text };
          }
          return next;
        });
        return;
      }
      case 'add': {
        const cleaned = op.text?.trim();
        if (cleaned) {
          nextItems = [...nextItems, { id: makeId(), text: cleaned, isChecked: Boolean(op.checked) }];
          changed = true;
          whisper = { text: t.liveAdded(incoming.by, cleaned), isNudge: false };
          const draftKey = incoming.clientId || incoming.by;
          this.peerDrafts.update((curr) => {
            if (!(draftKey in curr) && !(incoming.by in curr)) return curr;
            const next = { ...curr };
            delete next[draftKey];
            delete next[incoming.by];
            return next;
          });
        }
        break;
      }
      case 'delete': {
        const idx = resolveIdx(op.index, op.text);
        if (idx >= 0 && idx < nextItems.length) {
          const removedText = nextItems[idx].text;
          nextItems = nextItems.filter((_, i) => i !== idx);
          changed = true;
          whisper = { text: t.liveDeleted(incoming.by, removedText), isNudge: false };
        }
        break;
      }
      case 'reorder': {
        const from = op.from ?? -1;
        const to = op.to ?? -1;
        if (from >= 0 && from < nextItems.length && to >= 0 && to < nextItems.length && from !== to) {
          const [moved] = nextItems.splice(from, 1);
          nextItems.splice(to, 0, moved);
          changed = true;
        }
        break;
      }
      case 'clear_checked': {
        const remaining = nextItems.filter((i) => !i.isChecked);
        if (remaining.length !== nextItems.length) {
          nextItems = remaining;
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      }
      case 'uncheck_all': {
        if (nextItems.some((i) => i.isChecked)) {
          nextItems = nextItems.map((i) => ({ ...i, isChecked: false }));
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      }
    }

    if (!changed) return;

    const raw = serializeMarkdown(nextType, {
      plainText: nextPlain,
      items: nextItems,
      color: nextColor,
      category: nextCategory,
      isArchived: Boolean(current.parsed.isArchived),
      isPinned: current.isPinned,
    });
    const updatedNote: Note = {
      ...current,
      title: nextTitle,
      type: nextType,
      color: nextColor,
      category: nextCategory,
      rawMarkdown: raw,
      parsed: {
        ...current.parsed,
        type: nextType,
        color: nextColor,
        category: nextCategory,
        plainText: nextPlain,
        items: nextItems,
        rawMarkdown: raw,
      },
      updatedAt: Date.now(),
    };

    this.notes.update((prev) => prev.map((n) => (n.id === openNoteId ? updatedNote : n)));
    this.remoteUpdateVersion.update((v) => v + 1);
    if (!incoming.replay) {
      if (whisper) {
        this.showLiveWhisper(whisper);
      } else {
        this.flashLiveBadge(openNoteId, incoming.by);
      }
    }
  }

  private originalDocTitle: string | null = null;

  private showLiveWhisper(whisper: LiveWhisper): void {
    if (this.liveWhisperTimer) clearTimeout(this.liveWhisperTimer);
    this.liveWhisper.set(whisper);
    if (whisper.isNudge && typeof document !== 'undefined') {
      if (this.originalDocTitle === null) this.originalDocTitle = document.title;
      document.title = `${whisper.text} — Samlist`;
      if (typeof Notification !== 'undefined' && Notification.permission === 'granted' && document.hidden) {
        try {
          new Notification('Samlist', { body: whisper.text, icon: '/icon.svg' });
        } catch {
          // ignore
        }
      }
    }
    this.liveWhisperTimer = setTimeout(() => {
      this.dismissLiveWhisper();
    }, whisper.isNudge ? 10_000 : 3_800);
  }

  dismissLiveWhisper(): void {
    if (this.liveWhisperTimer) {
      clearTimeout(this.liveWhisperTimer);
      this.liveWhisperTimer = null;
    }
    this.liveWhisper.set(null);
    if (this.originalDocTitle !== null && typeof document !== 'undefined') {
      document.title = this.originalDocTitle;
      this.originalDocTitle = null;
    }
  }

  private flashLiveBadge(openNoteId: string, updatedBy: string | null): void {
    this.liveUpdatedNoteId.set(openNoteId);
    this.liveUpdatedBy.set(updatedBy);
    if (this.liveBadgeTimer) clearTimeout(this.liveBadgeTimer);
    this.liveBadgeTimer = setTimeout(() => {
      if (this.liveUpdatedNoteId() === openNoteId) {
        this.liveUpdatedNoteId.set(null);
        this.liveUpdatedBy.set(null);
      }
    }, 4500);
  }

  private async pullOpenNoteSilently(openNoteId: string, updatedBy: string | null): Promise<void> {
    const token = this.accessToken();
    if (!token || !this.isOnline() || this.syncing()) return;
    if (this.dirtyNoteIds.has(openNoteId) || this.pendingDriveSaveTimers.has(openNoteId)) return;
    if (Date.now() - this.lastLocalSaveAt < 1800) return;

    const currentNote = this.notes().find((n) => n.id === openNoteId);
    const isShared = Boolean(
      currentNote && (currentNote.shareDirection !== 'personal' || currentNote.sharedWith.length > 0)
    );
    if (!currentNote?.driveFileId || !isShared || currentNote.conflictRemoteMarkdown) return;

    try {
      const latest = await this.cloudApi().fetchSingleNote(
        token,
        currentNote.driveFileId,
        currentNote,
        this.driveUser()?.emailAddress
      );
      if (!latest || Date.now() - this.lastLocalSaveAt < 1800) return;
      if (this.dirtyNoteIds.has(openNoteId) || this.pendingDriveSaveTimers.has(openNoteId)) return;
      const freshLocal = this.notes().find((n) => n.id === openNoteId);
      if (!freshLocal || freshLocal.conflictRemoteMarkdown) return;
      if (freshLocal.rawMarkdown !== currentNote.rawMarkdown || freshLocal.title !== currentNote.title) {
        // Local edit or live op arrived while fetchSingleNote was in-flight; only refresh checksum if content matches
        if (latest.rawMarkdown === freshLocal.rawMarkdown && latest.driveMd5Checksum) {
          this.notes.update((prev) =>
            prev.map((n) => (n.id === openNoteId ? { ...n, driveMd5Checksum: latest.driveMd5Checksum } : n))
          );
        }
        return;
      }

      const changed = latest.rawMarkdown !== currentNote.rawMarkdown || latest.title !== currentNote.title;
      if (changed) {
        this.notes.update((prev) => prev.map((n) => (n.id === openNoteId ? latest : n)));
        this.remoteUpdateVersion.update((v) => v + 1);
        this.flashLiveBadge(openNoteId, updatedBy);
      } else if (latest.driveMd5Checksum && latest.driveMd5Checksum !== currentNote.driveMd5Checksum) {
        this.notes.update((prev) =>
          prev.map((n) => (n.id === openNoteId ? { ...n, driveMd5Checksum: latest.driveMd5Checksum } : n))
        );
      }
    } catch (err) {
      if (err instanceof DriveAuthExpiredError) {
        this.handleDriveError(err, '');
      }
      // Silent background sync should never disturb editing on transient hiccups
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
      this.cloudApi().revokeAccessToken(token);
    }
    this.cloudApi().clearRootFolderCache();
    this.activeRefreshToken = null;
    this.liveSync.disconnect();
    for (const timer of this.pendingDriveSaveTimers.values()) clearTimeout(timer);
    this.pendingDriveSaveTimers.clear();
    this.inFlightNoteCreates.clear();
    this.inFlightColCreates.clear();
    if (this.liveBadgeTimer) clearTimeout(this.liveBadgeTimer);
    if (this.liveWhisperTimer) clearTimeout(this.liveWhisperTimer);
    if (this.editingIdleTimer) clearTimeout(this.editingIdleTimer);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);

    localStorage.removeItem(STORAGE_DRIVE_SESSION);
    localStorage.removeItem(STORAGE_DRIVE_CACHE_NOTES);
    localStorage.removeItem(STORAGE_DRIVE_CACHE_COLLECTIONS);
    localStorage.removeItem(STORAGE_DIRTY_NOTES);
    localStorage.removeItem(STORAGE_LAST_EMAIL);
    this.dirtyNoteIds.clear();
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

  async createNote(type: NoteType, collectionId: string | null = this.activeCollectionId()): Promise<void> {
    const parentCol = this.collections().find((c) => c.id === collectionId) ?? null;
    const raw = serializeMarkdown(type);
    const newNote: Note = {
      id: makeId(),
      title: '',
      type,
      color: 'default',
      category: 'none',
      collectionId,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, type),
      isPinned: false,
      canEdit: true,
      shareDirection: parentCol?.shareDirection ?? 'personal',
      ownerName: parentCol?.ownerName ?? 'You',
      sharedWith: parentCol?.sharedWith ?? [],
      driveFileId: null,
      updatedAt: Date.now(),
    };
    this.notes.update((prev) => [newNote, ...prev]);
    this.editingNoteId.set(newNote.id);

    const token = this.accessToken();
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
    if (updated.canEdit === false) return;
    this.lastLocalSaveAt = Date.now();
    this.noteRevisions.set(updated.id, (this.noteRevisions.get(updated.id) ?? 0) + 1);
    this.notes.update((prev) =>
      prev.map((n) =>
        n.id === updated.id
          ? {
              ...updated,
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
        this.scheduleShareOnlyPush(updated.id, immediate);
      }
      return;
    }
    if (updated.shareLinkRole === 'joined') {
      // Joined lists never belong in this user's own Drive/Dropbox
      this.scheduleShareOnlyPush(updated.id, immediate);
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
      await this.pushShareLinkSnapshot(latest);
      this.clearDirty(noteId);
      return;
    }
    const token = this.accessToken();
    if (token) {
      await this.pushSingleNoteToDrive(token, latest, notifyLive);
    }
    if (this.ownedShareLinks()[latest.id]) {
      await this.pushShareLinkSnapshot(latest);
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
        await this.pushShareLinkSnapshot(note);
        continue;
      }
      await this.pushSingleNoteToDrive(token, note, false);
      if (this.ownedShareLinks()[note.id]) {
        await this.pushShareLinkSnapshot(note);
      }
    }
  }

  private readonly shareOnlyTimers = new Map<string, ReturnType<typeof setTimeout>>();
  private readonly pendingSharePushIds = new Set<string>();

  private scheduleShareOnlyPush(noteId: string, immediate: boolean): void {
    const existing = this.shareOnlyTimers.get(noteId);
    if (existing) clearTimeout(existing);
    this.shareOnlyTimers.delete(noteId);
    if (!this.isOnline()) {
      this.pendingSharePushIds.add(noteId);
      this.pendingSyncVersion.update((v) => v + 1);
      return;
    }
    const run = () => {
      this.shareOnlyTimers.delete(noteId);
      const latest = this.notes().find((n) => n.id === noteId);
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

  private async flushPendingSharePushes(): Promise<void> {
    const ids = Array.from(this.pendingSharePushIds);
    this.pendingSharePushIds.clear();
    this.pendingSyncVersion.update((v) => v + 1);
    for (const id of ids) {
      const note = this.notes().find((n) => n.id === id);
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
  private rekeyOwnedLinks(remoteNotes: Note[]): Record<string, OwnedShareLink> {
    const owned = this.ownedShareLinks();
    const remoteIds = new Set(remoteNotes.map((n) => n.id));
    const localById = new Map(this.notes().map((n) => [n.id, n]));
    const next: Record<string, OwnedShareLink> = { ...owned };
    let changed = false;
    for (const [id, link] of Object.entries(owned)) {
      const fileId = link.driveFileId || localById.get(id)?.driveFileId || null;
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
      const base = this.shareLinks.getBase(id);
      if (base) {
        this.shareLinks.saveBase(match.id, base);
        this.shareLinks.removeBase(id);
      }
      if (this.editingNoteId() === id) this.editingNoteId.set(match.id);
      changed = true;
    }
    if (!changed) return owned;
    this.ownedShareLinks.set(next);
    this.shareLinks.saveOwnedLinks(next);
    this.scheduleShareRecordsSync();
    return next;
  }

  private withShareLinkState(remoteNotes: Note[]): Note[] {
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
    const joined = this.notes().filter(
      (n) => n.shareLinkRole === 'joined' && !annotated.some((a) => a.id === n.id)
    );
    return [...joined, ...annotated];
  }

  private async ensureNoteDriveFileId(token: string, note: Note): Promise<string> {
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
      const saved = await this.cloudApi().saveNote(token, latest, parentFolderId);
      this.notes.update((prev) =>
        prev.map((n) => (n.id === note.id ? { ...n, driveFileId: saved.id, driveMd5Checksum: saved.md5Checksum } : n))
      );
      return saved.id;
    })().finally(() => {
      this.inFlightNoteCreates.delete(note.id);
    });
    this.inFlightNoteCreates.set(note.id, promise);
    return promise;
  }

  private async ensureCollectionDriveFolderId(token: string, col: NoteCollection): Promise<string> {
    const latest = this.collections().find((c) => c.id === col.id) ?? col;
    if (latest.driveFolderId) return latest.driveFolderId;
    const existing = this.inFlightColCreates.get(col.id);
    if (existing) return existing;

    const promise = this.cloudApi()
      .saveCollection(token, latest)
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

  private pushSingleNoteToDrive(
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
      if (!mergedToSave.driveFileId) {
        await this.ensureNoteDriveFileId(token, mergedToSave);
      } else {
        const parentCol = this.collections().find((c) => c.id === mergedToSave.collectionId);
        const saved = await this.cloudApi().saveNote(token, mergedToSave, parentCol?.driveFolderId, forceOverwrite);
        if (saved.md5Checksum) {
          this.notes.update((prev) =>
            prev.map((n) =>
              n.id === mergedToSave.id
                ? { ...n, driveMd5Checksum: saved.md5Checksum, conflictRemoteMarkdown: null }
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
      if (err instanceof DriveConflictError) {
        this.clearDirty(toSave.id);
        this.notes.update((prev) =>
          prev.map((n) =>
            n.id === toSave.id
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
        this.clearDirty(toSave.id);
        this.notes.update((prev) => prev.map((n) => (n.id === toSave.id ? { ...n, canEdit: false } : n)));
        return;
      }
      this.markDirty(toSave.id);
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

  private markDirty(noteId: string): void {
    this.dirtyNoteIds.add(noteId);
    this.pendingSyncVersion.update((v) => v + 1);
    try {
      localStorage.setItem(STORAGE_DIRTY_NOTES, JSON.stringify(Array.from(this.dirtyNoteIds)));
    } catch {
      // ignore
    }
  }

  private clearDirty(noteId: string): void {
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
    const token = this.accessToken();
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
      } catch (err) {
        this.notes.update((prev) => prev.map((n) => (n.id === note.id ? { ...n, collectionId: prevCollectionId } : n)));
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
    const token = this.accessToken();
    if (token) {
      try {
        const folderId = await this.ensureCollectionDriveFolderId(token, updated);
        await this.cloudApi().saveCollection(token, { ...updated, driveFolderId: folderId });
      } catch (err) {
        this.collections.update((prev) => prev.map((c) => (c.id === col.id ? { ...c, title: prevTitle } : c)));
        this.handleDriveError(err, '');
      }
    }
  }

  async updateCollectionColor(col: NoteCollection, color: NoteColor): Promise<void> {
    if (col.canEdit === false) return;
    const prevColor = col.color;
    const updated: NoteCollection = { ...col, color, updatedAt: Date.now() };
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    const token = this.accessToken();
    if (token) {
      try {
        const folderId = await this.ensureCollectionDriveFolderId(token, updated);
        await this.cloudApi().saveCollection(token, { ...updated, driveFolderId: folderId });
      } catch (err) {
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
      this.leaveJoinedShareLink(note.id);
      return;
    }
    const timer = this.pendingDriveSaveTimers.get(note.id);
    if (timer) {
      clearTimeout(timer);
      this.pendingDriveSaveTimers.delete(note.id);
    }
    this.deletedNoteWasDirty = this.dirtyNoteIds.has(note.id) || !note.driveFileId;
    this.clearDirty(note.id);
    this.editingNoteId.set(null);
    this.notes.update((prev) => prev.filter((n) => n.id !== note.id));
    this.deletedNoteUndo.set(note);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);
    this.undoToastTimer = setTimeout(() => {
      if (this.deletedNoteUndo()?.id === note.id) {
        this.deletedNoteUndo.set(null);
      }
      // Undo window over: a deleted list's share link must stop working for guests
      void this.revokeOrphanedOwnedLinks();
    }, 6000);

    const token = this.accessToken();
    if (token && note.shareDirection !== 'shared_with_me') {
      let fileId = note.driveFileId;
      if (!fileId) {
        const inFlight = this.inFlightNoteCreates.get(note.id);
        if (inFlight) {
          fileId = await inFlight.catch(() => null);
        }
      }
      if (fileId) {
        const prev = this.noteTrashQueues.get(note.id) ?? Promise.resolve();
        const job = prev
          .catch(() => {})
          .then(() =>
            this.cloudApi().trashItem(token, fileId!).catch((err) => {
              if (err instanceof DriveAuthExpiredError) this.handleDriveError(err, '');
            })
          );
        this.noteTrashQueues.set(note.id, job);
        await job;
      }
    }
  }

  async undoDeleteNote(): Promise<void> {
    const note = this.deletedNoteUndo();
    if (!note) return;
    this.deletedNoteUndo.set(null);
    if (this.undoToastTimer) clearTimeout(this.undoToastTimer);
    this.notes.update((prev) => [note, ...prev]);
    if (this.deletedNoteWasDirty) {
      this.markDirty(note.id);
    }
    const token = this.accessToken();
    if (token && note.driveFileId && note.shareDirection !== 'shared_with_me') {
      const prev = this.noteTrashQueues.get(note.id) ?? Promise.resolve();
      const job = prev
        .catch(() => {})
        .then(() =>
          this.cloudApi().untrashItem(token, note.driveFileId!).catch((err) => {
            if (err instanceof DriveAuthExpiredError) this.handleDriveError(err, '');
          })
        );
      this.noteTrashQueues.set(note.id, job);
      await job;
    }
  }

  async deleteCollection(col: NoteCollection): Promise<void> {
    if (!window.confirm(this.i18n.t().confirmDeleteCollection(col.title))) return;
    const childNotes = this.notes().filter((n) => n.collectionId === col.id);
    this.activeCollectionId.set(null);
    this.collections.update((prev) => prev.filter((c) => c.id !== col.id));
    this.notes.update((prev) => prev.map((n) => (n.collectionId === col.id ? { ...n, collectionId: null } : n)));
    const token = this.accessToken();
    if (token && col.driveFolderId) {
      // Await any in-flight creates for child notes and move every remote child out BEFORE trashing the folder
      const moveJobs = childNotes.map(async (n) => {
        let fileId = n.driveFileId;
        if (!fileId) {
          const inFlight = this.inFlightNoteCreates.get(n.id);
          if (inFlight) fileId = await inFlight;
        }
        if (fileId) {
          await this.cloudApi().moveNoteParent(token, fileId, null, col.driveFolderId, null);
        }
      });
      const results = await Promise.allSettled(moveJobs);
      const anyFailed = results.some((r) => r.status === 'rejected');
      if (anyFailed) {
        // Roll back collection locally so child notes aren't trashed inside Google Drive!
        this.collections.update((prev) => [col, ...prev]);
        const childIds = new Set(childNotes.map((n) => n.id));
        this.notes.update((prev) => prev.map((n) => (childIds.has(n.id) ? { ...n, collectionId: col.id } : n)));
        const firstErr = results.find((r): r is PromiseRejectedResult => r.status === 'rejected')?.reason;
        this.handleDriveError(firstErr, '');
        return;
      }
      if (col.shareDirection !== 'shared_with_me') {
        await this.cloudApi().trashItem(token, col.driveFolderId).catch((err) => {
          if (err instanceof DriveAuthExpiredError) this.handleDriveError(err, '');
        });
      }
    }
  }

  exportNoteMarkdown(note: Note): void {
    const filename = `${(note.title || 'samlist-note').replace(/[/\\:*?"<>|]/g, '-')}.md`;
    this.triggerDownload(filename, note.rawMarkdown);
  }

  async copyNoteAsText(note: Note): Promise<boolean> {
    const formatted = formatShareableText(note);
    if (!formatted) return false;
    try {
      await navigator.clipboard.writeText(formatted);
      return true;
    } catch {
      return false;
    }
  }

  async duplicateNote(source: Note): Promise<void> {
    await this.flushPendingNoteSave(source.id);
    const suffix = this.i18n.t().duplicateSuffix;
    const baseTitle = source.title.trim();
    const newTitle = baseTitle ? `${baseTitle} (${suffix})` : suffix;
    const uncheckedItems = source.parsed.items.map((it) => ({
      ...it,
      id: makeId(),
      isChecked: false,
    }));
    const raw = serializeMarkdown(source.type, {
      plainText: source.parsed.plainText,
      items: uncheckedItems,
      color: source.color,
      category: source.category,
    });
    const sourceCol = this.collections().find((c) => c.id === source.collectionId) ?? null;
    const safeCollectionId =
      sourceCol && sourceCol.canEdit !== false && sourceCol.shareDirection === 'personal' && sourceCol.sharedWith.length === 0
        ? source.collectionId
        : null;
    const clone: Note = {
      id: makeId(),
      title: newTitle,
      type: source.type,
      color: source.color,
      category: source.category,
      collectionId: safeCollectionId,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, source.type),
      isPinned: false,
      canEdit: true,
      shareDirection: 'personal',
      ownerName: 'You',
      sharedWith: [],
      driveFileId: null,
      updatedAt: Date.now(),
    };
    this.notes.update((prev) => [clone, ...prev]);
    this.editingNoteId.set(clone.id);

    const token = this.accessToken();
    if (token) {
      const cloneRev = (this.noteRevisions.get(clone.id) ?? 0) + 1;
      this.noteRevisions.set(clone.id, cloneRev);
      this.markDirty(clone.id);
      if (!this.isOnline()) return;
      try {
        await this.ensureNoteDriveFileId(token, clone);
        if (!this.pendingDriveSaveTimers.has(clone.id) && this.noteRevisions.get(clone.id) === cloneRev) {
          this.clearDirty(clone.id);
        }
      } catch (err) {
        this.handleDriveError(err, '');
      }
    }
  }

  exportAllMarkdown(): void {
    const sections = this.notes().map((n) => `# ${n.title || 'Untitled'}\n\n${n.rawMarkdown.trim()}\n`);
    const combined = sections.join('\n---\n\n');
    const date = new Date().toISOString().slice(0, 10);
    this.triggerDownload(`samlist-backup-${date}.md`, combined);
  }

  private triggerDownload(filename: string, content: string): void {
    const blob = new Blob([content], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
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

  sendItemsToNote(source: Note, targetNoteId: string): { count: number; targetTitle: string } | null {
    const target = this.notes().find((n) => n.id === targetNoteId);
    if (!target || target.canEdit === false) return null;
    const rawLines =
      source.type === 'checklist'
        ? source.parsed.items.filter((i) => !i.isChecked).map((i) => i.text)
        : source.type === 'bullet'
          ? source.parsed.items.map((i) => i.text)
          : splitPastedLines(source.parsed.plainText);
    const cleanLines = rawLines.map((l) => l.trim()).filter(Boolean);
    if (cleanLines.length === 0) return null;

    const isGroceryTarget = target.type === 'checklist' && target.category === 'grocery';
    const formatted = cleanLines.map((line) =>
      isGroceryTarget
        ? (() => {
            const p = parseQuickGroceryInput(line);
            return formatGroceryItem(p.name, p.quantity, p.note);
          })()
        : line
    );

    let nextPlain = target.parsed.plainText;
    const nextItems = [...target.parsed.items];
    let addedCount = 0;
    if (target.type === 'text') {
      nextPlain = [nextPlain.trimEnd(), formatted.join('\n')].filter(Boolean).join('\n\n');
      addedCount = formatted.length;
    } else {
      const norm = (s: string) =>
        isGroceryTarget ? parseExistingGroceryItem(s).name.trim().toLowerCase() : s.trim().toLowerCase();
      for (const itemText of formatted) {
        const key = norm(itemText);
        const checkedIdx = nextItems.findIndex((it) => it.isChecked && norm(it.text) === key);
        const activeExists = nextItems.some((it) => !it.isChecked && norm(it.text) === key);
        if (checkedIdx >= 0) {
          nextItems[checkedIdx] = { ...nextItems[checkedIdx], text: itemText, isChecked: false };
          addedCount++;
        } else if (!activeExists) {
          nextItems.push({ id: makeId(), text: itemText, isChecked: false });
          addedCount++;
        }
      }
    }
    if (addedCount === 0) return null;

    const raw = serializeMarkdown(target.type, {
      plainText: nextPlain,
      items: nextItems,
      color: target.color,
      category: target.category,
      isArchived: Boolean(target.parsed.isArchived),
      isPinned: target.isPinned,
    });
    const updatedTarget: Note = {
      ...target,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, target.type),
      updatedAt: Date.now(),
    };
    this.saveNote(updatedTarget, true);
    return { count: addedCount, targetTitle: target.title || this.i18n.t().types[target.type] };
  }

  async sendAtStoreNudge(note: Note): Promise<'live' | 'copied'> {
    if (note.canEdit !== false && this.liveSync.connected() && this.liveSync.peers().length > 0) {
      this.sendLiveOp({ op: 'nudge', kind: 'at_store' });
      return 'live';
    }
    const msg = this.i18n.t().atStoreMessage(note.title || this.i18n.t().appName);
    let copied = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(msg);
        copied = true;
      }
    } catch {
      copied = false;
    }
    if (!copied && typeof document !== 'undefined') {
      try {
        const ta = document.createElement('textarea');
        ta.value = msg;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        document.execCommand('copy');
        ta.remove();
      } catch {
        // ignore
      }
    }
    return 'copied';
  }

  async shareNoteWithEmail(note: Note, email: string, role: 'writer' | 'reader' = 'writer'): Promise<void> {
    const clean = email.trim().toLowerCase();
    if (!clean) return;
    this.recordShareEmail(clean);
    const prevSnapshot = note;
    const nextShared = Array.from(new Set([...note.sharedWith, clean]));
    const nextDir = note.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me';
    this.notes.update((prev) =>
      prev.map((n) => (n.id === note.id ? { ...n, shareDirection: nextDir, sharedWith: nextShared } : n))
    );
    const token = this.accessToken();
    if (token) {
      try {
        const fresh = this.notes().find((n) => n.id === note.id) ?? { ...note, shareDirection: nextDir, sharedWith: nextShared };
        const fileId = await this.ensureNoteDriveFileId(token, fresh);
        await this.cloudApi().shareItem(token, fileId, clean, role);
      } catch (err) {
        this.notes.update((prev) =>
          prev.map((n) =>
            n.id === note.id
              ? { ...n, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : n
          )
        );
        this.handleDriveError(err, '');
      }
    }
  }

  async revokeNoteShare(note: Note, email: string): Promise<void> {
    const prevSnapshot = note;
    const remaining = note.sharedWith.filter((e) => e !== email);
    this.notes.update((prev) =>
      prev.map((n) =>
        n.id === note.id
          ? {
              ...n,
              sharedWith: remaining,
              shareDirection:
                n.shareDirection === 'shared_with_me'
                  ? 'shared_with_me'
                  : remaining.length > 0
                    ? 'shared_by_me'
                    : 'personal',
            }
          : n
      )
    );
    const token = this.accessToken();
    if (token && note.driveFileId) {
      try {
        await this.cloudApi().revokeShare(token, note.driveFileId, email);
      } catch (err) {
        this.notes.update((prev) =>
          prev.map((n) =>
            n.id === note.id
              ? { ...n, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : n
          )
        );
        this.handleDriveError(err, 'Remove share failed.');
      }
    }
  }

  async shareCollectionWithEmail(
    col: NoteCollection,
    email: string,
    role: 'writer' | 'reader' = 'writer'
  ): Promise<void> {
    const clean = email.trim().toLowerCase();
    if (!clean) return;
    this.recordShareEmail(clean);
    const prevSnapshot = col;
    const nextShared = Array.from(new Set([...col.sharedWith, clean]));
    const updated: NoteCollection = {
      ...col,
      shareDirection: col.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me',
      sharedWith: nextShared,
    };
    this.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    const token = this.accessToken();
    if (token) {
      try {
        const folderId = await this.ensureCollectionDriveFolderId(token, updated);
        await this.cloudApi().shareItem(token, folderId, clean, role);
      } catch (err) {
        this.collections.update((prev) =>
          prev.map((c) =>
            c.id === col.id
              ? { ...c, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : c
          )
        );
        this.handleDriveError(err, 'Share failed.');
      }
    }
  }

  async revokeCollectionShare(col: NoteCollection, email: string): Promise<void> {
    const prevSnapshot = col;
    const remaining = col.sharedWith.filter((e) => e !== email);
    this.collections.update((prev) =>
      prev.map((c) =>
        c.id === col.id
          ? {
              ...c,
              sharedWith: remaining,
              shareDirection:
                c.shareDirection === 'shared_with_me'
                  ? 'shared_with_me'
                  : remaining.length > 0
                    ? 'shared_by_me'
                    : 'personal',
            }
          : c
      )
    );
    const token = this.accessToken();
    if (token && col.driveFolderId) {
      try {
        await this.cloudApi().revokeShare(token, col.driveFolderId, email);
      } catch (err) {
        this.collections.update((prev) =>
          prev.map((c) =>
            c.id === col.id
              ? { ...c, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : c
          )
        );
        this.handleDriveError(err, 'Remove share failed.');
      }
    }
  }

  private recordShareEmail(email: string): void {
    const clean = email.trim().toLowerCase();
    if (!clean || !clean.includes('@')) return;
    const next = [clean, ...this.recentShareEmails().filter((e) => e !== clean)].slice(0, 20);
    this.recentShareEmails.set(next);
    try {
      localStorage.setItem(STORAGE_RECENT_SHARE_EMAILS, JSON.stringify(next));
    } catch {
      // ignore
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

  private matchesNoteQuery(note: Note, query: string): boolean {
    if (!query) return true;
    return (
      note.title.toLowerCase().includes(query) ||
      note.rawMarkdown.toLowerCase().includes(query) ||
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

  // ---------------------------------------------------------------------------
  // Universal E2E Share Links (cross-cloud: Google Drive <-> Dropbox <-> Guests)
  // ---------------------------------------------------------------------------

  getShareLinkUrlForNote(noteId: string): string | null {
    const owned = this.ownedShareLinks()[noteId];
    if (!owned) return null;
    return buildShareLinkUrl(owned.roomId, owned.key);
  }

  async createOrGetShareLink(noteId: string): Promise<string | null> {
    // Another of your devices may have shared this list since we last looked: reuse its link
    if (!this.ownedShareLinks()[noteId] && this.accessToken() && this.isOnline()) {
      this.shareLinkBusy.set(true);
      await this.syncShareLinkRecords().catch(() => {});
      this.shareLinkBusy.set(false);
    }
    const existing = this.ownedShareLinks()[noteId];
    if (existing) return buildShareLinkUrl(existing.roomId, existing.key);
    const note = this.notes().find((n) => n.id === noteId);
    if (!note || note.shareLinkRole === 'joined') return null;

    this.shareLinkBusy.set(true);
    this.syncError.set(null);
    try {
      const myName =
        this.driveUser()?.displayName?.trim() ||
        this.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
        'Owner';
      const { link, shareUrl } = await this.shareLinks.createShareRoom(noteId, {
        title: note.title,
        rawMarkdown: withoutPersonalFlags(note.rawMarkdown),
        updatedAt: note.updatedAt || Date.now(),
        updatedBy: myName,
      });
      const nextMap = { ...this.ownedShareLinks(), [noteId]: { ...link, driveFileId: note.driveFileId } };
      this.ownedShareLinks.set(nextMap);
      this.shareLinks.saveOwnedLinks(nextMap);
      this.scheduleShareRecordsSync();
      this.shareLinks.saveBase(noteId, { version: link.version, ...sharedContent(note) });
      this.notes.update((prev) =>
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
      this.syncError.set(err instanceof Error ? err.message : 'Could not create share link.');
      return null;
    } finally {
      this.shareLinkBusy.set(false);
    }
  }

  async resetShareLink(noteId: string): Promise<string | null> {
    await this.revokeShareLink(noteId);
    return this.createOrGetShareLink(noteId);
  }

  async revokeShareLink(noteId: string): Promise<void> {
    const existing = this.ownedShareLinks()[noteId];
    if (!existing) return;
    this.shareLinkBusy.set(true);
    try {
      // Stop listening first: the relay announces the revoke to everyone in the room, us included
      this.shareLinks.unwatchShareRoom();
      await this.shareLinks.revokeShareRoom(existing.roomId, existing.ownerToken).catch(() => false);
      this.shareLinks.removeBase(noteId);
      this.shareLinks.addTombstone(existing.roomId);
      this.removeJoinedTwins(new Set([existing.roomId]));
      this.scheduleShareRecordsSync();
      const nextMap = { ...this.ownedShareLinks() };
      delete nextMap[noteId];
      this.ownedShareLinks.set(nextMap);
      this.shareLinks.saveOwnedLinks(nextMap);
      this.notes.update((prev) =>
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
      this.shareLinks.unwatchShareRoom();
    } finally {
      this.shareLinkBusy.set(false);
    }
  }

  async joinShareLinkFromUrl(rawUrl: string): Promise<boolean> {
    const parsed = parseShareLinkUrl(rawUrl);
    if (!parsed) {
      this.syncError.set(
        this.i18n.t().invalidShareLink
      );
      return false;
    }
    return this.joinShareLink(parsed.roomId, parsed.key);
  }

  async joinShareLink(roomId: string, key: string): Promise<boolean> {
    this.syncError.set(null);
    // Your own link: open your list instead of joining it as a second copy
    const ownedNoteId = Object.values(this.ownedShareLinks()).find((l) => l.roomId === roomId)?.noteId;
    if (ownedNoteId && this.notes().some((n) => n.id === ownedNoteId)) {
      this.editingNoteId.set(ownedNoteId);
      this.openNoteRequest.set(ownedNoteId);
      return true;
    }
    this.syncing.set(true);
    try {
      const res = await this.shareLinks.fetchSnapshot(roomId, key);
      if (res.status === 'revoked') {
        this.syncError.set(
          this.i18n.t().sharedListGone
        );
        return false;
      }
      if (res.status === 'error') {
        this.syncError.set(res.message);
        return false;
      }

      const noteId = `slink_${roomId}`;
      const existingJoined = this.joinedShareLinks();
      const record: JoinedShareLink = {
        noteId,
        roomId,
        key,
        version: res.version,
        updatedAt: res.updatedAt,
        revoked: false,
        changedAt: Date.now(),
      };
      const nextJoined = [
        record,
        ...existingJoined.filter((j) => j.roomId !== roomId),
      ];
      this.joinedShareLinks.set(nextJoined);
      this.shareLinks.saveJoinedLinks(nextJoined);
      this.scheduleShareRecordsSync();

      const joinedNote = this.buildJoinedNote(noteId, roomId, res.snapshot, res.updatedAt);
      this.shareLinks.saveBase(noteId, { version: res.version, ...sharedContent(res.snapshot) });

      const alreadyJoined = this.notes().some((n) => n.id === noteId);
      this.notes.update((prev) =>
        alreadyJoined ? prev.map((n) => (n.id === noteId ? joinedNote : n)) : [joinedNote, ...prev]
      );
      this.editingNoteId.set(noteId);
      this.openNoteRequest.set(noteId);
      if (!alreadyJoined) this.joinedNotice.set(joinedNote.title);
      this.remoteUpdateVersion.update((v) => v + 1);
      return true;
    } finally {
      this.syncing.set(false);
    }
  }

  leaveJoinedShareLink(noteId: string): void {
    this.shareLinks.removeBase(noteId);
    const leaving = this.joinedShareLinks().find((j) => j.noteId === noteId);
    if (leaving) this.shareLinks.addTombstone(leaving.roomId);
    this.scheduleShareRecordsSync();
    const nextJoined = this.joinedShareLinks().filter((j) => j.noteId !== noteId);
    this.joinedShareLinks.set(nextJoined);
    this.shareLinks.saveJoinedLinks(nextJoined);
    this.notes.update((prev) => prev.filter((n) => n.id !== noteId));
    if (this.editingNoteId() === noteId) {
      this.editingNoteId.set(null);
      this.shareLinks.unwatchShareRoom();
    }
  }

  private async handleIncomingShareLinkUrl(): Promise<void> {
    if (typeof window === 'undefined') return;
    const full = `${window.location.pathname}${window.location.hash}`;
    const parsed = parseShareLinkUrl(full);
    if (!parsed) {
      // A /s/ link whose #key was cut off (some apps drop everything after #): say so instead of a blank landing page
      if (window.location.pathname.startsWith('/s/')) {
        window.history.replaceState(null, '', '/');
        this.syncError.set(this.i18n.t().invalidShareLink);
      }
      return;
    }
    window.history.replaceState(null, '', '/');
    await this.joinShareLink(parsed.roomId, parsed.key);
  }

  private pushShareLinkSnapshot(note: Note): Promise<void> {
    return this.syncShareNote(note.id);
  }

  private pullShareLinkByNoteId(noteId: string): Promise<void> {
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

  private async syncShareNoteNow(noteId: string): Promise<void> {
    for (let attempt = 0; attempt < 4; attempt++) {
      const owned = this.ownedShareLinks()[noteId];
      const joined = this.joinedShareLinks().find((j) => j.noteId === noteId && !j.revoked);
      const roomId = owned?.roomId ?? joined?.roomId;
      const key = owned?.key ?? joined?.key;
      if (!roomId || !key) return;

      const res = await this.shareLinks.fetchSnapshot(roomId, key);
      if (res.status === 'revoked') {
        this.handleShareRevoked(noteId, Boolean(owned));
        return;
      }
      if (res.status !== 'ok') return;
      // Compare and merge without personal flags (pinned/archived stay per person)
      const remote: ShareContent = sharedContent(res.snapshot);

      const local = this.notes().find((n) => n.id === noteId);
      if (!local) {
        if (joined) {
          this.notes.update((prev) => [this.buildJoinedNote(noteId, roomId, res.snapshot, res.updatedAt), ...prev]);
          this.shareLinks.saveBase(noteId, { version: res.version, ...remote });
          this.remoteUpdateVersion.update((v) => v + 1);
        }
        return;
      }
      const localContent: ShareContent = sharedContent(local);
      if (sameShareContent(localContent, remote)) {
        this.shareLinks.saveBase(noteId, { version: res.version, ...remote });
        return;
      }

      const base = this.shareLinks.getBase(noteId);
      let target: ShareContent;
      let needsPush: boolean;
      if (!base) {
        // No common ancestor (link predates versioned sync): newest edit wins
        needsPush = local.updatedAt > res.updatedAt;
        target = needsPush ? localContent : remote;
      } else {
        const baseContent: ShareContent = sharedContent(base);
        if (sameShareContent(localContent, baseContent)) {
          target = remote;
          needsPush = false;
        } else if (sameShareContent(remote, baseContent)) {
          target = localContent;
          needsPush = true;
        } else {
          target = mergeShareSnapshots(baseContent, localContent, remote);
          needsPush = !sameShareContent(target, remote);
        }
      }
      if (local.canEdit === false && needsPush) {
        target = remote; // view-only copy: never push
        needsPush = false;
      }

      if (!sameShareContent(target, localContent)) {
        // Never rewrite the list under the user's fingers: retry once they pause
        const userBusy =
          this.pendingDriveSaveTimers.has(noteId) ||
          this.shareOnlyTimers.has(noteId) ||
          (this.editingNoteId() === noteId && Date.now() - this.lastLocalSaveAt < 1500);
        if (userBusy) {
          setTimeout(() => void this.syncShareNote(noteId), 2000);
          return;
        }
        const current = this.notes().find((n) => n.id === noteId);
        if (!current || !sameShareContent(sharedContent(current), localContent)) {
          continue; // edited while we fetched: start over with the fresh state
        }
        await this.applyShareContent(current, target, Boolean(owned));
      }
      if (!needsPush) {
        this.shareLinks.saveBase(noteId, { version: res.version, ...target });
        return;
      }

      const pushed = await this.shareLinks.pushSnapshot(
        roomId,
        key,
        { ...target, updatedAt: Date.now(), updatedBy: this.myShareName('Guest') },
        res.version
      );
      if (pushed.status === 'ok') {
        this.shareLinks.saveBase(noteId, { version: pushed.version, ...target });
        return;
      }
      if (pushed.status === 'conflict') continue; // someone saved in between: fetch + merge again
      if (pushed.status === 'revoked') this.handleShareRevoked(noteId, Boolean(owned));
      return; // error: base untouched => retried on next sync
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
    this.notes.update((prev) => prev.map((n) => (n.id === current.id ? updatedNote : n)));
    this.remoteUpdateVersion.update((v) => v + 1);
    // Owners keep the list in their own Google Drive / Dropbox: persist collaborators' edits there too
    const token = this.accessToken();
    if (isOwner && token) {
      await this.pushSingleNoteToDrive(token, updatedNote, false);
    }
  }

  private handleShareRevoked(noteId: string, isOwner: boolean): void {
    this.shareLinks.removeBase(noteId);
    if (!isOwner) {
      this.markShareLinkRevoked(noteId);
      return;
    }
    // Owner side: the room expired (30-day TTL) or was revoked from another device
    const gone = this.ownedShareLinks()[noteId];
    if (gone) this.shareLinks.addTombstone(gone.roomId);
    this.scheduleShareRecordsSync();
    const nextMap = { ...this.ownedShareLinks() };
    delete nextMap[noteId];
    this.ownedShareLinks.set(nextMap);
    this.shareLinks.saveOwnedLinks(nextMap);
    this.notes.update((prev) =>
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

  private myShareName(fallback: string): string {
    return (
      this.driveUser()?.displayName?.trim() ||
      this.driveUser()?.emailAddress?.split('@')[0]?.trim() ||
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
  private pruneJoinedShareLinks(): void {
    const ownedRooms = new Set(Object.values(this.ownedShareLinks()).map((l) => l.roomId));
    const tombstones = this.shareLinks.loadTombstones();
    const twins = new Set(
      this.joinedShareLinks()
        .filter((j) => ownedRooms.has(j.roomId) || (j.revoked && j.roomId in tombstones))
        .map((j) => j.roomId)
    );
    if (twins.size === 0) return;
    // Re-stamp tombstones for revoked twins so the cloud records file drops them too
    for (const roomId of twins) {
      if (!ownedRooms.has(roomId)) this.shareLinks.addTombstone(roomId);
    }
    this.removeJoinedTwins(twins);
    this.scheduleShareRecordsSync();
  }

  private removeJoinedTwins(roomIds: Set<string>): void {
    const drop = this.joinedShareLinks().filter((j) => roomIds.has(j.roomId));
    if (drop.length === 0) return;
    const dropIds = new Set(drop.map((j) => j.noteId));
    for (const id of dropIds) this.shareLinks.removeBase(id);
    const nextJoined = this.joinedShareLinks().filter((j) => !roomIds.has(j.roomId));
    this.joinedShareLinks.set(nextJoined);
    this.shareLinks.saveJoinedLinks(nextJoined);
    this.notes.update((prev) => prev.filter((n) => !dropIds.has(n.id)));
    if (this.editingNoteId() && dropIds.has(this.editingNoteId()!)) {
      this.editingNoteId.set(null);
      this.shareLinks.unwatchShareRoom();
    }
  }

  // ---- Share-link records synced across this user's devices via their own cloud -------------

  private shareRecordsTimer: ReturnType<typeof setTimeout> | null = null;
  private shareRecordsChain: Promise<void> = Promise.resolve();

  private scheduleShareRecordsSync(): void {
    if (!this.accessToken()) return;
    if (this.shareRecordsTimer) clearTimeout(this.shareRecordsTimer);
    this.shareRecordsTimer = setTimeout(() => {
      this.shareRecordsTimer = null;
      void this.syncShareLinkRecords();
    }, 1500);
  }

  /** Merges this device's link records with `/Samlist/.samlist-share-links.json` (read-merge-apply-write). */
  private syncShareLinkRecords(): Promise<void> {
    const run = this.shareRecordsChain.catch(() => {}).then(() => this.syncShareLinkRecordsNow());
    this.shareRecordsChain = run;
    return run;
  }

  private async syncShareLinkRecordsNow(): Promise<void> {
    const token = this.accessToken();
    if (!token || !this.isOnline()) return;
    const api = this.cloudApi();
    let remoteRaw: string | null;
    try {
      remoteRaw = await api.readSidecarFile(token, SHARE_LINK_RECORDS_FILE);
    } catch {
      return; // offline / transient: next refresh retries
    }
    const remote = parseRecordSet(remoteRaw);
    const merged = mergeRecordSets(this.localShareRecordSet(), remote);
    this.applyShareRecordSet(merged);
    const out = serializeRecordSet(merged);
    if (out !== serializeRecordSet(remote) || remoteRaw === null) {
      if (merged.owned.length === 0 && merged.joined.length === 0 && Object.keys(merged.removed).length === 0 && remoteRaw === null) {
        return; // nothing to store: don't create an empty file
      }
      await api.writeSidecarFile(token, SHARE_LINK_RECORDS_FILE, out).catch(() => {});
    }
  }

  private localShareRecordSet(): ShareLinkRecordSet {
    const notesById = new Map(this.notes().map((n) => [n.id, n]));
    return {
      v: 1,
      // Only lists of the currently connected account (never leak another account's links into this cloud)
      owned: Object.values(this.ownedShareLinks()).flatMap((l) => {
        const note = notesById.get(l.noteId);
        if (!note) return [];
        return [{
          roomId: l.roomId,
          key: l.key,
          ownerToken: l.ownerToken,
          driveFileId: l.driveFileId ?? note.driveFileId ?? null,
          noteId: l.noteId,
          changedAt: l.changedAt ?? l.updatedAt,
        }];
      }),
      joined: this.joinedShareLinks().map((j) => ({
        roomId: j.roomId,
        key: j.key,
        revoked: Boolean(j.revoked),
        changedAt: j.changedAt ?? j.updatedAt,
      })),
      removed: this.shareLinks.loadTombstones(),
    };
  }

  private applyShareRecordSet(merged: ShareLinkRecordSet): void {
    this.shareLinks.saveTombstones(merged.removed);
    const notes = this.notes();

    // Owned: resolve each record to the local note (by cloud file id first; local ids differ per device)
    const prevOwned = this.ownedShareLinks();
    const nextOwned: Record<string, OwnedShareLink> = {};
    for (const rec of merged.owned) {
      const note =
        (rec.driveFileId ? notes.find((n) => n.driveFileId === rec.driveFileId) : undefined) ??
        notes.find((n) => n.id === rec.noteId);
      if (!note || note.shareLinkRole === 'joined') continue; // not loaded here: stays in the cloud file
      const existing = prevOwned[note.id];
      if (existing && existing.roomId === rec.roomId) {
        nextOwned[note.id] = { ...existing, driveFileId: rec.driveFileId ?? existing.driveFileId ?? null, changedAt: rec.changedAt };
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
      };
    }
    // Keep local links whose note isn't resolvable yet (e.g. created offline, not uploaded) unless tombstoned
    for (const [id, l] of Object.entries(prevOwned)) {
      if (nextOwned[id] || Object.values(nextOwned).some((o) => o.roomId === l.roomId)) continue;
      const tomb = merged.removed[l.roomId];
      if (tomb !== undefined && tomb >= (l.changedAt ?? l.updatedAt)) continue;
      if (!notes.some((n) => n.id === id)) nextOwned[id] = l;
    }

    // Joined: noteId is always slink_<roomId>
    const prevJoined = new Map(this.joinedShareLinks().map((j) => [j.roomId, j]));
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
      };
    });

    const ownedChanged = JSON.stringify(prevOwned) !== JSON.stringify(nextOwned);
    const joinedChanged = JSON.stringify(this.joinedShareLinks()) !== JSON.stringify(nextJoined);
    if (!ownedChanged && !joinedChanged) return;

    const droppedJoinedIds = new Set(
      this.joinedShareLinks().filter((j) => !nextJoined.some((n) => n.roomId === j.roomId)).map((j) => j.noteId)
    );
    for (const id of droppedJoinedIds) this.shareLinks.removeBase(id);
    for (const [id, l] of Object.entries(prevOwned)) {
      if (nextOwned[id]?.roomId !== l.roomId) this.shareLinks.removeBase(id);
    }

    this.ownedShareLinks.set(nextOwned);
    this.shareLinks.saveOwnedLinks(nextOwned);
    this.joinedShareLinks.set(nextJoined);
    this.shareLinks.saveJoinedLinks(nextJoined);
    const revokedJoined = new Set(nextJoined.filter((j) => j.revoked).map((j) => j.noteId));
    this.notes.update((prev) =>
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
    if (this.editingNoteId() && droppedJoinedIds.has(this.editingNoteId()!)) {
      this.editingNoteId.set(null);
    }
    this.remoteUpdateVersion.update((v) => v + 1);
  }

  private async syncAllShareLinks(): Promise<void> {
    if (!this.isOnline()) return;
    if (this.cloudNotesFetched) await this.revokeOrphanedOwnedLinks();
    const ownedIds = Object.keys(this.ownedShareLinks());
    for (const id of ownedIds) {
      await this.pullShareLinkByNoteId(id).catch(() => {});
    }
    for (const j of this.joinedShareLinks()) {
      if (!j.revoked) {
        await this.pullShareLinkByNoteId(j.noteId).catch(() => {});
      }
    }
  }

  /**
   * Revokes share links of lists that no longer exist (deleted here, on another device or straight in the
   * cloud), so guests see "owner stopped sharing" instead of a live list nobody owns.
   * Only trusted when the note set reflects the cloud (or the list was deleted right here).
   */
  private async revokeOrphanedOwnedLinks(): Promise<void> {
    const pendingUndo = this.deletedNoteUndo()?.id;
    const present = new Set(this.notes().map((n) => n.id));
    const presentFiles = new Set(this.notes().map((n) => n.driveFileId).filter(Boolean));
    // Missing by id AND by cloud file id: a list that only changed id is not deleted
    const orphans = Object.values(this.ownedShareLinks()).filter(
      (l) =>
        !present.has(l.noteId) &&
        !(l.driveFileId && presentFiles.has(l.driveFileId)) &&
        l.noteId !== pendingUndo
    );
    if (orphans.length === 0) return;
    for (const link of orphans) {
      const ok = await this.shareLinks.revokeShareRoom(link.roomId, link.ownerToken).catch(() => false);
      if (!ok && this.isOnline()) {
        // Room already gone (expired) counts as revoked; a network error is retried next time
        const res = await this.shareLinks.fetchSnapshot(link.roomId, link.key).catch(() => null);
        if (res?.status !== 'revoked') continue;
      }
      this.shareLinks.removeBase(link.noteId);
      this.shareLinks.addTombstone(link.roomId);
      const nextMap = { ...this.ownedShareLinks() };
      delete nextMap[link.noteId];
      this.ownedShareLinks.set(nextMap);
      this.shareLinks.saveOwnedLinks(nextMap);
    }
    this.scheduleShareRecordsSync();
  }

  private markShareLinkRevoked(noteId: string): void {
    const nextJoined = this.joinedShareLinks().map((j) =>
      // Not a user change: keep changedAt so a later revoke/leave tombstone still wins
      j.noteId === noteId ? { ...j, revoked: true } : j
    );
    this.joinedShareLinks.set(nextJoined);
    this.shareLinks.saveJoinedLinks(nextJoined);
    this.notes.update((prev) =>
      prev.map((n) =>
        n.id === noteId ? { ...n, canEdit: false, shareLinkRevoked: true } : n
      )
    );
    this.shareLinks.unwatchShareRoom();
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
