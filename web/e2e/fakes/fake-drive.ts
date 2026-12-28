import { createHash, randomUUID } from 'node:crypto';
import type { BrowserContext, Route } from '@playwright/test';
import type { CloudOp, FakeCloud } from './fake-cloud';

/**
 * In-memory stand-in for the parts of the Google Drive v3 API that DriveApiService uses, with the rules that differ from
 * Dropbox: files are found by properties, names need not be unique, one parent only, deleting = trashing (a folder takes
 * everything in it along), long listings come in pages, and too many requests is a 403.
 * One instance = one Google account.
 */

interface Entry {
  id: string;
  name: string;
  mimeType: string;
  parent: string;
  properties: Record<string, string>;
  trashed: boolean;
  content: string;
  modifiedTime: string;
  createdTime: string;
}

const FOLDER = 'application/vnd.google-apps.folder';
const CORS_HEADERS = {
  'access-control-allow-origin': '*',
  'access-control-allow-methods': 'GET, POST, PATCH, DELETE, OPTIONS',
  'access-control-allow-headers': 'authorization, content-type',
};

export class FakeDrive implements FakeCloud {
  private readonly entries = new Map<string, Entry>();
  token = `fake-google-${randomUUID()}`;
  offline = false;
  /** Files Google's listing doesn't have yet (it can lag behind); asking for the file itself works */
  readonly unlisted = new Set<string>();
  /** Listings never return more than this many per page */
  pageLimit = 2;
  private readonly holds = new Map<CloudOp, Promise<void>>();
  private readonly failures: { op: CloudOp; status: number; times: number; after: number }[] = [];

  constructor(readonly account: { displayName: string; email: string }) {}

  failNext(op: CloudOp, status: number, times = 1, after = 0): void {
    this.failures.push({ op, status, times, after });
  }

  hold(op: CloudOp): () => void {
    let release!: () => void;
    this.holds.set(op, new Promise((resolve) => (release = resolve)));
    return () => {
      this.holds.delete(op);
      release();
    };
  }

  async install(context: BrowserContext): Promise<void> {
    await context.route(/^https:\/\/www\.googleapis\.com\/(upload\/)?drive\/v3\//, (route) => this.handle(route));
    // Google's sign-in popup: approves at once with whatever token is valid by then
    await context.exposeFunction('__fakeGoogleToken', () => this.token);
    await context.route(/^https:\/\/accounts\.google\.com\/gsi\/client/, (route) =>
      route.fulfill({
        status: 200,
        contentType: 'text/javascript',
        body: `window.google = { accounts: { oauth2: {
          initTokenClient: (c) => ({ requestAccessToken: async () => c.callback({ access_token: await window.__fakeGoogleToken(), expires_in: 3600 }) }),
          revoke: () => {} } } };`,
      })
    );
    const session = {
      provider: 'google_drive',
      accessToken: this.token,
      expiresAt: Date.now() + 3600_000,
      user: { displayName: this.account.displayName, emailAddress: this.account.email },
      clientId: 'e2e-google-client',
    };
    await context.addInitScript((raw) => {
      if (!localStorage.getItem('samlist_drive_session_v1')) localStorage.setItem('samlist_drive_session_v1', raw);
    }, JSON.stringify(session));
  }

  files(): Map<string, string> {
    const out = new Map<string, string>();
    for (const e of this.entries.values()) {
      if (e.mimeType === FOLDER || this.isTrashed(e)) continue;
      let path = this.pathOf(e);
      while (out.has(path)) path += ' #2'; // names need not be unique in Drive
      out.set(path, e.content);
    }
    return out;
  }

  fileContaining(text: string): string | undefined {
    return [...this.files().values()].find((c) => c.includes(text));
  }

  deleteElsewhere(path: string): void {
    this.at(path).trashed = true;
  }

  editElsewhere(path: string, change: (content: string) => string): void {
    const e = this.at(path);
    e.content = change(e.content);
    e.modifiedTime = new Date().toISOString();
  }

  /** As versions up to 1.11.0 could do: the same new list uploaded a second time */
  addTwin(path: string, content: string, modifiedTime: string): void {
    const e = { ...this.at(path), id: randomUUID().replace(/-/g, ''), content, modifiedTime };
    this.entries.set(e.id, e);
  }

  /** As when two of your devices opened the same collection link at once: a second folder for it, with `file` in it */
  addFolderTwin(name: string, file: string): void {
    const folder = [...this.entries.values()].find((e) => e.mimeType === FOLDER && e.name === name && !this.isTrashed(e));
    if (!folder) throw new Error(`No folder ${name} in Drive`);
    const twin = { ...folder, id: `0${randomUUID().replace(/-/g, '')}` };
    this.entries.set(twin.id, twin);
    this.at(file).parent = twin.id;
  }

  folders(name: string): number {
    return [...this.entries.values()].filter((e) => e.mimeType === FOLDER && e.name === name && !this.isTrashed(e)).length;
  }

  private at(path: string): Entry {
    const e = [...this.entries.values()].find((x) => !this.isTrashed(x) && this.pathOf(x) === path);
    if (!e) throw new Error(`No ${path} in Drive`);
    return e;
  }

  private pathOf(e: Entry): string {
    const parent = this.entries.get(e.parent);
    return `${parent ? this.pathOf(parent) : ''}/${e.name}`;
  }

  private isTrashed(e: Entry): boolean {
    const parent = this.entries.get(e.parent);
    return e.trashed || Boolean(parent && this.isTrashed(parent));
  }

  private async handle(route: Route): Promise<void> {
    const req = route.request();
    if (this.offline) return route.abort('internetdisconnected');
    if (req.method() === 'OPTIONS') return route.fulfill({ status: 204, headers: CORS_HEADERS });
    const url = new URL(req.url());
    const upload = url.pathname.startsWith('/upload/');
    const id = decodeURIComponent(url.pathname.match(/\/files\/([^/]+)$/)?.[1] ?? '');
    const text = req.postData() ?? '';
    const json = (() => {
      try {
        return !upload && text ? JSON.parse(text) : {};
      } catch {
        return {};
      }
    })();
    const op: CloudOp = upload
      ? 'upload'
      : req.method() === 'GET'
        ? id
          ? url.searchParams.get('alt') === 'media' ? 'download' : 'get'
          : 'list'
        : json.trashed === true
          ? 'delete'
          : 'move';
    const [status, body] = this.answer(req.method(), url, id, upload, text, json, op, req.headers());
    await this.holds.get(op);
    await route.fulfill({
      status,
      headers: { ...CORS_HEADERS, 'content-type': typeof body === 'string' ? 'text/markdown; charset=utf-8' : 'application/json' },
      body: typeof body === 'string' ? body : JSON.stringify(body),
    });
  }

  private answer(
    method: string,
    url: URL,
    id: string,
    upload: boolean,
    text: string,
    json: any,
    op: CloudOp,
    headers: Record<string, string>
  ): [number, unknown] {
    const error = (code: number, reason: string): [number, unknown] => [code, { error: { code, errors: [{ reason }], message: reason } }];
    if (headers['authorization'] !== `Bearer ${this.token}`) return error(401, 'authError');
    const failure = this.failures.find((f) => f.op === op && f.times > 0);
    if (failure) {
      if (failure.after > 0) failure.after--;
      else {
        failure.times--;
        return error(failure.status, failure.status === 403 ? 'userRateLimitExceeded' : 'backendError');
      }
    }
    if (url.pathname.endsWith('/about')) {
      return [200, { user: { displayName: this.account.displayName, emailAddress: this.account.email } }];
    }
    if (method === 'GET' && !id) return this.list(url);

    if (method === 'POST') {
      const { meta, content } = upload ? this.multipart(text) : { meta: json, content: '' };
      const parent = meta.parents?.[0] ?? 'my-drive';
      if (parent !== 'my-drive' && !this.entries.has(parent)) return error(404, 'notFound');
      const e: Entry = {
        id: randomUUID().replace(/-/g, ''),
        name: meta.name ?? 'Untitled',
        mimeType: meta.mimeType ?? 'text/plain',
        parent,
        properties: meta.properties ?? {},
        trashed: false,
        content,
        modifiedTime: new Date().toISOString(),
        createdTime: new Date().toISOString(),
      };
      this.entries.set(e.id, e);
      return [200, this.dto(e)];
    }

    const e = this.entries.get(id);
    if (!e) return error(404, 'notFound');
    if (method === 'GET') return op === 'download' ? [200, e.content] : [200, this.dto(e)];

    if (method === 'PATCH') {
      const add = url.searchParams.get('addParents');
      const remove = (url.searchParams.get('removeParents') ?? '').split(',');
      if (add) {
        if (!this.entries.has(add)) return error(404, 'notFound');
        if (add !== e.parent && !remove.includes(e.parent)) return error(403, 'cannotAddParent');
        e.parent = add;
      }
      const isMedia = upload && url.searchParams.get('uploadType') === 'media';
      const { meta, content } = isMedia ? { meta: {}, content: text } : upload ? this.multipart(text) : { meta: json, content: undefined };
      if (meta.name !== undefined) e.name = meta.name;
      if (meta.trashed !== undefined) e.trashed = meta.trashed;
      for (const [k, v] of Object.entries((meta.properties ?? {}) as Record<string, string | null>)) {
        if (v === null) delete e.properties[k];
        else e.properties[k] = v;
      }
      if (content !== undefined) e.content = content;
      e.modifiedTime = new Date().toISOString();
      return [200, this.dto(e)];
    }
    return error(400, 'unsupported');
  }

  private list(url: URL): [number, unknown] {
    const tests: ((e: Entry) => boolean)[] = [];
    // `properties has { key='a' and value='b' }` has an "and" of its own: take those out first
    const rest = (url.searchParams.get('q') ?? '').replace(/properties has \{ key='([^']*)' and value='([^']*)' \}/g, (_m, k, v) => {
      tests.push((e) => e.properties[k] === v);
      return '';
    });
    for (const part of rest.split(' and ').map((p) => p.trim()).filter(Boolean)) {
      const m = part.match(/^(name|mimeType) = '([^']*)'$/);
      if (m) tests.push((e) => e[m[1] as 'name' | 'mimeType'] === m[2]);
      else if (part === 'trashed = false') tests.push((e) => !this.isTrashed(e) && !this.unlisted.has(e.name));
      else if (part !== "'me' in owners") return [400, { error: { message: `Invalid query: ${part}` } }];
    }
    const found = [...this.entries.values()].filter((e) => tests.every((t) => t(e)));
    const from = Number(url.searchParams.get('pageToken') ?? 0);
    const to = from + Math.min(this.pageLimit, Number(url.searchParams.get('pageSize') ?? 100));
    return [200, { files: found.slice(from, to).map((e) => this.dto(e)), ...(to < found.length ? { nextPageToken: String(to) } : {}) }];
  }

  private multipart(text: string): { meta: any; content: string } {
    const boundary = text.slice(2, text.indexOf('\r\n'));
    const parts = text.split(`--${boundary}`).slice(1, 3).map((p) => p.slice(p.indexOf('\r\n\r\n') + 4, -2));
    return { meta: JSON.parse(parts[0]), content: parts[1] };
  }

  private dto(e: Entry): Record<string, unknown> {
    return {
      id: e.id,
      name: e.name,
      mimeType: e.mimeType,
      modifiedTime: e.modifiedTime,
      createdTime: e.createdTime,
      ...(e.mimeType === FOLDER ? {} : {
            md5Checksum: createHash('md5').update(e.content).digest('hex'),
            sha256Checksum: createHash('sha256').update(e.content).digest('hex'),
          }),
      ownedByMe: true,
      shared: false,
      trashed: this.isTrashed(e),
      parents: [e.parent],
      capabilities: { canEdit: true },
      owners: [{ displayName: this.account.displayName, emailAddress: this.account.email }],
      permissions: [{ id: 'me', type: 'user', role: 'owner', emailAddress: this.account.email }],
      properties: { ...e.properties },
    };
  }
}
