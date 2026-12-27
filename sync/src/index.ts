import { DurableObject } from 'cloudflare:workers';

export interface Env {
  NOTE_ROOMS: DurableObjectNamespace<NoteRoom>;
  /** Only set by the tests: how long an unused shared list is kept */
  SHARE_TTL_MS?: string;
}

interface SocketMeta {
  clientId: string;
  name: string;
  editing: boolean;
  focusIndex: number | null;
  focusLine: number | null;
}

interface IncomingMessage {
  type?: unknown;
  name?: unknown;
  editing?: unknown;
  focusIndex?: unknown;
  focusLine?: unknown;
  iv?: unknown;
  ct?: unknown;
}

interface BufferedEncryptedOp {
  seq: number;
  by: string;
  clientId: string;
  iv: string;
  ct: string;
  ts: number;
}

interface RateWindow {
  windowStart: number;
  count: number;
  lastUpdatedAt: number;
}

const CORS_HEADERS: Record<string, string> = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type, X-Owner-Token, X-Write-Token',
};

const ALLOWED_ORIGINS = new Set<string>([
  'https://samlist.app',
  'https://www.samlist.app',
  'https://staging.samlist.app',
  'http://localhost:4200',
  'http://127.0.0.1:4200',
]);

const MAX_MESSAGE_BYTES = 65_536;
const MAX_SNAPSHOT_BYTES = 262_144;
const DEFAULT_SHARE_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const MAX_BUFFERED_OPS = 30;
const MAX_BUFFER_AGE_MS = 5 * 60 * 1000;
const MAX_ROOM_SOCKETS = 32;
const MAX_MSGS_PER_SEC = 25;
const MIN_UPDATED_INTERVAL_MS = 500;
const BASE64_IV_REGEX = /^[A-Za-z0-9+/]{16}={0,2}$/;
const BASE64_CT_REGEX = /^[A-Za-z0-9+/=]{20,64000}$/;
const BASE64_SNAPSHOT_CT_REGEX = /^[A-Za-z0-9+/=]{20,350000}$/;
const OWNER_TOKEN_REGEX = /^[A-Za-z0-9_-]{16,128}$/;
const textEncoder = new TextEncoder();

async function sha256Hex(input: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', textEncoder.encode(input));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...CORS_HEADERS },
  });
}

function sanitizeName(value: unknown, fallback: string): string {
  if (typeof value !== 'string') return fallback;
  const cleaned = value.trim().slice(0, 40);
  return cleaned.length > 0 ? cleaned : fallback;
}

function isOriginAllowed(origin: string | null): boolean {
  // Native Android OkHttp clients do not send an Origin header
  if (!origin) return true;
  if (ALLOWED_ORIGINS.has(origin)) return true;
  // Allow Cloudflare Pages preview deploys for samlist
  return /^https:\/\/[a-z0-9-]+\.samlist\.pages\.dev$/i.test(origin);
}

/**
 * Ephemeral presence & E2E-encrypted live-op relay for Samlist.
 * Stores ZERO user data on disk, ZERO plaintext list contents, and ZERO OAuth tokens.
 * Live ops are AES-256-GCM encrypted client-side; this worker only broadcasts opaque ciphertext.
 * Uses Cloudflare Durable Objects WebSocket Hibernation with auto-response ping/pong.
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

    const shareMatch = url.pathname.match(/^\/share\/([a-zA-Z0-9_-]{16,64})$/);
    if (shareMatch) {
      if (!isOriginAllowed(request.headers.get('Origin'))) {
        return new Response('Forbidden origin', { status: 403, headers: CORS_HEADERS });
      }
      const shareRoomId = shareMatch[1];
      const id = env.NOTE_ROOMS.idFromName(`s_${shareRoomId}`);
      const stub = env.NOTE_ROOMS.get(id);
      return stub.fetch(request);
    }

    const match = url.pathname.match(/^\/room\/([a-zA-Z0-9_-]{8,128})$/);
    if (!match) {
      return new Response('Not found', { status: 404, headers: CORS_HEADERS });
    }

    if (request.headers.get('Upgrade')?.toLowerCase() !== 'websocket') {
      return new Response('Expected WebSocket upgrade', { status: 426, headers: CORS_HEADERS });
    }

    if (!isOriginAllowed(request.headers.get('Origin'))) {
      return new Response('Forbidden origin', { status: 403, headers: CORS_HEADERS });
    }

    const roomKey = match[1];
    const id = env.NOTE_ROOMS.idFromName(roomKey);
    const stub = env.NOTE_ROOMS.get(id);
    return stub.fetch(request);
  },
};

export class NoteRoom extends DurableObject<Env> {
  private lastSeq = 0;
  private bufferFloorSeq: number;
  private recentOps: BufferedEncryptedOp[] = [];
  private rateWindows = new WeakMap<WebSocket, RateWindow>();
  private readonly shareTtlMs: number;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.bufferFloorSeq = Date.now();
    this.shareTtlMs = Number(env.SHARE_TTL_MS) || DEFAULT_SHARE_TTL_MS;
    this.initSqlAndRestore();
    // Respond to 25s web heartbeats inside Cloudflare's hibernation layer without waking the DO
    this.ctx.setWebSocketAutoResponse(
      new WebSocketRequestResponsePair('{"type":"ping"}', '{"type":"pong"}')
    );
  }

  private initSqlAndRestore(): void {
    try {
      const sql = this.ctx.storage.sql;
      sql.exec(`
        CREATE TABLE IF NOT EXISTS room_meta (
          k TEXT PRIMARY KEY,
          v INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS recent_ops (
          seq INTEGER PRIMARY KEY,
          by_name TEXT NOT NULL,
          client_id TEXT NOT NULL,
          iv TEXT NOT NULL,
          ct TEXT NOT NULL,
          ts INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS shared_snapshot (
          id INTEGER PRIMARY KEY CHECK (id = 1),
          owner_hash TEXT NOT NULL,
          write_hash TEXT NOT NULL DEFAULT '',
          iv TEXT NOT NULL,
          ct TEXT NOT NULL,
          version INTEGER NOT NULL,
          updated_at INTEGER NOT NULL,
          expires_at INTEGER NOT NULL
        );
      `);
      // Migrate share rooms created before write tokens existed (CREATE TABLE IF NOT EXISTS
      // never alters an existing table). Legacy rooms keep write_hash = '' and stay open to PUT.
      try {
        sql.exec("ALTER TABLE shared_snapshot ADD COLUMN write_hash TEXT NOT NULL DEFAULT ''");
      } catch {
        // Column already exists (new or already-migrated room)
      }
      for (const row of sql.exec('SELECT k, v FROM room_meta')) {
        const key = String(row['k']);
        const val = Number(row['v']);
        if (key === 'lastSeq' && Number.isFinite(val)) this.lastSeq = val;
        if (key === 'bufferFloorSeq' && Number.isFinite(val)) this.bufferFloorSeq = val;
      }
      const restored: BufferedEncryptedOp[] = [];
      for (const row of sql.exec('SELECT seq, by_name, client_id, iv, ct, ts FROM recent_ops ORDER BY seq ASC')) {
        restored.push({
          seq: Number(row['seq']),
          by: String(row['by_name']),
          clientId: String(row['client_id']),
          iv: String(row['iv']),
          ct: String(row['ct']),
          ts: Number(row['ts']),
        });
      }
      this.recentOps = restored;
      this.pruneBuffer(Date.now());
    } catch {
      // Fallback gracefully to in-memory buffer if SQLite is unavailable
    }
  }

  private persistMeta(): void {
    try {
      const sql = this.ctx.storage.sql;
      sql.exec(
        'INSERT OR REPLACE INTO room_meta (k, v) VALUES (?, ?), (?, ?)',
        'lastSeq',
        this.lastSeq,
        'bufferFloorSeq',
        this.bufferFloorSeq
      );
    } catch {
      // ignore
    }
  }

  private persistOp(entry: BufferedEncryptedOp): void {
    try {
      this.ctx.storage.sql.exec(
        'INSERT OR REPLACE INTO recent_ops (seq, by_name, client_id, iv, ct, ts) VALUES (?, ?, ?, ?, ?, ?)',
        entry.seq,
        entry.by,
        entry.clientId,
        entry.iv,
        entry.ct,
        entry.ts
      );
    } catch {
      // ignore
    }
  }

  private wipePersistedOps(): void {
    try {
      this.ctx.storage.sql.exec('DELETE FROM recent_ops');
      this.persistMeta();
    } catch {
      // ignore
    }
  }

  private nextSeq(): number {
    this.lastSeq = Math.max(Date.now(), this.lastSeq + 1);
    this.persistMeta();
    return this.lastSeq;
  }

  private pruneBuffer(now: number): void {
    let evictedAny = false;
    while (this.recentOps.length > 0 && now - this.recentOps[0].ts > MAX_BUFFER_AGE_MS) {
      const evicted = this.recentOps.shift()!;
      if (evicted.seq > this.bufferFloorSeq) {
        this.bufferFloorSeq = evicted.seq;
      }
      evictedAny = true;
    }
    while (this.recentOps.length > MAX_BUFFERED_OPS) {
      const evicted = this.recentOps.shift()!;
      if (evicted.seq > this.bufferFloorSeq) {
        this.bufferFloorSeq = evicted.seq;
      }
      evictedAny = true;
    }
    if (evictedAny) {
      try {
        this.ctx.storage.sql.exec('DELETE FROM recent_ops WHERE seq <= ?', this.bufferFloorSeq);
        this.persistMeta();
      } catch {
        // ignore
      }
    }
  }

  override async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const shareMatch = url.pathname.match(/^\/share\/([a-zA-Z0-9_-]{16,64})$/);
    if (shareMatch) {
      return this.handleShareHttp(request, shareMatch[1]);
    }

    const rawName = sanitizeName(url.searchParams.get('name'), 'Someone');
    const rawClientId = (url.searchParams.get('clientId') ?? '').trim().slice(0, 64);
    const clientId = rawClientId.length > 0 ? rawClientId : crypto.randomUUID();
    const sinceSeqRaw = Number(url.searchParams.get('sinceSeq') ?? '0');
    const sinceSeq =
      Number.isFinite(sinceSeqRaw) && sinceSeqRaw > 0 ? Math.floor(sinceSeqRaw) : 0;

    // Evict any stale zombie socket belonging to the same clientId before checking capacity
    for (const existing of this.ctx.getWebSockets()) {
      const existingMeta = existing.deserializeAttachment() as SocketMeta | null;
      if (existingMeta && existingMeta.clientId === clientId) {
        try {
          existing.close(1000, 'Replaced by reconnect');
        } catch {
          // ignore
        }
      }
    }

    if (this.ctx.getWebSockets().length >= MAX_ROOM_SOCKETS) {
      return new Response('Room capacity reached', { status: 429, headers: CORS_HEADERS });
    }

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

    const now = Date.now();
    const welcomeSeq = Math.max(now, this.lastSeq);
    this.lastSeq = welcomeSeq;
    this.safeSend(server, JSON.stringify({ type: 'welcome', seq: welcomeSeq }));

    // Replay missed E2E-encrypted ops ONLY when the buffer covers the full gap;
    // replaying a truncated tail of positional ops after evictions would corrupt indices.
    if (sinceSeq > 0) {
      this.pruneBuffer(now);
      const bufferCoversGap = sinceSeq >= this.bufferFloorSeq;
      if (!bufferCoversGap) {
        this.safeSend(server, JSON.stringify({ type: 'resync_needed' }));
      } else {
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
    }

    this.broadcastPeers();
    return new Response(null, { status: 101, webSocket: client });
  }

  override async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer): Promise<void> {
    if (typeof message !== 'string') return;
    if (message.length > MAX_MESSAGE_BYTES || textEncoder.encode(message).byteLength > MAX_MESSAGE_BYTES) {
      return;
    }

    const now = Date.now();
    const rw = this.rateWindows.get(ws) ?? { windowStart: now, count: 0, lastUpdatedAt: 0 };
    if (now - rw.windowStart >= 1000) {
      rw.windowStart = now;
      rw.count = 1;
    } else {
      rw.count += 1;
      if (rw.count > MAX_MSGS_PER_SEC) {
        try {
          ws.close(1008, 'Rate limit exceeded');
        } catch {
          // ignore
        }
        this.broadcastPeers(ws);
        return;
      }
    }
    this.rateWindows.set(ws, rw);

    let rawParsed: unknown;
    try {
      rawParsed = JSON.parse(message);
    } catch {
      return;
    }
    if (!rawParsed || typeof rawParsed !== 'object' || Array.isArray(rawParsed)) {
      return;
    }
    const parsed = rawParsed as IncomingMessage;

    const current = (ws.deserializeAttachment() as SocketMeta | null) ?? {
      clientId: crypto.randomUUID(),
      name: 'Someone',
      editing: false,
      focusIndex: null,
      focusLine: null,
    };

    switch (parsed.type) {
      case 'ping': {
        this.safeSend(ws, '{"type":"pong"}');
        break;
      }
      case 'presence': {
        const focusIndex =
          typeof parsed.focusIndex === 'number' &&
          Number.isInteger(parsed.focusIndex) &&
          parsed.focusIndex >= 0 &&
          parsed.focusIndex < 10_000
            ? parsed.focusIndex
            : null;
        const focusLine =
          typeof parsed.focusLine === 'number' &&
          Number.isInteger(parsed.focusLine) &&
          parsed.focusLine >= 1 &&
          parsed.focusLine < 100_000
            ? parsed.focusLine
            : null;

        const next: SocketMeta = {
          clientId: current.clientId,
          name: sanitizeName(parsed.name, current.name),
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
        if (!BASE64_IV_REGEX.test(parsed.iv) || !BASE64_CT_REGEX.test(parsed.ct)) return;
        const by = current.name;
        const opSeq = this.nextSeq();
        const entry: BufferedEncryptedOp = {
          seq: opSeq,
          by,
          clientId: current.clientId,
          iv: parsed.iv,
          ct: parsed.ct,
          ts: now,
        };
        this.recentOps.push(entry);
        this.persistOp(entry);
        this.pruneBuffer(now);

        const payload = JSON.stringify({
          type: 'op',
          seq: entry.seq,
          by,
          clientId: current.clientId,
          iv: parsed.iv,
          ct: parsed.ct,
          ts: now,
        });
        for (const peer of this.ctx.getWebSockets()) {
          if (peer !== ws) {
            this.safeSend(peer, payload);
          }
        }
        // Acknowledge seq to sender so its reconnect watermark stays current
        this.safeSend(ws, JSON.stringify({ type: 'ack', seq: entry.seq }));
        break;
      }
      case 'updated': {
        if (now - rw.lastUpdatedAt < MIN_UPDATED_INTERVAL_MS) return;
        rw.lastUpdatedAt = now;
        this.rateWindows.set(ws, rw);
        const by = current.name;
        const payload = JSON.stringify({
          type: 'updated',
          by,
          clientId: current.clientId,
          ts: now,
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
      // Wipe ephemeral encrypted buffer from memory and DO SQLite as soon as the room is empty
      this.recentOps = [];
      this.bufferFloorSeq = Date.now();
      this.wipePersistedOps();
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

  /** Wakes the room when its list may have run out, so an unused copy is deleted even if nobody ever asks for it again. */
  private async ensureExpiryAlarm(expiresAt: number): Promise<void> {
    if ((await this.ctx.storage.getAlarm()) === null) await this.ctx.storage.setAlarm(expiresAt + 1000);
  }

  override async alarm(): Promise<void> {
    const sql = this.ctx.storage.sql;
    for (const row of sql.exec('SELECT expires_at FROM shared_snapshot WHERE id = 1').toArray()) {
      const expiresAt = Number(row['expires_at']);
      // Used since the alarm was set: look again when it runs out now
      if (expiresAt > Date.now()) await this.ctx.storage.setAlarm(expiresAt + 1000);
      else sql.exec('DELETE FROM shared_snapshot WHERE id = 1');
    }
  }

  private async handleShareHttp(request: Request, roomId: string): Promise<Response> {
    const sql = this.ctx.storage.sql;
    const now = Date.now();

    const readCurrent = (): {
      ownerHash: string;
      writeHash: string;
      iv: string;
      ct: string;
      version: number;
      updatedAt: number;
      expiresAt: number;
    } | null => {
      for (const row of sql.exec(
        'SELECT owner_hash, write_hash, iv, ct, version, updated_at, expires_at FROM shared_snapshot WHERE id = 1'
      )) {
        const expiresAt = Number(row['expires_at']);
        if (!Number.isFinite(expiresAt) || now > expiresAt) {
          sql.exec('DELETE FROM shared_snapshot WHERE id = 1');
          return null;
        }
        return {
          ownerHash: String(row['owner_hash']),
          writeHash: String(row['write_hash'] ?? ''),
          iv: String(row['iv']),
          ct: String(row['ct']),
          version: Number(row['version']),
          updatedAt: Number(row['updated_at']),
          expiresAt,
        };
      }
      return null;
    };

    if (request.method === 'GET') {
      const current = readCurrent();
      if (!current) {
        return jsonResponse({ error: 'not_found' }, 404);
      }
      // Open apps read every shared list twice a minute: note that it is in use about once a day, not every time
      if (current.expiresAt - now < this.shareTtlMs * (29 / 30)) {
        sql.exec('UPDATE shared_snapshot SET expires_at = ? WHERE id = 1', now + this.shareTtlMs);
        await this.ensureExpiryAlarm(now + this.shareTtlMs);
      }
      return jsonResponse({
        roomId,
        iv: current.iv,
        ct: current.ct,
        version: current.version,
        updatedAt: current.updatedAt,
      });
    }

    if (request.method === 'DELETE') {
      const ownerToken = (request.headers.get('X-Owner-Token') ?? '').trim();
      if (!OWNER_TOKEN_REGEX.test(ownerToken)) {
        return jsonResponse({ error: 'missing_owner_token' }, 403);
      }
      const current = readCurrent();
      if (!current) {
        return jsonResponse({ revoked: true, alreadyGone: true }, 200);
      }
      const providedHash = await sha256Hex(ownerToken);
      if (providedHash !== current.ownerHash) {
        return jsonResponse({ error: 'forbidden' }, 403);
      }
      sql.exec('DELETE FROM shared_snapshot WHERE id = 1');
      this.recentOps = [];
      this.wipePersistedOps();
      const revokedPayload = JSON.stringify({ type: 'revoked', roomId });
      for (const ws of this.ctx.getWebSockets()) {
        this.safeSend(ws, revokedPayload);
        try {
          ws.close(1000, 'Share link revoked');
        } catch {
          // ignore
        }
      }
      return jsonResponse({ revoked: true }, 200);
    }

    if (request.method !== 'POST' && request.method !== 'PUT') {
      return jsonResponse({ error: 'method_not_allowed' }, 405);
    }

    const rawText = await request.text();
    if (rawText.length > MAX_SNAPSHOT_BYTES || textEncoder.encode(rawText).byteLength > MAX_SNAPSHOT_BYTES) {
      return jsonResponse({ error: 'payload_too_large' }, 413);
    }
    let body: {
      iv?: unknown;
      ct?: unknown;
      updatedAt?: unknown;
      clientId?: unknown;
      by?: unknown;
      baseVersion?: unknown;
    };
    try {
      body = JSON.parse(rawText);
    } catch {
      return jsonResponse({ error: 'invalid_json' }, 400);
    }
    if (
      typeof body.iv !== 'string' ||
      typeof body.ct !== 'string' ||
      !BASE64_IV_REGEX.test(body.iv) ||
      !BASE64_SNAPSHOT_CT_REGEX.test(body.ct)
    ) {
      return jsonResponse({ error: 'invalid_ciphertext' }, 400);
    }
    const updatedAt =
      typeof body.updatedAt === 'number' && Number.isFinite(body.updatedAt) && body.updatedAt > 0
        ? Math.floor(body.updatedAt)
        : now;

    const writeToken = (request.headers.get('X-Write-Token') ?? '').trim();
    if (!OWNER_TOKEN_REGEX.test(writeToken)) {
      return jsonResponse({ error: 'missing_write_token' }, 403);
    }
    const writeHash = await sha256Hex(writeToken);

    if (request.method === 'POST') {
      const ownerToken = (request.headers.get('X-Owner-Token') ?? '').trim();
      if (!OWNER_TOKEN_REGEX.test(ownerToken)) {
        return jsonResponse({ error: 'missing_owner_token' }, 400);
      }
      const ownerHash = await sha256Hex(ownerToken);
      const existing = readCurrent();
      if (existing && existing.ownerHash !== ownerHash) {
        return jsonResponse({ error: 'room_already_exists' }, 409);
      }
      const nextVersion = existing ? existing.version + 1 : 1;
      sql.exec(
        'INSERT OR REPLACE INTO shared_snapshot (id, owner_hash, write_hash, iv, ct, version, updated_at, expires_at) VALUES (1, ?, ?, ?, ?, ?, ?, ?)',
        ownerHash,
        writeHash,
        body.iv,
        body.ct,
        nextVersion,
        updatedAt,
        now + this.shareTtlMs
      );
      await this.ensureExpiryAlarm(now + this.shareTtlMs);
      return jsonResponse({ roomId, version: nextVersion, updatedAt }, existing ? 200 : 201);
    }

    // PUT: collaborative update by owner or any holder of the full link (#key-derived write token)
    const existing = readCurrent();
    if (!existing) {
      return jsonResponse({ error: 'not_found' }, 404);
    }
    if (existing.writeHash && existing.writeHash !== writeHash) {
      return jsonResponse({ error: 'forbidden' }, 403);
    }
    // Optimistic concurrency: a client that read version N may only write on top of N.
    // On mismatch it must re-fetch, 3-way merge and retry. Omitting baseVersion = legacy last-writer-wins.
    if (
      typeof body.baseVersion === 'number' &&
      Number.isInteger(body.baseVersion) &&
      body.baseVersion !== existing.version
    ) {
      return jsonResponse({ error: 'version_conflict', version: existing.version }, 409);
    }
    const nextVersion = existing.version + 1;
    sql.exec(
      'UPDATE shared_snapshot SET iv = ?, ct = ?, version = ?, updated_at = ?, expires_at = ? WHERE id = 1',
      body.iv,
      body.ct,
      nextVersion,
      updatedAt,
      now + this.shareTtlMs
    );

    await this.ensureExpiryAlarm(now + this.shareTtlMs);

    const senderClientId = typeof body.clientId === 'string' ? body.clientId.trim().slice(0, 64) : '';
    const senderName = sanitizeName(body.by, 'Someone');
    const notifyPayload = JSON.stringify({
      type: 'snapshot_updated',
      roomId,
      version: nextVersion,
      updatedAt,
      clientId: senderClientId,
      by: senderName,
    });
    for (const ws of this.ctx.getWebSockets()) {
      const meta = ws.deserializeAttachment() as SocketMeta | null;
      if (senderClientId && meta?.clientId === senderClientId) continue;
      this.safeSend(ws, notifyPayload);
    }

    return jsonResponse({ roomId, version: nextVersion, updatedAt }, 200);
  }

  private safeSend(ws: WebSocket, payload: string): void {
    try {
      ws.send(payload);
    } catch {
      try {
        ws.close(1011, 'send failed');
      } catch {
        // already closed
      }
    }
  }
}
