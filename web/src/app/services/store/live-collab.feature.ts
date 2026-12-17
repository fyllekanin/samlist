import { NOTE_CATEGORIES, NOTE_COLORS, Note, NoteCategory, NoteColor, NoteType } from '../../models/samlist.models';
import { makeId, serializeMarkdown } from '../../utils/markdown.util';
import { DriveAuthExpiredError } from '../drive-api.service';
import { IncomingLiveOp, LiveOp } from '../live-sync.service';
import { LiveWhisper } from './store-shared';
import type { SamlistStoreService } from '../samlist-store.service';

/**
 * Live collaboration on the open list: sending local edits / presence over the live room, applying incoming
 * ops, conflict prompts, whispers and the "updated by" badge.
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.live`.
 */
export class LiveCollabFeature {
  constructor(private readonly store: SamlistStoreService) {}

  private localFocusIndex: number | null = null;

  private localFocusPlainText = false;

  liveBadgeTimer: ReturnType<typeof setTimeout> | null = null;

  liveWhisperTimer: ReturnType<typeof setTimeout> | null = null;

  sendLiveOp(op: LiveOp): void {
    const note = this.store.editingNote();
    if (!note || note.canEdit === false || !note.driveFileId) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (this.store.accessToken() && isShared && this.store.liveSync.connected()) {
      void this.store.liveSync.sendOp(op, note.driveFileId);
    }
  }

  setLiveDraftActivity(draftText: string, focused: boolean): void {
    const note = this.store.editingNote();
    if (!note || note.canEdit === false) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (!this.store.accessToken() || !isShared) return;

    this.localFocusIndex = null;
    this.localFocusPlainText = false;
    this.store.liveSync.setPresence(focused || draftText.trim().length > 0, null, null);
    this.sendLiveOp({ op: 'draft', text: draftText.trim() });
  }

  setLiveFocus(focusIndex: number | null, focusLine: number | null, blurredIndex?: number | null): void {
    if (blurredIndex !== undefined && blurredIndex !== null && focusIndex === null && this.localFocusIndex !== blurredIndex) {
      return;
    }
    this.localFocusIndex = focusIndex;
    this.localFocusPlainText = focusLine !== null;
    const note = this.store.editingNote();
    if (!note || note.canEdit === false) return;
    const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;
    if (this.store.accessToken() && isShared) {
      this.store.liveSync.setPresence(focusIndex !== null || focusLine !== null, focusIndex, focusLine);
    }
  }

  resolveLiveConflict(choice: 'mine' | 'theirs' | 'both'): void {
    const conflict = this.store.liveRowConflict();
    const note = this.store.editingNote();
    this.store.liveRowConflict.set(null);
    if (!conflict || !note) return;

    if (choice === 'mine') {
      if (conflict.isPlainText) {
        this.sendLiveOp({ op: 'text', text: note.parsed.plainText });
      } else if (conflict.itemIndex !== null && note.parsed.items[conflict.itemIndex]) {
        this.sendLiveOp({ op: 'edit', index: conflict.itemIndex, text: note.parsed.items[conflict.itemIndex].text });
      }
      void this.store.saveNote(note);
      return;
    }

    let nextPlain = note.parsed.plainText;
    let nextItems = [...note.parsed.items];

    if (choice === 'theirs') {
      if (conflict.isPlainText) {
        nextPlain = conflict.remoteText;
      } else if (conflict.itemIndex !== null && nextItems[conflict.itemIndex]) {
        nextItems[conflict.itemIndex] = { ...nextItems[conflict.itemIndex], text: conflict.remoteText };
      }
    } else if (choice === 'both') {
      if (conflict.isPlainText) {
        nextPlain = `${note.parsed.plainText.trimEnd()}\n\n${conflict.remoteText.trimStart()}`.trim();
        this.sendLiveOp({ op: 'text', text: nextPlain });
      } else {
        const cleanRemote = conflict.remoteText.trim();
        if (cleanRemote) {
          nextItems = [...nextItems, { id: makeId(), text: cleanRemote, isChecked: false }];
          this.sendLiveOp({ op: 'add', text: cleanRemote, checked: false });
        }
        if (conflict.itemIndex !== null && nextItems[conflict.itemIndex]) {
          this.sendLiveOp({ op: 'edit', index: conflict.itemIndex, text: nextItems[conflict.itemIndex].text });
        }
      }
    }

    const raw = serializeMarkdown(note.type, {
      plainText: nextPlain,
      items: nextItems,
      color: note.color,
      category: note.category,
      isArchived: Boolean(note.parsed.isArchived),
      isPinned: note.isPinned,
    });
    const updated: Note = {
      ...note,
      rawMarkdown: raw,
      parsed: { ...note.parsed, plainText: nextPlain, items: nextItems },
      updatedAt: Date.now(),
    };
    this.store.notes.update((prev) => prev.map((n) => (n.id === note.id ? updated : n)));
    this.store.remoteUpdateVersion.update((v) => v + 1);
    void this.store.saveNote(updated);
  }

  applyIncomingLiveOp(openNoteId: string, incoming: IncomingLiveOp): void {
    const current = this.store.notes().find((n) => n.id === openNoteId);
    if (!current) return;

    const op = incoming.op;
    const editedRecently = Date.now() - this.store.lastLocalSaveAt < 3500;
    let nextTitle = current.title;
    let nextType: NoteType = current.type;
    let nextColor: NoteColor = current.color;
    let nextCategory: NoteCategory = current.category;
    let nextPlain = current.parsed.plainText;
    let nextItems = [...current.parsed.items];
    let changed = false;
    let whisper: LiveWhisper | null = null;
    const t = this.store.i18n.t();

    const resolveIdx = (preferred?: number | null, expectedText?: string): number => {
      if (typeof preferred === 'number' && Number.isInteger(preferred) && preferred >= 0 && preferred < nextItems.length) {
        if (!expectedText || nextItems[preferred].text === expectedText) return preferred;
      }
      if (expectedText) {
        const found = nextItems.findIndex((i) => i.text === expectedText);
        if (found >= 0) return found;
      }
      return typeof preferred === 'number' && Number.isInteger(preferred) ? preferred : -1;
    };

    switch (op.op) {
      case 'nudge':
        if (op.kind === 'at_store' && !incoming.replay) {
          this.showLiveWhisper({ text: t.liveAtStore(incoming.by), isNudge: true });
        }
        return;
      case 'meta':
        if (op.color && NOTE_COLORS.includes(op.color as NoteColor) && op.color !== nextColor) {
          nextColor = op.color as NoteColor;
          changed = true;
        }
        if (op.category && NOTE_CATEGORIES.includes(op.category as NoteCategory) && op.category !== nextCategory) {
          nextCategory = op.category as NoteCategory;
          changed = true;
        }
        if (
          (op.noteType === 'checklist' || op.noteType === 'bullet' || op.noteType === 'text') &&
          op.noteType !== nextType
        ) {
          nextType = op.noteType;
          changed = true;
        }
        if (changed) whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        break;
      case 'replace_items':
        if (Array.isArray(op.items)) {
          // Reuse existing item IDs where text matches to avoid ejecting active focus unnecessarily
          const pool = [...nextItems];
          nextItems = op.items.map((it) => {
            const matchIdx = pool.findIndex((existing) => existing.text === it.text);
            const reusedId = matchIdx >= 0 ? pool.splice(matchIdx, 1)[0].id : makeId();
            return {
              id: reusedId,
              text: it.text,
              isChecked: Boolean(it.checked),
            };
          });
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      case 'title':
        if (typeof op.title === 'string' && op.title !== nextTitle) {
          nextTitle = op.title;
          changed = true;
        }
        break;
      case 'text':
        if (typeof op.text === 'string' && op.text !== nextPlain) {
          if (this.localFocusPlainText && editedRecently) {
            this.store.liveRowConflict.set({
              by: incoming.by,
              itemIndex: null,
              myText: nextPlain,
              remoteText: op.text,
              isPlainText: true,
            });
            return;
          }
          nextPlain = op.text;
          changed = true;
        }
        break;
      case 'toggle': {
        const idx = resolveIdx(op.index, op.text);
        if (idx >= 0 && idx < nextItems.length && typeof op.checked === 'boolean') {
          if (nextItems[idx].isChecked !== op.checked) {
            const label = nextItems[idx].text;
            nextItems[idx] = { ...nextItems[idx], isChecked: op.checked };
            changed = true;
            whisper = {
              text: op.checked ? t.liveChecked(incoming.by, label) : t.liveUnchecked(incoming.by, label),
              isNudge: false,
            };
          }
        }
        break;
      }
      case 'edit': {
        const idx = op.index ?? -1;
        if (idx >= 0 && idx < nextItems.length && typeof op.text === 'string' && nextItems[idx].text !== op.text) {
          if (this.localFocusIndex === idx && editedRecently) {
            this.store.liveRowConflict.set({
              by: incoming.by,
              itemIndex: idx,
              myText: nextItems[idx].text,
              remoteText: op.text,
              isPlainText: false,
            });
            return;
          }
          nextItems[idx] = { ...nextItems[idx], text: op.text };
          changed = true;
        }
        break;
      }
      case 'draft': {
        if (incoming.replay) return;
        const text = op.text?.trim() ?? '';
        const draftKey = incoming.clientId || incoming.by;
        this.store.peerDrafts.update((curr) => {
          const next = { ...curr };
          if (!text) {
            delete next[draftKey];
          } else {
            next[draftKey] = { name: incoming.by, text };
          }
          return next;
        });
        return;
      }
      case 'add': {
        const cleaned = op.text?.trim();
        if (cleaned) {
          nextItems = [...nextItems, { id: makeId(), text: cleaned, isChecked: Boolean(op.checked) }];
          changed = true;
          whisper = { text: t.liveAdded(incoming.by, cleaned), isNudge: false };
          const draftKey = incoming.clientId || incoming.by;
          this.store.peerDrafts.update((curr) => {
            if (!(draftKey in curr) && !(incoming.by in curr)) return curr;
            const next = { ...curr };
            delete next[draftKey];
            delete next[incoming.by];
            return next;
          });
        }
        break;
      }
      case 'delete': {
        const idx = resolveIdx(op.index, op.text);
        if (idx >= 0 && idx < nextItems.length) {
          const removedText = nextItems[idx].text;
          nextItems = nextItems.filter((_, i) => i !== idx);
          changed = true;
          whisper = { text: t.liveDeleted(incoming.by, removedText), isNudge: false };
        }
        break;
      }
      case 'reorder': {
        const from = op.from ?? -1;
        const to = op.to ?? -1;
        if (from >= 0 && from < nextItems.length && to >= 0 && to < nextItems.length && from !== to) {
          const [moved] = nextItems.splice(from, 1);
          nextItems.splice(to, 0, moved);
          changed = true;
        }
        break;
      }
      case 'clear_checked': {
        const remaining = nextItems.filter((i) => !i.isChecked);
        if (remaining.length !== nextItems.length) {
          nextItems = remaining;
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      }
      case 'uncheck_all': {
        if (nextItems.some((i) => i.isChecked)) {
          nextItems = nextItems.map((i) => ({ ...i, isChecked: false }));
          changed = true;
          whisper = { text: t.liveUpdatedList(incoming.by), isNudge: false };
        }
        break;
      }
    }

    if (!changed) return;

    const raw = serializeMarkdown(nextType, {
      plainText: nextPlain,
      items: nextItems,
      color: nextColor,
      category: nextCategory,
      isArchived: Boolean(current.parsed.isArchived),
      isPinned: current.isPinned,
    });
    const updatedNote: Note = {
      ...current,
      title: nextTitle,
      type: nextType,
      color: nextColor,
      category: nextCategory,
      rawMarkdown: raw,
      parsed: {
        ...current.parsed,
        type: nextType,
        color: nextColor,
        category: nextCategory,
        plainText: nextPlain,
        items: nextItems,
        rawMarkdown: raw,
      },
      updatedAt: Date.now(),
    };

    this.store.notes.update((prev) => prev.map((n) => (n.id === openNoteId ? updatedNote : n)));
    this.store.remoteUpdateVersion.update((v) => v + 1);
    if (!incoming.replay) {
      if (whisper) {
        this.showLiveWhisper(whisper);
      } else {
        this.flashLiveBadge(openNoteId, incoming.by);
      }
    }
  }

  private originalDocTitle: string | null = null;

  private showLiveWhisper(whisper: LiveWhisper): void {
    if (this.liveWhisperTimer) clearTimeout(this.liveWhisperTimer);
    this.store.liveWhisper.set(whisper);
    if (whisper.isNudge && typeof document !== 'undefined') {
      if (this.originalDocTitle === null) this.originalDocTitle = document.title;
      document.title = `${whisper.text} — Samlist`;
      if (typeof Notification !== 'undefined' && Notification.permission === 'granted' && document.hidden) {
        try {
          new Notification('Samlist', { body: whisper.text, icon: '/icon.svg' });
        } catch {
          // ignore
        }
      }
    }
    this.liveWhisperTimer = setTimeout(() => {
      this.dismissLiveWhisper();
    }, whisper.isNudge ? 10_000 : 3_800);
  }

  dismissLiveWhisper(): void {
    if (this.liveWhisperTimer) {
      clearTimeout(this.liveWhisperTimer);
      this.liveWhisperTimer = null;
    }
    this.store.liveWhisper.set(null);
    if (this.originalDocTitle !== null && typeof document !== 'undefined') {
      document.title = this.originalDocTitle;
      this.originalDocTitle = null;
    }
  }

  private flashLiveBadge(openNoteId: string, updatedBy: string | null): void {
    this.store.liveUpdatedNoteId.set(openNoteId);
    this.store.liveUpdatedBy.set(updatedBy);
    if (this.liveBadgeTimer) clearTimeout(this.liveBadgeTimer);
    this.liveBadgeTimer = setTimeout(() => {
      if (this.store.liveUpdatedNoteId() === openNoteId) {
        this.store.liveUpdatedNoteId.set(null);
        this.store.liveUpdatedBy.set(null);
      }
    }, 4500);
  }

  async pullOpenNoteSilently(openNoteId: string, updatedBy: string | null): Promise<void> {
    const token = this.store.accessToken();
    if (!token || !this.store.isOnline() || this.store.syncing()) return;
    if (this.store.dirtyNoteIds.has(openNoteId) || this.store.pendingDriveSaveTimers.has(openNoteId)) return;
    if (Date.now() - this.store.lastLocalSaveAt < 1800) return;

    const currentNote = this.store.notes().find((n) => n.id === openNoteId);
    const isShared = Boolean(
      currentNote && (currentNote.shareDirection !== 'personal' || currentNote.sharedWith.length > 0)
    );
    if (!currentNote?.driveFileId || !isShared || currentNote.conflictRemoteMarkdown) return;

    try {
      const latest = await this.store.cloudApi().fetchSingleNote(
        token,
        currentNote.driveFileId,
        currentNote,
        this.store.driveUser()?.emailAddress
      );
      if (!latest || Date.now() - this.store.lastLocalSaveAt < 1800) return;
      if (this.store.dirtyNoteIds.has(openNoteId) || this.store.pendingDriveSaveTimers.has(openNoteId)) return;
      const freshLocal = this.store.notes().find((n) => n.id === openNoteId);
      if (!freshLocal || freshLocal.conflictRemoteMarkdown) return;
      if (freshLocal.rawMarkdown !== currentNote.rawMarkdown || freshLocal.title !== currentNote.title) {
        // Local edit or live op arrived while fetchSingleNote was in-flight; only refresh checksum if content matches
        if (latest.rawMarkdown === freshLocal.rawMarkdown && latest.driveMd5Checksum) {
          this.store.notes.update((prev) =>
            prev.map((n) => (n.id === openNoteId ? { ...n, driveMd5Checksum: latest.driveMd5Checksum } : n))
          );
        }
        return;
      }

      const changed = latest.rawMarkdown !== currentNote.rawMarkdown || latest.title !== currentNote.title;
      if (changed) {
        this.store.notes.update((prev) => prev.map((n) => (n.id === openNoteId ? latest : n)));
        this.store.remoteUpdateVersion.update((v) => v + 1);
        this.flashLiveBadge(openNoteId, updatedBy);
      } else if (latest.driveMd5Checksum && latest.driveMd5Checksum !== currentNote.driveMd5Checksum) {
        this.store.notes.update((prev) =>
          prev.map((n) => (n.id === openNoteId ? { ...n, driveMd5Checksum: latest.driveMd5Checksum } : n))
        );
      }
    } catch (err) {
      if (err instanceof DriveAuthExpiredError) {
        this.store.handleDriveError(err, '');
      }
      // Silent background sync should never disturb editing on transient hiccups
    }
  }
}
