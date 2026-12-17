import { Note, NoteCollection } from '../../models/samlist.models';
import { STORAGE_RECENT_SHARE_EMAILS } from './store-shared';
import type { SamlistStoreService } from '../samlist-store.service';

/**
 * Native cloud sharing by email (Google Drive / Dropbox permissions) for lists and collections.
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.emailSharing`.
 */
export class EmailSharingFeature {
  constructor(private readonly store: SamlistStoreService) {}

  async shareNoteWithEmail(note: Note, email: string, role: 'writer' | 'reader' = 'writer'): Promise<void> {
    const clean = email.trim().toLowerCase();
    if (!clean) return;
    this.recordShareEmail(clean);
    const prevSnapshot = note;
    const nextShared = Array.from(new Set([...note.sharedWith, clean]));
    const nextDir = note.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me';
    this.store.notes.update((prev) =>
      prev.map((n) => (n.id === note.id ? { ...n, shareDirection: nextDir, sharedWith: nextShared } : n))
    );
    const token = this.store.accessToken();
    if (token) {
      try {
        const fresh = this.store.notes().find((n) => n.id === note.id) ?? { ...note, shareDirection: nextDir, sharedWith: nextShared };
        const fileId = await this.store.ensureNoteDriveFileId(token, fresh);
        await this.store.cloudApi().shareItem(token, fileId, clean, role);
      } catch (err) {
        this.store.notes.update((prev) =>
          prev.map((n) =>
            n.id === note.id
              ? { ...n, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : n
          )
        );
        this.store.handleDriveError(err, '');
      }
    }
  }

  async revokeNoteShare(note: Note, email: string): Promise<void> {
    const prevSnapshot = note;
    const remaining = note.sharedWith.filter((e) => e !== email);
    this.store.notes.update((prev) =>
      prev.map((n) =>
        n.id === note.id
          ? {
              ...n,
              sharedWith: remaining,
              shareDirection:
                n.shareDirection === 'shared_with_me'
                  ? 'shared_with_me'
                  : remaining.length > 0
                    ? 'shared_by_me'
                    : 'personal',
            }
          : n
      )
    );
    const token = this.store.accessToken();
    if (token && note.driveFileId) {
      try {
        await this.store.cloudApi().revokeShare(token, note.driveFileId, email);
      } catch (err) {
        this.store.notes.update((prev) =>
          prev.map((n) =>
            n.id === note.id
              ? { ...n, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : n
          )
        );
        this.store.handleDriveError(err, 'Remove share failed.');
      }
    }
  }

  async shareCollectionWithEmail(
    col: NoteCollection,
    email: string,
    role: 'writer' | 'reader' = 'writer'
  ): Promise<void> {
    const clean = email.trim().toLowerCase();
    if (!clean) return;
    this.recordShareEmail(clean);
    const prevSnapshot = col;
    const nextShared = Array.from(new Set([...col.sharedWith, clean]));
    const updated: NoteCollection = {
      ...col,
      shareDirection: col.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me',
      sharedWith: nextShared,
    };
    this.store.collections.update((prev) => prev.map((c) => (c.id === col.id ? updated : c)));
    const token = this.store.accessToken();
    if (token) {
      try {
        const folderId = await this.store.ensureCollectionDriveFolderId(token, updated);
        await this.store.cloudApi().shareItem(token, folderId, clean, role);
      } catch (err) {
        this.store.collections.update((prev) =>
          prev.map((c) =>
            c.id === col.id
              ? { ...c, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : c
          )
        );
        this.store.handleDriveError(err, 'Share failed.');
      }
    }
  }

  async revokeCollectionShare(col: NoteCollection, email: string): Promise<void> {
    const prevSnapshot = col;
    const remaining = col.sharedWith.filter((e) => e !== email);
    this.store.collections.update((prev) =>
      prev.map((c) =>
        c.id === col.id
          ? {
              ...c,
              sharedWith: remaining,
              shareDirection:
                c.shareDirection === 'shared_with_me'
                  ? 'shared_with_me'
                  : remaining.length > 0
                    ? 'shared_by_me'
                    : 'personal',
            }
          : c
      )
    );
    const token = this.store.accessToken();
    if (token && col.driveFolderId) {
      try {
        await this.store.cloudApi().revokeShare(token, col.driveFolderId, email);
      } catch (err) {
        this.store.collections.update((prev) =>
          prev.map((c) =>
            c.id === col.id
              ? { ...c, sharedWith: prevSnapshot.sharedWith, shareDirection: prevSnapshot.shareDirection }
              : c
          )
        );
        this.store.handleDriveError(err, 'Remove share failed.');
      }
    }
  }

  private recordShareEmail(email: string): void {
    const clean = email.trim().toLowerCase();
    if (!clean || !clean.includes('@')) return;
    const next = [clean, ...this.store.recentShareEmails().filter((e) => e !== clean)].slice(0, 20);
    this.store.recentShareEmails.set(next);
    try {
      localStorage.setItem(STORAGE_RECENT_SHARE_EMAILS, JSON.stringify(next));
    } catch {
      // ignore
    }
  }
}
