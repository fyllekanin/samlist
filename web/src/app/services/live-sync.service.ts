import { Injectable, signal } from '@angular/core';
import { ENV } from '../config/env.generated';

export interface LivePeer {
  id: string;
  name: string;
  editing: boolean;
  focusIndex: number | null;
  focusLine: number | null;
}

export interface RemoteUpdateEvent {
  driveFileId: string;
  by: string;
  ts: number;
}

export interface LiveOpItem {
  text: string;
  checked: boolean;
}

export interface LiveOp {
  op:
    | 'toggle'
    | 'edit'
    | 'add'
    | 'draft'
    | 'delete'
    | 'reorder'
    | 'clear_checked'
    | 'uncheck_all'
    | 'replace_items'
    | 'meta'
    | 'nudge'
    | 'title'
    | 'text';
  index?: number;
  from?: number;
  to?: number;
  text?: string;
  /** The text before an edit: how the other device finds the item */
  was?: string;
  checked?: boolean;
  title?: string;
  items?: LiveOpItem[];
  color?: string;
  category?: string;
  noteType?: string;
  kind?: string;
}

export interface IncomingLiveOp {
  driveFileId: string;
  op: LiveOp;
  by: string;
  clientId?: string;
  ts: number;
  replay?: boolean;
}

const DEFAULT_SYNC_WS_URL = ENV.syncUrl.replace(/^http/, 'ws');

@Injectable({ providedIn: 'root' })
export class LiveSyncService {
  readonly peers = signal<LivePeer[]>([]);
  readonly connected = signal(false);

  private readonly clientId =
    typeof crypto !== 'undefined' && 'randomUUID' in crypto
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2)}`;

  private ws: WebSocket | null = null;
  private activeDriveFileId: string | null = null;
  private activeCryptoKey: CryptoKey | null = null;
  private activeName = 'Partner';
  private currentEditing = false;
  private currentFocusIndex: number | null = null;
  private currentFocusLine: number | null = null;
  private closedManually = false;
  private lastSeq = 0;
  private connectEpoch = 0;
  private sendChain: Promise<void> = Promise.resolve();
  private recvChain: Promise<void> = Promise.resolve();
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private reconnectDelayMs = 3000;
  private onUpdatedCallback: ((evt: RemoteUpdateEvent) => void) | null = null;
  private onOpCallback: ((evt: IncomingLiveOp) => void) | null = null;

  onRemoteUpdated(cb: (evt: RemoteUpdateEvent) => void): void {
    this.onUpdatedCallback = cb;
  }

  onIncomingOp(cb: (evt: IncomingLiveOp) => void): void {
    this.onOpCallback = cb;
  }

  async connect(driveFileId: string, displayName: string): Promise<void> {
    const cleanName = displayName.trim() || 'Partner';
    if (this.activeDriveFileId === driveFileId && this.ws) {
      this.activeName = cleanName;
      return;
    }

    const epoch = ++this.connectEpoch;
    this.disconnectInternal(false);
    this.closedManually = false;
    if (this.activeDriveFileId !== driveFileId) {
      this.lastSeq = 0;
    }
    this.activeDriveFileId = driveFileId;
    this.activeName = cleanName;
    const key = await this.deriveAesKey(driveFileId);
    if (this.closedManually || this.connectEpoch !== epoch || this.activeDriveFileId !== driveFileId) return;
    this.activeCryptoKey = key;
    this.reconnectDelayMs = 3000;
    await this.openSocket(driveFileId, cleanName, epoch);
  }

  triggerReconnectNow(): void {
    if (this.closedManually || !this.activeDriveFileId || this.ws) return;
    if (typeof navigator !== 'undefined' && !navigator.onLine) return;
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this.reconnectDelayMs = 3000;
    void this.openSocket(this.activeDriveFileId, this.activeName, this.connectEpoch);
  }

  setPresence(editing: boolean, focusIndex: number | null, focusLine: number | null): void {
    this.currentEditing = editing;
    this.currentFocusIndex = focusIndex;
    this.currentFocusLine = focusLine;
    this.sendJson({
      type: 'presence',
      name: this.activeName,
      editing,
      focusIndex,
      focusLine,
    });
  }

  setEditing(editing: boolean): void {
    this.setPresence(editing, this.currentFocusIndex, this.currentFocusLine);
  }

  sendOp(op: LiveOp, expectedDriveFileId?: string): Promise<void> {
    const targetSocket = this.ws;
    const targetFileId = this.activeDriveFileId;
    const key = this.activeCryptoKey;
    const epoch = this.connectEpoch;
    if (
      !targetSocket ||
      targetSocket.readyState !== WebSocket.OPEN ||
      !key ||
      !targetFileId ||
      (expectedDriveFileId && targetFileId !== expectedDriveFileId)
    ) {
      return Promise.resolve();
    }
    this.sendChain = this.sendChain.then(async () => {
      if (
        this.connectEpoch !== epoch ||
        this.ws !== targetSocket ||
        this.activeDriveFileId !== targetFileId ||
        targetSocket.readyState !== WebSocket.OPEN
      ) {
        return;
      }
      try {
        const { iv, ct } = await this.encryptPayload(key, JSON.stringify(op));
        if (
          this.connectEpoch !== epoch ||
          this.ws !== targetSocket ||
          this.activeDriveFileId !== targetFileId ||
          targetSocket.readyState !== WebSocket.OPEN
        ) {
          return;
        }
        this.sendJson({
          type: 'op',
          by: this.activeName,
          iv,
          ct,
        });
      } catch {
        // Ignore transient crypto/socket errors; Drive save stays authoritative
      }
    });
    return this.sendChain;
  }

  notifyUpdated(by: string = this.activeName): void {
    this.sendJson({ type: 'updated', by: by.trim() || this.activeName });
  }

  disconnect(): void {
    this.connectEpoch++;
    this.closedManually = true;
    this.disconnectInternal(true);
  }

  private async openSocket(driveFileId: string, displayName: string, epoch: number): Promise<void> {
    if (typeof WebSocket === 'undefined') return;
    const roomHash = (await this.sha256Hex(`samlist:room:${driveFileId}`)).slice(0, 32);
    if (this.closedManually || this.connectEpoch !== epoch || this.activeDriveFileId !== driveFileId) return;

    const seqQuery = this.lastSeq > 0 ? `&sinceSeq=${this.lastSeq}` : '';
    const url = `${DEFAULT_SYNC_WS_URL}/room/${roomHash}?name=${encodeURIComponent(displayName)}&clientId=${encodeURIComponent(this.clientId)}${seqQuery}`;
    const socket = new WebSocket(url);
    this.ws = socket;

    socket.onopen = () => {
      if (this.ws !== socket || this.connectEpoch !== epoch) {
        try { socket.close(); } catch { /* ignore */ }
        return;
      }
      this.connected.set(true);
      this.reconnectDelayMs = 3000;
      if (this.currentEditing || this.currentFocusIndex !== null || this.currentFocusLine !== null) {
        this.setPresence(this.currentEditing, this.currentFocusIndex, this.currentFocusLine);
      }
      if (this.pingTimer) clearInterval(this.pingTimer);
      this.pingTimer = setInterval(() => this.sendJson({ type: 'ping' }), 25_000);
    };

    socket.onmessage = (event) => {
      if (typeof event.data !== 'string') return;
      const raw = event.data;
      this.recvChain = this.recvChain.then(() => this.handleMessage(raw, socket, driveFileId, epoch));
    };

    const handleClose = () => {
      if (this.ws !== socket) return;
      this.ws = null;
      if (this.pingTimer) {
        clearInterval(this.pingTimer);
        this.pingTimer = null;
      }
      this.connected.set(false);
      this.peers.set([]);

      const targetFileId = this.activeDriveFileId;
      if (!this.closedManually && this.connectEpoch === epoch && targetFileId) {
        this.scheduleReconnect(targetFileId, this.activeName, epoch);
      }
    };

    socket.onclose = handleClose;
    socket.onerror = () => {
      try {
        socket.close();
      } catch {
        // ignore
      }
    };
  }

  private async handleMessage(
    raw: string,
    socket: WebSocket,
    expectedFileId: string,
    epoch: number
  ): Promise<void> {
    if (this.ws !== socket || this.connectEpoch !== epoch || this.activeDriveFileId !== expectedFileId) return;
    try {
      const msg = JSON.parse(raw) as {
        type?: string;
        peers?: LivePeer[];
        by?: string;
        clientId?: string;
        iv?: string;
        ct?: string;
        ts?: number;
        seq?: number;
        replay?: boolean;
      };
      if ((msg.type === 'welcome' || msg.type === 'ack') && typeof msg.seq === 'number') {
        if (msg.seq > this.lastSeq) this.lastSeq = msg.seq;
      } else if (msg.type === 'peers' && Array.isArray(msg.peers)) {
        this.peers.set(
          msg.peers.map((p) => ({
            id: p.id,
            name: p.name,
            editing: Boolean(p.editing),
            focusIndex: typeof p.focusIndex === 'number' ? p.focusIndex : null,
            focusLine: typeof p.focusLine === 'number' ? p.focusLine : null,
          }))
        );
      } else if (msg.type === 'op' && msg.iv && msg.ct && this.activeCryptoKey) {
        if (typeof msg.seq === 'number' && msg.seq > this.lastSeq) {
          this.lastSeq = msg.seq;
        }
        const plain = await this.decryptPayload(this.activeCryptoKey, msg.iv, msg.ct);
        if (this.ws !== socket || this.connectEpoch !== epoch || this.activeDriveFileId !== expectedFileId) {
          return;
        }
        const op = JSON.parse(plain) as LiveOp;
        this.onOpCallback?.({
          driveFileId: expectedFileId,
          op,
          by: msg.by?.trim() || 'Partner',
          clientId: msg.clientId,
          ts: msg.ts ?? Date.now(),
          replay: Boolean(msg.replay),
        });
      } else if (msg.type === 'updated') {
        this.onUpdatedCallback?.({
          driveFileId: expectedFileId,
          by: msg.by?.trim() || 'Partner',
          ts: msg.ts ?? Date.now(),
        });
      } else if (msg.type === 'resync_needed') {
        this.onUpdatedCallback?.({
          driveFileId: expectedFileId,
          by: '',
          ts: Date.now(),
        });
      }
    } catch {
      // Ignore malformed or undecryptable frames
    }
  }

  private scheduleReconnect(driveFileId: string, displayName: string, epoch: number): void {
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer);
    if (typeof navigator !== 'undefined' && !navigator.onLine) return;
    const delay = this.reconnectDelayMs;
    this.reconnectDelayMs = Math.min(this.reconnectDelayMs * 2, 20_000);
    this.reconnectTimer = setTimeout(() => {
      if (!this.closedManually && this.connectEpoch === epoch && this.activeDriveFileId === driveFileId && !this.ws) {
        void this.openSocket(driveFileId, displayName, epoch);
      }
    }, delay);
  }

  private disconnectInternal(clearState: boolean): void {
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
    if (this.ws) {
      try {
        this.ws.close(1000, 'closed');
      } catch {
        // ignore
      }
      this.ws = null;
    }
    this.connected.set(false);
    this.peers.set([]);
    if (clearState) {
      this.activeDriveFileId = null;
      this.activeCryptoKey = null;
      this.currentEditing = false;
      this.currentFocusIndex = null;
      this.currentFocusLine = null;
      this.lastSeq = 0;
    }
  }

  private sendJson(payload: Record<string, unknown>): void {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      try {
        this.ws.send(JSON.stringify(payload));
      } catch {
        // ignore
      }
    }
  }

  private async sha256Bytes(input: string): Promise<ArrayBuffer> {
    return crypto.subtle.digest('SHA-256', new TextEncoder().encode(input));
  }

  private async sha256Hex(input: string): Promise<string> {
    const buf = await this.sha256Bytes(input);
    return Array.from(new Uint8Array(buf))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
  }

  private async deriveAesKey(driveFileId: string): Promise<CryptoKey> {
    const rawKey = await this.sha256Bytes(`samlist:key:${driveFileId}`);
    return crypto.subtle.importKey('raw', rawKey, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
  }

  private async encryptPayload(key: CryptoKey, plaintext: string): Promise<{ iv: string; ct: string }> {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const encoded = new TextEncoder().encode(plaintext);
    const cipherBuf = await crypto.subtle.encrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, encoded);
    return {
      iv: this.bytesToBase64(iv),
      ct: this.bytesToBase64(new Uint8Array(cipherBuf)),
    };
  }

  private async decryptPayload(key: CryptoKey, ivBase64: string, ctBase64: string): Promise<string> {
    const iv = this.base64ToBytes(ivBase64);
    const ct = this.base64ToBytes(ctBase64);
    const plainBuf = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: iv.buffer as ArrayBuffer, tagLength: 128 },
      key,
      ct.buffer as ArrayBuffer
    );
    return new TextDecoder().decode(plainBuf);
  }

  private bytesToBase64(bytes: Uint8Array): string {
    let binary = '';
    for (let i = 0; i < bytes.length; i++) {
      binary += String.fromCharCode(bytes[i]);
    }
    return btoa(binary);
  }

  private base64ToBytes(base64: string): Uint8Array {
    const binary = atob(base64);
    const out = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      out[i] = binary.charCodeAt(i);
    }
    return out;
  }
}
