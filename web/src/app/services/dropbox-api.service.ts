import { Injectable } from '@angular/core';
import { DriveUser, Note, NoteCollection, NoteColor, ShareDirection } from '../models/samlist.models';
import { parseMarkdown } from '../utils/markdown.util';
import { DriveAuthExpiredError, DriveConflictError } from './drive-api.service';

const DBX_API = 'https://api.dropboxapi.com/2';
const DBX_CONTENT = 'https://content.dropboxapi.com/2';
const ROOT_PATH = '/Samlist';

interface DbxEntry {
  '.tag': 'file' | 'folder' | 'deleted';
  id: string;
  name: string;
  path_lower?: string;
  path_display?: string;
  server_modified?: string;
  content_hash?: string;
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

  async fetchAllData(
    token: string,
    _currentUserEmail?: string
  ): Promise<{ collections: NoteCollection[]; notes: Note[] }> {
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
            title: entry.name,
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
    const batchSize = 5;
    for (let i = 0; i < mdFiles.length; i += batchSize) {
      const batch = mdFiles.slice(i, i + batchSize);
      const loaded = await Promise.all(
        batch.map(async (entry): Promise<Note> => {
          const raw = await this.downloadFile(token, entry.path_lower || entry.id);
          const parsed = parseMarkdown(raw);
          const lower = entry.path_lower ?? '';
          const parentDir = lower.substring(0, lower.lastIndexOf('/'));
          const collectionId = folderPathToColId.get(parentDir) ?? null;
          const isShared = Boolean(entry.sharing_info?.shared_folder_id || entry.sharing_info?.parent_shared_folder_id);
          return {
            id: `dbx-${entry.id.replace(/^id:/, '')}`,
            title: entry.name.replace(/\.md$/i, ''),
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
      notes.push(...loaded);
    }

    return { collections, notes };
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
      title: meta.name.replace(/\.md$/i, '') || existing.title,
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

  async saveNote(
    token: string,
    note: Note,
    parentFolderId?: string | null,
    forceOverwrite = false
  ): Promise<{ id: string; md5Checksum: string | null }> {
    await this.ensureRootFolder(token);
    const fileName = `${this.sanitizeName(note.title || 'Untitled Note')}.md`;
    const parentPath = (parentFolderId && this.pathById.get(parentFolderId)) || ROOT_PATH;
    const desiredPath = `${parentPath}/${fileName}`;

    if (note.driveFileId) {
      const existingMeta = await this.getMetadata(token, note.driveFileId);
      if (existingMeta && existingMeta['.tag'] === 'file') {
        if (
          !forceOverwrite &&
          note.driveMd5Checksum &&
          existingMeta.content_hash &&
          existingMeta.content_hash !== note.driveMd5Checksum
        ) {
          const remoteMd = await this.downloadFile(token, existingMeta.id);
          if (remoteMd.trim() !== note.rawMarkdown.trim()) {
            throw new DriveConflictError(remoteMd, existingMeta.content_hash);
          }
        }
        let targetPath = existingMeta.path_display || desiredPath;
        if (existingMeta.path_lower && existingMeta.path_lower !== desiredPath.toLowerCase()) {
          const moved = await this.movePath(token, existingMeta.path_display!, desiredPath);
          if (moved?.path_display) targetPath = moved.path_display;
        }
        const uploaded = await this.uploadFile(token, targetPath, note.rawMarkdown);
        if (uploaded.path_display) this.pathById.set(uploaded.id, uploaded.path_display);
        return { id: uploaded.id, md5Checksum: uploaded.content_hash ?? null };
      }
    }

    const uploaded = await this.uploadFile(token, desiredPath, note.rawMarkdown);
    if (uploaded.path_display) this.pathById.set(uploaded.id, uploaded.path_display);
    return { id: uploaded.id, md5Checksum: uploaded.content_hash ?? null };
  }

  async saveCollection(token: string, collection: NoteCollection): Promise<string> {
    await this.ensureRootFolder(token);
    const desiredPath = `${ROOT_PATH}/${this.sanitizeName(collection.title || 'Collection')}`;
    if (collection.driveFolderId) {
      const existing = await this.getMetadata(token, collection.driveFolderId);
      if (existing?.path_display && existing.path_lower !== desiredPath.toLowerCase()) {
        const moved = await this.movePath(token, existing.path_display, desiredPath);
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
    const meta = await this.getMetadata(token, fileId);
    if (!meta?.path_display) return;
    const targetDir = (targetFolderId && this.pathById.get(targetFolderId)) || ROOT_PATH;
    const toPath = `${targetDir}/${meta.name}`;
    if (meta.path_lower === toPath.toLowerCase()) return;
    const moved = await this.movePath(token, meta.path_display, toPath);
    if (moved?.path_display) this.pathById.set(moved.id, moved.path_display);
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
    const path = this.pathById.get(fileOrFolderId) || (await this.getMetadata(token, fileOrFolderId))?.path_display;
    if (!path) return;
    await this.dbxFetch(token, `${DBX_API}/files/delete_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path }),
    });
  }

  async untrashItem(_token: string, _fileOrFolderId: string): Promise<void> {
    // Dropbox deletes are restored by re-uploading the local copy on next save
  }

  /** App-private JSON file in /Samlist (not `.md`, so never listed as a note). */
  async readSidecarFile(token: string, name: string): Promise<string | null> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/download`, {
      method: 'POST',
      headers: { 'Dropbox-API-Arg': JSON.stringify({ path: `${ROOT_PATH}/${name}` }) },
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
    if (!res.ok) return all;
    let data = (await res.json()) as { entries: DbxEntry[]; cursor: string; has_more: boolean };
    all.push(...(data.entries ?? []));
    while (data.has_more && data.cursor) {
      res = await this.dbxFetch(token, `${DBX_API}/files/list_folder/continue`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ cursor: data.cursor }),
      });
      if (!res.ok) break;
      data = (await res.json()) as { entries: DbxEntry[]; cursor: string; has_more: boolean };
      all.push(...(data.entries ?? []));
    }
    return all;
  }

  private async getMetadata(token: string, pathOrId: string): Promise<DbxEntry | null> {
    const res = await this.dbxFetch(token, `${DBX_API}/files/get_metadata`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: pathOrId }),
    });
    if (!res.ok) return null;
    return (await res.json()) as DbxEntry;
  }

  private async downloadFile(token: string, pathOrId: string): Promise<string> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/download`, {
      method: 'POST',
      headers: { 'Dropbox-API-Arg': JSON.stringify({ path: pathOrId }) },
    });
    if (!res.ok) throw new Error(`Dropbox download failed (HTTP ${res.status})`);
    return res.text();
  }

  private async uploadFile(token: string, path: string, content: string): Promise<DbxEntry> {
    const res = await this.dbxFetch(token, `${DBX_CONTENT}/files/upload`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/octet-stream',
        'Dropbox-API-Arg': JSON.stringify({ path, mode: 'overwrite', autorename: false, mute: false }),
      },
      body: content,
    });
    if (!res.ok) throw new Error(`Dropbox upload failed (HTTP ${res.status})`);
    return (await res.json()) as DbxEntry;
  }

  private async movePath(token: string, fromPath: string, toPath: string): Promise<DbxEntry | null> {
    const res = await this.dbxFetch(token, `${DBX_API}/files/move_v2`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ from_path: fromPath, to_path: toPath, autorename: true }),
    });
    if (!res.ok) return null;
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

  private sanitizeName(name: string): string {
    return name.trim().replace(/[/\\:*?"<>|]/g, '-').slice(0, 80) || 'Untitled';
  }
}
