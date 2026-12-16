import { Injectable } from '@angular/core';
import { DriveUser, Note, NoteCollection, NoteColor, ShareDirection } from '../models/samlist.models';
import { parseMarkdown } from '../utils/markdown.util';
import { DriveAuthExpiredError, DriveConflictError } from './drive-api.service';

const GRAPH_BASE = 'https://graph.microsoft.com/v1.0';
const ROOT_FOLDER_NAME = 'Samlist';

interface GraphDriveItem {
  id: string;
  name: string;
  eTag?: string;
  cTag?: string;
  lastModifiedDateTime?: string;
  folder?: { childCount?: number };
  file?: { mimeType?: string; hashes?: { quickXorHash?: string; sha256Hash?: string } };
  parentReference?: { id?: string; driveId?: string; path?: string };
  remoteItem?: GraphDriveItem;
  shared?: { scope?: string; owner?: { user?: { displayName?: string; email?: string } } };
}

/**
 * Microsoft Graph (OneDrive) cloud storage client matching Samlist's DriveApiService contract.
 * Stores notes as plain `.md` files inside `/Samlist` (and Collections as subfolders inside `/Samlist`).
 */
@Injectable({ providedIn: 'root' })
export class OneDriveApiService {
  private cachedRootFolderId: string | null = null;

  clearRootFolderCache(): void {
    this.cachedRootFolderId = null;
  }

  revokeAccessToken(_token: string): void {
    // Microsoft Graph SPA tokens expire automatically; clearing local session disconnects cleanly
  }

  async fetchUser(token: string): Promise<DriveUser | null> {
    const res = await this.graphFetch(token, `${GRAPH_BASE}/me?$select=displayName,mail,userPrincipalName`);
    if (!res.ok) return null;
    const data = (await res.json()) as {
      displayName?: string;
      mail?: string;
      userPrincipalName?: string;
    };
    return {
      displayName: data.displayName ?? 'OneDrive User',
      emailAddress: data.mail || data.userPrincipalName || '',
    };
  }

  private async getOrCreateRootFolder(token: string): Promise<string> {
    if (this.cachedRootFolderId) return this.cachedRootFolderId;
    const check = await this.graphFetch(token, `${GRAPH_BASE}/me/drive/root:/${ROOT_FOLDER_NAME}`);
    if (check.ok) {
      const item = (await check.json()) as GraphDriveItem;
      this.cachedRootFolderId = item.id;
      return item.id;
    }
    const create = await this.graphFetch(token, `${GRAPH_BASE}/me/drive/root/children`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        name: ROOT_FOLDER_NAME,
        folder: {},
        '@microsoft.graph.conflictBehavior': 'rename',
      }),
    });
    if (!create.ok) throw new Error(`OneDrive folder creation failed (HTTP ${create.status})`);
    const created = (await create.json()) as GraphDriveItem;
    this.cachedRootFolderId = created.id;
    return created.id;
  }

  async fetchAllData(
    token: string,
    _currentUserEmail?: string
  ): Promise<{ collections: NoteCollection[]; notes: Note[] }> {
    const rootId = await this.getOrCreateRootFolder(token);
    const rootChildren = await this.listChildren(token, `/me/drive/items/${rootId}/children`);

    const collections: NoteCollection[] = [];
    const mdEntries: { item: GraphDriveItem; collectionId: string | null; driveId?: string }[] = [];

    for (const child of rootChildren) {
      if (child.folder) {
        const colId = `od-col-${child.id}`;
        const isShared = Boolean(child.shared);
        collections.push({
          id: colId,
          title: child.name,
          color: 'default' as NoteColor,
          isPinned: false,
          canEdit: true,
          shareDirection: isShared ? 'shared_by_me' : 'personal',
          ownerName: 'You',
          sharedWith: [],
          driveFolderId: child.id,
          updatedAt: child.lastModifiedDateTime ? Date.parse(child.lastModifiedDateTime) : Date.now(),
        });
        const subChildren = await this.listChildren(token, `/me/drive/items/${child.id}/children`);
        for (const sub of subChildren) {
          if (sub.file && sub.name.toLowerCase().endsWith('.md')) {
            mdEntries.push({ item: sub, collectionId: colId });
          }
        }
      } else if (child.file && child.name.toLowerCase().endsWith('.md')) {
        mdEntries.push({ item: child, collectionId: null });
      }
    }

    // Also discover `.md` files shared with the user on OneDrive
    const sharedRes = await this.graphFetch(token, `${GRAPH_BASE}/me/drive/sharedWithMe`);
    if (sharedRes.ok) {
      const sharedData = (await sharedRes.json()) as { value?: GraphDriveItem[] };
      for (const entry of sharedData.value ?? []) {
        const remote = entry.remoteItem ?? entry;
        if (remote.file && remote.name.toLowerCase().endsWith('.md')) {
          const remoteDriveId = remote.parentReference?.driveId;
          if (!mdEntries.some((m) => m.item.id === remote.id)) {
            mdEntries.push({ item: remote, collectionId: null, driveId: remoteDriveId });
          }
        }
      }
    }

    const notes: Note[] = [];
    const batchSize = 5;
    for (let i = 0; i < mdEntries.length; i += batchSize) {
      const batch = mdEntries.slice(i, i + batchSize);
      const loaded = await Promise.all(
        batch.map(async ({ item, collectionId, driveId }): Promise<Note> => {
          const raw = await this.downloadContent(token, item.id, driveId);
          const parsed = parseMarkdown(raw);
          const isSharedWithMe = Boolean(driveId);
          const isShared = isSharedWithMe || Boolean(item.shared);
          const storedId = driveId ? `${driveId}::${item.id}` : item.id;
          return {
            id: `od-${item.id}`,
            title: item.name.replace(/\.md$/i, ''),
            type: parsed.type,
            color: parsed.color,
            category: parsed.category,
            collectionId,
            rawMarkdown: raw,
            parsed,
            isPinned: Boolean(parsed.isPinned),
            canEdit: true,
            shareDirection: (isSharedWithMe ? 'shared_with_me' : isShared ? 'shared_by_me' : 'personal') as ShareDirection,
            ownerName: item.shared?.owner?.user?.displayName || (isSharedWithMe ? 'Partner' : 'You'),
            sharedWith: [],
            driveFileId: storedId,
            driveMd5Checksum: this.itemHash(item),
            updatedAt: item.lastModifiedDateTime ? Date.parse(item.lastModifiedDateTime) : Date.now(),
          };
        })
      );
      notes.push(...loaded);
    }

    return { collections, notes };
  }

  async fetchSingleNote(
    token: string,
    storedFileId: string,
    existing: Note,
    _currentUserEmail?: string
  ): Promise<Note | null> {
    const { driveId, itemId } = this.splitItemId(storedFileId);
    const meta = await this.getItemMetadata(token, itemId, driveId);
    if (!meta) return null;
    const raw = await this.downloadContent(token, itemId, driveId);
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
      driveMd5Checksum: this.itemHash(meta) ?? existing.driveMd5Checksum ?? null,
      updatedAt: meta.lastModifiedDateTime ? Date.parse(meta.lastModifiedDateTime) : Date.now(),
    };
  }

  async saveNote(
    token: string,
    note: Note,
    parentFolderId?: string | null,
    forceOverwrite = false
  ): Promise<{ id: string; md5Checksum: string | null }> {
    const fileName = `${this.sanitizeName(note.title || 'Untitled Note')}.md`;

    if (note.driveFileId) {
      const { driveId, itemId } = this.splitItemId(note.driveFileId);
      const existing = await this.getItemMetadata(token, itemId, driveId);
      if (existing) {
        const remoteHash = this.itemHash(existing);
        if (!forceOverwrite && note.driveMd5Checksum && remoteHash && remoteHash !== note.driveMd5Checksum) {
          const remoteMd = await this.downloadContent(token, itemId, driveId);
          if (remoteMd.trim() !== note.rawMarkdown.trim()) {
            throw new DriveConflictError(remoteMd, remoteHash);
          }
        }
        const itemUrl = this.itemBaseUrl(itemId, driveId);
        if (existing.name !== fileName) {
          await this.graphFetch(token, itemUrl, {
            method: 'PATCH',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ name: fileName }),
          });
        }
        const putRes = await this.graphFetch(token, `${itemUrl}/content`, {
          method: 'PUT',
          headers: { 'Content-Type': 'text/plain; charset=utf-8' },
          body: note.rawMarkdown,
        });
        if (!putRes.ok) throw new Error(`OneDrive save failed (HTTP ${putRes.status})`);
        const saved = (await putRes.json()) as GraphDriveItem;
        return { id: note.driveFileId, md5Checksum: this.itemHash(saved) };
      }
    }

    const parentId = parentFolderId || (await this.getOrCreateRootFolder(token));
    const encodedName = encodeURIComponent(fileName);
    const createRes = await this.graphFetch(
      token,
      `${GRAPH_BASE}/me/drive/items/${parentId}:/${encodedName}:/content`,
      {
        method: 'PUT',
        headers: { 'Content-Type': 'text/plain; charset=utf-8' },
        body: note.rawMarkdown,
      }
    );
    if (!createRes.ok) throw new Error(`OneDrive upload failed (HTTP ${createRes.status})`);
    const created = (await createRes.json()) as GraphDriveItem;
    return { id: created.id, md5Checksum: this.itemHash(created) };
  }

  async saveCollection(token: string, collection: NoteCollection): Promise<string> {
    const cleanName = this.sanitizeName(collection.title || 'Collection');
    if (collection.driveFolderId) {
      await this.graphFetch(token, `${GRAPH_BASE}/me/drive/items/${collection.driveFolderId}`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: cleanName }),
      });
      return collection.driveFolderId;
    }
    const rootId = await this.getOrCreateRootFolder(token);
    const res = await this.graphFetch(token, `${GRAPH_BASE}/me/drive/items/${rootId}/children`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        name: cleanName,
        folder: {},
        '@microsoft.graph.conflictBehavior': 'rename',
      }),
    });
    if (!res.ok) throw new Error(`OneDrive collection creation failed (HTTP ${res.status})`);
    const created = (await res.json()) as GraphDriveItem;
    return created.id;
  }

  async moveNoteParent(
    token: string,
    storedFileId: string,
    targetFolderId: string | null,
    _previousFolderId?: string | null,
    _targetCollectionId?: string | null
  ): Promise<void> {
    const { driveId, itemId } = this.splitItemId(storedFileId);
    if (driveId) return; // Cannot reparent someone else's remote drive item
    const nextParentId = targetFolderId || (await this.getOrCreateRootFolder(token));
    await this.graphFetch(token, `${GRAPH_BASE}/me/drive/items/${itemId}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ parentReference: { id: nextParentId } }),
    });
  }

  async shareItem(
    token: string,
    storedId: string,
    email: string,
    role: 'writer' | 'reader' = 'writer'
  ): Promise<void> {
    const { driveId, itemId } = this.splitItemId(storedId);
    const res = await this.graphFetch(token, `${this.itemBaseUrl(itemId, driveId)}/invite`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        requireSignIn: true,
        sendInvitation: true,
        roles: [role === 'reader' ? 'read' : 'write'],
        recipients: [{ email }],
        message: 'Shared via Samlist',
      }),
    });
    if (!res.ok) throw new Error(`OneDrive share failed (HTTP ${res.status})`);
  }

  async revokeShare(token: string, storedId: string, email: string): Promise<void> {
    const { driveId, itemId } = this.splitItemId(storedId);
    const base = this.itemBaseUrl(itemId, driveId);
    const listRes = await this.graphFetch(token, `${base}/permissions`);
    if (!listRes.ok) return;
    const data = (await listRes.json()) as {
      value?: { id: string; grantedToV2?: { user?: { email?: string } }; grantedTo?: { user?: { email?: string } } }[];
    };
    const target = (data.value ?? []).find((p) => {
      const addr = p.grantedToV2?.user?.email || p.grantedTo?.user?.email || '';
      return addr.toLowerCase() === email.toLowerCase();
    });
    if (target) {
      await this.graphFetch(token, `${base}/permissions/${target.id}`, { method: 'DELETE' });
    }
  }

  async trashItem(token: string, storedId: string): Promise<void> {
    const { driveId, itemId } = this.splitItemId(storedId);
    if (driveId) return;
    await this.graphFetch(token, `${GRAPH_BASE}/me/drive/items/${itemId}`, { method: 'DELETE' });
  }

  async untrashItem(_token: string, _storedId: string): Promise<void> {
    // OneDrive deletes are restored by re-uploading the local copy on next save
  }

  private splitItemId(storedId: string): { driveId?: string; itemId: string } {
    const sep = storedId.indexOf('!');
    // Note: personal OneDrive item IDs themselves contain '!', so only split if we explicitly prefixed a remote driveId with '::'
    const marker = storedId.indexOf('::');
    if (marker > 0) {
      return { driveId: storedId.slice(0, marker), itemId: storedId.slice(marker + 2) };
    }
    void sep;
    return { itemId: storedId };
  }

  private itemBaseUrl(itemId: string, driveId?: string): string {
    return driveId
      ? `${GRAPH_BASE}/drives/${encodeURIComponent(driveId)}/items/${encodeURIComponent(itemId)}`
      : `${GRAPH_BASE}/me/drive/items/${encodeURIComponent(itemId)}`;
  }

  private itemHash(item: GraphDriveItem): string | null {
    return item.file?.hashes?.quickXorHash || item.file?.hashes?.sha256Hash || item.cTag || item.eTag || null;
  }

  private async listChildren(token: string, relativePath: string): Promise<GraphDriveItem[]> {
    const out: GraphDriveItem[] = [];
    let nextUrl: string | null = `${GRAPH_BASE}${relativePath}?$top=200`;
    while (nextUrl) {
      const res = await this.graphFetch(token, nextUrl);
      if (!res.ok) break;
      const data = (await res.json()) as { value?: GraphDriveItem[]; '@odata.nextLink'?: string };
      out.push(...(data.value ?? []));
      nextUrl = data['@odata.nextLink'] ?? null;
    }
    return out;
  }

  private async getItemMetadata(token: string, itemId: string, driveId?: string): Promise<GraphDriveItem | null> {
    const res = await this.graphFetch(token, this.itemBaseUrl(itemId, driveId));
    if (!res.ok) return null;
    return (await res.json()) as GraphDriveItem;
  }

  private async downloadContent(token: string, itemId: string, driveId?: string): Promise<string> {
    const res = await this.graphFetch(token, `${this.itemBaseUrl(itemId, driveId)}/content`);
    if (!res.ok) throw new Error(`OneDrive download failed (HTTP ${res.status})`);
    return res.text();
  }

  private async graphFetch(token: string, url: string, init?: RequestInit): Promise<Response> {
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
