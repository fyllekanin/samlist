import { DurableObject } from 'cloudflare:workers';

export interface Env {
  NOTE_ROOMS: DurableObjectNamespace<NoteRoom>;
}

interface SocketMeta {
  clientId: string;
  name: string;
  editing: boolean;
  focusIndex: number | null;
  focusLine: number | null;
}

interface IncomingMessage {
  type?: string;
  name?: string;
  editing?: boolean;
  focusIndex?: number | null;
  focusLine?: number | null;
  by?: string;
  iv?: string;
  ct?: string;
}

const CORS_HEADERS: Record<string, string> = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
};

interface BufferedEncryptedOp {
  seq: number;
  by: string;
  clientId: string;
  iv: string;
  ct: string;
  ts: number;
}

const MAX_MESSAGE_BYTES = 65_536;
const MAX_BUFFERED_OPS = 30;
const MAX_BUFFER_AGE_MS = 5 * 60 * 1000;

/**
 * Ephemeral presence & E2E-encrypted live-op relay for Samlist.
 * Stores ZERO user data, ZERO list contents, and ZERO OAuth tokens.
 * Live ops are AES-256-GCM encrypted client-side; this worker only broadcasts opaque ciphertext.
 * Uses Cloudflare Durable Objects WebSocket Hibernation (0 GB-s compute while idle).
 */
export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    if (url.pathname === '/health' || url.pathname === '/') {
      return new Response(
        JSON.stringify({ status: 'ok', service: 'samlist-sync', e2e: true, replayBuffer: true }),
        {
          status: 200,
          headers: { 'Content-Type': 'application/json', ...CORS_HEADERS },
        }
      );
    }

    const match = url.pathname.match(/^\/room\/([a-zA-Z0-9_-]{8,128})$/);
    if (!match) {
      return new Response('Not found', { status: 404, headers: CORS_HEADERS });
    }

    if (request.headers.get('Upgrade')?.toLowerCase() !== 'websocket') {
      return new Response('Expected WebSocket upgrade', { status: 426, headers: CORS_HEADERS });
    }

    const roomKey = match[1];
    const id = env.NOTE_ROOMS.idFromName(roomKey);
    const stub = env.NOTE_ROOMS.get(id);
    return stub.fetch(request);
  },
};

export class NoteRoom extends DurableObject<Env> {
  private lastSeq = 0;
  private recentOps: BufferedEncryptedOp[] = [];

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
  }

  private nextSeq(): number {
    this.lastSeq = Math.max(Date.now(), this.lastSeq + 1);
    return this.lastSeq;
  }

  override async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const rawName = (url.searchParams.get('name') ?? 'Someone').trim().slice(0, 40) || 'Someone';
    const clientId = (url.searchParams.get('clientId') ?? crypto.randomUUID()).trim().slice(0, 64);
    const sinceSeqRaw = Number(url.searchParams.get('sinceSeq') ?? '0');
    const sinceSeq = Number.isFinite(sinceSeqRaw) && sinceSeqRaw > 0 ? Math.floor(sinceSeqRaw) : 0;

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];

    const meta: SocketMeta = {
      clientId,
      name: rawName,
      editing: false,
      focusIndex: null,
      focusLine: null,
    };
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment(meta);

    const welcomeSeq = Math.max(Date.now(), this.lastSeq);
    this.lastSeq = welcomeSeq;
    // Tell the client the latest monotonic timestamp seq so it survives hibernation restarts
    this.safeSend(server, JSON.stringify({ type: 'welcome', seq: welcomeSeq }));

    // Replay missed E2E-encrypted ops if reconnecting after a brief signal drop
    if (sinceSeq > 0) {
      const now = Date.now();
      this.recentOps = this.recentOps.filter((entry) => now - entry.ts <= MAX_BUFFER_AGE_MS);
      const bufferCoversGap =
        this.recentOps.length > 0 && this.recentOps[0].seq <= sinceSeq;
      if (this.recentOps.length > 0) {
        for (const entry of this.recentOps) {
          if (entry.seq > sinceSeq && entry.clientId !== clientId) {
            this.safeSend(
              server,
              JSON.stringify({
                type: 'op',
                seq: entry.seq,
                by: entry.by,
                clientId: entry.clientId,
                iv: entry.iv,
                ct: entry.ct,
                ts: entry.ts,
                replay: true,
              })
            );
          }
        }
      }
      // If the room hibernated or overflowed the 30-op RAM buffer, tell client to pull once from Drive
      if (!bufferCoversGap && now - sinceSeq > 3_000) {
        this.safeSend(server, JSON.stringify({ type: 'resync_needed' }));
      }
    }

    this.broadcastPeers();
    return new Response(null, { status: 101, webSocket: client });
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== 'string' || message.length > MAX_MESSAGE_BYTES) return;

    let parsed: IncomingMessage;
    try {
      parsed = JSON.parse(message) as IncomingMessage;
    } catch {
      return;
    }

    const current = (ws.deserializeAttachment() as SocketMeta | null) ?? {
      clientId: crypto.randomUUID(),
      name: 'Someone',
      editing: false,
      focusIndex: null,
      focusLine: null,
    };

    switch (parsed.type) {
      case 'ping': {
        this.safeSend(ws, JSON.stringify({ type: 'pong' }));
        break;
      }
      case 'presence': {
        const focusIndex =
          typeof parsed.focusIndex === 'number' && Number.isInteger(parsed.focusIndex) && parsed.focusIndex >= 0
            ? parsed.focusIndex
            : null;
        const focusLine =
          typeof parsed.focusLine === 'number' && Number.isInteger(parsed.focusLine) && parsed.focusLine >= 1
            ? parsed.focusLine
            : null;

        const next: SocketMeta = {
          clientId: current.clientId,
          name: (parsed.name ?? current.name).trim().slice(0, 40) || current.name,
          editing: Boolean(parsed.editing),
          focusIndex,
          focusLine,
        };
        ws.serializeAttachment(next);
        this.broadcastPeers();
        break;
      }
      case 'op': {
        if (typeof parsed.iv !== 'string' || typeof parsed.ct !== 'string') return;
        const by = (parsed.by ?? current.name).trim().slice(0, 40) || current.name;
        const ts = Date.now();
        const opSeq = this.nextSeq();
        const entry: BufferedEncryptedOp = {
          seq: opSeq,
          by,
          clientId: current.clientId,
          iv: parsed.iv,
          ct: parsed.ct,
          ts,
        };
        this.recentOps.push(entry);
        if (this.recentOps.length > MAX_BUFFERED_OPS) {
          this.recentOps.splice(0, this.recentOps.length - MAX_BUFFERED_OPS);
        }

        const payload = JSON.stringify({
          type: 'op',
          seq: entry.seq,
          by,
          clientId: current.clientId,
          iv: parsed.iv,
          ct: parsed.ct,
          ts,
        });
        for (const peer of this.ctx.getWebSockets()) {
          if (peer !== ws) {
            this.safeSend(peer, payload);
          }
        }
        break;
      }
      case 'updated': {
        const by = (parsed.by ?? current.name).trim().slice(0, 40) || current.name;
        const payload = JSON.stringify({
          type: 'updated',
          by,
          clientId: current.clientId,
          ts: Date.now(),
        });
        for (const peer of this.ctx.getWebSockets()) {
          if (peer !== ws) {
            this.safeSend(peer, payload);
          }
        }
        break;
      }
    }
  }

  override async webSocketClose(ws: WebSocket): Promise<void> {
    try {
      ws.close();
    } catch {
      // ignore
    }
    this.broadcastPeers(ws);
  }

  override async webSocketError(ws: WebSocket): Promise<void> {
    try {
      ws.close();
    } catch {
      // ignore
    }
    this.broadcastPeers(ws);
  }

  private broadcastPeers(excluding?: WebSocket): void {
    const sockets = this.ctx.getWebSockets().filter((s) => s !== excluding);
    if (sockets.length === 0) {
      // Wipe ephemeral in-memory encrypted buffer as soon as the room is empty
      this.recentOps = [];
      return;
    }
    const metas = sockets.map((s) => ({
      ws: s,
      meta: (s.deserializeAttachment() as SocketMeta | null) ?? {
        clientId: 'unknown',
        name: 'Someone',
        editing: false,
        focusIndex: null,
        focusLine: null,
      },
    }));

    for (const target of metas) {
      const others = metas
        .filter((other) => other.ws !== target.ws && other.meta.clientId !== target.meta.clientId)
        .map((other) => ({
          id: other.meta.clientId,
          name: other.meta.name,
          editing: other.meta.editing,
          focusIndex: other.meta.focusIndex ?? null,
          focusLine: other.meta.focusLine ?? null,
        }));
      this.safeSend(target.ws, JSON.stringify({ type: 'peers', peers: others }));
    }
  }

  private safeSend(ws: WebSocket, payload: string): void {
    try {
      ws.send(payload);
    } catch {
      // Socket already closed
    }
  }
}
