import { Injectable, signal } from '@angular/core';

export interface LivePeer {
  id: string;
  name: string;
  editing: boolean;
}

export interface RemoteUpdateEvent {
  by: string;
  ts: number;
}

const DEFAULT_SYNC_WS_URL = 'wss://sync.samlist.app';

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
  private activeName = 'Partner';
  private closedManually = false;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private pingTimer: ReturnType<typeof setInterval> | null = null;
  private reconnectDelayMs = 3000;
  private onUpdatedCallback: ((evt: RemoteUpdateEvent) => void) | null = null;

  onRemoteUpdated(cb: (evt: RemoteUpdateEvent) => void): void {
    this.onUpdatedCallback = cb;
  }

  async connect(driveFileId: string, displayName: string): Promise<void> {
    const cleanName = displayName.trim() || 'Partner';
    if (this.activeDriveFileId === driveFileId && this.ws) return;

    this.disconnectInternal(false);
    this.closedManually = false;
    this.activeDriveFileId = driveFileId;
    this.activeName = cleanName;
    this.reconnectDelayMs = 3000;
    await this.openSocket(driveFileId, cleanName);
  }

  setEditing(editing: boolean): void {
    this.sendJson({ type: 'presence', name: this.activeName, editing });
  }

  notifyUpdated(by: string = this.activeName): void {
    this.sendJson({ type: 'updated', by: by.trim() || this.activeName });
  }

  disconnect(): void {
    this.closedManually = true;
    this.disconnectInternal(true);
  }

  private async openSocket(driveFileId: string, displayName: string): Promise<void> {
    if (typeof WebSocket === 'undefined') return;
    const roomHash = (await this.sha256Hex(driveFileId)).slice(0, 32);
    if (this.closedManually || this.activeDriveFileId !== driveFileId) return;

    const url = `${DEFAULT_SYNC_WS_URL}/room/${roomHash}?name=${encodeURIComponent(displayName)}&clientId=${encodeURIComponent(this.clientId)}`;
    const socket = new WebSocket(url);
    this.ws = socket;

    socket.onopen = () => {
      if (this.ws !== socket) return;
      this.connected.set(true);
      this.reconnectDelayMs = 3000;
      if (this.pingTimer) clearInterval(this.pingTimer);
      this.pingTimer = setInterval(() => this.sendJson({ type: 'ping' }), 25_000);
    };

    socket.onmessage = (event) => {
      if (typeof event.data !== 'string') return;
      try {
        const msg = JSON.parse(event.data) as {
          type?: string;
          peers?: LivePeer[];
          by?: string;
          ts?: number;
        };
        if (msg.type === 'peers' && Array.isArray(msg.peers)) {
          this.peers.set(msg.peers);
        } else if (msg.type === 'updated') {
          this.onUpdatedCallback?.({
            by: msg.by?.trim() || 'Partner',
            ts: msg.ts ?? Date.now(),
          });
        }
      } catch {
        // Ignore malformed relay frames
      }
    };

    const handleClose = () => {
      if (this.ws === socket) {
        this.ws = null;
      }
      if (this.pingTimer) {
        clearInterval(this.pingTimer);
        this.pingTimer = null;
      }
      this.connected.set(false);
      this.peers.set([]);

      const targetFileId = this.activeDriveFileId;
      if (!this.closedManually && targetFileId) {
        this.scheduleReconnect(targetFileId, this.activeName);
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

  private scheduleReconnect(driveFileId: string, displayName: string): void {
    if (this.reconnectTimer) clearTimeout(this.reconnectTimer);
    const delay = this.reconnectDelayMs;
    this.reconnectDelayMs = Math.min(this.reconnectDelayMs * 2, 20_000);
    this.reconnectTimer = setTimeout(() => {
      if (!this.closedManually && this.activeDriveFileId === driveFileId && !this.ws) {
        void this.openSocket(driveFileId, displayName);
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

  private async sha256Hex(input: string): Promise<string> {
    const encoded = new TextEncoder().encode(input);
    const buf = await crypto.subtle.digest('SHA-256', encoded);
    return Array.from(new Uint8Array(buf))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
  }
}
