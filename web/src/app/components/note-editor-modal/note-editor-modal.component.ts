import { Component, DestroyRef, HostListener, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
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
import { I18nService } from '../../services/i18n.service';
import { LiveOp, LivePeer } from '../../services/live-sync.service';
import { LiveRowConflict, LiveWhisper } from '../../services/samlist-store.service';
import {
  classifyGroceryAisle,
  formatGroceryItem,
  parseExistingGroceryItem,
  parseQuickGroceryInput,
} from '../../utils/grocery.util';
import { extractUrls, makeId, parseMarkdown, serializeMarkdown, splitPastedLines } from '../../utils/markdown.util';

@Component({
  selector: 'sl-note-editor-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    <div class="modal-backdrop" (click)="close.emit()">
      <div class="modal-panel" [class]="'modal-panel card-color-' + color()" (click)="$event.stopPropagation(); showMoreMenu.set(false)">
        <div class="modal-header modal-header-nowrap">
          <span class="pill pill-neutral">
            {{ rawMode() ? i18n.t().rawMd : i18n.t().types[noteType()] }}
          </span>
          @if (primaryPeer(); as peer) {
            <span [class]="peer.editing ? 'pill pill-tertiary' : 'pill pill-secondary'" style="overflow: hidden; text-overflow: ellipsis; white-space: nowrap;">
              ●
              @if (peer.focusLine !== null && noteType() === 'text') {
                {{ i18n.t().peerEditingLine(peer.name, peer.focusLine) }}
              } @else if (peer.editing) {
                {{ i18n.t().peerEditing(peer.name) }}
              } @else {
                {{ i18n.t().peerViewing(peer.name) }}
              }
            </span>
          }
          @if (showLiveUpdatedBadge()) {
            <span class="pill pill-primary hide-mobile">
              ↻ {{ updatedBy() ? i18n.t().liveUpdatedBy(updatedBy()!) : i18n.t().liveUpdatedBadge }}
            </span>
          }
          <div style="margin-left: auto; display: flex; gap: 5px; align-items: center; flex-shrink: 0; position: relative;">
            <button
              type="button"
              class="btn btn-icon"
              [class.btn-primary]="showFind()"
              (click)="toggleFind()"
              [title]="i18n.t().findInNote"
            >
              🔍
            </button>
            <button type="button" class="btn btn-icon" (click)="openShare.emit()" [title]="i18n.t().share">
              👥
            </button>
            <button
              type="button"
              class="btn btn-icon hide-mobile"
              (click)="onCopyAsText()"
              [title]="i18n.t().copyAsText"
            >
              📋
            </button>
            <button
              type="button"
              class="btn btn-icon hide-mobile"
              [class.btn-primary]="rawMode()"
              (click)="toggleRawMode()"
              [title]="i18n.t().rawMd"
            >
              &lt;/&gt;
            </button>
            <button
              type="button"
              class="btn btn-icon"
              [class.btn-primary]="showMoreMenu()"
              (click)="$event.stopPropagation(); showMoreMenu.set(!showMoreMenu())"
              [title]="i18n.t().moreOptions"
            >
              ⋯
            </button>
            @if (showMoreMenu()) {
              <div class="editor-more-menu" (click)="$event.stopPropagation()">
                <button type="button" class="menu-item" (click)="showMoreMenu.set(false); onCopyAsText()">
                  📋 {{ i18n.t().copyAsText }}
                </button>
                <button type="button" class="menu-item" (click)="showMoreMenu.set(false); duplicateNote.emit()">
                  📑 {{ i18n.t().duplicateList }}
                </button>
                <button type="button" class="menu-item" (click)="showMoreMenu.set(false); toggleArchive.emit()">
                  📦 {{ note().parsed.isArchived ? i18n.t().unarchive : i18n.t().archive }}
                </button>
                <button type="button" class="menu-item" (click)="showMoreMenu.set(false); exportNote.emit()">
                  ⬇ {{ i18n.t().exportNoteMd }}
                </button>
                <button type="button" class="menu-item" (click)="showMoreMenu.set(false); toggleRawMode()">
                  &lt;/&gt; {{ i18n.t().rawMd }}
                </button>
                @if (canEdit()) {
                  <div class="menu-divider"></div>
                  <button type="button" class="menu-item menu-item-danger" (click)="showMoreMenu.set(false); deleteNote.emit()">
                    🗑 {{ i18n.t().delete }}
                  </button>
                }
              </div>
            }
            <button type="button" class="btn btn-icon" (click)="close.emit()" [title]="i18n.t().close">
              ✕
            </button>
          </div>
        </div>

        <div class="modal-body">
          @if (!canEdit()) {
            <div class="info-banner" style="padding: 8px 12px; margin-bottom: 4px; font-size: 0.86rem;">
              <span>👁 {{ i18n.t().viewOnlyBanner }}</span>
            </div>
          }
          @if (!isOnline()) {
            <div class="pill pill-neutral" style="align-self: flex-start;">
              📡 {{ i18n.t().offlineLabel }}
            </div>
          }
          @if (liveWhisper(); as whisper) {
            <div
              class="info-banner"
              [style.background]="whisper.isNudge ? 'var(--primary-container)' : 'var(--secondary-container)'"
              [style.color]="whisper.isNudge ? 'var(--on-primary-container)' : 'var(--on-secondary-container)'"
              style="padding: 8px 12px; margin-bottom: 4px; font-size: 0.86rem;"
            >
              <span>{{ whisper.isNudge ? '🛒' : '✨' }} {{ whisper.text }}</span>
              @if (whisper.isNudge) {
                <button type="button" class="btn btn-ghost" (click)="dismissWhisper.emit()">✕</button>
              }
            </div>
          }
          @if (editorToast(); as toast) {
            <div class="info-banner" style="padding: 8px 12px; margin-bottom: 4px; font-size: 0.86rem;">
              <span>{{ toast.message }}</span>
              @if (toast.canUndo) {
                <button
                  type="button"
                  class="btn btn-primary"
                  style="padding: 3px 10px; font-size: 0.8rem;"
                  (click)="undoItemsChange()"
                >
                  {{ i18n.t().undo }}
                </button>
              }
            </div>
          }
          @if (liveConflict(); as conflict) {
            <div class="info-banner info-banner-error" style="flex-direction: column; align-items: stretch; margin-bottom: 4px;">
              <strong>
                ⚠ {{ conflict.isPlainText ? i18n.t().liveConflictTextTitle(conflict.by) : i18n.t().liveConflictRowTitle(conflict.by) }}
              </strong>
              <div style="font-size: 0.88rem; opacity: 0.92;">“{{ conflict.remoteText.slice(0, 120) }}”</div>
              <div style="display: flex; gap: 8px; flex-wrap: wrap; margin-top: 4px;">
                <button type="button" class="btn btn-primary" style="padding: 5px 10px; font-size: 0.84rem;" (click)="resolveConflict.emit('both')">
                  {{ i18n.t().liveConflictKeepBoth }}
                </button>
                <button type="button" class="btn" style="padding: 5px 10px; font-size: 0.84rem;" (click)="resolveConflict.emit('mine')">
                  {{ i18n.t().liveConflictKeepMine }}
                </button>
                <button type="button" class="btn" style="padding: 5px 10px; font-size: 0.84rem;" (click)="resolveConflict.emit('theirs')">
                  {{ i18n.t().liveConflictUseTheirs(conflict.by) }}
                </button>
              </div>
            </div>
          }

          <input
            class="title-input"
            [disabled]="!canEdit()"
            [ngModel]="title()"
            (ngModelChange)="onTitleChange($event)"
            [placeholder]="i18n.t().titlePlaceholder"
          />

          <div class="editor-quick-bar">
            @if (isGroceryMode()) {
              <button
                type="button"
                class="btn"
                [class.btn-primary]="groupByAisle()"
                style="padding: 5px 10px; font-size: 0.82rem;"
                (click)="groupByAisle.set(!groupByAisle())"
              >
                {{ i18n.t().groupByAisle }}
              </button>
              <button
                type="button"
                class="btn"
                style="padding: 5px 10px; font-size: 0.82rem;"
                (click)="onAtStoreNudge()"
              >
                🛒 {{ i18n.t().atStoreBtn }}
              </button>
            }
            <button
              type="button"
              class="btn show-mobile-inline"
              [class.btn-primary]="showOptionsMobile()"
              style="padding: 5px 10px; font-size: 0.82rem;"
              (click)="showOptionsMobile.set(!showOptionsMobile())"
            >
              ⚙ {{ i18n.t().customizeList }}
            </button>
          </div>

          <div class="editor-options-bar" [class.editor-options-open]="showOptionsMobile()">
            @if (canEdit()) {
              <div style="display: flex; gap: 6px; align-items: center;">
                @for (c of allColors; track c) {
                  <button
                    type="button"
                    [class]="'swatch card-color-' + c + (color() === c ? ' selected' : '')"
                    [title]="i18n.t().colors[c]"
                    (click)="onColorChange(c)"
                  ></button>
                }
              </div>

              <select
                class="btn"
                style="padding: 5px 10px; font-size: 0.82rem;"
                [ngModel]="noteType()"
                (ngModelChange)="onTypeChange($event)"
              >
                @for (tp of allTypes; track tp) {
                  <option [value]="tp">{{ i18n.t().convertType }}: {{ i18n.t().types[tp] }}</option>
                }
              </select>

              <select
                class="btn"
                style="padding: 5px 10px; font-size: 0.82rem;"
                [ngModel]="category()"
                (ngModelChange)="onCategoryChange($event)"
              >
                @for (cat of allCategories; track cat) {
                  <option [value]="cat">{{ i18n.t().category }}: {{ i18n.t().categories[cat] }}</option>
                }
              </select>

              @if (collections().length > 0) {
                <select
                  class="btn"
                  style="padding: 5px 10px; font-size: 0.82rem;"
                  [ngModel]="note().collectionId ?? ''"
                  (ngModelChange)="moveCollection.emit($event || null)"
                >
                  <option value="">{{ i18n.t().collectionLabel }}: {{ i18n.t().noCollection }}</option>
                  @for (col of collections(); track col.id) {
                    <option [value]="col.id">📁 {{ col.title }}</option>
                  }
                </select>
              }
            }

            @if (canEdit() && noteType() !== 'text' && items().length >= 2) {
              <button
                type="button"
                class="btn"
                style="padding: 5px 10px; font-size: 0.82rem;"
                (click)="sortAlphabetically()"
              >
                🔤 {{ i18n.t().sortAZ }}
              </button>
            }

            @if (otherNotes().length > 0) {
              <select
                class="btn"
                style="padding: 5px 10px; font-size: 0.82rem;"
                [value]="''"
                (change)="onSendToSelect($event)"
              >
                <option value="">↗ {{ i18n.t().sendToList }}</option>
                @for (target of otherNotes(); track target.id) {
                  <option [value]="target.id">{{ target.title || 'Untitled' }}</option>
                }
              </select>
            }
          </div>

          @if (showFind()) {
            <div style="display: flex; align-items: center; gap: 8px;">
              <input
                class="input-field"
                style="padding: 6px 10px; font-size: 0.88rem;"
                [ngModel]="findQuery()"
                (ngModelChange)="findQuery.set($event)"
                [placeholder]="i18n.t().findPlaceholder"
              />
              @if (findQuery().trim().length > 0) {
                <span class="pill pill-primary">{{ i18n.t().findMatches(findMatchCount()) }}</span>
              }
              <button type="button" class="btn btn-icon" (click)="toggleFind()">✕</button>
            </div>
          }

          @if (rawMode()) {
            <div style="display: flex; justify-content: flex-end;">
              <button type="button" class="btn btn-primary" style="padding: 5px 12px; font-size: 0.84rem;" (click)="toggleRawMode()">
                {{ i18n.t().applyRawMode }}
              </button>
            </div>
            <textarea
              class="mono-editor"
              [readOnly]="!canEdit()"
              [ngModel]="rawDraft()"
              (ngModelChange)="onRawChange($event)"
            ></textarea>
          } @else if (noteType() === 'text') {
            @if (detectedUrls().length > 0) {
              <div style="display: flex; gap: 6px; flex-wrap: wrap;">
                @for (url of detectedUrls(); track url) {
                  <a
                    [href]="url"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="pill pill-secondary"
                    style="text-decoration: none;"
                  >
                    🔗 {{ urlHost(url) }}
                  </a>
                }
              </div>
            }
            <textarea
              class="text-editor"
              [readOnly]="!canEdit()"
              [ngModel]="plainText()"
              (ngModelChange)="onPlainTextChange($event)"
              (keyup)="onTextCursorEvent($event)"
              (click)="onTextCursorEvent($event)"
              (focus)="onTextCursorEvent($event)"
              (blur)="focusChange.emit({ focusIndex: null, focusLine: null })"
              [placeholder]="i18n.t().textPlaceholder"
            ></textarea>
          } @else {
            <div>
              @if (allDoneCelebration()) {
                <div class="info-banner" style="background: var(--primary-container); color: var(--on-primary-container); margin-bottom: 10px;">
                  <div>
                    <strong>{{ i18n.t().allDoneTitle }}</strong>
                    <div style="font-size: 0.84rem; opacity: 0.9;">{{ i18n.t().allDoneSubtitle }}</div>
                  </div>
                </div>
              }
              @if (noteType() === 'checklist' && isGroceryMode() && groupByAisle()) {
                @for (group of groupedAisles(); track group.aisle) {
                  <div class="aisle-header">
                    {{ i18n.t().aisles[group.aisle] }} ({{ group.list.length }})
                  </div>
                  @for (item of group.list; track item.id) {
                    <div class="list-row" [class.list-row-peer-focused]="peerForItemId(item.id) !== null">
                      <input type="checkbox" [disabled]="!canEdit()" [checked]="item.isChecked" (change)="toggleItem(item.id)" />
                      @if (editingItemId() !== item.id && hasBadges(item.text)) {
                        <div
                          style="flex: 1; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; cursor: text;"
                          (click)="canEdit() && startEditingItem(item.id)"
                        >
                          <span>{{ parseItem(item.text).name }}</span>
                          @if (parseItem(item.text).quantity; as qty) {
                            <span class="pill pill-primary">{{ qty }}</span>
                          }
                          @if (parseItem(item.text).note; as brandNote) {
                            <span class="muted">({{ brandNote }})</span>
                          }
                        </div>
                      } @else {
                        <input
                          class="list-row-input"
                          [readOnly]="!canEdit()"
                          [ngModel]="item.text"
                          (ngModelChange)="updateItemText(item.id, $event)"
                          (focus)="emitRowFocus(item.id)"
                          (blur)="onItemBlur(item.id)"
                        />
                      }
                      @if (peerForItemId(item.id); as peerName) {
                        <span class="peer-row-badge">{{ peerName }}</span>
                      }
                      @if (canEdit()) {
                        <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                      }
                    </div>
                  }
                }
              } @else {
                @for (item of uncheckedItems(); track item.id; let idx = $index; let last = $last) {
                  <div class="list-row" [class.list-row-peer-focused]="peerForItemId(item.id) !== null">
                    @if (noteType() === 'checklist') {
                      <input type="checkbox" [disabled]="!canEdit()" [checked]="item.isChecked" (change)="toggleItem(item.id)" />
                    } @else {
                      <span style="color: var(--primary); font-weight: 700;">•</span>
                    }
                    <input
                      class="list-row-input"
                      [readOnly]="!canEdit()"
                      [ngModel]="item.text"
                      (ngModelChange)="updateItemText(item.id, $event)"
                      (focus)="emitRowFocus(item.id)"
                      (blur)="emitRowBlur(item.id)"
                    />
                    @if (peerForItemId(item.id); as peerName) {
                      <span class="peer-row-badge">{{ peerName }}</span>
                    }
                    @if (canEdit() && !findQuery().trim() && uncheckedItems().length > 1) {
                      <button
                        type="button"
                        class="btn btn-ghost"
                        [disabled]="idx === 0"
                        (click)="moveItem(item.id, -1)"
                        title="Move up"
                      >
                        ↑
                      </button>
                      <button
                        type="button"
                        class="btn btn-ghost"
                        [disabled]="last"
                        (click)="moveItem(item.id, 1)"
                        title="Move down"
                      >
                        ↓
                      </button>
                    }
                    @if (canEdit()) {
                      <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                    }
                  </div>
                }
              }

              @for (entry of peerDraftEntries(); track entry.key) {
                <div class="list-row list-row-peer-focused" style="margin-top: 4px;">
                  <span style="color: var(--primary); font-weight: 700;">+</span>
                  <span class="list-row-input" style="font-style: italic; opacity: 0.85;">{{ entry.text }}</span>
                  <span class="peer-row-badge">{{ entry.name }}</span>
                </div>
              }

              @if (canEdit()) {
                <form (ngSubmit)="addItem()" class="list-row" style="margin-top: 8px;">
                  <span style="color: var(--primary); font-weight: 700; font-size: 1.1rem;">+</span>
                  <input
                    class="list-row-input"
                    name="draftItem"
                    [ngModel]="draftItem()"
                    (ngModelChange)="onDraftItemChange($event)"
                    (paste)="onDraftPaste($event)"
                    (focus)="onDraftFocus(true)"
                    (blur)="onDraftFocus(false)"
                    [placeholder]="isGroceryMode() ? i18n.t().addGroceryPlaceholder : i18n.t().addItemPlaceholder"
                  />
                  @if (draftItem().trim().length > 0) {
                    <button type="submit" class="btn btn-primary" style="padding: 5px 10px;">
                      {{ i18n.t().add }}
                    </button>
                  }
                </form>
              }

              @if (noteType() === 'checklist' && checkedItems().length > 0) {
                <div style="margin-top: 16px;">
                  <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap;">
                    <button
                      type="button"
                      class="btn btn-ghost muted"
                      (click)="checkedExpanded.set(!checkedExpanded())"
                    >
                      {{ checkedExpanded() || findQuery().trim().length > 0 ? '▾' : '▸' }} {{ i18n.t().checkedHeader }} ({{ checkedItems().length }})
                    </button>
                    @if (canEdit()) {
                      <div style="display: flex; gap: 6px;">
                        <button
                          type="button"
                          class="btn"
                          style="padding: 4px 10px; font-size: 0.8rem;"
                          (click)="uncheckAll()"
                        >
                          {{ i18n.t().uncheckAll }}
                        </button>
                        <button
                          type="button"
                          class="btn"
                          style="padding: 4px 10px; font-size: 0.8rem;"
                          (click)="clearChecked()"
                        >
                          {{ i18n.t().clearChecked }}
                        </button>
                      </div>
                    }
                  </div>
                  @if (checkedExpanded() || findQuery().trim().length > 0) {
                    @for (item of checkedItems(); track item.id) {
                      <div class="list-row">
                        <input type="checkbox" [disabled]="!canEdit()" checked (change)="toggleItem(item.id)" />
                        <span class="list-row-input preview-item done">{{ item.text }}</span>
                        @if (canEdit()) {
                          <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                        }
                      </div>
                    }
                  }
                </div>
              }
            </div>
          }
        </div>
      </div>
    </div>
  `,
})
export class NoteEditorModalComponent {
  readonly i18n = inject(I18nService);
  private readonly destroyRef = inject(DestroyRef);
  readonly note = input.required<Note>();
  readonly collections = input<NoteCollection[]>([]);
  readonly otherNotes = input<Note[]>([]);
  readonly remoteUpdateVersion = input(0);
  readonly showLiveUpdatedBadge = input(false);
  readonly updatedBy = input<string | null>(null);
  readonly activePeers = input<LivePeer[]>([]);
  readonly peerDrafts = input<Record<string, { name: string; text: string }>>({});
  readonly liveConflict = input<LiveRowConflict | null>(null);
  readonly liveWhisper = input<LiveWhisper | null>(null);
  readonly isOnline = input(true);

  readonly canEdit = computed(() => this.note().canEdit !== false);

  readonly peerDraftEntries = computed(() =>
    Object.entries(this.peerDrafts())
      .filter(([, entry]) => entry.text.trim().length > 0)
      .map(([key, entry]) => ({ key, name: entry.name, text: entry.text }))
  );

  readonly primaryPeer = computed<LivePeer | null>(() => {
    const list = this.activePeers();
    return list.find((p) => p.editing) ?? list[0] ?? null;
  });

  readonly save = output<{ note: Note; immediate: boolean }>();
  readonly liveOp = output<LiveOp>();
  readonly focusChange = output<{ focusIndex: number | null; focusLine: number | null; blurredIndex?: number | null }>();
  readonly draftActivity = output<{ text: string; focused: boolean }>();
  readonly resolveConflict = output<'mine' | 'theirs' | 'both'>();
  readonly moveCollection = output<string | null>();
  readonly sendToNote = output<string>();
  readonly atStoreNudge = output<void>();
  readonly dismissWhisper = output<void>();
  readonly toggleArchive = output<void>();
  readonly copyAsText = output<void>();
  readonly duplicateNote = output<void>();
  readonly exportNote = output<void>();
  readonly openShare = output<void>();
  readonly deleteNote = output<void>();
  readonly close = output<void>();

  private titleOpTimer: ReturnType<typeof setTimeout> | null = null;
  private textOpTimer: ReturnType<typeof setTimeout> | null = null;
  private editOpTimer: ReturnType<typeof setTimeout> | null = null;
  private draftOpTimer: ReturnType<typeof setTimeout> | null = null;
  private toastTimer: ReturnType<typeof setTimeout> | null = null;
  private undoRemovedItems: ListItem[] = [];

  readonly editorToast = signal<{ message: string; canUndo: boolean } | null>(null);

  readonly allColors = NOTE_COLORS;
  readonly allCategories = NOTE_CATEGORIES;
  readonly allTypes: NoteType[] = ['checklist', 'bullet', 'text'];

  readonly title = signal('');
  readonly noteType = signal<NoteType>('checklist');
  readonly color = signal<NoteColor>('default');
  readonly category = signal<NoteCategory>('none');
  readonly plainText = signal('');
  readonly items = signal<ListItem[]>([]);
  readonly rawMode = signal(false);
  readonly rawDraft = signal('');
  readonly draftItem = signal('');
  readonly groupByAisle = signal(false);
  readonly checkedExpanded = signal(false);
  readonly showFind = signal(false);
  readonly findQuery = signal('');
  readonly editingItemId = signal<string | null>(null);
  readonly showMoreMenu = signal(false);
  readonly showOptionsMobile = signal(false);

  private loadedNoteId: string | null = null;
  private appliedRemoteVersion = -1;

  readonly isGroceryMode = computed(() => this.noteType() === 'checklist' && this.category() === 'grocery');
  readonly filteredItems = computed(() => {
    const q = this.findQuery().trim().toLowerCase();
    const list = this.items();
    return q ? list.filter((i) => i.text.toLowerCase().includes(q)) : list;
  });
  readonly uncheckedItems = computed(() => this.filteredItems().filter((i) => !i.isChecked));
  readonly checkedItems = computed(() => this.filteredItems().filter((i) => i.isChecked));
  readonly allDoneCelebration = computed(
    () =>
      this.noteType() === 'checklist' &&
      this.items().length > 0 &&
      this.items().every((i) => i.isChecked) &&
      !this.findQuery().trim()
  );
  readonly detectedUrls = computed(() => (this.noteType() === 'text' ? extractUrls(this.plainText()).slice(0, 6) : []));
  readonly findMatchCount = computed(() => {
    const q = this.findQuery().trim().toLowerCase();
    if (!q) return 0;
    if (this.noteType() === 'text') {
      return this.plainText().toLowerCase().split(q).length - 1;
    }
    return this.filteredItems().length;
  });

  readonly groupedAisles = computed<{ aisle: GroceryAisle; list: ListItem[] }[]>(() => {
    if (!this.isGroceryMode() || !this.groupByAisle()) return [];
    const active = this.uncheckedItems();
    return GROCERY_AISLES.map((aisle) => ({
      aisle,
      list: active.filter((it) => classifyGroceryAisle(it.text) === aisle),
    })).filter((g) => g.list.length > 0);
  });

  constructor() {
    this.destroyRef.onDestroy(() => {
      if (this.titleOpTimer) clearTimeout(this.titleOpTimer);
      if (this.textOpTimer) clearTimeout(this.textOpTimer);
      if (this.editOpTimer) clearTimeout(this.editOpTimer);
      if (this.draftOpTimer) clearTimeout(this.draftOpTimer);
      if (this.toastTimer) clearTimeout(this.toastTimer);
    });

    effect(() => {
      const n = this.note();
      const version = this.remoteUpdateVersion();
      if (this.loadedNoteId !== n.id || this.appliedRemoteVersion !== version) {
        const isDifferentNote = this.loadedNoteId !== n.id;
        this.loadedNoteId = n.id;
        this.appliedRemoteVersion = version;
        this.title.set(n.title);
        this.noteType.set(n.type);
        this.color.set(n.color);
        this.category.set(n.category);
        this.plainText.set(n.parsed.plainText);
        if (isDifferentNote) {
          this.items.set(n.parsed.items);
          this.groupByAisle.set(n.category === 'grocery');
        } else {
          // Preserve existing item IDs where possible so inputs never lose focus on remote sync
          const existing = this.items();
          const usedIds = new Set<string>();
          const reconciled = n.parsed.items.map((remoteItem, idx) => {
            const byId = existing.find((e) => e.id === remoteItem.id && !usedIds.has(e.id));
            if (byId) {
              usedIds.add(byId.id);
              return remoteItem;
            }
            const byIndex = existing[idx];
            if (byIndex && !usedIds.has(byIndex.id) && byIndex.text === remoteItem.text) {
              usedIds.add(byIndex.id);
              return { ...remoteItem, id: byIndex.id };
            }
            const byText = existing.find((e) => e.text === remoteItem.text && !usedIds.has(e.id));
            if (byText) {
              usedIds.add(byText.id);
              return { ...remoteItem, id: byText.id };
            }
            return remoteItem;
          });
          this.items.set(reconciled);
        }
        this.rawDraft.set(n.rawMarkdown);
      }
    });
  }

  parseItem(text: string) {
    return parseExistingGroceryItem(text);
  }

  hasBadges(text: string): boolean {
    const parsed = parseExistingGroceryItem(text);
    return Boolean(parsed.quantity || parsed.note);
  }

  peerForItemId(itemId: string): string | null {
    const idx = this.items().findIndex((i) => i.id === itemId);
    if (idx < 0) return null;
    const match = this.activePeers().find((p) => p.focusIndex === idx);
    return match ? match.name : null;
  }

  emitRowFocus(itemId: string): void {
    const idx = this.items().findIndex((i) => i.id === itemId);
    this.focusChange.emit({ focusIndex: idx >= 0 ? idx : null, focusLine: null });
  }

  emitRowBlur(itemId: string): void {
    const idx = this.items().findIndex((i) => i.id === itemId);
    this.focusChange.emit({ focusIndex: null, focusLine: null, blurredIndex: idx >= 0 ? idx : null });
  }

  startEditingItem(itemId: string): void {
    this.editingItemId.set(itemId);
    this.emitRowFocus(itemId);
  }

  onItemBlur(itemId: string): void {
    this.editingItemId.set(null);
    this.emitRowBlur(itemId);
  }

  onTypeChange(nextType: NoteType): void {
    const prevType = this.noteType();
    if (prevType === nextType) return;
    let nextPlain = this.plainText();
    let nextItems = this.items();

    if (nextType === 'text') {
      nextPlain = nextItems.map((i) => i.text).join('\n');
      nextItems = [];
    } else if (prevType === 'text') {
      nextItems = nextPlain
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean)
        .map((text) => ({ id: makeId(), text, isChecked: false }));
      nextPlain = '';
    } else if (nextType === 'bullet') {
      nextItems = nextItems.map((i) => ({ ...i, isChecked: false }));
    }

    this.noteType.set(nextType);
    this.plainText.set(nextPlain);
    this.items.set(nextItems);
    this.liveOp.emit({ op: 'meta', noteType: nextType });
    if (nextType === 'text') {
      this.liveOp.emit({ op: 'text', text: nextPlain });
    } else {
      this.liveOp.emit({ op: 'replace_items', items: nextItems.map((i) => ({ text: i.text, checked: i.isChecked })) });
    }
    this.emitCommit({ type: nextType, plainText: nextPlain, items: nextItems }, true);
  }

  @HostListener('window:keydown', ['$event'])
  onEditorKeydown(event: KeyboardEvent): void {
    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'f') {
      event.preventDefault();
      this.showFind.set(true);
    }
  }

  toggleFind(): void {
    this.showFind.update((v) => !v);
    if (!this.showFind()) this.findQuery.set('');
  }

  urlHost(url: string): string {
    try {
      return new URL(url).hostname.replace(/^www\./, '');
    } catch {
      return url.slice(0, 28);
    }
  }

  sortAlphabetically(): void {
    const current = this.items();
    if (current.length < 2) return;
    const cmp = (a: ListItem, b: ListItem) => a.text.trim().localeCompare(b.text.trim(), undefined, { sensitivity: 'base' });
    const unchecked = current.filter((i) => !i.isChecked).sort(cmp);
    const checked = current.filter((i) => i.isChecked).sort(cmp);
    const next = [...unchecked, ...checked];
    this.groupByAisle.set(false);
    this.items.set(next);
    this.liveOp.emit({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
    this.emitCommit({ items: next }, true);
    this.showToast(this.i18n.t().sortedAZ, false);
  }

  onSendToSelect(event: Event): void {
    const select = event.target as HTMLSelectElement | null;
    if (!select) return;
    const targetNoteId = select.value;
    select.value = '';
    this.onSendToTarget(targetNoteId);
  }

  onSendToTarget(targetNoteId: string): void {
    if (!targetNoteId) return;
    const target = this.otherNotes().find((n) => n.id === targetNoteId);
    const count =
      this.noteType() === 'checklist'
        ? this.items().filter((i) => !i.isChecked).length
        : this.noteType() === 'bullet'
          ? this.items().length
          : splitPastedLines(this.plainText()).length;
    this.sendToNote.emit(targetNoteId);
    if (count > 0) {
      this.showToast(this.i18n.t().sentToList(count, target?.title || 'Untitled'), false);
    }
  }

  onAtStoreNudge(): void {
    const hasLivePeers = this.activePeers().length > 0;
    this.atStoreNudge.emit();
    this.showToast(hasLivePeers ? this.i18n.t().atStoreSent : this.i18n.t().atStoreCopied, false);
  }

  moveItem(id: string, direction: -1 | 1): void {
    const list = [...this.items()];
    const from = list.findIndex((i) => i.id === id);
    if (from < 0) return;
    let to = from + direction;
    while (to >= 0 && to < list.length && this.noteType() === 'checklist' && list[to].isChecked !== list[from].isChecked) {
      to += direction;
    }
    if (to < 0 || to >= list.length) return;
    const [moved] = list.splice(from, 1);
    list.splice(to, 0, moved);
    this.items.set(list);
    this.liveOp.emit({ op: 'reorder', from, to });
    this.emitCommit({ items: list }, true);
  }

  onTextCursorEvent(event: Event): void {
    const el = event.target as HTMLTextAreaElement | null;
    if (!el) return;
    const pos = el.selectionStart ?? 0;
    const lineNum = el.value.slice(0, pos).split('\n').length;
    this.focusChange.emit({ focusIndex: null, focusLine: lineNum });
  }

  onTitleChange(next: string): void {
    this.title.set(next);
    this.emitCommit({ title: next }, false);
    if (this.titleOpTimer) clearTimeout(this.titleOpTimer);
    this.titleOpTimer = setTimeout(() => this.liveOp.emit({ op: 'title', title: next }), 200);
  }

  onColorChange(next: NoteColor): void {
    this.color.set(next);
    this.liveOp.emit({ op: 'meta', color: next });
    this.emitCommit({ color: next }, true);
  }

  onCategoryChange(next: NoteCategory): void {
    this.category.set(next);
    if (next === 'grocery') this.groupByAisle.set(true);
    this.liveOp.emit({ op: 'meta', category: next });
    this.emitCommit({ category: next }, true);
  }

  onPlainTextChange(next: string): void {
    this.plainText.set(next);
    this.emitCommit({ plainText: next }, false);
    if (this.textOpTimer) clearTimeout(this.textOpTimer);
    this.textOpTimer = setTimeout(() => this.liveOp.emit({ op: 'text', text: next }), 300);
  }

  onRawChange(next: string): void {
    this.rawDraft.set(next);
    this.emitCommit({ rawMarkdown: next }, false);
  }

  toggleRawMode(): void {
    if (this.rawMode()) {
      const parsed = parseMarkdown(this.rawDraft(), this.noteType());
      this.noteType.set(parsed.type);
      this.color.set(parsed.color);
      this.category.set(parsed.category);
      this.plainText.set(parsed.plainText);
      this.items.set(parsed.items);
      this.rawMode.set(false);
      if (this.canEdit()) {
        this.emitCommit({ type: parsed.type, rawMarkdown: this.rawDraft() }, true);
      }
    } else {
      const latest = serializeMarkdown(this.noteType(), {
        plainText: this.plainText(),
        items: this.items(),
        color: this.color(),
        category: this.category(),
        isArchived: Boolean(this.note().parsed.isArchived),
        isPinned: this.note().isPinned,
      });
      this.rawDraft.set(latest);
      this.rawMode.set(true);
    }
  }

  onDraftItemChange(next: string): void {
    this.draftItem.set(next);
    if (this.draftOpTimer) clearTimeout(this.draftOpTimer);
    if (!next.trim()) {
      this.draftActivity.emit({ text: '', focused: true });
    } else {
      this.draftOpTimer = setTimeout(() => {
        this.draftActivity.emit({ text: next, focused: true });
      }, 140);
    }
  }

  onDraftFocus(focused: boolean): void {
    if (this.draftOpTimer) clearTimeout(this.draftOpTimer);
    this.draftActivity.emit({ text: focused ? this.draftItem() : '', focused });
  }

  onCopyAsText(): void {
    this.copyAsText.emit();
    this.showToast(this.i18n.t().copiedAsText, false);
  }

  onDraftPaste(event: ClipboardEvent): void {
    const pasted = event.clipboardData?.getData('text/plain') ?? '';
    if (!pasted.includes('\n') && !pasted.includes('\r')) return;
    const lines = splitPastedLines(pasted);
    if (lines.length <= 1) return;
    event.preventDefault();
    this.addLines(lines);
  }

  addItem(): void {
    const raw = this.draftItem();
    const lines = splitPastedLines(raw);
    if (lines.length === 0) return;
    this.addLines(lines);
  }

  private addLines(lines: string[]): void {
    if (this.draftOpTimer) clearTimeout(this.draftOpTimer);
    const current = [...this.items()];
    const formatted = lines.map((line) =>
      this.isGroceryMode()
        ? (() => {
            const parsed = parseQuickGroceryInput(line);
            return formatGroceryItem(parsed.name, parsed.quantity, parsed.note);
          })()
        : line
    );

    const normalizeKey = (t: string) => parseExistingGroceryItem(t).name.trim().toLowerCase();
    let addedCount = 0;
    let uncheckedName: string | null = null;
    let duplicateName: string | null = null;

    for (const itemText of formatted) {
      const key = normalizeKey(itemText);
      const checkedIdx = current.findIndex((it) => it.isChecked && normalizeKey(it.text) === key);
      const activeExists = current.some((it) => !it.isChecked && normalizeKey(it.text) === key);

      if (checkedIdx >= 0) {
        const prevText = current[checkedIdx].text;
        current[checkedIdx] = { ...current[checkedIdx], text: itemText, isChecked: false };
        this.liveOp.emit({ op: 'toggle', index: checkedIdx, text: prevText, checked: false });
        if (prevText !== itemText) {
          this.liveOp.emit({ op: 'edit', index: checkedIdx, text: itemText });
        }
        uncheckedName = itemText;
        addedCount++;
      } else if (activeExists) {
        duplicateName = itemText;
      } else {
        current.push({ id: makeId(), text: itemText, isChecked: false });
        this.liveOp.emit({ op: 'add', text: itemText, checked: false });
        addedCount++;
      }
    }

    this.draftItem.set('');
    this.draftActivity.emit({ text: '', focused: true });

    if (addedCount > 0) {
      this.items.set(current);
      this.emitCommit({ items: current }, true);
      if (lines.length > 1) {
        this.showToast(this.i18n.t().itemsPasted(addedCount), false);
      } else if (uncheckedName) {
        this.showToast(this.i18n.t().uncheckedReadded(uncheckedName), false);
      }
    } else if (duplicateName) {
      this.showToast(this.i18n.t().alreadyOnList(duplicateName), false);
    }
  }

  private showToast(message: string, canUndo: boolean): void {
    if (this.toastTimer) clearTimeout(this.toastTimer);
    this.editorToast.set({ message, canUndo });
    this.toastTimer = setTimeout(() => {
      this.editorToast.set(null);
      this.undoRemovedItems = [];
    }, 5000);
  }

  undoItemsChange(): void {
    const toRestore = this.undoRemovedItems;
    if (toRestore.length === 0) return;
    this.undoRemovedItems = [];
    if (this.toastTimer) clearTimeout(this.toastTimer);
    this.editorToast.set(null);
    const current = [...this.items()];
    for (const item of toRestore) {
      current.push(item);
      this.liveOp.emit({ op: 'add', text: item.text, checked: item.isChecked });
    }
    this.items.set(current);
    this.emitCommit({ items: current }, true);
  }

  toggleItem(id: string): void {
    const idx = this.items().findIndex((i) => i.id === id);
    const target = idx >= 0 ? this.items()[idx] : null;
    const next = this.items().map((i) => (i.id === id ? { ...i, isChecked: !i.isChecked } : i));
    this.items.set(next);
    if (target) {
      this.liveOp.emit({ op: 'toggle', index: idx, text: target.text, checked: !target.isChecked });
    }
    this.emitCommit({ items: next }, true);
  }

  updateItemText(id: string, text: string): void {
    const idx = this.items().findIndex((i) => i.id === id);
    const next = this.items().map((i) => (i.id === id ? { ...i, text } : i));
    this.items.set(next);
    this.emitCommit({ items: next }, false);
    if (idx >= 0) {
      if (this.editOpTimer) clearTimeout(this.editOpTimer);
      this.editOpTimer = setTimeout(() => this.liveOp.emit({ op: 'edit', index: idx, text }), 160);
    }
  }

  removeItem(id: string): void {
    const prev = [...this.items()];
    const idx = prev.findIndex((i) => i.id === id);
    const target = idx >= 0 ? prev[idx] : null;
    const next = prev.filter((i) => i.id !== id);
    this.undoRemovedItems = target ? [target] : [];
    this.items.set(next);
    if (target) {
      this.liveOp.emit({ op: 'delete', index: idx, text: target.text });
    }
    this.emitCommit({ items: next }, true);
    this.showToast(this.i18n.t().itemRemoved, true);
  }

  clearChecked(): void {
    const prev = [...this.items()];
    const removed = prev.filter((i) => i.isChecked);
    if (removed.length === 0) return;
    const next = prev.filter((i) => !i.isChecked);
    this.undoRemovedItems = removed;
    this.items.set(next);
    this.liveOp.emit({ op: 'clear_checked' });
    this.emitCommit({ items: next }, true);
    this.showToast(this.i18n.t().checkedCleared(removed.length), true);
  }

  uncheckAll(): void {
    const next = this.items().map((i) => ({ ...i, isChecked: false }));
    this.items.set(next);
    this.liveOp.emit({ op: 'uncheck_all' });
    this.emitCommit({ items: next }, true);
  }

  private emitCommit(
    overrides: {
      title?: string;
      type?: NoteType;
      color?: NoteColor;
      category?: NoteCategory;
      plainText?: string;
      items?: ListItem[];
      rawMarkdown?: string;
    },
    immediate: boolean
  ): void {
    if (!this.canEdit()) return;
    const current = this.note();
    const nextTitle = overrides.title ?? this.title();
    const nextType = overrides.type ?? this.noteType();
    const nextColor = overrides.color ?? this.color();
    const nextCategory = overrides.category ?? this.category();
    const nextPlain = overrides.plainText ?? this.plainText();
    const nextItems = overrides.items ?? this.items();
    const raw =
      overrides.rawMarkdown ??
      serializeMarkdown(nextType, {
        plainText: nextPlain,
        items: nextItems,
        color: nextColor,
        category: nextCategory,
        isArchived: Boolean(current.parsed.isArchived),
        isPinned: current.isPinned,
      });
    // Preserve stable item IDs on structured edits so focus never jumps while typing
    const parsed = overrides.rawMarkdown
      ? parseMarkdown(raw, nextType)
      : {
          type: nextType,
          color: nextColor,
          category: nextCategory,
          isArchived: Boolean(current.parsed.isArchived),
          isPinned: current.isPinned,
          plainText: nextPlain,
          items: nextItems,
          rawMarkdown: raw,
          warnings: [],
        };
    this.save.emit({
      note: {
        ...current,
        title: nextTitle,
        type: parsed.type,
        color: parsed.color,
        category: parsed.category,
        rawMarkdown: raw,
        parsed,
        updatedAt: Date.now(),
      },
      immediate,
    });
  }
}
