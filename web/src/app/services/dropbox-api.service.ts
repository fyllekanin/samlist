import { StartedUpload, dropboxContentHash } from '../utils/content-hash.util';
import { Injectable } from '@angular/core';
import { DriveUser, Note, NoteCollection, NoteColor, ShareDirection } from '../models/samlist.models';
import { fileNameToTitle, titleToFileName } from '../utils/cloud-file-name.util';
import { parseMarkdown } from '../utils/markdown.util';
import { DriveAuthExpiredError, DriveConflictError } from './drive-api.service';

const DBX_API = 'https://api.dropboxapi.com/2';
const DBX_CONTENT = 'https://content.dropboxapi.com/2';
const ROOT_PATH = '/Samlist';

/** Dropbox-API-Arg must be plain ASCII (HTTP header): "ö" or an emoji in a name goes as \uXXXX */
function apiArg(arg: Record<string, unknown>): string {
  return JSON.stringify(arg).replace(/[^\x20-\x7e]/g, (c) => `\\u${c.charCodeAt(0).toString(16).padStart(4, '0')}`);
}

interface DbxEntry {
  '.tag': 'file' | 'folder' | 'deleted';
  id: string;
  name: string;
  path_lower?: string;
  path_display?: string;
  server_modified?: string;
  content_hash?: string;
  rev?: string;
  sharing_info?: {
    read_only?: boolean;
    parent_shared_folder_id?: string;
    shared_folder_id?: string;
  };
}

/**
 * Dropbox API v2 cloud storage client matching Samlist's DriveApiService contract.
 * Stores notes as plain `.md` files inside `/Samlist` (and Collections as subfolders inside `/Samlist`).
 */
class DropboxHttpError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

@Injectable({ providedIn: 'root' })
export class DropboxApiService {
  private pathById = new Map<string, string>();

  clearRootFolderCache(): void {
    this.pathById.clear();
  }

  revokeAccessToken(token: string): void {
    void fetch(`${DBX_API}/auth/token/revoke`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}` },
    }).catch(() => {});
  }

  async fetchUser(token: string): Promise<DriveUser | null> {
    const res = await this.dbxFetch(token, `${DBX_API}/users/get_current_account`, {
      method: 'POST',
    });
    if (!res.ok) return null;
    const data = (await res.json()) as { name?: { display_name?: string }; email?: string };
    return {
      displayName: data.name?.display_name ?? 'Dropbox User',
      emailAddress: data.email ?? '',
    };
  }

  private async ensureRootFolder(token: string): Promise<void> {
    const res = await this.dbxFetch(token, `${DBX_API}/files/create_folder_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: ROOT_PATH, autorename: false }),
    });
    // 409 path/conflict/folder means /Samlist already exists — completely expected
    if (!res.ok && res.status !== 409) {
      throw new Error(`Dropbox folder init failed (HTTP ${res.status})`);
    }
  }

  /** `known`: file id -> what this device has in it; a file that still is exactly that isn't downloaded again */
  async fetchAllData(
    token: string,
    _currentUserEmail?: string,
    known: ReadonlyMap<string, string> = new Map()
  ): Promise<{ collections: NoteCollection[]; notes: Note[]; unreadableFileIds: string[] }> {
    await this.ensureRootFolder(token);
    const entries = await this.listFolderRecursive(token, ROOT_PATH);
    this.pathById.clear();

    const collections: NoteCollection[] = [];
    const folderPathToColId = new Map<string, string>();
    const mdFiles: DbxEntry[] = [];

    for (const entry of entries) {
      const lower = entry.path_lower ?? '';
      if (entry.id && entry.path_display) {
        this.pathById.set(entry.id, entry.path_display);
      }
      if (entry['.tag'] === 'folder' && lower && lower !== ROOT_PATH.toLowerCase()) {
        // Only direct children of /Samlist are Collections
        const rel = lower.slice(ROOT_PATH.length + 1);
        if (!rel.includes('/')) {
          const isShared = Boolean(entry.sharing_info?.shared_folder_id || entry.sharing_info?.parent_shared_folder_id);
          const colId = `dbx-col-${entry.id.replace(/^id:/, '')}`;
          folderPathToColId.set(lower, colId);
          collections.push({
            id: colId,
            title: fileNameToTitle(entry.name),
            color: 'default' as NoteColor,
            isPinned: false,
            canEdit: entry.sharing_info?.read_only !== true,
            shareDirection: isShared ? 'shared_by_me' : 'personal',
            ownerName: 'You',
            sharedWith: [],
            driveFolderId: entry.id,
            updatedAt: Date.now(),
          });
        }
      } else if (entry['.tag'] === 'file' && entry.name.toLowerCase().endsWith('.md')) {
        mdFiles.push(entry);
      }
    }

    const notes: Note[] = [];
    const unreadableFileIds: string[] = [];
    const batchSize = 5;
    for (let i = 0; i < mdFiles.length; i += batchSize) {
      const batch = mdFiles.slice(i, i + batchSize);
      const loaded = await Promise.allSettled(
        batch.map(async (entry): Promise<Note> => {
          const mine = known.get(entry.id);
          const unchanged = mine !== undefined && entry.content_hash === (await dropboxContentHash(mine));
          const raw = unchanged ? mine : await this.downloadFile(token, entry.id);
          const parsed = parseMarkdown(raw);
          const lower = entry.path_lower ?? '';
          const parentDir = lower.substring(0, lower.lastIndexOf('/'));
          const collectionId = folderPathToColId.get(parentDir) ?? null;
          const isShared = Boolean(entry.sharing_info?.shared_folder_id || entry.sharing_info?.parent_shared_folder_id);
          return {
            id: `dbx-${entry.id.replace(/^id:/, '')}`,
            title: fileNameToTitle(entry.name.replace(/\.md$/i, '')),
            type: parsed.type,
            color: parsed.color,
            category: parsed.category,
            collectionId,
            rawMarkdown: raw,
            parsed,
            isPinned: Boolean(parsed.isPinned),
            canEdit: entry.sharing_info?.read_only !== true,
            shareDirection: (isShared ? 'shared_by_me' : 'personal') as ShareDirection,
            ownerName: 'You',
            sharedWith: [],
            driveFileId: entry.id,
            driveMd5Checksum: entry.content_hash ?? null,
            updatedAt: entry.server_modified ? Date.parse(entry.server_modified) : Date.now(),
          };
        })
      );
      loaded.forEach((res, j) => {
        if (res.status === 'fulfilled') notes.push(res.value);
        else if (res.reason instanceof DriveAuthExpiredError) throw res.reason;
        else unreadableFileIds.push(batch[j].id);
      });
    }

    return { collections, notes, unreadableFileIds };
  }

  /** For a file or folder this device doesn't have in its lists: is it really gone? */
  async isStillThere(token: string, fileId: string): Promise<boolean> {
    try {
      return (await this.getMetadata(token, fileId)) !== null;
    } catch (err) {
      if (err instanceof DriveAuthExpiredError) throw err;
      return true; // can't tell: don't take it for deleted
    }
  }

  async fetchSingleNote(
    token: string,
    fileId: string,
    existing: Note,
    _currentUserEmail?: string
  ): Promise<Note | null> {
    const meta = await this.getMetadata(token, fileId);
    if (!meta || meta['.tag'] !== 'file') return null;
    if (meta.path_display) this.pathById.set(meta.id, meta.path_display);
    const raw = await this.downloadFile(token, meta.id);
    const parsed = parseMarkdown(raw, existing.type);
    return {
      ...existing,
      title: fileNameToTitle(meta.name.replace(/\.md$/i, '')) || existing.title,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      rawMarkdown: raw,
      parsed,
      isPinned: parsed.isPinned !== undefined ? parsed.isPinned : existing.isPinned,
      canEdit: meta.sharing_info?.read_only !== true,
      driveMd5Checksum: meta.content_hash ?? existing.driveMd5Checksum ?? null,
      updatedAt: meta.server_modified ? Date.parse(meta.server_modified) : Date.now(),
    };
  }

  /** `parentFolderId`: the collection's folder, `null` for none, `undefined` to leave an existing file where it is. */
  async saveNote(
    token: string,
    note: Note,
    parentFolderId?: string | null,
    forceOverwrite = false
  ): Promise<{ id: string; md5Checksum: string | null; savedAt?: number }> {
    await this.ensureRootFolder(token);
    const fileName = `${titleToFileName(note.title || 'Untitled Note')}.md`;

    if (note.driveFileId) {
      const existingMeta = await this.getMetadata(token, note.driveFileId);
      if (existingMeta?.path_display && existingMeta['.tag'] === 'file') {
        if (
          !forceOverwrite &&
          note.driveMd5Checksum &&
          existingMeta.content_hash &&
          existingMeta.content_hash !== note.driveMd5Checksum
        ) {
          const remoteMd = await this.downloadFile(token, existingMeta.id);
          if (remoteMd.trim() !== note.rawMarkdown.trim()) {
            throw new DriveConflictError(remoteMd, existingMeta.content_hash, fileNameToTitle((existingMeta.name ?? '').replace(/\.md$/i, '')) || note.title);
          }
        }
        const currentPath = existingMeta.path_display;
        const currentDir = currentPath.slice(0, currentPath.lastIndexOf('/'));
        const desiredPath = `${currentDir}/${fileName}`;
        // "Name (1).md" is what Dropbox called a second list named "Name": leave it while "Name.md" is taken
        const isNumbered = currentPath.replace(/ \(\d+\)\.md$/i, '.md').toLowerCase() === desiredPath.toLowerCase();
        const renamed = await this.renamePath(token, currentPath, desiredPath, !isNumbered);
        // By id, not path: the list may have been moved meanwhile (here or on another device), and writing to the old
        // path would leave a second file there. And only over the version checked above: another device can save at the
        // same moment, and its edits must not be replaced unseen
        const rev = forceOverwrite ? undefined : (renamed?.rev ?? existingMeta.rev);
        const mode = rev ? { '.tag': 'update', update: rev } : 'overwrite';
        const uploaded = await this.uploadFile(token, existingMeta.id, note.rawMarkdown, mode).catch((err: unknown) => {
          if (!(err instanceof DropboxHttpError) || err.status !== 409) throw err;
          if (err.message.includes('not_found')) return null; // deleted just now: save it as new
          if (err.message.includes('conflict')) return 'changed' as const;
          throw err;
        });
        if (uploaded === 'changed') return this.saveNote(token, note, parentFolderId, forceOverwrite); // compare again
        if (uploaded) {
          if (uploaded.path_display) this.pathById.set(uploaded.id, uploaded.path_display);
          const savedAt = uploaded.server_modified ? Date.parse(uploaded.server_modified) : undefined;
          return { id: uploaded.id, md5Checksum: uploaded.content_hash ?? null, savedAt };
        }
      }
    }

    // A new list never replaces a file that already has its name: Dropbox then picks "Name (1).md"
    const newPath = `${await this.folderPath(token, parentFolderId)}/${fileName}`;
    const uploaded = await this.uploadFile(token, newPath, note.rawMarkdown, 'add');
    if (uploaded.path_display) this.pathById.set(uploaded.id, uploaded.path_display);
    return { id: uploaded.id, md5Checksum: uploaded.content_hash ?? null };
  }

  /** Where a collection's folder is right now (it may have been renamed on another device); /Samlist when there is none */
  private async folderPath(token: string, folderId: string | null | undefined): Promise<string> {
    if (!folderId) return ROOT_PATH;
    return (await this.getMetadata(token, folderId))?.path_display ?? ROOT_PATH;
  }

  /**
   * What an upload whose answer never came left in the cloud, if anything. Dropbox files carry no id of ours: it has the
   * name (maybe numbered) and content that were sent, and no list here has it (`known`).
   */
  async findStarted(
    token: string,
    _id: string,
    started: StartedUpload,
    known: ReadonlySet<string>
  ): Promise<{ id: string; md5Checksum: string | null } | null> {
    await this.ensureRootFolder(token);
    const isFolder = started.hash === null;
    const sent = titleToFileName(started.title || (isFolder ? 'Collection' : 'Untitled Note')).toLowerCase();
    const found = (await this.listFolderRecursive(token, ROOT_PATH)).find((e) => {
      if (known.has(e.id) || (e['.tag'] === 'folder') !== isFolder) return false;
      const name = e.name.toLowerCase().replace(/\.md$/, '');
      if (name !== sent && name.replace(/ \(\d+\)$/, '') !== sent) return false;
      return isFolder ? e.path_lower === `${ROOT_PATH.toLowerCase()}/${e.name.toLowerCase()}` : e.content_hash === started.hash;
    });
    if (!found) return null;
    if (found.path_display) this.pathById.set(found.id, found.path_display);
    return { id: found.id, md5Checksum: found.content_hash ?? null };
  }

  async saveCollection(token: string, collection: NoteCollection): Promise<string> {
    await this.ensureRootFolder(token);
    const desiredPath = `${ROOT_PATH}/${titleToFileName(collection.title || 'Collection')}`;
    if (collection.driveFolderId) {
      const existing = await this.getMetadata(token, collection.driveFolderId);
      if (existing?.path_display) {
        const moved = await this.renamePath(token, existing.path_display, desiredPath);
        if (moved?.path_display) this.pathById.set(moved.id, moved.path_display);
        return moved?.id ?? collection.driveFolderId;
      }
      return collection.driveFolderId;
    }
    const res = await this.dbxFetch(token, `${DBX_API}/files/create_folder_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: desiredPath, autorename: true }),
    });
    if (!res.ok) throw new Error(`Dropbox folder creation failed (HTTP ${res.status})`);
    const data = (await res.json()) as { metadata: DbxEntry };
    if (data.metadata.path_display) this.pathById.set(data.metadata.id, data.metadata.path_display);
    return data.metadata.id;
  }

  async moveNoteParent(
    token: string,
    fileId: string,
    targetFolderId: string | null,
    _previousFolderId?: string | null,
    _targetCollectionId?: string | null
  ): Promise<void> {
    const targetDir = await this.folderPath(token, targetFolderId);
    let moved: DbxEntry | null = null;
    // Again when it was refused: the list may just have got its new name (a save that is under way), so its path is another
    for (let attempt = 0; !moved && attempt < 3; attempt++) {
      const meta = await this.getMetadata(token, fileId);
      if (!meta?.path_display) return;
      const toPath = `${targetDir}/${meta.name}`;
      if (meta.path_lower === toPath.toLowerCase()) return;
      moved = await this.movePath(token, meta.path_display, toPath);
    }
    // Callers must know: deleting a collection moves its lists out first, then deletes the folder
    if (!moved) throw new Error('Dropbox could not move the list');
    if (moved.path_display) this.pathById.set(moved.id, moved.path_display);
  }

  async shareItem(
    token: string,
    fileOrFolderId: string,
    email: string,
    role: 'writer' | 'reader' = 'writer'
  ): Promise<void> {
    const meta = await this.getMetadata(token, fileOrFolderId);
    if (!meta) throw new Error('Item not found on Dropbox.');
    const accessLevel = role === 'reader' ? 'viewer' : 'editor';

    if (meta['.tag'] === 'folder') {
      let sharedFolderId = meta.sharing_info?.shared_folder_id;
      if (!sharedFolderId) {
        const shareRes = await this.dbxFetch(token, `${DBX_API}/sharing/share_folder`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ path: meta.path_display }),
        });
        if (!shareRes.ok) throw new Error(`Dropbox share folder failed (HTTP ${shareRes.status})`);
        const shareData = (await shareRes.json()) as { shared_folder_id?: string };
        sharedFolderId = shareData.shared_folder_id;
      }
      if (!sharedFolderId) throw new Error('Dropbox folder sharing is still initializing — try again in a moment.');
      const addRes = await this.dbxFetch(token, `${DBX_API}/sharing/add_folder_member`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          shared_folder_id: sharedFolderId,
          members: [{ member: { '.tag': 'email', email }, access_level: { '.tag': accessLevel } }],
        }),
      });
      if (!addRes.ok) throw new Error(`Dropbox add member failed (HTTP ${addRes.status})`);
    } else {
      const addRes = await this.dbxFetch(token, `${DBX_API}/sharing/add_file_member`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          file: fileOrFolderId,
          members: [{ '.tag': 'email', email }],
          access_level: { '.tag': accessLevel },
        }),
      });
      if (!addRes.ok) throw new Error(`Dropbox share file failed (HTTP ${addRes.status})`);
    }
  }

  async revokeShare(token: string, fileOrFolderId: string, email: string): Promise<void> {
    const meta = await this.getMetadata(token, fileOrFolderId);
    if (!meta) return;
    if (meta['.tag'] === 'folder' && meta.sharing_info?.shared_folder_id) {
      await this.dbxFetch(token, `${DBX_API}/sharing/remove_folder_member`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          shared_folder_id: meta.sharing_info.shared_folder_id,
          member: { '.tag': 'email', email },
          leave_a_copy: false,
        }),
      });
    } else {
      await this.dbxFetch(token, `${DBX_API}/sharing/remove_file_member_2`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          file: fileOrFolderId,
          member: { '.tag': 'email', email },
        }),
      });
    }
  }

  async trashItem(token: string, fileOrFolderId: string): Promise<void> {
    // Always its current path: a remembered one may belong to another file by now
    const path = (await this.getMetadata(token, fileOrFolderId))?.path_display;
    if (!path) return;
    const res = await this.dbxFetch(token, `${DBX_API}/files/delete_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path }),
    });
    if (!res.ok && !(await this.isNotFound(res))) throw new Error(`Dropbox delete failed (HTTP ${res.status})`);
    this.pathById.delete(fileOrFolderId);
  }

  /** False: a deleted file doesn't come back by itself, the list has to be uploaded again as a new file. */
  async untrashItem(_token: string, _fileOrFolderId: string): Promise<boolean> {
    return false;
  }

  /** App-private JSON file in /Samlist (not `.md`, so never listed as a note). */
  async readSidecarFile(token: string, name: string): Promise<string | null> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/download`, {
      method: 'POST',
      headers: { 'Dropbox-API-Arg': apiArg({ path: `${ROOT_PATH}/${name}` }) },
    });
    if (res.status === 409) return null; // path/not_found
    if (!res.ok) throw new Error(`Dropbox download failed (HTTP ${res.status})`);
    return res.text();
  }

  async writeSidecarFile(token: string, name: string, content: string): Promise<void> {
    await this.ensureRootFolder(token);
    await this.uploadFile(token, `${ROOT_PATH}/${name}`, content);
  }

  private async listFolderRecursive(token: string, path: string): Promise<DbxEntry[]> {
    const all: DbxEntry[] = [];
    let res = await this.dbxFetch(token, `${DBX_API}/files/list_folder`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path, recursive: true, include_deleted: false }),
    });
    // An incomplete listing would look like deleted lists
    if (!res.ok) throw new Error(`Dropbox listing failed (HTTP ${res.status})`);
    let data = (await res.json()) as { entries: DbxEntry[]; cursor: string; has_more: boolean };
    all.push(...(data.entries ?? []));
    while (data.has_more && data.cursor) {
      res = await this.dbxFetch(token, `${DBX_API}/files/list_folder/continue`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ cursor: data.cursor }),
      });
      if (!res.ok) throw new Error(`Dropbox listing failed (HTTP ${res.status})`);
      data = (await res.json()) as { entries: DbxEntry[]; cursor: string; has_more: boolean };
      all.push(...(data.entries ?? []));
    }
    return all;
  }

  /** The entry, or null when it doesn't exist. Other failures throw: they say nothing about the file. */
  private async getMetadata(token: string, pathOrId: string): Promise<DbxEntry | null> {
    const res = await this.dbxFetch(token, `${DBX_API}/files/get_metadata`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: pathOrId }),
    });
    if (!res.ok) {
      if (await this.isNotFound(res)) return null;
      throw new Error(`Dropbox lookup failed (HTTP ${res.status})`);
    }
    return (await res.json()) as DbxEntry;
  }

  /** Dropbox answers "no such file" with 409 and a `…/not_found/…` summary */
  private async isNotFound(res: Response): Promise<boolean> {
    return res.status === 409 && (await res.text().catch(() => '')).includes('not_found');
  }

  private async downloadFile(token: string, pathOrId: string): Promise<string> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/download`, {
      method: 'POST',
      headers: { 'Dropbox-API-Arg': apiArg({ path: pathOrId }) },
    });
    if (!res.ok) throw new Error(`Dropbox download failed (HTTP ${res.status})`);
    return res.text();
  }

  private async uploadFile(
    token: string,
    path: string,
    content: string,
    mode: 'add' | 'overwrite' | { '.tag': string; update: string } = 'overwrite'
  ): Promise<DbxEntry> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/upload`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/octet-stream',
        'Dropbox-API-Arg': apiArg({ path, mode, autorename: mode === 'add', mute: false }),
      },
      body: content,
    });
    if (!res.ok) {
      const reason = (await res.text().catch(() => '')).slice(0, 200);
      throw new DropboxHttpError(res.status, `Dropbox upload failed (HTTP ${res.status}) ${reason}`);
    }
    return (await res.json()) as DbxEntry;
  }

  /** Moves or renames unless it already has that name; null when nothing moved (see movePath). */
  private async renamePath(token: string, fromPath: string, toPath: string, autorename = true): Promise<DbxEntry | null> {
    if (fromPath.toLowerCase() !== toPath.toLowerCase()) return this.movePath(token, fromPath, toPath, autorename);
    const nameOf = (path: string) => path.slice(path.lastIndexOf('/') + 1);
    if (nameOf(fromPath) === nameOf(toPath)) return null;
    // Only upper/lower case differs, which Dropbox can't do in one move: go by "Name (1)"
    const between = await this.movePath(token, fromPath, toPath.replace(/(\.md)?$/i, ' (1)$1'));
    if (!between?.path_display) return null;
    const moved = await this.movePath(token, between.path_display, toPath, false);
    if (!moved) throw new Error('Dropbox could not rename the list'); // the save is retried, and finishes the rename
    return moved;
  }

  /** The moved entry, or null when Dropbox refuses the move (409: name taken, source gone). Other failures throw. */
  private async movePath(token: string, fromPath: string, toPath: string, autorename = true): Promise<DbxEntry | null> {
    const res = await this.dbxFetch(token, `${DBX_API}/files/move_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ from_path: fromPath, to_path: toPath, autorename }),
    });
    if (res.status === 409) return null;
    if (!res.ok) throw new Error(`Dropbox move failed (HTTP ${res.status})`);
    const data = (await res.json()) as { metadata: DbxEntry };
    return data.metadata;
  }

  private async dbxFetch(token: string, url: string, init?: RequestInit): Promise<Response> {
    const headers = new Headers(init?.headers ?? {});
    headers.set('Authorization', `Bearer ${token}`);
    const res = await fetch(url, { ...init, headers });
    if (res.status === 401) {
      throw new DriveAuthExpiredError();
    }
    return res;
  }
}
