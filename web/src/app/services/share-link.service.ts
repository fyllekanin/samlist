import { Injectable, signal } from '@angular/core';
import { ENV } from '../config/env.generated';
import { CheckMark, CheckMarks, readCheckMarks } from '../utils/check-marks.util';
import type { LivePeer } from './live-sync.service';

export interface ShareSnapshotPayload {
  title: string;
  rawMarkdown: string;
  updatedAt: number;
  updatedBy: string;
  /** Versions that led up to this one (`share-versions.util.ts`); absent from versions up to 1.10.0 */
  versions?: string[];
  /** Who ticked what off; null or absent from versions up to 1.11.0 */
  checkedBy?: CheckMarks | null;
}

export interface OwnedShareLink {
  noteId: string;
  roomId: string;
  key: string;
  ownerToken: string;
  version: number;
  updatedAt: number;
  /** When this record last changed (create / reset); used to merge records across devices. */
  changedAt?: number;
  /** Cloud file id of the owned list: stable across devices/platforms, unlike local note ids. */
  driveFileId?: string | null;
  /** You passed on this very link, so it isn't only there because of a shared collection */
  direct?: boolean;
}

export interface JoinedShareLink {
  noteId: string;
  roomId: string;
  key: string;
  version: number;
  updatedAt: number;
  revoked?: boolean;
  changedAt?: number;
  /** Opened through the list's own link, not only got through a shared collection (then it leaves with it) */
  direct?: boolean;
}

/** Last snapshot this device synced for a list: the common ancestor for 3-way merges. Device-local. */
export interface ShareSyncBase {
  /** The link it was synced through; a new link starts without one (absent: saved by an older version) */
  roomId?: string;
  version: number;
  title: string;
  rawMarkdown: string;
  /** The versions up to this one (`share-versions.util.ts`) */
  versions?: string[];
}

export type SharePushResult =
  | { status: 'ok'; version: number; updatedAt: number }
  | { status: 'conflict'; version: number }
  | { status: 'revoked' }
  | { status: 'error'; message: string };

export interface ParsedShareLink {
  roomId: string;
  key: string;
}

export type ShareFetchResult =
  | { status: 'ok'; snapshot: ShareSnapshotPayload; version: number; updatedAt: number }
  | { status: 'revoked' }
  | { status: 'error'; message: string };

const SYNC_HTTP_BASE = ENV.syncUrl;
const SYNC_WS_BASE = ENV.syncUrl.replace(/^http/, 'ws');
const STORAGE_OWNED_LINKS = 'samlist_owned_share_links_v1';
/** Links to stop that the relay hasn't confirmed yet: roomId -> owner token */
const STORAGE_PENDING_REVOKES = 'samlist_pending_link_revokes_v1';
const STORAGE_JOINED_LINKS = 'samlist_joined_share_links_v1';
const STORAGE_SYNC_BASES = 'samlist_share_sync_bases_v1';
const STORAGE_TOMBSTONES = 'samlist_share_link_tombstones_v1';

function bytesToBase64(bytes: Uint8Array): string {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin);
}

function base64ToBytes(b64: string): Uint8Array<ArrayBuffer> {
  const bin = atob(b64);
  const out = new Uint8Array(new ArrayBuffer(bin.length));
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToBase64Url(bytes: Uint8Array): string {
  return bytesToBase64(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function base64UrlToBytes(b64u: string): Uint8Array<ArrayBuffer> {
  const padded = b64u.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((b64u.length + 3) % 4);
  return base64ToBytes(padded);
}

function randomBase64Url(byteLen: number): string {
  const buf = new Uint8Array(byteLen);
  crypto.getRandomValues(buf);
  return bytesToBase64Url(buf);
}

export function parseShareLinkUrl(raw: string): ParsedShareLink | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const match = trimmed.match(/\/s\/([A-Za-z0-9_-]{16,64})#([A-Za-z0-9_-]{32,128})/);
  if (!match) return null;
  return { roomId: match[1], key: match[2] };
}

export function buildShareLinkUrl(roomId: string, key: string): string {
  const origin =
    typeof window !== 'undefined' && window.location.origin.startsWith('http')
      ? window.location.origin
      : 'https://samlist.app';
  return `${origin}/s/${roomId}#${key}`;
}

const STORAGE_DEVICE_ID = 'samlist_device_id_v1';

@Injectable({ providedIn: 'root' })
export class ShareLinkService {
  private readonly clientId =
    typeof crypto !== 'undefined' && 'randomUUID' in crypto
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2)}`;

  private activeWs: WebSocket | null = null;

  /** Who else has the open list on screen: everyone with the link, with or without an account */
  readonly peers = signal<LivePeer[]>([]);

  private isEditing = false;
  private activeRoomId: string | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;

  /** Who ticked what off, per list, as the link last said. Comes back with every sync, so it isn't stored here. */
  readonly checkedBy = signal<Record<string, CheckMarks>>({});

  setCheckedBy(noteId: string, marks: CheckMarks): void {
    if (JSON.stringify(this.checkedBy()[noteId] ?? {}) !== JSON.stringify(marks)) {
      this.checkedBy.update((all) => ({ ...all, [noteId]: marks }));
    }
  }

  /** This browser, for telling your own ticks from others' without an account */
  private readonly deviceId = (() => {
    try {
      const known = localStorage.getItem(STORAGE_DEVICE_ID);
      if (known) return known;
      localStorage.setItem(STORAGE_DEVICE_ID, this.clientId.slice(0, 8));
    } catch {
      // private mode: only this visit
    }
    return this.clientId.slice(0, 8);
  })();

  myMark(name: string): CheckMark {
    return { name, by: this.deviceId };
  }

  getClientId(): string {
    return this.clientId;
  }

  loadOwnedLinks(): Record<string, OwnedShareLink> {
    try {
      const raw = localStorage.getItem(STORAGE_OWNED_LINKS);
      if (!raw) return {};
      const parsed = JSON.parse(raw) as Record<string, OwnedShareLink>;
      return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
      return {};
    }
  }

  saveOwnedLinks(map: Record<string, OwnedShareLink>): void {
    try {
      localStorage.setItem(STORAGE_OWNED_LINKS, JSON.stringify(map));
    } catch {
      // ignore quota errors
    }
  }

  loadJoinedLinks(): JoinedShareLink[] {
    try {
      const raw = localStorage.getItem(STORAGE_JOINED_LINKS);
      if (!raw) return [];
      const parsed = JSON.parse(raw) as JoinedShareLink[];
      return Array.isArray(parsed) ? parsed : [];
    } catch {
      return [];
    }
  }

  saveJoinedLinks(list: JoinedShareLink[]): void {
    try {
      localStorage.setItem(STORAGE_JOINED_LINKS, JSON.stringify(list));
    } catch {
      // ignore
    }
  }

  /** roomId -> when it was revoked / left on this device (propagated via the cloud records file). */
  loadTombstones(): Record<string, number> {
    try {
      const raw = localStorage.getItem(STORAGE_TOMBSTONES);
      const parsed = raw ? (JSON.parse(raw) as Record<string, number>) : {};
      return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
      return {};
    }
  }

  saveTombstones(map: Record<string, number>): void {
    try {
      localStorage.setItem(STORAGE_TOMBSTONES, JSON.stringify(map));
    } catch {
      // ignore
    }
  }

  addTombstone(roomId: string): void {
    this.saveTombstones({ ...this.loadTombstones(), [roomId]: Date.now() });
  }

  private bases: Record<string, ShareSyncBase> = this.loadBases();

  getBase(noteId: string, roomId?: string): ShareSyncBase | null {
    const base = this.bases[noteId];
    return base && (!roomId || !base.roomId || base.roomId === roomId) ? base : null;
  }

  saveBase(noteId: string, base: ShareSyncBase): void {
    this.bases = { ...this.bases, [noteId]: base };
    this.persistBases();
  }

  removeBase(noteId: string): void {
    if (!(noteId in this.bases)) return;
    const next = { ...this.bases };
    delete next[noteId];
    this.bases = next;
    this.persistBases();
  }

  /** Another tab may have synced a list meanwhile */
  reloadBases(): void {
    this.bases = this.loadBases();
  }

  private loadBases(): Record<string, ShareSyncBase> {
    try {
      const raw = localStorage.getItem(STORAGE_SYNC_BASES);
      const parsed = raw ? (JSON.parse(raw) as Record<string, ShareSyncBase>) : {};
      return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
      return {};
    }
  }

  private persistBases(): void {
    try {
      localStorage.setItem(STORAGE_SYNC_BASES, JSON.stringify(this.bases));
    } catch {
      // ignore quota errors
    }
  }

  private async deriveWriteToken(keyB64Url: string): Promise<string> {
    const digest = await crypto.subtle.digest(
      'SHA-256',
      new TextEncoder().encode(`samlist-share-write:${keyB64Url}`)
    );
    return bytesToBase64Url(new Uint8Array(digest));
  }

  private async importAesKey(keyB64Url: string): Promise<CryptoKey> {
    const raw = base64UrlToBytes(keyB64Url);
    return crypto.subtle.importKey('raw', raw, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
  }

  async encryptSnapshot(
    keyB64Url: string,
    payload: ShareSnapshotPayload
  ): Promise<{ iv: string; ct: string }> {
    const cryptoKey = await this.importAesKey(keyB64Url);
    const iv = new Uint8Array(new ArrayBuffer(12));
    crypto.getRandomValues(iv);
    const plaintext = new TextEncoder().encode(JSON.stringify(payload));
    const cipherBuf = await crypto.subtle.encrypt(
      { name: 'AES-GCM', iv, tagLength: 128 },
      cryptoKey,
      plaintext
    );
    return {
      iv: bytesToBase64(iv),
      ct: bytesToBase64(new Uint8Array(cipherBuf)),
    };
  }

  async decryptSnapshot(
    keyB64Url: string,
    ivB64: string,
    ctB64: string
  ): Promise<ShareSnapshotPayload> {
    const cryptoKey = await this.importAesKey(keyB64Url);
    const iv = base64ToBytes(ivB64);
    const ct = base64ToBytes(ctB64);
    const plainBuf = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv, tagLength: 128 },
      cryptoKey,
      ct
    );
    const text = new TextDecoder().decode(plainBuf);
    const parsed = JSON.parse(text) as Partial<ShareSnapshotPayload>;
    return {
      title: typeof parsed.title === 'string' ? parsed.title : 'Shared list',
      rawMarkdown: typeof parsed.rawMarkdown === 'string' ? parsed.rawMarkdown : '',
      updatedAt: typeof parsed.updatedAt === 'number' ? parsed.updatedAt : Date.now(),
      updatedBy: typeof parsed.updatedBy === 'string' ? parsed.updatedBy : 'Someone',
      versions: Array.isArray(parsed.versions) ? parsed.versions.filter((v) => typeof v === 'string') : [],
      checkedBy: readCheckMarks(parsed.checkedBy),
    };
  }

  async createShareRoom(
    noteId: string,
    payload: ShareSnapshotPayload
  ): Promise<{ link: OwnedShareLink; shareUrl: string }> {
    const roomId = randomBase64Url(18); // 24 URL-safe chars
    const key = randomBase64Url(32); // 256-bit AES key
    const ownerToken = randomBase64Url(32);
    const { iv, ct } = await this.encryptSnapshot(key, payload);
    const writeToken = await this.deriveWriteToken(key);

    const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Owner-Token': ownerToken,
        'X-Write-Token': writeToken,
      },
      body: JSON.stringify({
        iv,
        ct,
        updatedAt: payload.updatedAt,
      }),
    });
    if (!res.ok) {
      const txt = await res.text().catch(() => '');
      throw new Error(`Could not create share link (HTTP ${res.status}): ${txt.slice(0, 120)}`);
    }
    const data = (await res.json()) as { version?: number; updatedAt?: number };
    const link: OwnedShareLink = {
      noteId,
      roomId,
      key,
      ownerToken,
      version: data.version ?? 1,
      updatedAt: data.updatedAt ?? payload.updatedAt,
      changedAt: Date.now(),
    };
    return { link, shareUrl: buildShareLinkUrl(roomId, key) };
  }

  async fetchSnapshot(roomId: string, key: string): Promise<ShareFetchResult> {
    try {
      const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
        method: 'GET',
      });
      if (res.status === 404) {
        return { status: 'revoked' };
      }
      if (!res.ok) {
        return { status: 'error', message: `HTTP ${res.status}` };
      }
      const data = (await res.json()) as {
        iv?: string;
        ct?: string;
        version?: number;
        updatedAt?: number;
      };
      if (!data.iv || !data.ct) {
        return { status: 'error', message: 'Malformed encrypted snapshot' };
      }
      const snapshot = await this.decryptSnapshot(key, data.iv, data.ct);
      return {
        status: 'ok',
        snapshot,
        version: data.version ?? 1,
        updatedAt: data.updatedAt ?? snapshot.updatedAt,
      };
    } catch (err) {
      return {
        status: 'error',
        message: err instanceof Error ? err.message : 'Could not decrypt shared list',
      };
    }
  }

  async pushSnapshot(
    roomId: string,
    key: string,
    payload: ShareSnapshotPayload,
    baseVersion?: number
  ): Promise<SharePushResult> {
    try {
      const { iv, ct } = await this.encryptSnapshot(key, payload);
      const writeToken = await this.deriveWriteToken(key);
      const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json', 'X-Write-Token': writeToken },
        body: JSON.stringify({
          iv,
          ct,
          updatedAt: payload.updatedAt,
          clientId: this.clientId,
          by: payload.updatedBy,
          ...(typeof baseVersion === 'number' ? { baseVersion } : {}),
        }),
      });
      if (res.status === 404) {
        return { status: 'revoked' };
      }
      if (res.status === 409) {
        const data = (await res.json().catch(() => ({}))) as { version?: number };
        return { status: 'conflict', version: data.version ?? 0 };
      }
      if (!res.ok) {
        return { status: 'error', message: `HTTP ${res.status}` };
      }
      const data = (await res.json()) as { version?: number; updatedAt?: number };
      return {
        status: 'ok',
        version: data.version ?? 1,
        updatedAt: data.updatedAt ?? payload.updatedAt,
      };
    } catch (err) {
      return {
        status: 'error',
        message: err instanceof Error ? err.message : 'Push failed',
      };
    }
  }

  /** Stops a link. Offline or relay trouble: remembered and stopped at the next sync, so it never quietly lives on. */
  async revokeShareRoom(roomId: string, ownerToken: string): Promise<boolean> {
    this.queueRevoke(roomId, ownerToken);
    if (this.beforeStop && !(await this.beforeStop(roomId).catch(() => true))) return false;
    try {
      const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
        method: 'DELETE',
        headers: { 'X-Owner-Token': ownerToken },
      });
      if (res.status < 500 && res.status !== 429 && res.status !== 408) this.savePendingRevokes(roomId, null);
      return res.ok || res.status === 404;
    } catch {
      return false;
    }
  }

  /** Runs right before a link is really stopped, which can be long after the list let go of it (no connection). False: not now */
  beforeStop: ((roomId: string) => Promise<boolean>) | null = null;

  /** A link to stop once `flushRevokes` runs (e.g. after a shared collection has let go of the list) */
  queueRevoke(roomId: string, ownerToken: string): void {
    this.savePendingRevokes(roomId, ownerToken);
  }

  async flushRevokes(): Promise<void> {
    for (const [roomId, ownerToken] of Object.entries(this.pendingRevokes())) await this.revokeShareRoom(roomId, ownerToken);
  }

  private pendingRevokes(): Record<string, string> {
    try {
      return JSON.parse(localStorage.getItem(STORAGE_PENDING_REVOKES) ?? '{}') as Record<string, string>;
    } catch {
      return {};
    }
  }

  private savePendingRevokes(roomId: string, ownerToken: string | null): void {
    const next = this.pendingRevokes();
    if (ownerToken) next[roomId] = ownerToken;
    else delete next[roomId];
    try {
      localStorage.setItem(STORAGE_PENDING_REVOKES, JSON.stringify(next));
    } catch {
      // ignore quota errors
    }
  }

  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private reconnectAttempts = 0;
  private pendingReconnect: (() => void) | null = null;
  private watchCallbacks: { onSnapshotUpdated: (version: number) => void; onRevoked: () => void } | null = null;

  /** Back online / tab visible again: reconnect a dropped share watcher now instead of after its backoff. */
  reconnectShareRoomNow(): void {
    const reconnect = this.pendingReconnect;
    if (!reconnect) return;
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer);
    this.reconnectAttempts = 0;
    reconnect();
  }

  /** Tells the others who have this list open whether something is being written here */
  setEditing(editing: boolean): void {
    if (this.isEditing === editing) return;
    this.isEditing = editing;
    this.sendPresence();
  }

  private sendPresence(): void {
    if (this.activeWs?.readyState !== WebSocket.OPEN) return;
    this.activeWs.send(JSON.stringify({ type: 'presence', editing: this.isEditing }));
  }

  watchShareRoom(
    roomId: string,
    displayName: string,
    onSnapshotUpdated: (version: number) => void,
    onRevoked: () => void
  ): void {
    // Latest callbacks always win: the same room may now belong to a list whose local id changed
    this.watchCallbacks = { onSnapshotUpdated, onRevoked };
    if (this.activeRoomId === roomId && (this.activeWs || this.pendingReconnect)) return;
    this.unwatchShareRoom();
    this.watchCallbacks = { onSnapshotUpdated, onRevoked };
    this.activeRoomId = roomId;

    const params = new URLSearchParams({
      name: displayName.trim() || 'Guest',
      clientId: this.clientId,
    });
    const ws = new WebSocket(`${SYNC_WS_BASE}/room/s_${encodeURIComponent(roomId)}?${params.toString()}`);
    this.activeWs = ws;

    ws.onopen = () => {
      this.reconnectAttempts = 0;
      if (this.isEditing) this.sendPresence();
      // Catch up on what was saved before this connection was listening (after a drop, or just while it was opening)
      this.watchCallbacks?.onSnapshotUpdated(0);
      this.pingTimer = setInterval(() => {
        if (ws.readyState === WebSocket.OPEN) {
          try {
            ws.send('{"type":"ping"}');
          } catch {
            // ignore
          }
        }
      }, 25_000);
    };

    ws.onmessage = (event) => {
      // A room we already left must not speak for the list that is open now
      if (this.activeWs !== ws || typeof event.data !== 'string') return;
      try {
        const msg = JSON.parse(event.data) as {
          type?: string;
          version?: number;
          clientId?: string;
          peers?: LivePeer[];
        };
        if (msg.type === 'peers' && Array.isArray(msg.peers)) {
          this.peers.set(msg.peers.map((p) => ({ id: p.id, name: p.name, editing: Boolean(p.editing), focusIndex: null, focusLine: null })));
        } else if (msg.type === 'snapshot_updated' && msg.clientId !== this.clientId) {
          this.watchCallbacks?.onSnapshotUpdated(typeof msg.version === 'number' ? msg.version : 0);
        } else if (msg.type === 'revoked') {
          this.watchCallbacks?.onRevoked();
        }
      } catch {
        // ignore
      }
    };

    ws.onclose = (event) => {
      if (this.pingTimer) {
        clearInterval(this.pingTimer);
        this.pingTimer = null;
      }
      if (this.activeWs !== ws) return; // closed on purpose (unwatch / switched list)
      this.peers.set([]);
      if (event.code === 4001 || event.reason === 'Share link revoked') {
        this.activeWs = null;
        this.activeRoomId = null;
        this.watchCallbacks?.onRevoked();
        return;
      }
      this.activeWs = null;
      // Dropped: keep watching the same list, with backoff (1 s, 2 s, 4 s … max 30 s)
      const delay = Math.min(30_000, 1000 * 2 ** this.reconnectAttempts);
      this.reconnectAttempts++;
      const reconnect = () => {
        this.reconnectTimer = null;
        this.pendingReconnect = null;
        if (this.activeRoomId !== roomId || this.activeWs) return;
        this.activeRoomId = null;
        const cb = this.watchCallbacks ?? { onSnapshotUpdated, onRevoked };
        this.watchShareRoom(roomId, displayName, cb.onSnapshotUpdated, cb.onRevoked);
      };
      this.pendingReconnect = reconnect;
      this.reconnectTimer = setTimeout(reconnect, delay);
    };
  }

  unwatchShareRoom(): void {
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this.reconnectAttempts = 0;
    this.pendingReconnect = null;
    this.watchCallbacks = null;
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
    const ws = this.activeWs;
    this.activeWs = null;
    this.activeRoomId = null;
    this.isEditing = false;
    this.peers.set([]);
    if (ws) {
      try {
        ws.close(1000, 'Switching note');
      } catch {
        // ignore
      }
    }
  }
}
