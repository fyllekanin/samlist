import { DurableObject } from 'cloudflare:workers';

export interface Env {
  NOTE_ROOMS: DurableObjectNamespace<NoteRoom>;
}

interface SocketMeta {
  clientId: string;
  name: string;
  editing: boolean;
}

interface IncomingMessage {
  type?: string;
  name?: string;
  editing?: boolean;
  by?: string;
}

const CORS_HEADERS: Record<string, string> = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
};

/**
 * Ephemeral presence & sync-ping relay for Samlist.
 * Stores ZERO user data, ZERO list contents, and ZERO OAuth tokens.
 * Uses Cloudflare Durable Objects WebSocket Hibernation (free tier friendly: 0 GB-s while idle).
 */
export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    if (url.pathname === '/health' || url.pathname === '/') {
      return new Response(JSON.stringify({ status: 'ok', service: 'samlist-sync' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json', ...CORS_HEADERS },
      });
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
  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
  }

  override async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const rawName = (url.searchParams.get('name') ?? 'Someone').trim().slice(0, 40) || 'Someone';
    const clientId = (url.searchParams.get('clientId') ?? crypto.randomUUID()).trim().slice(0, 64);

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];

    const meta: SocketMeta = { clientId, name: rawName, editing: false };
    this.ctx.acceptWebSocket(server);
    server.serializeAttachment(meta);

    this.broadcastPeers();
    return new Response(null, { status: 101, webSocket: client });
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== 'string' || message.length > 2048) return;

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
    };

    switch (parsed.type) {
      case 'ping': {
        this.safeSend(ws, JSON.stringify({ type: 'pong' }));
        break;
      }
      case 'presence': {
        const next: SocketMeta = {
          clientId: current.clientId,
          name: (parsed.name ?? current.name).trim().slice(0, 40) || current.name,
          editing: Boolean(parsed.editing),
        };
        ws.serializeAttachment(next);
        this.broadcastPeers();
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
    const metas = sockets.map((s) => ({
      ws: s,
      meta: (s.deserializeAttachment() as SocketMeta | null) ?? {
        clientId: 'unknown',
        name: 'Someone',
        editing: false,
      },
    }));

    for (const target of metas) {
      const others = metas
        .filter((other) => other.ws !== target.ws && other.meta.clientId !== target.meta.clientId)
        .map((other) => ({
          id: other.meta.clientId,
          name: other.meta.name,
          editing: other.meta.editing,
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
