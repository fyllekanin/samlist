import { Note, NoteCollection } from '../../models/samlist.models';
import { DriveAuthExpiredError, isTemporaryCloudError } from '../drive-api.service';
import type { SamlistStoreService } from '../samlist-store.service';
import { STORAGE_PENDING_CLOUD_CHANGES } from './store-shared';

type Kind = 'moves' | 'collectionSaves' | 'collectionDeletes';

/**
 * Changes to where lists live (moved lists, renamed or deleted collections) made while the cloud can't be reached:
 * offline, or with a session that has run out. Remembered by cloud id, carried out at the next refresh, and until then
 * laid over what the refresh brings in. Edits to a list's content have their own queue (`dirtyNoteIds`).
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.pendingCloud`.
 */
export class PendingCloudFeature {
  private readonly ids: Record<Kind, Set<string>>;

  constructor(private readonly store: SamlistStoreService) {
    let saved: Partial<Record<Kind, unknown>> = {};
    try {
      saved = (JSON.parse(localStorage.getItem(STORAGE_PENDING_CLOUD_CHANGES) ?? '{}') ?? {}) as typeof saved;
    } catch {
      // ignore
    }
    const read = (v: unknown) => new Set(Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : []);
    this.ids = {
      moves: read(saved.moves),
      collectionSaves: read(saved.collectionSaves),
      collectionDeletes: read(saved.collectionDeletes),
    };
  }

  add(kind: Kind, cloudId: string | null | undefined): void {
    if (!cloudId) return; // not in the cloud yet: it is created there as it is by then
    this.ids[kind].add(cloudId);
    this.persist();
  }

  done(kind: Kind, cloudId: string | null | undefined): void {
    if (cloudId && this.ids[kind].delete(cloudId)) this.persist();
  }

  has(kind: Kind, cloudId: string): boolean {
    return this.ids[kind].has(cloudId);
  }

  clear(): void {
    for (const set of Object.values(this.ids)) set.clear();
    this.persist();
  }

  /** The cloud can't do it right now, as opposed to having refused the change */
  isTemporary(err: unknown): boolean {
    return err instanceof DriveAuthExpiredError || !this.store.isOnline() || isTemporaryCloudError(err);
  }

  /** Before a refresh: moves and renames */
  async flush(token: string): Promise<void> {
    for (const fileId of [...this.ids.moves]) {
      const note = this.store.notes().find((n) => n.driveFileId === fileId);
      const col = note?.collectionId ? this.store.collections().find((c) => c.id === note.collectionId) : null;
      await this.attempt('moves', fileId, async () => {
        if (!note) return;
        const folderId = col ? await this.store.ensureCollectionDriveFolderId(token, col) : null;
        await this.store.cloudApi().moveNoteParent(token, fileId, folderId, null, col?.id ?? null);
      });
    }
    for (const folderId of [...this.ids.collectionSaves]) {
      const col = this.store.collections().find((c) => c.driveFolderId === folderId);
      await this.attempt('collectionSaves', folderId, async () => {
        if (col) await this.store.cloudApi().saveCollection(token, col);
      });
    }
  }

  /** During a refresh: deletes collections (their lists are moved out first) and keeps what is still waiting */
  async applyTo(
    token: string,
    remote: { collections: NoteCollection[]; notes: Note[]; unreadableFileIds: string[] }
  ): Promise<{ collections: NoteCollection[]; notes: Note[] }> {
    let { collections, notes } = remote;
    const deleting = new Set(this.ids.collectionDeletes);
    for (const folderId of deleting) {
      const col = collections.find((c) => c.driveFolderId === folderId || c.extraFolderIds?.includes(folderId));
      if (!col || col.isOthersFolder) {
        this.done('collectionDeletes', folderId);
        continue;
      }
      const inside = notes.filter((n) => n.collectionId === col.id);
      await this.attempt('collectionDeletes', folderId, async () => {
        for (const n of inside) {
          if (n.driveFileId) await this.store.cloudApi().moveNoteParent(token, n.driveFileId, null, folderId, null);
        }
        // A list that couldn't be read may be in there too: keep the folder until everything is known
        if (remote.unreadableFileIds.length > 0) throw new TypeError('Not everything could be read');
        for (const id of new Set([...(col.extraFolderIds ?? []), col.driveFolderId ?? folderId])) {
          await this.store.cloudApi().trashItem(token, id);
          this.store.trashedFileIds.add(id); // a slower refresh may still bring it
        }
      });
      collections = collections.filter((c) => c !== col);
      notes = notes.map((n) => (n.collectionId === col.id ? { ...n, collectionId: null } : n));
    }

    const localNotes = new Map(this.store.notes().map((n) => [n.driveFileId, n]));
    const localCols = new Map(this.store.collections().map((c) => [c.driveFolderId, c]));
    return {
      collections: collections.filter((c) => !this.ids.collectionDeletes.has(c.driveFolderId ?? '')).map((c) => {
        const mine = this.ids.collectionSaves.has(c.driveFolderId ?? '') ? localCols.get(c.driveFolderId) : undefined;
        return mine ? { ...c, title: mine.title, color: mine.color } : c;
      }),
      notes: notes.map((n) => {
        const mine = this.ids.moves.has(n.driveFileId ?? '') ? localNotes.get(n.driveFileId) : undefined;
        return mine ? { ...n, collectionId: mine.collectionId } : n;
      }),
    };
  }

  /** Forgets the change once it is done or refused; keeps it while the cloud can't be reached */
  private async attempt(kind: Kind, cloudId: string, job: () => Promise<void>): Promise<void> {
    try {
      await job();
      this.done(kind, cloudId);
    } catch (err) {
      if (err instanceof DriveAuthExpiredError) throw err;
      // A collection stays deleted here until its folder is gone; a refused move or rename shows the cloud's version
      if (kind !== 'collectionDeletes' && !this.isTemporary(err)) this.done(kind, cloudId);
    }
  }

  private persist(): void {
    try {
      const out = Object.fromEntries(Object.entries(this.ids).map(([k, v]) => [k, [...v]]));
      localStorage.setItem(STORAGE_PENDING_CLOUD_CHANGES, JSON.stringify(out));
    } catch {
      // ignore
    }
  }
}
