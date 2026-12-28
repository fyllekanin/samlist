import { Note } from '../../models/samlist.models';
import { formatGroceryItem, parseExistingGroceryItem, parseQuickGroceryInput } from '../../utils/grocery.util';
import { withoutGroups } from '../../utils/groups.util';
import { formatShareableText, makeId, parseMarkdown, serializeMarkdown, splitPastedLines } from '../../utils/markdown.util';
import type { SamlistStoreService } from '../samlist-store.service';

/**
 * One-off list actions: export / copy as text, duplicate, send items to another list, "at the store" nudge.
 *
 * Part of SamlistStoreService (which owns the state); created by it as `store.noteActions`.
 */
export class NoteActionsFeature {
  constructor(private readonly store: SamlistStoreService) {}

  exportNoteMarkdown(note: Note): void {
    const filename = `${(note.title || 'samlist-note').replace(/[/\\:*?"<>|]/g, '-')}.md`;
    this.triggerDownload(filename, note.rawMarkdown);
  }

  async copyNoteAsText(note: Note): Promise<boolean> {
    const formatted = formatShareableText(note);
    if (!formatted) return false;
    try {
      await navigator.clipboard.writeText(formatted);
      return true;
    } catch {
      return false;
    }
  }

  async duplicateNote(source: Note): Promise<void> {
    await this.store.flushPendingNoteSave(source.id);
    const suffix = this.store.i18n.t().duplicateSuffix;
    const baseTitle = source.title.trim();
    const newTitle = baseTitle ? `${baseTitle} (${suffix})` : suffix;
    const uncheckedItems = source.parsed.items.map((it) => ({
      ...it,
      id: makeId(),
      isChecked: false,
    }));
    const raw = serializeMarkdown(source.type, {
      plainText: source.parsed.plainText,
      items: uncheckedItems,
      color: source.color,
      category: source.category,
    });
    const sourceCol = this.store.collections().find((c) => c.id === source.collectionId) ?? null;
    const safeCollectionId =
      sourceCol && sourceCol.canEdit !== false && sourceCol.shareDirection === 'personal' && sourceCol.sharedWith.length === 0
        ? source.collectionId
        : null;
    const clone: Note = {
      id: makeId(),
      title: newTitle,
      type: source.type,
      color: source.color,
      category: source.category,
      collectionId: safeCollectionId,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, source.type),
      isPinned: false,
      canEdit: true,
      shareDirection: 'personal',
      ownerName: 'You',
      sharedWith: [],
      driveFileId: null,
      updatedAt: Date.now(),
    };
    this.store.notes.update((prev) => [clone, ...prev]);
    this.store.editingNoteId.set(clone.id);

    const token = this.store.accessToken();
    if (token) {
      const cloneRev = (this.store.noteRevisions.get(clone.id) ?? 0) + 1;
      this.store.noteRevisions.set(clone.id, cloneRev);
      this.store.markDirty(clone.id);
      if (!this.store.isOnline()) return;
      try {
        await this.store.ensureNoteDriveFileId(token, clone);
        if (!this.store.pendingDriveSaveTimers.has(clone.id) && this.store.noteRevisions.get(clone.id) === cloneRev) {
          this.store.clearDirty(clone.id);
        }
      } catch (err) {
        this.store.handleDriveError(err, '');
      }
    }
  }

  exportAllMarkdown(): void {
    const sections = this.store.notes().map((n) => `# ${n.title || 'Untitled'}\n\n${n.rawMarkdown.trim()}\n`);
    const combined = sections.join('\n---\n\n');
    const date = new Date().toISOString().slice(0, 10);
    this.triggerDownload(`samlist-backup-${date}.md`, combined);
  }

  private triggerDownload(filename: string, content: string): void {
    const blob = new Blob([content], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  }

  sendItemsToNote(source: Note, targetNoteId: string): { count: number; targetTitle: string } | null {
    const target = this.store.notes().find((n) => n.id === targetNoteId);
    if (!target || target.canEdit === false) return null;
    const rawLines =
      source.type === 'checklist'
        ? withoutGroups(source.parsed.items).filter((i) => !i.isChecked).map((i) => i.text)
        : source.type === 'bullet'
          ? withoutGroups(source.parsed.items).map((i) => i.text)
          : splitPastedLines(source.parsed.plainText);
    const cleanLines = rawLines.map((l) => l.trim()).filter(Boolean);
    if (cleanLines.length === 0) return null;

    const isGroceryTarget = target.type === 'checklist' && target.category === 'grocery';
    const formatted = cleanLines.map((line) =>
      isGroceryTarget
        ? (() => {
            const p = parseQuickGroceryInput(line, this.store.i18n.lang());
            return formatGroceryItem(p.name, p.quantity, p.note);
          })()
        : line
    );

    let nextPlain = target.parsed.plainText;
    const nextItems = [...target.parsed.items];
    let addedCount = 0;
    if (target.type === 'text') {
      nextPlain = [nextPlain.trimEnd(), formatted.join('\n')].filter(Boolean).join('\n\n');
      addedCount = formatted.length;
    } else {
      const norm = (s: string) =>
        isGroceryTarget ? parseExistingGroceryItem(s).name.trim().toLowerCase() : s.trim().toLowerCase();
      for (const itemText of formatted) {
        const key = norm(itemText);
        const checkedIdx = nextItems.findIndex((it) => it.isChecked && norm(it.text) === key);
        const activeExists = nextItems.some((it) => !it.isChecked && norm(it.text) === key);
        if (checkedIdx >= 0) {
          nextItems[checkedIdx] = { ...nextItems[checkedIdx], text: itemText, isChecked: false };
          addedCount++;
        } else if (!activeExists) {
          nextItems.push({ id: makeId(), text: itemText, isChecked: false });
          addedCount++;
        }
      }
    }
    if (addedCount === 0) return null;

    const raw = serializeMarkdown(target.type, {
      plainText: nextPlain,
      items: nextItems,
      color: target.color,
      category: target.category,
      isArchived: Boolean(target.parsed.isArchived),
      isPinned: target.isPinned,
    });
    const updatedTarget: Note = {
      ...target,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, target.type),
      updatedAt: Date.now(),
    };
    this.store.saveNote(updatedTarget, true);
    return { count: addedCount, targetTitle: target.title || this.store.i18n.t().types[target.type] };
  }

  async sendAtStoreNudge(note: Note): Promise<'live' | 'copied'> {
    if (note.canEdit !== false && this.store.liveSync.connected() && this.store.liveSync.peers().length > 0) {
      this.store.live.sendLiveOp({ op: 'nudge', kind: 'at_store' });
      return 'live';
    }
    const msg = this.store.i18n.t().atStoreMessage(note.title || this.store.i18n.t().appName);
    let copied = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(msg);
        copied = true;
      }
    } catch {
      copied = false;
    }
    if (!copied && typeof document !== 'undefined') {
      try {
        const ta = document.createElement('textarea');
        ta.value = msg;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        document.execCommand('copy');
        ta.remove();
      } catch {
        // ignore
      }
    }
    return 'copied';
  }
}
