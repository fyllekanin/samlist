import { createHash, randomUUID } from 'node:crypto';
import type { BrowserContext, Route } from '@playwright/test';

/**
 * In-memory stand-in for the parts of the Dropbox HTTP API that DropboxApiService uses.
 * One instance = one Dropbox account: install it on several browser contexts to simulate
 * the same user on several devices (they then share files, e.g. the share-link records file).
 */

interface Entry {
  tag: 'file' | 'folder';
  id: string;
  pathDisplay: string;
  content: string;
  serverModified: string;
}

const CORS_HEADERS = {
  'access-control-allow-origin': '*',
  'access-control-allow-methods': 'POST, OPTIONS',
  'access-control-allow-headers': 'authorization, content-type, dropbox-api-arg',
};

export interface FakeDropboxAccount {
  displayName: string;
  email: string;
}

export class FakeDropbox {
  /** Keyed by lower-cased path. */
  private readonly entries = new Map<string, Entry>();
  readonly token = `fake-dbx-${randomUUID()}`;

  constructor(readonly account: FakeDropboxAccount) {}

  /** Routes Dropbox API calls of this context to the fake and seeds a signed-in session. */
  async install(context: BrowserContext): Promise<void> {
    await context.route(/^https:\/\/(api|content)\.dropboxapi\.com\/2\//, (route) => this.handle(route));
    const session = {
      provider: 'dropbox',
      accessToken: this.token,
      refreshToken: 'fake-refresh',
      expiresAt: Date.now() + 24 * 3600_000,
      user: { displayName: this.account.displayName, emailAddress: this.account.email },
      clientId: 'e2e-dropbox-app-key',
    };
    await context.addInitScript((raw) => {
      // Only on first load: later reloads keep whatever the app stored
      if (!localStorage.getItem('samlist_drive_session_v1')) {
        localStorage.setItem('samlist_drive_session_v1', raw);
      }
    }, JSON.stringify(session));
  }

  /**
   * Routes Dropbox for a browser that is NOT signed in yet: "Connect cloud → Dropbox" goes through a fake consent
   * page that approves at once and redirects back with a code, which the fake token endpoint exchanges.
   */
  async installForSignIn(context: BrowserContext): Promise<void> {
    await context.route(/^https:\/\/(api|content)\.dropboxapi\.com\/2\//, (route) => this.handle(route));
    await context.route(/^https:\/\/www\.dropbox\.com\/oauth2\/authorize/, async (route) => {
      const url = new URL(route.request().url());
      const back = new URL(url.searchParams.get('redirect_uri') ?? 'http://localhost:4200/');
      back.searchParams.set('code', 'fake-code');
      back.searchParams.set('state', url.searchParams.get('state') ?? '');
      await route.fulfill({ status: 302, headers: { location: back.toString() } });
    });
    await context.route(/^https:\/\/api\.dropboxapi\.com\/oauth2\/token/, async (route) => {
      if (route.request().method() === 'OPTIONS') return route.fulfill({ status: 204, headers: CORS_HEADERS });
      await route.fulfill({
        status: 200,
        headers: { ...CORS_HEADERS, 'content-type': 'application/json' },
        body: JSON.stringify({ access_token: this.token, token_type: 'bearer', expires_in: 14400, refresh_token: 'fake-refresh' }),
      });
    });
  }

  /** Markdown files (path → content), for asserting what ended up in the owner's cloud. */
  files(): Map<string, string> {
    const out = new Map<string, string>();
    for (const e of this.entries.values()) if (e.tag === 'file') out.set(e.pathDisplay, e.content);
    return out;
  }

  fileContaining(text: string): string | undefined {
    return [...this.files().values()].find((c) => c.includes(text));
  }

  private async handle(route: Route): Promise<void> {
    const req = route.request();
    if (req.method() === 'OPTIONS') {
      await route.fulfill({ status: 204, headers: CORS_HEADERS });
      return;
    }
    if (req.headers()['authorization'] !== `Bearer ${this.token}`) {
      await this.json(route, 401, { error_summary: 'invalid_access_token/' });
      return;
    }
    const endpoint = new URL(req.url()).pathname.replace(/^\/2\//, '');
    const arg = this.parseArg(req.headers()['dropbox-api-arg']);
    const body = (() => {
      try {
        return req.postData() ? JSON.parse(req.postData()!) : {};
      } catch {
        return {};
      }
    })();

    switch (endpoint) {
      case 'users/get_current_account':
        return this.json(route, 200, {
          name: { display_name: this.account.displayName },
          email: this.account.email,
        });
      case 'auth/token/revoke':
        return this.json(route, 200, null);
      case 'files/create_folder_v2': {
        const existing = this.lookup(body.path);
        if (existing && !body.autorename) return this.json(route, 409, { error_summary: 'path/conflict/folder/' });
        const path = existing ? this.freePath(body.path) : body.path;
        return this.json(route, 200, { metadata: this.meta(this.put(path, 'folder', '')) });
      }
      case 'files/list_folder': {
        const prefix = String(body.path ?? '').toLowerCase();
        const list = [...this.entries.entries()]
          .filter(([lower]) => lower === prefix || lower.startsWith(`${prefix}/`))
          .map(([, e]) => this.meta(e));
        return this.json(route, 200, { entries: list, cursor: 'c', has_more: false });
      }
      case 'files/list_folder/continue':
        return this.json(route, 200, { entries: [], cursor: 'c', has_more: false });
      case 'files/get_metadata': {
        const e = this.lookup(body.path);
        return e ? this.json(route, 200, this.meta(e)) : this.json(route, 409, { error_summary: 'path/not_found/' });
      }
      case 'files/download': {
        const e = this.lookup(arg.path);
        if (!e || e.tag !== 'file') return this.json(route, 409, { error_summary: 'path/not_found/' });
        return route.fulfill({
          status: 200,
          headers: { ...CORS_HEADERS, 'content-type': 'application/octet-stream', 'dropbox-api-result': JSON.stringify(this.meta(e)) },
          body: e.content,
        });
      }
      case 'files/upload':
        return this.json(route, 200, this.meta(this.put(arg.path ?? '', 'file', req.postData() ?? '')));
      case 'files/move_v2': {
        const from = this.lookup(body.from_path);
        if (!from) return this.json(route, 409, { error_summary: 'from_lookup/not_found/' });
        const to = this.lookup(body.to_path) && body.autorename ? this.freePath(body.to_path) : body.to_path;
        this.move(from.pathDisplay, to);
        return this.json(route, 200, { metadata: this.meta(this.lookup(to)!) });
      }
      case 'files/delete_v2': {
        const e = this.lookup(body.path);
        if (!e) return this.json(route, 409, { error_summary: 'path_lookup/not_found/' });
        const lower = e.pathDisplay.toLowerCase();
        for (const key of [...this.entries.keys()]) {
          if (key === lower || key.startsWith(`${lower}/`)) this.entries.delete(key);
        }
        return this.json(route, 200, { metadata: this.meta(e) });
      }
      default:
        // sharing/* (email invites) are not simulated: accept and do nothing
        return this.json(route, 200, {});
    }
  }

  private put(path: string, tag: Entry['tag'], content: string): Entry {
    const lower = path.toLowerCase();
    const existing = this.entries.get(lower);
    const entry: Entry = {
      tag,
      id: existing?.id ?? `id:${randomUUID().replace(/-/g, '').slice(0, 20)}`,
      pathDisplay: path,
      content,
      serverModified: new Date().toISOString().replace(/\.\d+Z$/, 'Z'),
    };
    this.entries.set(lower, entry);
    return entry;
  }

  private move(fromPath: string, toPath: string): void {
    const fromLower = fromPath.toLowerCase();
    for (const [key, e] of [...this.entries.entries()]) {
      if (key === fromLower || key.startsWith(`${fromLower}/`)) {
        this.entries.delete(key);
        const nextPath = toPath + e.pathDisplay.slice(fromPath.length);
        this.entries.set(nextPath.toLowerCase(), { ...e, pathDisplay: nextPath });
      }
    }
  }

  private lookup(pathOrId: unknown): Entry | undefined {
    const p = String(pathOrId ?? '');
    if (p.startsWith('id:')) return [...this.entries.values()].find((e) => e.id === p);
    return this.entries.get(p.toLowerCase());
  }

  private freePath(path: string): string {
    for (let i = 1; ; i++) {
      const candidate = path.replace(/(\.md)?$/i, (ext) => ` (${i})${ext}`);
      if (!this.entries.has(candidate.toLowerCase())) return candidate;
    }
  }

  private meta(e: Entry): Record<string, unknown> {
    const name = e.pathDisplay.slice(e.pathDisplay.lastIndexOf('/') + 1);
    const base = { '.tag': e.tag, id: e.id, name, path_lower: e.pathDisplay.toLowerCase(), path_display: e.pathDisplay };
    if (e.tag === 'folder') return base;
    return {
      ...base,
      server_modified: e.serverModified,
      content_hash: createHash('sha256').update(e.content).digest('hex'),
      size: Buffer.byteLength(e.content),
    };
  }

  private parseArg(raw: string | undefined): { path?: string } {
    try {
      return raw ? JSON.parse(raw) : {};
    } catch {
      return {};
    }
  }

  private json(route: Route, status: number, body: unknown): Promise<void> {
    return route.fulfill({
      status,
      headers: { ...CORS_HEADERS, 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
  }
}
