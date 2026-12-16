import { Injectable } from '@angular/core';

export interface ShareSnapshotPayload {
  title: string;
  rawMarkdown: string;
  updatedAt: number;
  updatedBy: string;
}

export interface OwnedShareLink {
  noteId: string;
  roomId: string;
  key: string;
  ownerToken: string;
  version: number;
  updatedAt: number;
}

export interface JoinedShareLink {
  noteId: string;
  roomId: string;
  key: string;
  version: number;
  updatedAt: number;
  revoked?: boolean;
}

export interface ParsedShareLink {
  roomId: string;
  key: string;
}

export type ShareFetchResult =
  | { status: 'ok'; snapshot: ShareSnapshotPayload; version: number; updatedAt: number }
  | { status: 'revoked' }
  | { status: 'error'; message: string };

const SYNC_HTTP_BASE = 'https://sync.samlist.app';
const SYNC_WS_BASE = 'wss://sync.samlist.app';
const STORAGE_OWNED_LINKS = 'samlist_owned_share_links_v1';
const STORAGE_JOINED_LINKS = 'samlist_joined_share_links_v1';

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

@Injectable({ providedIn: 'root' })
export class ShareLinkService {
  private readonly clientId =
    typeof crypto !== 'undefined' && 'randomUUID' in crypto
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2)}`;

  private activeWs: WebSocket | null = null;
  private activeRoomId: string | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;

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

    const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Owner-Token': ownerToken,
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
    payload: ShareSnapshotPayload
  ): Promise<{ status: 'ok'; version: number; updatedAt: number } | { status: 'revoked' } | { status: 'error'; message: string }> {
    try {
      const { iv, ct } = await this.encryptSnapshot(key, payload);
      const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          iv,
          ct,
          updatedAt: payload.updatedAt,
          clientId: this.clientId,
          by: payload.updatedBy,
        }),
      });
      if (res.status === 404) {
        return { status: 'revoked' };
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

  async revokeShareRoom(roomId: string, ownerToken: string): Promise<boolean> {
    const res = await fetch(`${SYNC_HTTP_BASE}/share/${encodeURIComponent(roomId)}`, {
      method: 'DELETE',
      headers: { 'X-Owner-Token': ownerToken },
    });
    return res.ok || res.status === 404;
  }

  watchShareRoom(
    roomId: string,
    displayName: string,
    onSnapshotUpdated: (version: number) => void,
    onRevoked: () => void
  ): void {
    if (this.activeRoomId === roomId && this.activeWs) return;
    this.unwatchShareRoom();
    this.activeRoomId = roomId;

    const params = new URLSearchParams({
      name: displayName.trim() || 'Guest',
      clientId: this.clientId,
    });
    const ws = new WebSocket(`${SYNC_WS_BASE}/room/s_${encodeURIComponent(roomId)}?${params.toString()}`);
    this.activeWs = ws;

    ws.onopen = () => {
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
      if (typeof event.data !== 'string') return;
      try {
        const msg = JSON.parse(event.data) as {
          type?: string;
          version?: number;
          clientId?: string;
        };
        if (msg.type === 'snapshot_updated' && msg.clientId !== this.clientId) {
          onSnapshotUpdated(typeof msg.version === 'number' ? msg.version : 0);
        } else if (msg.type === 'revoked') {
          onRevoked();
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
      if (this.activeWs === ws) {
        this.activeWs = null;
        this.activeRoomId = null;
      }
      if (event.code === 4001 || event.reason === 'Share link revoked') {
        onRevoked();
      }
    };
  }

  unwatchShareRoom(): void {
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
    const ws = this.activeWs;
    this.activeWs = null;
    this.activeRoomId = null;
    if (ws) {
      try {
        ws.close(1000, 'Switching note');
      } catch {
        // ignore
      }
    }
  }
}
