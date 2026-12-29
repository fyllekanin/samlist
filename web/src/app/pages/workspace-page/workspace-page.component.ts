import { Component, DestroyRef, ElementRef, HostListener, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  GROCERY_AISLES,
  GroceryAisle,
  ListItem,
  NOTE_CATEGORIES,
  NOTE_COLORS,
  Note,
  NoteCategory,
  NoteCollection,
  NoteColor,
  NoteType,
} from '../../models/samlist.models';
import { GlobalBannersComponent } from '../../components/global-banners/global-banners.component';
import { MoveListsModalComponent } from '../../components/move-lists-modal/move-lists-modal.component';
import { AddManyModalComponent } from '../../components/add-many-modal/add-many-modal.component';
import { AmountModalComponent, AmountResult } from '../../components/amount-modal/amount-modal.component';
import { PickerModalComponent, PickerRow } from '../../components/picker-modal/picker-modal.component';
import { LandingComponent } from '../../components/landing/landing.component';
import { WorkspaceTopbarComponent } from '../../components/workspace-topbar/workspace-topbar.component';
import { CloudConnectModalComponent } from '../../components/cloud-connect-modal/cloud-connect-modal.component';
import { GroceryAislesService } from '../../services/grocery-aisles.service';
import { GroceryHistoryService } from '../../services/grocery-history.service';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';
import {
  GroceryItemDetails,
  formatGroceryItem,
  parseExistingGroceryItem,
  parsePlainItem,
  parseQuickGroceryInput,
  withAmount,
  withDetails,
} from '../../utils/grocery.util';
import { extractUrls, makeId, parseMarkdown, serializeMarkdown, splitPastedLines } from '../../utils/markdown.util';
import { GroceryHistoryItem, grocerySuggestions, historyItemText } from '../../utils/grocery-history.util';
import { relativeTime } from '../../utils/relative-time.util';
import { CheckMarks } from '../../utils/check-marks.util';
import { itemKeys } from '../../utils/item-keys.util';
import { DragSortDirective, DragSortDrop } from '../../utils/drag-sort.directive';
import { addPosition, groupName, groupText, itemsInGroup, moveBefore, sortInGroups, withoutGroups } from '../../utils/groups.util';
import { GrowDirective } from '../../utils/grow.directive';

const DESKTOP_VIEW_KEY = 'samlist_desktop_view_v1';

/**
 * What the workspace shows, kept in each browser history entry so Back / Forward undo navigation inside the app:
 * Focus/Board switch, opening a collection, a list opened from the board, and the mobile editor.
 */
interface NavSnapshot {
  samlistNav: 1;
  idx: number;
  view: 'split' | 'board';
  col: string | null;
  boardNote: string | null;
  mobileNote: string | null;
}

/** Address of a view: `/?c=<collection>&l=<list>` on the home page, so reloading or sharing the URL keeps it */
function urlFor(col: string | null, note: string | null): string {
  const params = new URLSearchParams();
  if (col) params.set('c', col);
  if (note) params.set('l', note);
  const query = params.toString();
  return query ? `/?${query}` : '/';
}
const GUEST_CLOUD_PROMPT_DISMISSED_KEY = 'samlist_guest_cloud_prompt_dismissed_v1';
const ADD_MANY_HINT_SEEN_KEY = 'samlist_add_many_hint_seen_v1';

@Component({
  selector: 'sl-workspace-page',
  standalone: true,
  imports: [FormsModule, DragSortDirective, GrowDirective, NgTemplateOutlet, RouterLink, CloudConnectModalComponent, WorkspaceTopbarComponent, GlobalBannersComponent, LandingComponent, MoveListsModalComponent, PickerModalComponent, AddManyModalComponent, AmountModalComponent],
  templateUrl: './workspace-page.component.html',
  styleUrl: './workspace-page.component.css',
})
export class WorkspacePageComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  private readonly groceryAisles = inject(GroceryAislesService);
  private readonly groceryHistory = inject(GroceryHistoryService);
  private readonly destroyRef = inject(DestroyRef);

  readonly sidebarSearchInput = viewChild<ElementRef<HTMLInputElement>>('sidebarSearchInput');
  readonly findInput = viewChild<ElementRef<HTMLInputElement>>('findInput');
  readonly canvasScroll = viewChild<ElementRef<HTMLElement>>('canvasScroll');
  readonly docTitleInput = viewChild<ElementRef<HTMLTextAreaElement>>('docTitleInput');
  readonly plainTextarea = viewChild<ElementRef<HTMLTextAreaElement>>('plainTextarea');

  /** On a phone the example in brackets wouldn't fit beside "Add many" */
  addPlaceholder(note: Note): string {
    const text = note.category === 'grocery' ? this.i18n.t().addGroceryPlaceholder : this.i18n.t().addItemPlaceholder;
    return this.isMobileViewport() ? text.replace(/ \(.*\)/, '') : text;
  }
  /** The collection's controls, folded away on a phone */
  readonly colSettingsOpen = signal(false);
  readonly phoneListOpen = computed(() => this.isMobileViewport() && this.mobileEditorOpen() && this.store.showWorkspace());
  readonly isMobileViewport = signal(typeof window !== 'undefined' ? window.innerWidth <= 920 : false);
  readonly desktopView = signal<'split' | 'board'>(
    localStorage.getItem(DESKTOP_VIEW_KEY) === 'board' ? 'board' : 'split'
  );

  /** Focus / Board chosen by the user: remembered across visits, and Back switches it back. */
  chooseDesktopView(view: 'split' | 'board'): void {
    if (view === this.desktopView() && !this.boardNoteId()) return;
    this.navigate({ view, boardNote: null });
  }

  /** The list opened from a board card: shown in a dialog over the board instead of switching to Focus */
  readonly boardNoteId = signal<string | null>(null);
  readonly filterMode = signal<'all' | 'shared'>('all');
  readonly search = signal('');
  readonly selectedCollectionId = signal<string | null>(null);
  readonly selectedNoteId = signal<string | null>(null);
  readonly mobileEditorOpen = signal(false);
  readonly showDocSettings = signal(false);
  /** "Add many" is open for this list */
  readonly addManyTo = signal<string | null>(null);
  /** The hint about "Add many" is shown until it is closed or "Add many" has been used. */
  readonly addManyHintSeen = signal(localStorage.getItem(ADD_MANY_HINT_SEEN_KEY) === '1');
  /** Choosing where the open list, or its items, should go */
  readonly picker = signal<{ kind: 'move' | 'send'; noteId: string } | null>(null);
  readonly showNewSheet = signal(false);
  readonly collectionDialog = signal<{ mode: 'create'; moveNoteId?: string } | { mode: 'rename'; col: NoteCollection } | null>(null);
  readonly collectionDialogTitle = signal('');
  readonly showFind = signal(false);
  readonly findQuery = signal('');
  private findMatchCursor = -1;
  readonly archivedOpen = signal(false);
  readonly groupByAisle = signal(true);
  readonly doneExpanded = signal(false);
  readonly rawMode = signal(false);
  readonly rawDraft = signal('');
  readonly quickDraft = signal('');
  readonly editorDraft = signal('');
  /** The list `editorDraft` was typed in (null when it is empty) */
  private draftNote: Note | null = null;
  readonly editingRowId = signal<string | null>(null);
  /** " — 2 liter (Arla)": what follows the name in the item being edited, kept out of the field */
  private readonly editingRest = signal('');
  readonly amountFor = signal<{ noteId: string; itemId: string } | null>(null);
  readonly amountItem = computed(() => {
    const at = this.amountFor();
    const note = at && this.store.notes().find((n) => n.id === at.noteId);
    const item = note?.parsed.items.find((i) => i.id === at?.itemId);
    if (!note || !item) return null;
    const details = this.itemDetails(note, item.text);
    const known = note.category === 'grocery' ? this.groceryHistory.of(item.text) : undefined;
    const grocery = note.category === 'grocery' ? { comment: details.note ?? '', favorite: Boolean(known?.favorite), everyDays: known?.everyDays ?? null } : null;
    return { note, item, name: details.name, amount: details.quantity ?? '', grocery };
  });

  private readonly localToast = signal<{ message: string; actionLabel?: string; onAction?: () => void } | null>(null);
  private undoRemovedNoteId: string | null = null;
  /** With where in the list they were */
  private undoRemovedItems: { index: number; item: ListItem }[] = [];

  readonly activeToast = computed(() => {
    const local = this.localToast();
    if (local) return local;
    const deletedNote = this.store.deletedNoteUndo();
    if (deletedNote) {
      return {
        message: this.i18n.t().noteDeleted,
        actionLabel: this.i18n.t().undo,
        onAction: () => {
          void this.store.undoDeleteNote().then(() => {
            this.selectedNoteId.set(deletedNote.id);
          });
        },
      };
    }
    return null;
  });

  // Stable visual ordering so editing/checking items NEVER makes sidebar rows jump around
  private readonly stableOrder = new Map<string, number>();
  private readonly orderRevision = signal(0);
  private orderCounter = 0;
  private minOrder = 0;
  private readonly initialView = this.desktopView();
  /** Snapshots of the history entries made in this page load, by index, to tell whether Back is the way "up" */
  private readonly navEntries: NavSnapshot[] = [];
  private navIdx = 0;
  /** A collection / list named in the address at load, opened once it has loaded */
  private readonly urlTarget = signal<{ col: string | null; note: string | null } | null>(null);
  private urlTargetSawSync = false;
  private toastTimer: ReturnType<typeof setTimeout> | null = null;
  private titleOpTimer: ReturnType<typeof setTimeout> | null = null;
  private textOpTimer: ReturnType<typeof setTimeout> | null = null;
  private draftOpTimer: ReturnType<typeof setTimeout> | null = null;

  readonly allColors = NOTE_COLORS;
  readonly allCategories = NOTE_CATEGORIES;
  readonly allTypes: NoteType[] = ['checklist', 'bullet', 'text'];

  readonly primaryPeer = computed(() => {
    const peers = this.store.live.watchers();
    const first = peers.find((p) => p.editing) ?? peers[0];
    if (!first) return null;
    return peers.length > 1 ? { ...first, name: `${first.name} +${peers.length - 1}` } : first;
  });

  readonly peerDraftEntries = computed(() =>
    Object.entries(this.store.peerDrafts())
      .filter(([, entry]) => entry.text.trim().length > 0)
      .map(([key, entry]) => ({ key, name: entry.name, text: entry.text }))
  );

  readonly allActiveNotes = computed(() => {
    this.orderRevision();
    const active = this.store.notes().filter((n) => !n.parsed.isArchived);
    const unranked = active
      .filter((n) => !this.stableOrder.has(n.id))
      .sort((a, b) => b.updatedAt - a.updatedAt);
    for (const n of unranked) {
      this.stableOrder.set(n.id, this.orderCounter++);
    }
    return [...active].sort((a, b) => {
      const pinDiff = Number(b.isPinned) - Number(a.isPinned);
      if (pinDiff !== 0) return pinDiff;
      return (this.stableOrder.get(a.id) ?? 0) - (this.stableOrder.get(b.id) ?? 0);
    });
  });

  readonly sharedNotesCount = computed(() => this.allActiveNotes().filter((n) => this.isSharedNote(n)).length);

  readonly filteredCollections = computed(() => {
    const mode = this.filterMode();
    return this.store.collections().filter((c) => {
      if (mode === 'shared') return c.shareDirection !== 'personal' || c.sharedWith.length > 0;
      return true;
    });
  });

  readonly selectedCollection = computed<NoteCollection | null>(() => {
    const id = this.selectedCollectionId();
    return id ? (this.store.collections().find((c) => c.id === id) ?? null) : null;
  });

  /** Collections shown as folders at the top level (like the app's home): open one to see its lists */
  readonly browseCollections = computed<NoteCollection[]>(() => {
    if (this.selectedCollectionId()) return [];
    const q = this.search().trim().toLowerCase();
    return this.filteredCollections()
      .filter((c) => !q || c.title.toLowerCase().includes(q))
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned));
  });

  readonly pinnedCollections = computed(() => this.browseCollections().filter((c) => c.isPinned));
  readonly otherCollections = computed(() => this.browseCollections().filter((c) => !c.isPinned));
  /** Pinned lists have their own section at the top level, above the collections; inside a collection they just come first */
  readonly pinnedNotes = computed(() => (this.selectedCollectionId() ? [] : this.visibleNotes().filter((n) => n.isPinned)));
  readonly feedNotes = computed(() => (this.selectedCollectionId() ? this.visibleNotes() : this.visibleNotes().filter((n) => !n.isPinned)));

  /** The board in the same order */
  readonly boardEntries = computed<{ id: string; col?: NoteCollection; note?: Note }[]>(() => {
    const cols = (list: NoteCollection[]) => list.map((col) => ({ id: `c_${col.id}`, col }));
    const notes = (list: Note[]) => list.map((note) => ({ id: note.id, note }));
    return [...cols(this.pinnedCollections()), ...notes(this.pinnedNotes()), ...cols(this.otherCollections()), ...notes(this.feedNotes())];
  });

  /** For "5 min ago" */
  private readonly now = signal(Date.now());

  changedAgo(note: Note): string {
    return relativeTime(note.updatedAt, this.now(), this.i18n.t(), this.i18n.lang());
  }

  readonly visibleNotes = computed(() => {
    const q = this.search().trim().toLowerCase();
    const mode = this.filterMode();
    const colId = this.selectedCollectionId();
    // At the top level a list inside a shown collection lives in that folder; a search looks everywhere
    const folderIds = new Set(colId || q ? [] : this.filteredCollections().map((c) => c.id));
    return this.allActiveNotes().filter((n) => {
      if (colId && n.collectionId !== colId) return false;
      if (n.collectionId && folderIds.has(n.collectionId)) return false;
      if (mode === 'shared' && !this.isSharedNote(n)) return false;
      return this.store.matchesNoteQuery(n, q);
    });
  });

  /** A search looks in the archive too */
  readonly shownArchived = computed(() => {
    const q = this.search().trim().toLowerCase();
    return this.store.archivedNotes().filter((n) => this.store.matchesNoteQuery(n, q));
  });

  readonly quickTargetNote = computed(() => {
    const colId = this.selectedCollectionId();
    const pool = (colId ? this.visibleNotes() : this.allActiveNotes()).filter((n) => n.canEdit !== false);
    return (
      pool.find((n) => n.type === 'checklist' && n.category === 'grocery' && n.isPinned) ??
      pool.find((n) => n.type === 'checklist' && n.category === 'grocery') ??
      pool.find((n) => n.type === 'checklist') ??
      null
    );
  });

  readonly selectedNote = computed<Note | null>(() => {
    const id = this.selectedNoteId();
    if (id) {
      const found = this.store.notes().find((n) => n.id === id);
      if (found) return found;
    }
    return this.visibleNotes()[0] ?? this.allActiveNotes()[0] ?? null;
  });

  constructor() {
    // Auto-lock the initial desktop note so typing in sidebar search never swaps the open editor
    effect(() => {
      const id = this.selectedNoteId();
      const notes = this.store.notes();
      if (id && notes.some((n) => n.id === id)) return;
      const first = this.allActiveNotes()[0];
      if (first) {
        this.selectedNoteId.set(first.id);
      }
    });

    // Only keep LiveSync room open when the user is actually viewing/editing a note (not on landing, mobile feed, or Board view)
    effect(() => {
      if (!this.store.showWorkspace()) {
        this.store.editingNoteId.set(null);
        return;
      }
      const isEditingSurfaceVisible = this.isMobileViewport()
        ? this.mobileEditorOpen()
        : this.desktopView() === 'split' || Boolean(this.boardNoteId());
      const note = isEditingSurfaceVisible ? this.selectedNote() : null;
      this.store.editingNoteId.set(note?.id ?? null);
    });

    // Leaving a list (or closing it) with something still typed in the add field adds it, instead of losing it
    effect(() => {
      const shownId = this.store.editingNoteId();
      const notes = this.store.notes();
      const from = this.draftNote;
      if (!from) return;
      const note = notes.find((n) => n.id === from.id || (Boolean(n.driveFileId) && n.driveFileId === from.driveFileId));
      untracked(() => {
        if (!note) this.clearDraft(); // the list was deleted
        else if (note.id === shownId) this.draftNote = note; // may have got its cloud id
        else if (note.id !== this.selectedNote()?.id || !shownId) this.addLeftDraft();
      });
    });

    // A list deleted (or moved away) while open on the board closes its dialog
    effect(() => {
      const id = this.boardNoteId();
      if (id && !this.store.notes().some((n) => n.id === id)) untracked(() => this.closeBoardNote());
    });

    if (typeof window !== 'undefined') {
      const existing = window.history.state as Partial<NavSnapshot> | null;
      // Keep the entry's place in the history after a reload
      if (existing?.samlistNav) this.navIdx = existing.idx ?? 0;
      const params = new URLSearchParams(window.location.search);
      const col = params.get('c');
      const note = params.get('l');
      if (window.location.pathname === '/' && (col || note)) {
        this.urlTarget.set({ col, note });
        setTimeout(() => this.urlTarget.set(null), 20000); // never found: stop waiting
      }
      this.recordEntry('replace');
    }

    // Open what the address names as soon as it is loaded (cached lists: right away; else after the first sync)
    effect(() => {
      const target = this.urlTarget();
      const notes = this.store.notes();
      const collections = this.store.collections();
      const syncing = this.store.syncing();
      if (!target) return;
      const col = target.col && collections.some((c) => c.id === target.col) ? target.col : null;
      const note = target.note && notes.some((n) => n.id === target.note) ? target.note : null;
      const missing = (target.col && !col) || (target.note && !note);
      if (syncing) this.urlTargetSawSync = true;
      if (missing && !(this.urlTargetSawSync && !syncing)) return; // wait for the lists to load
      untracked(() => {
        this.urlTarget.set(null);
        if (col) this.selectedCollectionId.set(col);
        if (note) {
          if (!this.isMobileViewport() && this.desktopView() === 'board') this.boardNoteId.set(note);
          this.openNote(note);
        }
        this.recordEntry('replace');
      });
    });

    // Keep the address in step with what is shown (switching lists in Focus changes it without a new entry)
    effect(() => {
      this.selectedNoteId();
      this.selectedCollectionId();
      this.boardNoteId();
      this.mobileEditorOpen();
      this.desktopView();
      this.isMobileViewport();
      untracked(() => {
        if (this.urlTarget() || typeof window === 'undefined') return;
        const state = window.history.state as Partial<NavSnapshot> | null;
        if (!state?.samlistNav) return;
        const url = this.urlForCurrentView();
        if (url && url !== window.location.pathname + window.location.search) this.recordEntry('replace');
      });
    });

    const clock = setInterval(() => !document.hidden && this.now.set(Date.now()), 30_000);
    // Something changed after the clock last ticked: it is "just now", not still "1 min ago" from before
    effect(() => {
      this.store.notes();
      this.now.set(Date.now());
    });

    this.destroyRef.onDestroy(() => {
      clearInterval(clock);
      this.addLeftDraft();
      this.clearOpTimers();
      this.store.closeEditor();
      if (this.toastTimer) clearTimeout(this.toastTimer);
    });
  }

  @HostListener('window:resize')
  onWindowResize(): void {
    if (typeof window !== 'undefined') {
      this.isMobileViewport.set(window.innerWidth <= 920);
    }
  }

  @HostListener('window:popstate', ['$event'])
  onWindowPopState(event?: PopStateEvent): void {
    const state = (event?.state ?? null) as Partial<NavSnapshot> | null;
    // An entry made outside this model (first page load, OAuth / share-link redirects) is the plain start view
    const snap: NavSnapshot = state?.samlistNav
      ? (state as NavSnapshot)
      : { samlistNav: 1, idx: 0, view: this.initialView, col: null, boardNote: null, mobileNote: null };
    this.navIdx = snap.idx;
    this.navEntries[snap.idx] = snap;
    this.applySnapshot(snap);
  }

  private snapshot(): NavSnapshot {
    return {
      samlistNav: 1,
      idx: this.navIdx,
      view: this.desktopView(),
      col: this.selectedCollectionId(),
      boardNote: this.boardNoteId(),
      mobileNote: this.mobileEditorOpen() ? this.selectedNoteId() : null,
    };
  }

  private recordEntry(mode: 'push' | 'replace'): void {
    if (typeof window === 'undefined') return;
    if (mode === 'push') this.navIdx += 1;
    const snap = this.snapshot();
    this.navEntries[this.navIdx] = snap;
    if (mode === 'push') this.navEntries.length = this.navIdx + 1; // a new entry drops the old forward history
    // While the address still names something to open, leave it alone
    const url = this.urlTarget() ? undefined : (this.urlForCurrentView() ?? undefined);
    if (mode === 'push') window.history.pushState(snap, '', url);
    else window.history.replaceState(snap, '', url);
  }

  /** The address for what is shown now; null off the home page (e.g. while a share link is being opened) */
  private urlForCurrentView(): string | null {
    if (typeof window === 'undefined' || window.location.pathname !== '/') return null;
    if (!this.store.showWorkspace()) return '/';
    const note = this.isMobileViewport()
      ? this.mobileEditorOpen()
        ? this.selectedNoteId()
        : null
      : this.desktopView() === 'board'
        ? this.boardNoteId()
        : this.selectedNoteId();
    return urlFor(this.selectedCollectionId(), note);
  }

  /** Moves to a new view and records it, so Back returns to the current one */
  private navigate(change: Partial<Omit<NavSnapshot, 'samlistNav' | 'idx'>>, mode: 'push' | 'replace' = 'push'): void {
    this.urlTarget.set(null); // the user moved on before the addressed list loaded
    this.applySnapshot({ ...this.snapshot(), ...change });
    this.recordEntry(mode);
  }

  /**
   * Goes "up" (out of a collection, closing a dialog or the mobile editor). When the previous entry is exactly that
   * view, this is a plain Back, so the history doesn't fill with copies; otherwise a new entry is made.
   */
  private navigateUp(change: Partial<Omit<NavSnapshot, 'samlistNav' | 'idx'>>, fallback: 'push' | 'replace'): void {
    const target = { ...this.snapshot(), ...change };
    const prev = this.navEntries[this.navIdx - 1];
    const same =
      prev &&
      prev.view === target.view &&
      prev.col === target.col &&
      prev.boardNote === target.boardNote &&
      prev.mobileNote === target.mobileNote;
    if (same && typeof window !== 'undefined') {
      this.applySnapshot(target); // right away; the popstate that follows applies the same view
      window.history.back();
      return;
    }
    this.navigate(change, fallback);
  }

  private applySnapshot(snap: NavSnapshot): void {
    const noteExists = (id: string | null) => Boolean(id && this.store.notes().some((n) => n.id === id));
    if (snap.view !== this.desktopView()) {
      this.desktopView.set(snap.view);
      localStorage.setItem(DESKTOP_VIEW_KEY, snap.view);
    }
    const col = snap.col && this.store.collections().some((c) => c.id === snap.col) ? snap.col : null;
    if (col !== this.selectedCollectionId()) {
      this.editingRowId.set(null);
      this.selectedCollectionId.set(col);
    }
    const boardNote = snap.view === 'board' && noteExists(snap.boardNote) ? snap.boardNote : null;
    if (boardNote !== this.boardNoteId()) {
      if (boardNote) this.openNote(boardNote);
      else this.flushOpenNote();
      this.boardNoteId.set(boardNote);
    }
    const mobileNote = noteExists(snap.mobileNote) ? snap.mobileNote : null;
    if (mobileNote && (!this.mobileEditorOpen() || this.selectedNoteId() !== mobileNote)) {
      this.selectedNoteId.set(mobileNote);
      this.mobileEditorOpen.set(true);
    } else if (!mobileNote && this.mobileEditorOpen()) {
      this.flushOpenNote();
      this.mobileEditorOpen.set(false);
    }
  }

  private flushOpenNote(): void {
    this.clearOpTimers();
    const id = this.selectedNoteId();
    if (id) void this.store.flushPendingNoteSave(id);
  }

  /** The logo goes home: out of any collection, dialog or open editor */
  onBrandClick(): void {
    if (!this.selectedCollectionId() && !this.boardNoteId() && !this.mobileEditorOpen()) return;
    this.navigateUp({ col: null, boardNote: null, mobileNote: null }, 'push');
  }

  /** Opens a collection like a folder; Back returns to the previous view */
  openCollection(colId: string): void {
    if (this.selectedCollectionId() === colId) return;
    this.colSettingsOpen.set(false);
    this.openCollectionFolderId = this.store.collections().find((c) => c.id === colId)?.driveFolderId ?? null;
    this.search.set('');
    // Switching straight between collections replaces the entry, so Back still leads out of them
    this.navigate({ col: colId, boardNote: null }, this.selectedCollectionId() ? 'replace' : 'push');
    const canvas = this.canvasScroll()?.nativeElement;
    if (canvas && this.desktopView() === 'board') canvas.scrollTop = 0;
  }

  leaveCollection(): void {
    if (!this.selectedCollectionId()) return;
    this.navigateUp({ col: null, boardNote: null }, 'push');
  }

  openBoardNote(id: string): void {
    this.navigate({ boardNote: id });
  }

  closeBoardNote(): void {
    if (!this.boardNoteId()) return;
    this.navigateUp({ boardNote: null }, 'replace');
  }

  collectionNotes(colId: string): Note[] {
    return this.allActiveNotes().filter((n) => n.collectionId === colId);
  }

  listsCountLabel(n: number): string {
    return n === 1 ? this.i18n.t().listsCountOne : this.i18n.t().listsCountMany(n);
  }

  /** The collection a list sits in, shown when the list appears outside it (search results) */
  noteCollectionTitle(note: Note): string | null {
    if (!note.collectionId || this.selectedCollectionId() === note.collectionId) return null;
    return this.store.collections().find((c) => c.id === note.collectionId)?.title ?? null;
  }

  sidebarEmptyMessage(): string {
    if (this.search().trim()) {
      return this.i18n.t().noListsMatchedSearch;
    }
    if (this.selectedCollection()) {
      return this.i18n.t().emptyCollection;
    }
    if (this.filterMode() === 'shared') {
      return this.i18n.t().emptyShared;
    }
    return this.i18n.t().emptyAll;
  }

  /** Collections a list can be moved to (and the one it is in) */
  moveTargets(note: Note): NoteCollection[] {
    return this.store
      .collections()
      .filter((c) => c.id === note.collectionId || (c.canEdit !== false && !this.collectionLinkStopped(c) && this.store.moves.canMove(note)));
  }

  readonly pickerRows = computed<PickerRow[]>(() => {
    const p = this.picker();
    const note = p && this.store.notes().find((n) => n.id === p.noteId);
    if (!p || !note) return [];
    const t = this.i18n.t();
    if (p.kind === 'send') {
      return this.otherActiveNotes(note.id).map((n) => ({ id: n.id, label: n.title || t.types[n.type] }));
    }
    const cols = this.moveTargets(note).sort((a, b) => a.title.localeCompare(b.title, this.i18n.lang()));
    return [
      { id: '', label: t.noCollection, current: !note.collectionId, testId: 'move-to-no-collection' },
      ...cols.map((c) => ({
        id: c.id,
        label: c.title,
        current: c.id === note.collectionId,
        hint: this.store.collectionLinks.isShared(c) ? t.sharedBadge : undefined,
        testId: 'move-to-collection',
      })),
    ];
  });

  openPicker(kind: 'move' | 'send', note: Note): void {
    this.showDocSettings.set(false);
    this.picker.set({ kind, noteId: note.id });
  }

  onPicked(id: string): void {
    const p = this.picker();
    this.picker.set(null);
    const note = p && this.store.notes().find((n) => n.id === p.noteId);
    if (!p || !note) return;
    if (p.kind === 'move') {
      this.store.moves.request([note.id], id || null);
      return;
    }
    const res = this.store.noteActions.sendItemsToNote(note, id);
    if (res) this.showToast(this.i18n.t().sentToList(res.count, res.targetTitle));
  }

  /** "New collection" while moving a list: the list goes into it, and stays open */
  createCollectionFor(noteId: string): void {
    this.picker.set(null);
    this.collectionDialogTitle.set('');
    this.collectionDialog.set({ mode: 'create', moveNoteId: noteId });
  }

  @HostListener('document:click', ['$event'])
  closeMenuOutside(event: MouseEvent): void {
    if (this.showDocSettings() && !(event.target as Element | null)?.closest?.('.nx-menu-wrap')) this.showDocSettings.set(false);
  }

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (event.defaultPrevented || !this.store.showWorkspace()) return;
    const hasShareModal = Boolean(
      this.store.sharingNoteId() || this.store.sharingCollectionId() || this.store.moves.pickingFor() || this.store.moves.pending() || this.picker() || this.addManyTo() || this.amountItem()
    );
    if (hasShareModal) return;

    if (event.key === 'Escape') {
      if (this.showNewSheet()) {
        this.showNewSheet.set(false);
      } else if (this.showDocSettings()) {
        this.showDocSettings.set(false);
      } else if (this.showFind()) {
        this.toggleFind();
      } else if (this.boardNoteId()) {
        this.closeBoardNote();
      } else if (this.mobileEditorOpen()) {
        this.closeMobileEditor();
      }
      return;
    }

    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
      const sidebarVisible = this.isMobileViewport() ? !this.mobileEditorOpen() : this.desktopView() === 'split';
      if (sidebarVisible) {
        event.preventDefault();
        this.sidebarSearchInput()?.nativeElement.focus();
      }
      return;
    }

    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'f') {
      const editorVisible =
        (this.isMobileViewport() ? this.mobileEditorOpen() : this.desktopView() === 'split' || Boolean(this.boardNoteId())) &&
        Boolean(this.selectedNote());
      if (editorVisible) {
        event.preventDefault();
        this.showFind.set(true);
        setTimeout(() => this.findInput()?.nativeElement.focus(), 20);
      }
    }
  }

  private clearOpTimers(): void {
    if (this.titleOpTimer) {
      clearTimeout(this.titleOpTimer);
      this.titleOpTimer = null;
    }
    if (this.textOpTimer) {
      clearTimeout(this.textOpTimer);
      this.textOpTimer = null;
    }
    if (this.draftOpTimer) {
      clearTimeout(this.draftOpTimer);
      this.draftOpTimer = null;
    }
  }

  private rankAtTop(noteId: string): void {
    this.stableOrder.set(noteId, --this.minOrder);
    this.orderRevision.update((v) => v + 1);
  }

  readonly cloudModalOpen = signal(false);
  private readonly joinedNoticeEffect = effect(() => {
    const title = this.store.joinedNotice();
    if (!title) return;
    untracked(() => {
      this.store.joinedNotice.set(null);
      this.showToast(this.i18n.t().joinedSharedList(title));
    });
  });
  private readonly movedEffect = effect(() => {
    const notice = this.store.moves.notice();
    if (!notice) return;
    untracked(() => {
      this.store.moves.notice.set(null);
      const undo = notice.undo;
      this.showToast(
        notice.message,
        undo
          ? {
              actionLabel: this.i18n.t().undo,
              onAction: () => {
                this.dismissToast();
                undo();
              },
            }
          : {}
      );
    });
  });
  private readonly collectionJoinedEffect = effect(() => {
    const notice = this.store.collectionJoinedNotice();
    if (!notice) return;
    untracked(() => {
      this.store.collectionJoinedNotice.set(null);
      this.showToast(this.i18n.t().joinedSharedCollection(notice.title));
    });
  });
  /**
   * A collection can get a new id when it comes back from the cloud (e.g. Dropbox, right after it was made): follow the
   * open collection to its new id by its cloud folder instead of dropping back to the top level.
   */
  private openCollectionFolderId: string | null = null;
  private readonly followRenamedCollectionEffect = effect(() => {
    const id = this.selectedCollectionId();
    const cols = this.store.collections();
    untracked(() => {
      if (!id) {
        this.openCollectionFolderId = null;
        return;
      }
      const current = cols.find((c) => c.id === id);
      if (current) {
        this.openCollectionFolderId = current.driveFolderId;
        return;
      }
      const moved = this.openCollectionFolderId ? cols.find((c) => c.driveFolderId === this.openCollectionFolderId) : undefined;
      if (moved) {
        this.selectedCollectionId.set(moved.id);
        this.recordEntry('replace');
      }
    });
  });
  /** A collection link was opened: show that collection */
  private readonly openCollectionRequestEffect = effect(() => {
    const req = this.store.openCollectionRequest();
    if (!req || !this.store.showWorkspace()) return;
    const col = this.store
      .collections()
      .find((c) => c.id === req.id || (Boolean(req.folderId) && c.driveFolderId === req.folderId));
    if (!col) return;
    untracked(() => {
      this.store.openCollectionRequest.set(null);
      if (this.mobileEditorOpen()) this.closeMobileEditor();
      this.openCollection(col.id);
    });
  });
  private readonly openRequestEffect = effect(() => {
    const id = this.store.openNoteRequest();
    if (!id || !this.store.notes().some((n) => n.id === id)) return;
    untracked(() => {
      this.store.openNoteRequest.set(null);
      this.openNote(id);
    });
  });
    readonly guestCloudPromptDismissed = signal(localStorage.getItem(GUEST_CLOUD_PROMPT_DISMISSED_KEY) === '1');

  dismissGuestCloudPrompt(): void {
    localStorage.setItem(GUEST_CLOUD_PROMPT_DISMISSED_KEY, '1');
    this.guestCloudPromptDismissed.set(true);
  }
  onLeaveSharedLink(note: Note): void {
    // In a shared collection, a list you didn't make leaves the collection for everyone
    const col = this.sharedLinkCollectionOf(note);
    const msg = col
      ? this.i18n.t().confirmRemoveFromSharedCollection(note.title || this.i18n.t().types[note.type], col.title)
      : this.i18n.t().confirmLeaveList(note.title);
    if (window.confirm(msg)) {
      this.store.links.leaveJoinedShareLink(note.id);
    }
  }

  /** The collection a list is in, when that collection is shared by link and still live */
  sharedLinkCollectionOf(note: Note): NoteCollection | null {
    const col = note.collectionId ? this.store.collections().find((c) => c.id === note.collectionId) : undefined;
    const link = this.store.collectionLinks.linkFor(col);
    if (!col || !link) return null;
    return link.role === 'joined' && link.record.revoked ? null : col;
  }

  /** Shared by email, or by link (as owner or member) */
  isCollectionShared(col: NoteCollection): boolean {
    return col.sharedWith.length > 0 || col.shareDirection !== 'personal' || Boolean(this.store.collectionLinks.linkFor(col));
  }

  /** You joined this collection by link and its owner stopped sharing it */
  collectionLinkStopped(col: NoteCollection): boolean {
    const link = this.store.collectionLinks.linkFor(col);
    return link?.role === 'joined' && link.record.revoked;
  }

  isJoinedCollection(col: NoteCollection): boolean {
    return this.store.collectionLinks.linkFor(col)?.role === 'joined';
  }

  /** Leave a collection you joined by link (or clear one whose owner stopped sharing it) */
  leaveSharedCollection(col: NoteCollection): void {
    if (!this.collectionLinkStopped(col) && !window.confirm(this.i18n.t().confirmLeaveCollection(col.title))) return;
    void this.store.collectionLinks.leave(col.id).then(() => {
      if (!this.store.collections().some((c) => c.id === col.id)) this.leaveCollection();
    });
  }

  onDisconnectDrive(): void {
    if (!window.confirm(this.i18n.t().confirmDisconnect)) return;
    this.clearOpTimers();
    this.stableOrder.clear();
    this.orderCounter = 0;
    this.minOrder = 0;
    this.orderRevision.update((v) => v + 1);
    this.selectedNoteId.set(null);
    this.selectedCollectionId.set(null);
    this.boardNoteId.set(null);
    this.mobileEditorOpen.set(false);
    this.recordEntry('replace');
    this.store.disconnectDrive();
  }

  isSharedNote(note: Note): boolean {
    return note.shareDirection !== 'personal' || note.sharedWith.length > 0;
  }

  sharedDetails(direction: string, ownerName: string | null, sharedWith: string[]): string {
    const parts: string[] = [];
    if (direction === 'shared_with_me') {
      parts.push(this.i18n.t().sharedBy(ownerName || 'Partner'));
    }
    if (sharedWith.length > 0) {
      parts.push(sharedWith.join(', '));
    }
    return parts.join(' · ') || this.i18n.t().sharedBadge;
  }

  notesInCollectionCount(colId: string): number {
    return this.allActiveNotes().filter((n) => n.collectionId === colId).length;
  }

  otherActiveNotes(noteId: string): Note[] {
    return this.store.otherActiveNotesFor(noteId);
  }

  compactPreview(note: Note): string {
    if (note.type === 'text') {
      return note.parsed.plainText.trim().split('\n')[0] || (this.i18n.t().emptyNote);
    }
    const all = this.itemsOf(note);
    const active = all.filter((i) => !i.isChecked).map((i) => i.text);
    if (active.length === 0) {
      return all.length > 0 ? this.i18n.t().allDoneTitle : (this.i18n.t().emptyList);
    }
    return active.slice(0, 3).join(' · ');
  }


  renameCollection(col: NoteCollection): void {
    this.collectionDialogTitle.set(col.title);
    this.collectionDialog.set({ mode: 'rename', col });
  }

  async submitCollectionDialog(): Promise<void> {
    const dlg = this.collectionDialog();
    const title = this.collectionDialogTitle().trim();
    if (!dlg || !title) return;
    this.collectionDialog.set(null);
    this.collectionDialogTitle.set('');
    if (dlg.mode === 'rename') {
      await this.store.renameCollection(dlg.col, title);
    } else {
      const beforeIds = new Set(this.store.collections().map((c) => c.id));
      const viewing = this.store.activeCollectionId();
      const creating = this.store.createCollection(title);
      const created = this.store.collections().find((c) => !beforeIds.has(c.id));
      if (dlg.moveNoteId) {
        this.store.activeCollectionId.set(viewing);
        if (created) this.store.moves.request([dlg.moveNoteId], created.id);
        return;
      }
      await creating;
      this.store.activeCollectionId.set(null);
      if (created) this.openCollection(created.id);
    }
  }

  async deleteCollection(col: NoteCollection): Promise<void> {
    await this.store.deleteCollection(col);
    if (!this.store.collections().some((c) => c.id === col.id)) {
      this.leaveCollection();
    }
  }

  openNote(id: string): void {
    const prevId = this.selectedNoteId();
    if (this.draftNote && this.draftNote.id !== id) this.addLeftDraft();
    if (prevId && prevId !== id) {
      this.clearOpTimers();
      void this.store.flushPendingNoteSave(prevId);
    }
    const isMobile = this.isMobileViewport();
    const wasMobileClosed = isMobile && !this.mobileEditorOpen();
    this.selectedNoteId.set(id);
    if (isMobile) {
      this.mobileEditorOpen.set(true);
      if (wasMobileClosed) this.recordEntry('push'); // phone Back closes the editor
    }
    this.showDocSettings.set(false);
    this.rawMode.set(false);
    this.showFind.set(false);
    this.findQuery.set('');
    this.editingRowId.set(null);
    this.movingRowId.set(null);
    this.addToGroupId.set(null);
    this.namingGroup.set(false);
    const canvas = this.canvasScroll()?.nativeElement;
    if (canvas) canvas.scrollTop = 0;
  }

  closeMobileEditor(): void {
    if (!this.mobileEditorOpen()) return;
    this.navigateUp({ mobileNote: null }, 'replace');
  }

  /** From the board dialog: continue in Focus (Back returns to the board with the list open) */
  openInFocus(id: string): void {
    this.navigate({ view: 'split', boardNote: null });
    this.openNote(id);
  }

  /** Types the note handed to the shared editor template (template contexts are untyped) */
  asNote(note: unknown): Note {
    return note as Note;
  }

  /** A list just made or duplicated: on the board it opens over the board, otherwise in the editor */
  private showCreatedNote(id: string): void {
    if (!this.isMobileViewport() && this.desktopView() === 'board') this.openBoardNote(id);
    else this.openNote(id);
  }

  /** What is on the list, without the group headings */
  itemsOf(note: Note): ListItem[] {
    return withoutGroups(note.parsed.items);
  }

  private readonly checkedCache = new WeakMap<ListItem[], { marks: CheckMarks; keys: Map<string, string> }>();

  /** Who ticked it off, in a list shared by link; null when nobody knows */
  checkedBy(note: Note, item: ListItem): string | null {
    const marks = note.shareLinkRoomId ? this.store.shareLinks.checkedBy()[note.id] : undefined;
    if (!marks) return null;
    let cached = this.checkedCache.get(note.parsed.items);
    if (cached?.marks !== marks) {
      const items = this.itemsOf(note);
      const keys = itemKeys(items);
      cached = { marks, keys: new Map(items.map((i, at) => [i.id, keys[at]])) };
      this.checkedCache.set(note.parsed.items, cached);
    }
    const mark = marks[cached.keys.get(item.id) ?? ''];
    if (!mark) return null;
    const me = this.store.shareLinks.myMark(this.store.links.myShareName(''));
    return mark.by === me.by || (mark.name && mark.name === me.name) ? this.i18n.t().you : mark.name || this.i18n.t().someone;
  }

  doneCount(note: Note): number {
    return note.parsed.items.filter((i) => i.isChecked).length;
  }

  progressFor(note: Note): number {
    const total = this.itemsOf(note).length;
    return total === 0 ? 0 : Math.round((this.doneCount(note) / total) * 100);
  }

  allDoneFor(note: Note): boolean {
    return note.type === 'checklist' && this.itemsOf(note).length > 0 && this.itemsOf(note).every((i) => i.isChecked) && !this.findQuery().trim();
  }

  filteredItems(note: Note): ListItem[] {
    const q = this.findQuery().trim().toLowerCase();
    return q ? this.itemsOf(note).filter((i) => i.text.toLowerCase().includes(q)) : note.parsed.items;
  }

  findMatchCount(note: Note): number {
    const q = this.findQuery().trim().toLowerCase();
    if (!q) return 0;
    if (note.type === 'text') {
      return note.parsed.plainText.toLowerCase().split(q).length - 1;
    }
    return this.filteredItems(note).length;
  }

  uncheckedFor(note: Note): ListItem[] {
    return this.filteredItems(note).filter((i) => !i.isChecked);
  }

  checkedFor(note: Note): ListItem[] {
    return this.filteredItems(note).filter((i) => i.isChecked);
  }

  groupedUnchecked(note: Note): { aisle: GroceryAisle; list: ListItem[] }[] {
    const active = withoutGroups(this.uncheckedFor(note));
    return GROCERY_AISLES.map((aisle) => ({
      aisle,
      list: active.filter((it) => this.groceryAisles.classify(it.text) === aisle),
    })).filter((g) => g.list.length > 0);
  }

  readonly groceryAisleList = GROCERY_AISLES;

  /** The aisle the user picked for this item ('' = automatic), for the row's aisle picker. */
  aisleChoiceFor(text: string): string {
    return this.groceryAisles.customAisleFor(text) ?? '';
  }

  autoAisleFor(text: string): GroceryAisle {
    return this.groceryAisles.autoAisle(text);
  }

  /** Remembers the aisle for this item name on this device (every grocery list), with undo. */
  chooseAisle(text: string, value: string): void {
    const previous = this.groceryAisles.customAisleFor(text);
    const next = (value || null) as GroceryAisle | null;
    if (next === previous) return;
    this.groceryAisles.setCustomAisle(text, next);
    const shown = next ?? this.groceryAisles.autoAisle(text);
    this.showToast(this.i18n.t().aisleMoved(parseExistingGroceryItem(text).name, this.i18n.t().aisles[shown]), {
      actionLabel: this.i18n.t().undo,
      onAction: () => this.groceryAisles.setCustomAisle(text, previous),
    });
  }

  urlsFor(note: Note): string[] {
    return extractUrls(note.parsed.plainText).slice(0, 6);
  }

  urlHost(url: string): string {
    try {
      return new URL(url).hostname.replace(/^www\./, '');
    } catch {
      return url.slice(0, 28);
    }
  }

  parseItem(text: string) {
    return parseExistingGroceryItem(text);
  }

  itemDetails(note: Note, text: string): GroceryItemDetails {
    if (note.type !== 'checklist') return { name: text };
    return note.category === 'grocery' ? parseExistingGroceryItem(text) : parsePlainItem(text);
  }

  saveAmount({ amount, grocery }: AmountResult): void {
    const at = this.amountItem();
    this.amountFor.set(null);
    if (!at) return;
    (document.activeElement as HTMLElement | null)?.blur();
    this.editingRowId.set(null);
    const text = grocery ? withDetails(at.item.text, amount, grocery.comment) : withAmount(at.item.text, amount, false);
    if (grocery) this.groceryHistory.setPreferences(text, grocery);
    if (text !== at.item.text) this.updateItemText(at.note, at.item.id, text);
  }

  /** What to offer above a grocery list */
  suggestionsFor(note: Note): { due: GroceryHistoryItem[]; favorites: GroceryHistoryItem[] } {
    const left = this.itemsOf(note).filter((i) => !i.isChecked);
    return grocerySuggestions(this.groceryHistory.history(), left.map((i) => i.text), this.now());
  }

  addSuggested(note: Note, item: GroceryHistoryItem): void {
    this.smartAppendItems(note, [historyItemText(item)], true, false);
  }

  beginRowEdit(note: Note, itemId: string): void {
    const text = note.parsed.items.find((i) => i.id === itemId)?.text ?? '';
    const { name } = this.itemDetails(note, text);
    this.editingRest.set(text.startsWith(name) ? text.slice(name.length) : '');
    this.editingRowId.set(itemId);
    this.emitRowFocus(note, itemId);
  }

  editedName(item: ListItem): string {
    const rest = this.editingRest();
    return this.editingRowId() === item.id && rest && item.text.endsWith(rest) ? item.text.slice(0, -rest.length) : item.text;
  }

  renameItem(note: Note, itemId: string, name: string): void {
    const now = this.current(note, itemId).parsed.items.find((i) => i.id === itemId)?.text ?? '';
    const rest = this.editingRowId() === itemId ? this.editingRest() : '';
    // Not when someone else changed the amount meanwhile: the field then shows all of it
    const keep = name.trim() && (now === '' || now.endsWith(rest));
    this.updateItemText(note, itemId, keep ? name + rest : name);
  }


  peerOnItem(note: Note, itemId: string): string | null {
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    if (idx < 0) return null;
    const match = this.store.liveSync.peers().find((p) => p.focusIndex === idx);
    return match ? match.name : null;
  }

  emitRowFocus(note: Note, itemId: string): void {
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    this.store.live.setLiveFocus(idx >= 0 ? idx : null, null);
  }

  emitRowBlur(note: Note, itemId: string): void {
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    this.store.live.setLiveFocus(null, null, idx >= 0 ? idx : null);
  }

  startRowEdit(note: Note, itemId: string): void {
    this.beginRowEdit(note, itemId);
    setTimeout(() => {
      const el = document.querySelector<HTMLTextAreaElement>(`textarea[data-row-id="${itemId}"]`);
      el?.focus();
    }, 0);
  }

  onTextCursorEvent(event: Event): void {
    const el = event.target as HTMLTextAreaElement | null;
    if (!el) return;
    const pos = el.selectionStart ?? 0;
    const lineNum = el.value.slice(0, pos).split('\n').length;
    this.store.live.setLiveFocus(null, lineNum);
  }

  onFindQueryChange(q: string): void {
    this.findQuery.set(q);
    this.findMatchCursor = -1;
  }

  jumpTextMatch(note: Note, delta: 1 | -1): void {
    const q = this.findQuery().trim().toLowerCase();
    const ta = this.plainTextarea()?.nativeElement;
    if (!q || !ta || note.type !== 'text') return;
    const text = note.parsed.plainText.toLowerCase();
    const starts: number[] = [];
    let pos = 0;
    while (pos <= text.length) {
      const idx = text.indexOf(q, pos);
      if (idx < 0) break;
      starts.push(idx);
      pos = idx + Math.max(1, q.length);
    }
    if (starts.length === 0) return;
    const nextIdx =
      this.findMatchCursor < 0
        ? delta > 0
          ? 0
          : starts.length - 1
        : (this.findMatchCursor + delta + starts.length) % starts.length;
    this.findMatchCursor = nextIdx;
    const start = starts[nextIdx];
    ta.focus();
    ta.setSelectionRange(start, start + q.length);
  }

  toggleFind(): void {
    this.showFind.update((v) => !v);
    if (!this.showFind()) {
      this.findQuery.set('');
    } else {
      setTimeout(() => this.findInput()?.nativeElement.focus(), 20);
    }
  }

  onDraftChange(val: string): void {
    const noteId = this.selectedNote()?.id;
    this.editorDraft.set(val);
    this.draftNote = val.trim() ? this.selectedNote() : null;
    if (this.draftOpTimer) clearTimeout(this.draftOpTimer);
    this.draftOpTimer = setTimeout(() => {
      if (this.selectedNote()?.id === noteId) {
        this.store.live.setLiveDraftActivity(val, true);
      }
    }, 140);
  }

  onQuickCapturePaste(event: ClipboardEvent, note: Note): void {
    const pasted = event.clipboardData?.getData('text/plain') ?? '';
    if (!pasted.includes('\n') && !pasted.includes('\r')) return;
    const lines = splitPastedLines(pasted);
    if (lines.length <= 1) return;
    event.preventDefault();
    this.quickDraft.set('');
    this.smartAppendItems(note, lines, note.id === this.selectedNote()?.id, true);
  }

  onEditorDraftPaste(event: ClipboardEvent, note: Note): void {
    const pasted = event.clipboardData?.getData('text/plain') ?? '';
    if (!pasted.includes('\n') && !pasted.includes('\r')) return;
    const lines = splitPastedLines(pasted);
    if (lines.length <= 1) return;
    event.preventDefault();
    this.clearDraft();
    this.store.live.setLiveDraftActivity('', true);
    this.smartAppendItems(note, lines, true, false);
  }

  submitQuickCapture(note: Note): void {
    const lines = splitPastedLines(this.quickDraft());
    if (lines.length === 0) return;
    this.quickDraft.set('');
    this.smartAppendItems(note, lines, note.id === this.selectedNote()?.id, true);
  }

  private clearDraft(): void {
    this.draftNote = null;
    this.editorDraft.set('');
  }

  /** Adds what was left in the add field to the list it was typed in */
  private addLeftDraft(): void {
    const from = this.draftNote;
    const lines = splitPastedLines(this.editorDraft());
    this.clearDraft();
    const note = from && this.store.notes().find((n) => n.id === from.id);
    if (note && lines.length > 0) this.smartAppendItems(note, lines, false, false);
  }

  addEditorItem(note: Note): void {
    const lines = splitPastedLines(this.editorDraft());
    if (lines.length === 0) return;
    this.clearDraft();
    this.store.live.setLiveDraftActivity('', true);
    this.smartAppendItems(note, lines, true, false);
  }

  /** What makes two items the same thing on this list */
  private itemKey(note: Note, text: string): string {
    const isGrocery = note.type === 'checklist' && note.category === 'grocery';
    return (isGrocery ? parseExistingGroceryItem(text).name : text).trim().toLowerCase();
  }

  private formatNewItem(note: Note, text: string): string {
    if (note.type !== 'checklist' || note.category !== 'grocery') return text;
    const p = parseQuickGroceryInput(text, this.i18n.lang());
    return formatGroceryItem(p.name, p.quantity, p.note);
  }

  readonly isOnAddManyList = computed(() => {
    const note = this.store.notes().find((n) => n.id === this.addManyTo());
    const keys = new Set(note && this.itemsOf(note).filter((i) => !i.isChecked).map((i) => this.itemKey(note, i.text)));
    return (text: string) => Boolean(note) && keys.has(this.itemKey(note!, this.formatNewItem(note!, text)));
  });

  /** Enter after naming a new list goes on to its first item (or the text). */
  onTitleEnter(event: Event, note: Note): void {
    if ((event as KeyboardEvent).isComposing) return;
    event.preventDefault(); // a name is one line, however it wraps
    if (note.parsed.items.length > 0 || note.parsed.plainText.trim()) return;
    const doc = (event.target as HTMLElement).closest('.nx-doc-content');
    const next = doc?.querySelector<HTMLElement>('.nx-add-row input, textarea.nx-doc-textarea');
    next?.focus();
  }

  openAddMany(noteId: string): void {
    this.closeAddManyHint();
    this.addManyTo.set(noteId);
  }

  closeAddManyHint(): void {
    this.addManyHintSeen.set(true);
    localStorage.setItem(ADD_MANY_HINT_SEEN_KEY, '1');
  }

  addMany(texts: string[]): void {
    const note = this.store.notes().find((n) => n.id === this.addManyTo());
    this.addManyTo.set(null);
    if (note) this.smartAppendItems(note, texts, note.id === this.selectedNote()?.id, false);
  }

  /**
   * The list as it is now. A template hands over the list as last drawn, so two quick changes before the next redraw
   * would undo each other.
   */
  private current(note: Note, itemId?: string): Note {
    const now = this.store.notes().find((n) => n.id === note.id);
    if (!now || (itemId && !now.parsed.items.some((i) => i.id === itemId))) return note;
    return now;
  }

  private smartAppendItems(note: Note, lines: string[], emitLive: boolean, showOpenAction: boolean): void {
    note = this.current(note);
    if (note.canEdit === false) return;
    const next = [...note.parsed.items];
    const normalizeKey = (t: string) => this.itemKey(note, t);
    // Socks can be in two groups: only what is in the group being added to counts as there already
    const chosen = next.some((it) => it.id === this.addToGroupId()) ? this.addToGroupId() : null;
    const groupId = chosen ?? next.filter((it) => groupName(it.text) !== null).at(-1)?.id ?? null;
    const inGroup = groupId === null || note.category === 'grocery' ? null : new Set(itemsInGroup(next, groupId).map((it) => it.id));
    let isInserted = false;

    let addedCount = 0;
    let uncheckedName: string | null = null;
    let duplicateName: string | null = null;
    const added: string[] = [];

    for (const rawLine of lines) {
      const itemText = this.formatNewItem(note, rawLine);
      const key = normalizeKey(itemText);
      const checkedIdx = next.findIndex((it) => it.isChecked && (!inGroup || inGroup.has(it.id)) && normalizeKey(it.text) === key);
      const activeExists = next.some((it) => !it.isChecked && (!inGroup || inGroup.has(it.id)) && normalizeKey(it.text) === key);

      if (checkedIdx >= 0) {
        const prevText = next[checkedIdx].text;
        next[checkedIdx] = { ...next[checkedIdx], text: itemText, isChecked: false };
        if (emitLive) {
          this.store.live.sendLiveOp({ op: 'toggle', index: checkedIdx, text: prevText, checked: false });
          if (prevText !== itemText) {
            this.store.live.sendLiveOp({ op: 'edit', index: checkedIdx, was: prevText, text: itemText });
          }
        }
        uncheckedName = itemText;
        added.push(itemText);
        addedCount++;
      } else if (activeExists) {
        duplicateName = itemText;
      } else {
        const item = { id: makeId(), text: itemText, isChecked: false };
        const at = addPosition(next, chosen);
        if (at < next.length) isInserted = true;
        else if (emitLive) this.store.live.sendLiveOp({ op: 'add', text: itemText, checked: false });
        next.splice(at, 0, item);
        inGroup?.add(item.id);
        added.push(itemText);
        addedCount++;
      }
    }

    if (addedCount > 0) {
      if (isInserted && emitLive) {
        this.store.live.sendLiveOp({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
      }
      this.commitNote(note, { items: next }, true);
      if (note.category === 'grocery') this.groceryHistory.added(added);
      const openOpts = showOpenAction && (note.id !== this.selectedNote()?.id || (this.isMobileViewport() && !this.mobileEditorOpen()))
        ? { actionLabel: this.i18n.t().open, onAction: () => this.openNote(note.id) }
        : {};
      if (lines.length > 1) {
        this.showToast(this.i18n.t().itemsPasted(addedCount), openOpts);
      } else if (uncheckedName) {
        this.showToast(this.i18n.t().uncheckedReadded(uncheckedName), openOpts);
      } else if (showOpenAction) {
        this.showToast(
          this.i18n.t().addedTo(note.title || this.i18n.t().types[note.type]),
          openOpts
        );
      }
    } else if (duplicateName) {
      this.showToast(this.i18n.t().alreadyOnList(duplicateName));
    }
  }

  toggleItemInline(note: Note, itemId: string): void {
    note = this.current(note, itemId);
    if (note.canEdit === false) return;
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const target = idx >= 0 ? note.parsed.items[idx] : null;
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, isChecked: !i.isChecked } : i));
    if (target && note.id === this.selectedNote()?.id) {
      this.store.live.sendLiveOp({ op: 'toggle', index: idx, text: target.text, checked: !target.isChecked });
    }
    this.commitNote(note, { items: next }, true);
    if (note.category === 'grocery' && target && !target.isChecked) this.groceryHistory.checked(target.text);
  }

  updateItemText(note: Note, itemId: string, text: string): void {
    note = this.current(note, itemId);
    if (note.canEdit === false) return;
    // An item is one line in the file: a pasted line break would split it in two
    text = text.replace(/\s*[\r\n]+\s*/g, ' ');
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, text } : i));
    this.commitNote(note, { items: next }, false);
    if (idx >= 0 && this.selectedNote()?.id === note.id) {
      this.store.live.sendEditSoon(note.id, itemId, idx, note.parsed.items[idx].text, text);
    }
  }

  moveItem(note: Note, itemId: string, direction: -1 | 1): void {
    note = this.current(note, itemId);
    if (note.canEdit === false) return;
    const list = [...note.parsed.items];
    const from = list.findIndex((i) => i.id === itemId);
    if (from < 0) return;
    let to = from + direction;
    while (to >= 0 && to < list.length && note.type === 'checklist' && list[to].isChecked !== list[from].isChecked) {
      to += direction;
    }
    if (to < 0 || to >= list.length) return;
    const [moved] = list.splice(from, 1);
    list.splice(to, 0, moved);
    this.store.live.sendLiveOp({ op: 'reorder', from, to, text: moved.text });
    this.commitNote(note, { items: list }, true);
  }

  // ---- Order and own groups ------------------------------------------------------------------

  /** The row whose arrows show (tapped on its handle) */
  readonly movingRowId = signal<string | null>(null);
  /** The group new items go to; null = last in the list */
  readonly addToGroupId = signal<string | null>(null);
  readonly namingGroup = signal(false);

  groupNameOf(item: ListItem): string | null {
    return groupName(item.text);
  }

  canDrag(note: Note): boolean {
    return note.canEdit !== false && !this.findQuery().trim() && this.uncheckedFor(note).length > 1;
  }

  /** A grocery list has its aisles */
  canHaveGroups(note: Note): boolean {
    return note.category !== 'grocery' && !this.findQuery().trim();
  }

  groupLeft(note: Note, groupId: string): number {
    return itemsInGroup(note.parsed.items, groupId).filter((i) => !i.isChecked).length;
  }

  addingToGroup(note: Note): string | null {
    const item = note.parsed.items.find((i) => i.id === this.addToGroupId());
    return item ? groupName(item.text) : null;
  }

  startAddingTo(groupId: string): void {
    this.addToGroupId.set(groupId);
    this.focusSoon('[data-testid="add-item-input"]');
  }

  startNamingGroup(): void {
    this.namingGroup.set(true);
    this.focusSoon('[data-testid="new-group-name"]');
  }

  addGroup(note: Note, name: string): void {
    if (!this.namingGroup()) return; // Enter, then the field loses focus
    this.namingGroup.set(false);
    note = this.current(note);
    if (note.canEdit === false || !name.trim()) return;
    const text = groupText(name);
    this.addToGroupId.set(null); // what is added next goes last, so into this group
    this.store.live.sendLiveOp({ op: 'add', text, checked: false });
    this.commitNote(note, { items: [...note.parsed.items, { id: makeId(), text, isChecked: false }] }, true);
    this.focusSoon('[data-testid="add-item-input"]');
  }

  renameGroup(note: Note, item: ListItem, name: string): void {
    if (name.trim() && name.trim() !== groupName(item.text)) this.updateItemText(note, item.id, groupText(name));
  }

  private focusSoon(selector: string): void {
    setTimeout(() => {
      const fields = document.querySelectorAll<HTMLElement>(selector);
      [...fields].find((el) => el.offsetParent !== null)?.focus();
    }, 0);
  }

  dropItem(note: Note, drop: DragSortDrop): void {
    note = this.current(note, drop.id);
    if (note.canEdit === false) return;
    const before = note.parsed.items;
    const next = moveBefore(before, drop.id, drop.beforeId);
    if (next.every((i, at) => i.id === before[at].id)) return;
    const from = before.findIndex((i) => i.id === drop.id);
    if (from < 0) return;
    if (groupName(before[from].text) !== null) {
      this.store.live.sendLiveOp({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
    } else {
      this.store.live.sendLiveOp({ op: 'reorder', from, to: next.findIndex((i) => i.id === drop.id), text: before[from].text });
    }
    this.commitNote(note, { items: next }, true);
  }

  stepItem(note: Note, itemId: string, direction: -1 | 1): void {
    note = this.current(note, itemId);
    const item = note.parsed.items.find((i) => i.id === itemId);
    if (!item) return;
    if (groupName(item.text) === null) {
      this.moveItem(note, itemId, direction);
    } else {
      const groups = note.parsed.items.filter((i) => groupName(i.text) !== null);
      const at = groups.indexOf(item);
      if (direction > 0 && at === groups.length - 1) return;
      this.dropItem(note, { id: itemId, beforeId: at === 0 && direction < 0 ? note.parsed.items[0].id : (groups[at + (direction < 0 ? -1 : 2)]?.id ?? null) });
    }
    // The row may have been drawn anew: keep the keyboard on it
    this.focusSoon(`[data-sort-id="${itemId}"] [data-drag-handle]`);
  }

  removeItem(note: Note, itemId: string): void {
    note = this.current(note, itemId);
    if (note.canEdit === false) return;
    if (this.editingRowId() === itemId) this.editingRowId.set(null);
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const target = idx >= 0 ? note.parsed.items[idx] : null;
    const next = note.parsed.items.filter((i) => i.id !== itemId);
    if (target) {
      this.undoRemovedNoteId = note.id;
      this.undoRemovedItems = [{ index: idx, item: target }];
      this.store.live.sendLiveOp({ op: 'delete', index: idx, text: target.text });
    }
    this.commitNote(note, { items: next }, true);
    this.showToast(target && groupName(target.text) !== null ? this.i18n.t().groupRemoved : this.i18n.t().itemRemoved, {
      actionLabel: this.i18n.t().undo,
      onAction: () => this.undoRemoved(),
    });
  }

  uncheckAll(note: Note): void {
    if (note.canEdit === false) return;
    const checkedIds = new Set(note.parsed.items.filter((i) => i.isChecked).map((i) => i.id));
    if (checkedIds.size === 0) return;
    const next = note.parsed.items.map((i) => ({ ...i, isChecked: false }));
    this.store.live.sendLiveOp({ op: 'uncheck_all' });
    this.commitNote(note, { items: next }, true);
    const noteId = note.id;
    this.showToast(
      this.i18n.t().allItemsUnchecked,
      {
        actionLabel: this.i18n.t().undo,
        onAction: () => {
          this.localToast.set(null);
          const fresh = this.store.notes().find((n) => n.id === noteId);
          if (!fresh || fresh.canEdit === false) return;
          const restored = fresh.parsed.items.map((i) => (checkedIds.has(i.id) ? { ...i, isChecked: true } : i));
          this.store.live.sendLiveOp({ op: 'replace_items', items: restored.map((i) => ({ text: i.text, checked: i.isChecked })) });
          this.commitNote(fresh, { items: restored }, true);
        },
      }
    );
  }

  clearChecked(note: Note): void {
    if (note.canEdit === false) return;
    const removed = note.parsed.items.filter((i) => i.isChecked);
    if (removed.length === 0) return;
    const next = note.parsed.items.filter((i) => !i.isChecked);
    this.undoRemovedNoteId = note.id;
    this.undoRemovedItems = note.parsed.items.flatMap((item, index) => (item.isChecked ? [{ index, item }] : []));
    this.store.live.sendLiveOp({ op: 'clear_checked' });
    this.commitNote(note, { items: next }, true);
    this.showToast(this.i18n.t().checkedCleared(removed.length), {
      actionLabel: this.i18n.t().undo,
      onAction: () => this.undoRemoved(),
    });
  }

  private undoRemoved(): void {
    const targetNoteId = this.undoRemovedNoteId;
    const toRestore = this.undoRemovedItems;
    this.undoRemovedNoteId = null;
    this.undoRemovedItems = [];
    this.localToast.set(null);
    if (!targetNoteId || toRestore.length === 0) return;
    const note = this.store.notes().find((n) => n.id === targetNoteId);
    if (!note || note.canEdit === false) return;
    const next = [...note.parsed.items];
    for (const { index, item } of toRestore) next.splice(Math.min(index, next.length), 0, item);
    // The whole list, so everyone gets them back in the same place
    if (targetNoteId === this.selectedNote()?.id) {
      this.store.live.sendLiveOp({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
    }
    this.commitNote(note, { items: next }, true);
  }

  sortAZ(note: Note): void {
    if (note.canEdit === false) return;
    const cmp = (a: ListItem, b: ListItem) =>
      a.text.trim().localeCompare(b.text.trim(), this.i18n.lang(), { sensitivity: 'base' });
    const next = sortInGroups(note.parsed.items, cmp);
    this.showDocSettings.set(false);
    this.groupByAisle.set(false);
    this.store.live.sendLiveOp({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
    this.commitNote(note, { items: next }, true);
    this.showToast(this.i18n.t().sortedAZ);
  }

  toggleRawMode(note: Note): void {
    this.showDocSettings.set(false);
    if (this.rawMode()) {
      const parsed = parseMarkdown(this.rawDraft(), note.type);
      this.rawMode.set(false);
      if (note.canEdit !== false) {
        if (parsed.type === 'text') {
          this.store.live.sendLiveOp({ op: 'text', text: parsed.plainText });
        } else {
          this.store.live.sendLiveOp({ op: 'replace_items', items: parsed.items.map((i) => ({ text: i.text, checked: i.isChecked })) });
        }
        this.store.saveNote(
          {
            ...note,
            type: parsed.type,
            color: parsed.color,
            category: parsed.category,
            rawMarkdown: this.rawDraft(),
            parsed,
            updatedAt: Date.now(),
          },
          true
        );
      }
    } else {
      this.rawDraft.set(note.rawMarkdown);
      this.rawMode.set(true);
    }
  }

  updateRaw(note: Note, raw: string): void {
    this.rawDraft.set(raw);
    if (note.canEdit === false) return;
    const parsed = parseMarkdown(raw, note.type);
    this.store.saveNote({ ...note, rawMarkdown: raw, parsed, updatedAt: Date.now() }, false);
  }

  updateTitle(note: Note, typed: string): void {
    if (note.canEdit === false) return;
    const title = typed.replace(/\s*\n\s*/g, ' '); // pasted
    this.commitNote(note, { title }, false);
    if (this.titleOpTimer) clearTimeout(this.titleOpTimer);
    const targetNoteId = note.id;
    this.titleOpTimer = setTimeout(() => {
      if (this.selectedNote()?.id === targetNoteId) {
        this.store.live.sendLiveOp({ op: 'title', title });
      }
    }, 200);
  }

  updatePlainText(note: Note, plainText: string): void {
    if (note.canEdit === false) return;
    this.commitNote(note, { plainText }, false);
    if (this.textOpTimer) clearTimeout(this.textOpTimer);
    const targetNoteId = note.id;
    this.textOpTimer = setTimeout(() => {
      if (this.selectedNote()?.id === targetNoteId) {
        this.store.live.sendLiveOp({ op: 'text', text: plainText });
      }
    }, 300);
  }

  updateNoteMeta(note: Note, meta: { color?: NoteColor; category?: NoteCategory }): void {
    if (note.canEdit === false) return;
    this.store.live.sendLiveOp({ op: 'meta', color: meta.color, category: meta.category });
    this.commitNote(note, meta, true);
  }

  convertNoteType(note: Note, nextType: NoteType): void {
    if (note.canEdit === false || note.type === nextType) return;
    if (note.type === 'checklist' && note.parsed.items.some((i) => i.isChecked)) {
      const msg =
        this.i18n.t().confirmTypeChangeLosesChecks;
      if (!window.confirm(msg)) return;
    }
    let nextPlain = note.parsed.plainText;
    let nextItems = note.parsed.items;
    if (nextType === 'text') {
      nextPlain = nextItems.map((i) => i.text).join('\n');
      nextItems = [];
    } else if (note.type === 'text') {
      nextItems = nextPlain.split('\n').map((l) => l.trim()).filter(Boolean).map((text) => ({ id: makeId(), text, isChecked: false }));
      nextPlain = '';
    } else if (nextType === 'bullet') {
      nextItems = nextItems.map((i) => ({ ...i, isChecked: false }));
    }
    this.store.live.sendLiveOp({ op: 'meta', noteType: nextType });
    if (nextType === 'text') {
      this.store.live.sendLiveOp({ op: 'text', text: nextPlain });
    } else {
      this.store.live.sendLiveOp({ op: 'replace_items', items: nextItems.map((i) => ({ text: i.text, checked: i.isChecked })) });
    }
    this.commitNote(note, { type: nextType, plainText: nextPlain, items: nextItems }, true);
  }

  async sendNudge(note: Note): Promise<void> {
    const res = await this.store.noteActions.sendAtStoreNudge(note);
    this.showToast(res === 'live' ? this.i18n.t().atStoreSent : this.i18n.t().atStoreCopied);
  }

  async copyAsText(note: Note): Promise<void> {
    this.showDocSettings.set(false);
    await this.store.noteActions.copyNoteAsText(note);
    this.showToast(this.i18n.t().copiedAsText);
  }

  exportSelectedNote(note: Note): void {
    this.showDocSettings.set(false);
    this.store.noteActions.exportNoteMarkdown(note);
  }

  duplicateSelectedNote(note: Note): void {
    this.showDocSettings.set(false);
    const beforeIds = new Set(this.store.notes().map((n) => n.id));
    void this.store.noteActions.duplicateNote(note).then(() => {
      const created = this.store.notes().find((n) => !beforeIds.has(n.id));
      if (created && this.selectedNoteId() !== created.id) {
        if (this.filterMode() === 'shared' && !this.isSharedNote(created)) {
          this.filterMode.set('all');
        }
        if (this.search().trim()) this.search.set('');
        this.rankAtTop(created.id);
        this.showCreatedNote(created.id);
      }
    });
    const createdNow = this.store.notes().find((n) => !beforeIds.has(n.id));
    if (createdNow) {
      this.rankAtTop(createdNow.id);
      this.showCreatedNote(createdNow.id);
    }
  }

  toggleArchiveSelected(note: Note): void {
    const willArchive = !Boolean(note.parsed.isArchived);
    this.showDocSettings.set(false);
    this.store.toggleArchiveNote(note);
    if (willArchive) {
      const archivedId = note.id;
      this.selectedNoteId.set(null);
      if (this.mobileEditorOpen()) this.closeMobileEditor();
      this.showToast(
        this.i18n.t().listArchived,
        {
          actionLabel: this.i18n.t().undo,
          onAction: () => {
            this.localToast.set(null);
            const fresh = this.store.notes().find((n) => n.id === archivedId);
            if (fresh && fresh.parsed.isArchived) {
              this.store.toggleArchiveNote(fresh);
              this.openNote(archivedId);
            }
          },
        }
      );
    } else {
      this.showToast(this.i18n.t().listRestored);
    }
  }

  createAndSelect(type: NoteType, category: NoteCategory = 'none'): void {
    this.showNewSheet.set(false);
    const beforeIds = new Set(this.store.notes().map((n) => n.id));
    void this.store.createNote(type, this.selectedCollectionId(), category);
    const created = this.store.notes().find((n) => !beforeIds.has(n.id));
    if (created) {
      if (this.filterMode() === 'shared' && !this.isSharedNote(created)) {
        this.filterMode.set('all');
      }
      if (this.search().trim()) this.search.set('');
      this.rankAtTop(created.id);
      this.showCreatedNote(created.id);
      setTimeout(() => this.docTitleInput()?.nativeElement.focus(), 30);
    }
  }

  createCollection(): void {
    this.showNewSheet.set(false);
    this.collectionDialogTitle.set('');
    this.collectionDialog.set({ mode: 'create' });
  }

  /** A list others have too goes for them as well: ask first. Otherwise undo is enough */
  deleteList(note: Note): void {
    if (note.shareLinkRole === 'joined') return this.onLeaveSharedLink(note);
    const col = this.sharedLinkCollectionOf(note);
    const t = this.i18n.t();
    const forOthers = col ? t.moveLeaves(col.title) : this.isSharedNote(note) ? t.confirmDeleteCollectionShared : null;
    if (forOthers && !window.confirm(`${t.deleteListQuestion(note.title || t.types[note.type])} ${forOthers}`)) return;
    this.deleteAndReset(note);
  }

  private deleteAndReset(note: Note): void {
    this.clearOpTimers();
    this.localToast.set(null);
    void this.store.deleteNote(note);
    if (this.mobileEditorOpen()) this.closeMobileEditor();
    this.showDocSettings.set(false);
    this.selectedNoteId.set(null);
  }

  dismissToast(): void {
    if (this.toastTimer) {
      clearTimeout(this.toastTimer);
      this.toastTimer = null;
    }
    this.localToast.set(null);
    this.undoRemovedNoteId = null;
    this.undoRemovedItems = [];
    this.store.deletedNoteUndo.set(null);
  }

  private showToast(
    message: string,
    opts: { actionLabel?: string; onAction?: () => void } = {}
  ): void {
    if (this.toastTimer) clearTimeout(this.toastTimer);
    this.localToast.set({ message, ...opts });
    this.toastTimer = setTimeout(() => {
      this.localToast.set(null);
      this.undoRemovedNoteId = null;
      this.undoRemovedItems = [];
    }, 5000);
  }

  private commitNote(
    note: Note,
    patch: { title?: string; type?: NoteType; color?: NoteColor; category?: NoteCategory; plainText?: string; items?: ListItem[] },
    immediate: boolean
  ): void {
    const nextTitle = patch.title ?? note.title;
    const nextType = patch.type ?? note.type;
    const nextColor = patch.color ?? note.color;
    const nextCategory = patch.category ?? note.category;
    const nextPlain = patch.plainText ?? note.parsed.plainText;
    const nextItems = patch.items ?? note.parsed.items;
    const raw = serializeMarkdown(nextType, {
      plainText: nextPlain,
      items: nextItems,
      color: nextColor,
      category: nextCategory,
      isArchived: Boolean(note.parsed.isArchived),
      isPinned: note.isPinned,
    });
    this.store.saveNote(
      {
        ...note,
        title: nextTitle,
        type: nextType,
        color: nextColor,
        category: nextCategory,
        rawMarkdown: raw,
        parsed: {
          ...note.parsed,
          type: nextType,
          color: nextColor,
          category: nextCategory,
          plainText: nextPlain,
          items: nextItems,
          rawMarkdown: raw,
        },
        updatedAt: Date.now(),
      },
      immediate
    );
  }

  colorAccent(c: NoteColor): string {
    switch (c) {
      case 'sage': return '#10b981';
      case 'sand': return '#f59e0b';
      case 'sky': return '#3b82f6';
      case 'blossom': return '#ec4899';
      case 'lavender': return '#8b5cf6';
      default: return 'var(--primary)';
    }
  }

  colorTint(c: NoteColor): string {
    return `color-mix(in srgb, ${this.colorAccent(c)} 15%, transparent)`;
  }

  cardSurface(c: NoteColor): string {
    return `var(--card-${c})`;
  }
}
