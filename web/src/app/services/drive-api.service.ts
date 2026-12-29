import { noteFileToTitle } from '../utils/cloud-file-name.util';
import { Injectable } from '@angular/core';
import { DriveUser, Note, NoteCollection, NoteColor, ShareDirection } from '../models/samlist.models';
import { StartedUpload, driveContentHash } from '../utils/content-hash.util';
import { parseMarkdown } from '../utils/markdown.util';

const DRIVE_BASE = 'https://www.googleapis.com/drive/v3';
const DRIVE_UPLOAD = 'https://www.googleapis.com/upload/drive/v3';
const DRIVE_SCOPE = 'https://www.googleapis.com/auth/drive.file';
const FOLDER_MIME = 'application/vnd.google-apps.folder';
const SAMLIST_ROOT_FOLDER_NAME = 'Samlist';
const PICKER_MIME_TYPES = 'text/markdown,text/plain,application/vnd.google-apps.folder';
const FILE_FIELDS =
  'id,name,mimeType,modifiedTime,md5Checksum,sha256Checksum,ownedByMe,shared,trashed,parents,capabilities(canEdit),owners(displayName,emailAddress),permissions(id,emailAddress,displayName,role,type),properties';

interface DrivePermissionDto {
  id?: string;
  type?: string;
  role?: string;
  emailAddress?: string;
}

interface DriveFileDto {
  id: string;
  name: string;
  mimeType?: string;
  modifiedTime?: string;
  md5Checksum?: string;
  sha256Checksum?: string;
  ownedByMe?: boolean;
  shared?: boolean;
  parents?: string[];
  capabilities?: { canEdit?: boolean };
  owners?: DriveUser[];
  permissions?: DrivePermissionDto[];
  properties?: Record<string, string>;
}

export class DriveAuthExpiredError extends Error {
  constructor() {
    super('Google Drive session expired. Click Connect Drive to reconnect.');
    this.name = 'DriveAuthExpiredError';
  }
}

export class DriveConflictError extends Error {
  constructor(
    public readonly remoteMarkdown: string,
    public readonly remoteMd5Checksum: string | null,
    public readonly remoteTitle: string,
    /** When that was saved; Drive only (Dropbox never lets a save go over another) */
    public readonly remoteSavedAt: number | null = null
  ) {
    super('Remote file changed on Google Drive.');
    this.name = 'DriveConflictError';
  }
}

/** Worth trying again later (server trouble, too many requests), as opposed to a refusal */
export function isTemporaryCloudError(err: unknown): boolean {
  if (err instanceof TypeError) return true; // fetch: no connection
  const msg = err instanceof Error ? err.message : '';
  const status = Number(msg.match(/HTTP (\d+)/)?.[1] ?? 0);
  return status === 408 || status === 429 || status >= 500 || (status === 403 && /rate ?limit|usageLimits/i.test(msg));
}

export interface TokenResponse {
  accessToken: string;
  expiresIn: number;
}

export interface PickedDriveItem {
  id: string;
  name: string;
  mimeType: string;
}

interface GooglePickerView {
  setOwnedByMe: (owned: boolean) => GooglePickerView;
  setIncludeFolders: (include: boolean) => GooglePickerView;
  setSelectFolderEnabled: (enabled: boolean) => GooglePickerView;
  setMimeTypes: (mimeTypes: string) => GooglePickerView;
}

interface GooglePickerBuilder {
  addView: (view: GooglePickerView) => GooglePickerBuilder;
  enableFeature: (feature: string) => GooglePickerBuilder;
  setOAuthToken: (token: string) => GooglePickerBuilder;
  setDeveloperKey: (key: string) => GooglePickerBuilder;
  setAppId: (appId: string) => GooglePickerBuilder;
  setTitle: (title: string) => GooglePickerBuilder;
  setCallback: (cb: (data: Record<string, unknown>) => void) => GooglePickerBuilder;
  build: () => { setVisible: (visible: boolean) => void };
}

interface GoogleGlobal {
  accounts?: {
    oauth2?: {
      initTokenClient: (config: {
        client_id: string;
        scope: string;
        hint?: string;
        callback: (response: { access_token?: string; expires_in?: number | string; error?: string }) => void;
        error_callback?: (error: { type?: string; message?: string }) => void;
      }) => { requestAccessToken: (opts?: { prompt?: string }) => void };
      revoke?: (token: string, done?: () => void) => void;
    };
  };
  picker?: {
    Action: { PICKED: string; CANCEL: string };
    Feature: { MULTISELECT_ENABLED: string };
    Response: { ACTION: string; DOCUMENTS: string };
    Document: { ID: string; NAME: string; MIME_TYPE: string };
    ViewId: { DOCS: string };
    DocsView: new (viewId: string) => GooglePickerView;
    PickerBuilder: new () => GooglePickerBuilder;
  };
}

interface GapiGlobal {
  load: (module: string, callback: () => void) => void;
}

type TwinInfo = { id: string; mimeType?: string; createdTime?: string; properties?: Record<string, string> };
const TWIN_FIELDS = 'id,mimeType,createdTime,properties';
const TWIN_MS = 10 * 60_000;

/** Two of your devices can each make a folder for a collection they joined: together they are one, by the same folder everywhere */
function joinFolders(all: NoteCollection[]): NoteCollection[] {
  const own = all.filter((c) => !c.isOthersFolder).sort((a, b) => (a.driveFolderId! < b.driveFolderId! ? -1 : 1));
  return all.flatMap((c) => {
    const same = c.isOthersFolder ? [c] : own.filter((o) => o.id === c.id);
    if (same[0] !== c) return [];
    return same.length > 1 ? [{ ...c, extraFolderIds: same.slice(1).map((o) => o.driveFolderId!) }] : [c];
  });
}

@Injectable({ providedIn: 'root' })
export class DriveApiService {
  private cachedRootFolderId: string | null = null;
  private rootFolderPromise: Promise<string> | null = null;

  clearRootFolderCache(): void {
    this.cachedRootFolderId = null;
    this.rootFolderPromise = null;
  }

  async getOrCreateSamlistRootFolder(token: string): Promise<string> {
    if (this.rootFolderPromise) return this.rootFolderPromise;
    const promise = this.resolveSamlistRootFolder(token).finally(() => {
      if (this.rootFolderPromise === promise) this.rootFolderPromise = null;
    });
    this.rootFolderPromise = promise;
    return promise;
  }

  private async resolveSamlistRootFolder(token: string): Promise<string> {
    if (this.cachedRootFolderId) {
      try {
        const res = await this.driveFetch(token, `${DRIVE_BASE}/files/${this.cachedRootFolderId}?fields=id,trashed`);
        const dto = (await res.json()) as { id?: string; trashed?: boolean };
        if (dto.id && !dto.trashed) return dto.id;
      } catch {
        // Folder missing or trashed — recreate below
      }
      this.cachedRootFolderId = null;
    }

    const q = encodeURIComponent(
      `mimeType = '${FOLDER_MIME}' and properties has { key='samlist_root' and value='true' } and trashed = false`
    );
    const listRes = await this.driveFetch(token, `${DRIVE_BASE}/files?q=${q}&spaces=drive&pageSize=1&fields=files(id)`);
    const existing = ((await listRes.json()) as { files?: { id: string }[] }).files?.[0];
    if (existing?.id) {
      this.cachedRootFolderId = existing.id;
      return existing.id;
    }

    const createRes = await this.driveFetch(token, `${DRIVE_BASE}/files?fields=id`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json; charset=UTF-8' },
      body: JSON.stringify({
        name: SAMLIST_ROOT_FOLDER_NAME,
        mimeType: FOLDER_MIME,
        properties: { samlist_root: 'true' },
      }),
    });
    const created = (await createRes.json()) as { id: string };
    this.cachedRootFolderId = created.id;
    return created.id;
  }
  requestAccessToken(clientId: string, hintEmail?: string): Promise<TokenResponse> {
    return new Promise((resolve, reject) => {
      const googleGlobal = (window as unknown as { google?: GoogleGlobal }).google;
      const oauth2 = googleGlobal?.accounts?.oauth2;
      if (!oauth2) {
        reject(new Error('Google Identity Services script did not load yet. Please try again.'));
        return;
      }
      let settled = false;
      const client = oauth2.initTokenClient({
        client_id: clientId,
        scope: DRIVE_SCOPE,
        ...(hintEmail ? { hint: hintEmail } : {}),
        callback: (resp) => {
          if (settled) return;
          settled = true;
          if (resp.error || !resp.access_token) {
            reject(new Error(resp.error ?? 'Google sign-in was cancelled.'));
          } else {
            const parsedExpiry = Number(resp.expires_in);
            resolve({
              accessToken: resp.access_token,
              expiresIn: Number.isFinite(parsedExpiry) && parsedExpiry > 0 ? parsedExpiry : 3600,
            });
          }
        },
        error_callback: (err) => {
          if (settled) return;
          settled = true;
          reject(new Error(err?.message || (err?.type === 'popup_closed' ? 'Google sign-in popup was closed.' : 'Google sign-in failed.')));
        },
      });
      client.requestAccessToken({ prompt: '' });
    });
  }

  revokeAccessToken(token: string): void {
    const googleGlobal = (window as unknown as { google?: GoogleGlobal }).google;
    googleGlobal?.accounts?.oauth2?.revoke?.(token, () => {});
  }

  async openSharedPicker(
    accessToken: string,
    clientId: string,
    apiKey: string,
    pickerTitle: string
  ): Promise<PickedDriveItem[]> {
    // Loaded when asked for: only this rarely used button needs it
    if (!(window as unknown as { gapi?: GapiGlobal }).gapi) {
      await new Promise<void>((resolve, reject) => {
        const script = document.createElement('script');
        script.src = 'https://apis.google.com/js/api.js';
        script.onload = () => resolve();
        script.onerror = () => reject(new Error('Google Picker script could not be loaded. Please try again.'));
        document.head.appendChild(script);
      });
    }
    const gapi = (window as unknown as { gapi?: GapiGlobal }).gapi;
    if (!gapi) throw new Error('Google Picker script could not be loaded. Please try again.');

    await new Promise<void>((resolve) => gapi.load('picker', () => resolve()));

    const pickerApi = (window as unknown as { google?: GoogleGlobal }).google?.picker;
    if (!pickerApi) {
      throw new Error('Google Picker API failed to initialize.');
    }

    const appId = clientId.split('-')[0] || '';
    const sharedView = new pickerApi.DocsView(pickerApi.ViewId.DOCS)
      .setOwnedByMe(false)
      .setIncludeFolders(true)
      .setSelectFolderEnabled(true)
      .setMimeTypes(PICKER_MIME_TYPES);

    const myDriveView = new pickerApi.DocsView(pickerApi.ViewId.DOCS)
      .setIncludeFolders(true)
      .setSelectFolderEnabled(true)
      .setMimeTypes(PICKER_MIME_TYPES);

    return new Promise<PickedDriveItem[]>((resolve) => {
      const builder = new pickerApi.PickerBuilder()
        .setTitle(pickerTitle)
        .addView(sharedView)
        .addView(myDriveView)
        .enableFeature(pickerApi.Feature.MULTISELECT_ENABLED)
        .setOAuthToken(accessToken)
        .setDeveloperKey(apiKey)
        .setCallback((data) => {
          const action = data[pickerApi.Response.ACTION];
          if (action === pickerApi.Action.PICKED) {
            const docs = (data[pickerApi.Response.DOCUMENTS] as Record<string, string>[] | undefined) ?? [];
            resolve(
              docs.map((d) => ({
                id: d[pickerApi.Document.ID],
                name: d[pickerApi.Document.NAME] ?? 'Untitled',
                mimeType: d[pickerApi.Document.MIME_TYPE] ?? '',
              }))
            );
          } else if (action === pickerApi.Action.CANCEL) {
            resolve([]);
          }
        });

      if (appId) {
        builder.setAppId(appId);
      }

      builder.build().setVisible(true);
    });
  }

  async ensurePickedItemTagged(token: string, item: PickedDriveItem): Promise<void> {
    try {
      const res = await this.driveFetch(token, `${DRIVE_BASE}/files/${item.id}?fields=id,mimeType,properties`);
      const dto = (await res.json()) as DriveFileDto;
      const props = dto.properties ?? {};
      const isFolder = dto.mimeType === FOLDER_MIME;

      if (isFolder && props['samlist_collection'] !== 'true') {
        await this.driveFetch(token, `${DRIVE_BASE}/files/${item.id}?fields=id`, {
          method: 'PATCH',
          headers: { 'Content-Type': 'application/json; charset=UTF-8' },
          body: JSON.stringify({
            properties: {
              samlist_collection: 'true',
              samlist_collection_id: props['samlist_collection_id'] || item.id,
            },
          }),
        });
      } else if (!isFolder && props['samlist_app'] !== 'true') {
        await this.driveFetch(token, `${DRIVE_BASE}/files/${item.id}?fields=id`, {
          method: 'PATCH',
          headers: { 'Content-Type': 'application/json; charset=UTF-8' },
          body: JSON.stringify({
            properties: {
              samlist_app: 'true',
              samlist_note_id: props['samlist_note_id'] || item.id,
            },
          }),
        });
      }
    } catch {
      // Read-only or already-tagged shared items still sync via fetchAllData
    }
  }

  async fetchUser(token: string): Promise<DriveUser | null> {
    const res = await this.driveFetch(token, `${DRIVE_BASE}/about?fields=user(displayName,emailAddress)`);
    const data = (await res.json()) as { user?: DriveUser };
    return data.user ?? null;
  }

  /** `known`: file id -> what this device has in it; a file that still is exactly that isn't downloaded again */
  async fetchAllData(
    token: string,
    currentUserEmail?: string,
    known: ReadonlyMap<string, string> = new Map()
  ): Promise<{ collections: NoteCollection[]; notes: Note[]; unreadableFileIds: string[] }> {
    const colQuery = `mimeType = '${FOLDER_MIME}' and properties has { key='samlist_collection' and value='true' } and trashed = false`;
    const fileQuery = `properties has { key='samlist_app' and value='true' } and trashed = false`;

    const [colDtos, fileDtos] = await Promise.all([
      this.listAllPages(token, colQuery),
      this.listAllPages(token, fileQuery),
    ]);

    const collections: NoteCollection[] = colDtos.map((dto) => {
      const share = this.extractShareInfo(dto, currentUserEmail);
      const id = dto.properties?.['samlist_collection_id'] || dto.id;
      const color = (dto.properties?.['samlist_color'] as NoteColor) || 'default';
      return {
        id,
        title: dto.name || 'Untitled Collection',
        color,
        isPinned: false,
        canEdit: dto.capabilities?.canEdit !== false,
        shareDirection: share.shareDirection,
        ownerName: share.ownerName,
        sharedWith: share.sharedWith,
        driveFolderId: dto.id,
        isOthersFolder: share.shareDirection === 'shared_with_me' || undefined,
        updatedAt: dto.modifiedTime ? Date.parse(dto.modifiedTime) : Date.now(),
      };
    });

    const colIdByFolderId = new Map<string, string>();
    collections.forEach((c) => {
      if (c.driveFolderId) colIdByFolderId.set(c.driveFolderId, c.id);
    });

    const notesById = new Map<string, Note>();
    const unreadableFileIds: string[] = [];
    const BATCH_SIZE = 6;
    for (let i = 0; i < fileDtos.length; i += BATCH_SIZE) {
      const batch = fileDtos.slice(i, i + BATCH_SIZE);
      const results = await Promise.allSettled(
        batch.map(async (dto): Promise<Note> => {
          const mine = known.get(dto.id);
          const unchanged = mine !== undefined && dto.sha256Checksum === (await driveContentHash(mine));
          const rawMarkdown = unchanged
            ? mine
            : await (await this.driveFetch(token, `${DRIVE_BASE}/files/${dto.id}?alt=media`)).text();
          const parsed = parseMarkdown(rawMarkdown);
          const share = this.extractShareInfo(dto, currentUserEmail);
          const parentColId =
            dto.parents?.map((p) => colIdByFolderId.get(p)).find(Boolean) ??
            dto.properties?.['samlist_collection_id'] ??
            null;

          return {
            id: dto.properties?.['samlist_note_id'] || dto.id,
            title: noteFileToTitle(dto.name),
            type: parsed.type,
            color: parsed.color,
            category: parsed.category,
            collectionId: parentColId,
            rawMarkdown,
            parsed,
            isPinned: Boolean(parsed.isPinned),
            canEdit: dto.capabilities?.canEdit !== false,
            shareDirection: share.shareDirection,
            ownerName: share.ownerName,
            sharedWith: share.sharedWith,
            driveFileId: dto.id,
            driveMd5Checksum: dto.md5Checksum ?? null,
            conflictRemoteMarkdown: null,
            updatedAt: dto.modifiedTime ? Date.parse(dto.modifiedTime) : Date.now(),
          };
        })
      );
      for (const [j, r] of results.entries()) {
        if (r.status === 'fulfilled') {
          const n = r.value;
          const prev = notesById.get(n.id);
          if (!prev || n.updatedAt >= prev.updatedAt) {
            notesById.set(n.id, n);
          }
        } else if (r.reason instanceof DriveAuthExpiredError) {
          throw r.reason;
        } else {
          unreadableFileIds.push(batch[j].id);
        }
      }
    }

    return { collections: joinFolders(collections), notes: Array.from(notesById.values()), unreadableFileIds };
  }

  /** For a file missing from a listing: Google's can lag behind a file made or changed moments ago */
  async isStillThere(token: string, fileId: string): Promise<boolean> {
    try {
      const res = await this.driveFetch(token, `${DRIVE_BASE}/files/${fileId}?fields=trashed`);
      return ((await res.json()) as { trashed?: boolean }).trashed !== true;
    } catch (err) {
      if (err instanceof DriveAuthExpiredError) throw err;
      return isTemporaryCloudError(err); // can't tell: don't take it for deleted
    }
  }

  async fetchSingleNote(
    token: string,
    driveFileId: string,
    existing: Note,
    currentUserEmail?: string
  ): Promise<Note | null> {
    const [metaRes, contentRes] = await Promise.all([
      this.driveFetch(token, `${DRIVE_BASE}/files/${driveFileId}?fields=${FILE_FIELDS}`),
      this.driveFetch(token, `${DRIVE_BASE}/files/${driveFileId}?alt=media`),
    ]);
    const dto = (await metaRes.json()) as DriveFileDto & { trashed?: boolean };
    if (dto.trashed) return null;
    const rawMarkdown = await contentRes.text();
    const parsed = parseMarkdown(rawMarkdown);
    const share = this.extractShareInfo(dto, currentUserEmail);

    return {
      ...existing,
      title: noteFileToTitle(dto.name),
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      rawMarkdown,
      parsed,
      isPinned: parsed.isPinned !== undefined ? parsed.isPinned : existing.isPinned,
      canEdit: dto.capabilities?.canEdit !== false,
      shareDirection: share.shareDirection,
      ownerName: share.ownerName,
      sharedWith: share.sharedWith,
      driveFileId: dto.id,
      driveMd5Checksum: dto.md5Checksum ?? existing.driveMd5Checksum ?? null,
      conflictRemoteMarkdown: null,
      updatedAt: dto.modifiedTime ? Date.parse(dto.modifiedTime) : Date.now(),
    };
  }

  async saveNote(
    token: string,
    note: Note,
    parentFolderId?: string | null,
    forceOverwrite = false
  ): Promise<{ id: string; md5Checksum: string | null; savedAt?: number }> {
    if (note.driveFileId && !(await this.isGoneOrConflicting(token, note, note.driveFileId, forceOverwrite))) {
      const mp = this.buildMultipart({ name: this.toFilename(note.title), mimeType: 'text/markdown' }, note.rawMarkdown);
      const patchRes = await this.driveFetch(
        token,
        `${DRIVE_UPLOAD}/files/${note.driveFileId}?uploadType=multipart&fields=id,md5Checksum,modifiedTime`,
        {
          method: 'PATCH',
          headers: { 'Content-Type': mp.contentType },
          body: mp.body,
        }
      );
      const patched = (await patchRes.json()) as { id?: string; md5Checksum?: string; modifiedTime?: string };
      const savedAt = patched.modifiedTime ? Date.parse(patched.modifiedTime) : undefined;
      return { id: patched.id || note.driveFileId, md5Checksum: patched.md5Checksum ?? null, savedAt };
    }

    const properties: Record<string, string> = {
      samlist_app: 'true',
      samlist_note_id: note.id,
    };
    if (note.collectionId) properties['samlist_collection_id'] = note.collectionId;

    const resolvedParent = parentFolderId || (await this.getOrCreateSamlistRootFolder(token));
    const metadata: Record<string, unknown> = {
      name: this.toFilename(note.title),
      mimeType: 'text/markdown',
      parents: [resolvedParent],
      properties,
    };

    const mp = this.buildMultipart(metadata, note.rawMarkdown);
    const res = await this.driveFetch(token, `${DRIVE_UPLOAD}/files?uploadType=multipart&fields=id,md5Checksum`, {
      method: 'POST',
      headers: { 'Content-Type': mp.contentType },
      body: mp.body,
    });
    const created = (await res.json()) as { id: string; md5Checksum?: string };
    return { id: created.id, md5Checksum: created.md5Checksum ?? null };
  }

  /**
   * Before saving over a file: true when it was deleted meanwhile (saving into the trash would lose the edit, so the
   * list is saved as a new file). Throws DriveConflictError when someone else changed it.
   */
  private async isGoneOrConflicting(token: string, note: Note, fileId: string, forceOverwrite: boolean): Promise<boolean> {
    try {
      const checkRes = await this.driveFetch(token, `${DRIVE_BASE}/files/${fileId}?fields=name,md5Checksum,modifiedTime,trashed`);
      const remote = (await checkRes.json()) as { name?: string; md5Checksum?: string; modifiedTime?: string; trashed?: boolean };
      if (remote.trashed) return true;
      if (!forceOverwrite && note.driveMd5Checksum && remote.md5Checksum && remote.md5Checksum !== note.driveMd5Checksum) {
        const contentRes = await this.driveFetch(token, `${DRIVE_BASE}/files/${fileId}?alt=media`);
        const remoteMd = await contentRes.text();
        if (remoteMd.trim() !== note.rawMarkdown.trim()) {
          throw new DriveConflictError(remoteMd, remote.md5Checksum, remote.name ? noteFileToTitle(remote.name) : note.title, Date.parse(remote.modifiedTime ?? '') || null);
        }
      }
      return false;
    } catch (err) {
      if (err instanceof Error && err.message.includes('HTTP 404')) return true;
      throw err; // unknown state: the edit stays queued rather than overwriting something unseen
    }
  }

  /** What an upload whose answer never came left in the cloud, if anything */
  async findStarted(
    token: string,
    id: string,
    started: StartedUpload,
    _known: ReadonlySet<string>
  ): Promise<{ id: string; md5Checksum: string | null } | null> {
    const key = started.hash === null ? 'samlist_collection_id' : 'samlist_note_id';
    const found = await this.listAllPages(
      token,
      `properties has { key='${key}' and value='${id}' } and 'me' in owners and trashed = false`
    );
    // Lists carry their collection's id too
    const file = found.find((f) => (f.mimeType === FOLDER_MIME) === (started.hash === null));
    return file ? { id: file.id, md5Checksum: file.md5Checksum ?? null } : null;
  }

  async saveCollection(token: string, collection: NoteCollection): Promise<string> {
    if (collection.driveFolderId) {
      await this.driveFetch(token, `${DRIVE_BASE}/files/${collection.driveFolderId}?fields=id`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json; charset=UTF-8' },
        body: JSON.stringify({
          name: collection.title.trim() || 'Untitled Collection',
          properties: { samlist_color: collection.color },
        }),
      });
      return collection.driveFolderId;
    }

    const rootFolderId = await this.getOrCreateSamlistRootFolder(token);
    const res = await this.driveFetch(token, `${DRIVE_BASE}/files?fields=id`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json; charset=UTF-8' },
      body: JSON.stringify({
        name: collection.title.trim() || 'Untitled Collection',
        mimeType: FOLDER_MIME,
        parents: [rootFolderId],
        properties: {
          samlist_collection: 'true',
          samlist_collection_id: collection.id,
          samlist_color: collection.color,
        },
      }),
    });
    const created = (await res.json()) as { id: string };
    return created.id;
  }

  async shareItem(
    token: string,
    fileOrFolderId: string,
    email: string,
    role: 'writer' | 'reader' = 'writer'
  ): Promise<void> {
    const clean = email.trim().toLowerCase();
    if (!clean || clean.endsWith('@example.com') || clean.endsWith('@example.org')) return;
    await this.driveFetch(token, `${DRIVE_BASE}/files/${fileOrFolderId}/permissions?sendNotificationEmail=true`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json; charset=UTF-8' },
      body: JSON.stringify({ type: 'user', role: role === 'reader' ? 'reader' : 'writer', emailAddress: clean }),
    });
  }

  async revokeShare(token: string, fileOrFolderId: string, email: string): Promise<void> {
    const listRes = await this.driveFetch(
      token,
      `${DRIVE_BASE}/files/${fileOrFolderId}/permissions?fields=permissions(id,emailAddress,role)`
    );
    const perms = ((await listRes.json()) as { permissions?: DrivePermissionDto[] }).permissions ?? [];
    const target = perms.find(
      (p) => p.emailAddress?.toLowerCase() === email.trim().toLowerCase() && p.role !== 'owner'
    );
    if (!target?.id) return;
    await this.driveFetch(token, `${DRIVE_BASE}/files/${fileOrFolderId}/permissions/${target.id}`, {
      method: 'DELETE',
    });
  }

  async trashItem(token: string, fileOrFolderId: string): Promise<void> {
    let deleted: TwinInfo | null = null;
    try {
      const res = await this.driveFetch(token, `${DRIVE_BASE}/files/${fileOrFolderId}?fields=${TWIN_FIELDS}`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json; charset=UTF-8' },
        body: JSON.stringify({ trashed: true }),
      });
      deleted = (await res.json()) as TwinInfo;
    } catch (err) {
      const msg = err instanceof Error ? err.message : '';
      // Already gone, or not ours to delete; but Google also says 403 for "too many requests", which is worth a retry
      if (msg.includes('HTTP 404') || (msg.includes('HTTP 403') && !isTemporaryCloudError(err))) return;
      throw err;
    }
    await this.trashTwins(token, deleted).catch(() => undefined);
  }

  /**
   * Versions up to 1.11.0 could upload a new list twice, seconds apart. Only the newest of the two is shown, so the
   * other goes along when the list is deleted, or it would show up in its place.
   */
  private async trashTwins(token: string, deleted: TwinInfo): Promise<void> {
    const noteId = deleted.properties?.['samlist_note_id'];
    if (!noteId || deleted.mimeType === FOLDER_MIME) return;
    const q = encodeURIComponent(
      `properties has { key='samlist_note_id' and value='${noteId}' } and 'me' in owners and trashed = false`
    );
    const res = await this.driveFetch(token, `${DRIVE_BASE}/files?q=${q}&spaces=drive&fields=files(${TWIN_FIELDS})`);
    for (const twin of ((await res.json()) as { files?: TwinInfo[] }).files ?? []) {
      const apart = Math.abs(Date.parse(twin.createdTime ?? '') - Date.parse(deleted.createdTime ?? ''));
      if (twin.id === deleted.id || twin.mimeType === FOLDER_MIME || !(apart <= TWIN_MS)) continue; // else a copy made in Drive
      await this.driveFetch(token, `${DRIVE_BASE}/files/${twin.id}`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json; charset=UTF-8' },
        body: JSON.stringify({ trashed: true }),
      });
    }
  }

  /** True: the same file is back. */
  async untrashItem(token: string, fileOrFolderId: string): Promise<boolean> {
    await this.driveFetch(token, `${DRIVE_BASE}/files/${fileOrFolderId}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json; charset=UTF-8' },
      body: JSON.stringify({ trashed: false }),
    });
    return true;
  }

  async moveNoteParent(
    token: string,
    driveFileId: string,
    targetFolderId: string | null,
    previousFolderId: string | null,
    targetCollectionId: string | null = null
  ): Promise<void> {
    const rootFolderId = await this.getOrCreateSamlistRootFolder(token);
    const addParent = targetFolderId || rootFolderId;

    // Must be known: Drive refuses a second parent, so the move has to name the one it leaves
    const metaRes = await this.driveFetch(token, `${DRIVE_BASE}/files/${driveFileId}?fields=parents`);
    const meta = (await metaRes.json()) as { parents?: string[] };
    const currentParents = meta.parents ?? (previousFolderId ? [previousFolderId] : []);

    const toRemove = currentParents.filter((p) => p !== addParent);
    const params = new URLSearchParams({ fields: 'id,parents' });
    if (!currentParents.includes(addParent)) {
      params.set('addParents', addParent);
    }
    if (toRemove.length > 0) {
      params.set('removeParents', toRemove.join(','));
    }

    await this.driveFetch(token, `${DRIVE_BASE}/files/${driveFileId}?${params.toString()}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json; charset=UTF-8' },
      body: JSON.stringify({
        properties: {
          samlist_collection_id: targetCollectionId ?? null,
        },
      }),
    });
  }

  private async listAllPages(token: string, query: string): Promise<DriveFileDto[]> {
    const all: DriveFileDto[] = [];
    let pageToken: string | undefined;
    do {
      const params = new URLSearchParams({
        q: query,
        spaces: 'drive',
        pageSize: '100',
        fields: `nextPageToken,files(${FILE_FIELDS})`,
      });
      if (pageToken) params.set('pageToken', pageToken);
      const res = await this.driveFetch(token, `${DRIVE_BASE}/files?${params.toString()}`);
      const data = (await res.json()) as { files?: DriveFileDto[]; nextPageToken?: string };
      if (data.files) all.push(...data.files);
      pageToken = data.nextPageToken;
    } while (pageToken);
    return all;
  }

  /**
   * App-private JSON files in the Samlist root folder (e.g. synced share-link records).
   * Tagged with `samlist_sidecar` (never `samlist_app`), so they are never listed as notes.
   */
  private async findSidecarFileId(token: string, name: string): Promise<string | null> {
    const q = encodeURIComponent(
      `name = '${name}' and properties has { key='samlist_sidecar' and value='true' } and 'me' in owners and trashed = false`
    );
    const res = await this.driveFetch(token, `${DRIVE_BASE}/files?q=${q}&spaces=drive&pageSize=1&fields=files(id)`);
    return ((await res.json()) as { files?: { id: string }[] }).files?.[0]?.id ?? null;
  }

  async readSidecarFile(token: string, name: string): Promise<string | null> {
    const id = await this.findSidecarFileId(token, name);
    if (!id) return null;
    const res = await this.driveFetch(token, `${DRIVE_BASE}/files/${id}?alt=media`);
    return res.text();
  }

  async writeSidecarFile(token: string, name: string, content: string): Promise<void> {
    const id = await this.findSidecarFileId(token, name);
    if (id) {
      await this.driveFetch(token, `${DRIVE_UPLOAD}/files/${id}?uploadType=media`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json; charset=UTF-8' },
        body: content,
      });
      return;
    }
    const rootFolderId = await this.getOrCreateSamlistRootFolder(token);
    const mp = this.buildMultipart(
      { name, mimeType: 'application/json', parents: [rootFolderId], properties: { samlist_sidecar: 'true' } },
      content
    );
    await this.driveFetch(token, `${DRIVE_UPLOAD}/files?uploadType=multipart&fields=id`, {
      method: 'POST',
      headers: { 'Content-Type': mp.contentType },
      body: mp.body,
    });
  }

  private async driveFetch(token: string, url: string, init?: RequestInit): Promise<Response> {
    const res = await fetch(url, {
      ...init,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(init?.headers ?? {}),
      },
    });
    if (res.status === 401) {
      throw new DriveAuthExpiredError();
    }
    if (!res.ok) {
      const txt = await res.text().catch(() => '');
      throw new Error(`Google Drive HTTP ${res.status}: ${txt.slice(0, 500)}`);
    }
    return res;
  }

  private extractShareInfo(
    dto: DriveFileDto,
    currentUserEmail?: string
  ): { shareDirection: ShareDirection; ownerName: string | null; sharedWith: string[] } {
    const owner = dto.owners?.[0];
    const ownerName = dto.ownedByMe ? 'You' : owner?.displayName || owner?.emailAddress || null;
    const me = currentUserEmail?.trim().toLowerCase();
    const ownerEmail = owner?.emailAddress?.trim().toLowerCase();

    const others = (dto.permissions ?? [])
      .filter((p) => p.type === 'user' && p.emailAddress)
      .map((p) => p.emailAddress!.trim().toLowerCase())
      .filter((e) => e !== me && e !== ownerEmail);

    const uniqueOthers = Array.from(new Set(others));
    const shareDirection: ShareDirection = !dto.ownedByMe
      ? 'shared_with_me'
      : uniqueOthers.length > 0 || dto.shared
        ? 'shared_by_me'
        : 'personal';

    const sharedWith =
      shareDirection === 'shared_with_me'
        ? Array.from(new Set([ownerEmail, ...uniqueOthers].filter(Boolean) as string[]))
        : uniqueOthers;

    return { shareDirection, ownerName, sharedWith };
  }

  private toFilename(title: string): string {
    return `${title.trim() || 'Untitled Note'}.md`; // Drive allows any character in a name
  }

  private buildMultipart(metadata: Record<string, unknown>, markdown: string): { body: string; contentType: string } {
    const boundary = `samlist_${Date.now()}_${Math.random().toString(36).slice(2)}`;
    const body =
      `--${boundary}\r\n` +
      `Content-Type: application/json; charset=UTF-8\r\n\r\n` +
      `${JSON.stringify(metadata)}\r\n` +
      `--${boundary}\r\n` +
      `Content-Type: text/markdown; charset=UTF-8\r\n\r\n` +
      `${markdown}\r\n` +
      `--${boundary}--`;
    return { body, contentType: `multipart/related; boundary=${boundary}` };
  }
}
