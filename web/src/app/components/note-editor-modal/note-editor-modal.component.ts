import { Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  GROCERY_AISLES,
  GroceryAisle,
  ListItem,
  NOTE_CATEGORIES,
  NOTE_COLORS,
  Note,
  NoteCategory,
  NoteColor,
} from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';
import { LivePeer } from '../../services/live-sync.service';
import {
  classifyGroceryAisle,
  formatGroceryItem,
  parseExistingGroceryItem,
  parseQuickGroceryInput,
} from '../../utils/grocery.util';
import { makeId, parseMarkdown, serializeMarkdown } from '../../utils/markdown.util';

@Component({
  selector: 'sl-note-editor-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    <div class="modal-backdrop" (click)="close.emit()">
      <div class="modal-panel" [class]="'modal-panel card-color-' + color()" (click)="$event.stopPropagation()">
        <div class="modal-header">
          <span class="pill pill-neutral">
            {{ rawMode() ? i18n.t().rawMd : i18n.t().types[note().type] }}
          </span>
          @if (primaryPeer(); as peer) {
            <span [class]="peer.editing ? 'pill pill-tertiary' : 'pill pill-secondary'">
              ● {{ peer.editing ? i18n.t().peerEditing(peer.name) : i18n.t().peerViewing(peer.name) }}
            </span>
          }
          @if (showLiveUpdatedBadge()) {
            <span class="pill pill-primary">
              ↻ {{ updatedBy() ? i18n.t().liveUpdatedBy(updatedBy()!) : i18n.t().liveUpdatedBadge }}
            </span>
          }
          <div style="margin-left: auto; display: flex; gap: 6px;">
            <button type="button" class="btn btn-icon" (click)="openShare.emit()" [title]="i18n.t().share">
              👥
            </button>
            <button
              type="button"
              class="btn btn-icon"
              [class.btn-primary]="rawMode()"
              (click)="toggleRawMode()"
              [title]="i18n.t().rawMd"
            >
              &lt;/&gt;
            </button>
            <button type="button" class="btn btn-icon btn-danger" (click)="deleteNote.emit()" [title]="i18n.t().delete">
              🗑
            </button>
            <button type="button" class="btn btn-icon" (click)="close.emit()" [title]="i18n.t().close">
              ✕
            </button>
          </div>
        </div>

        <div class="modal-body">
          <input
            class="title-input"
            [ngModel]="title()"
            (ngModelChange)="onTitleChange($event)"
            [placeholder]="i18n.t().titlePlaceholder"
          />

          <div style="display: flex; flex-wrap: wrap; align-items: center; gap: 10px;">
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
              [ngModel]="category()"
              (ngModelChange)="onCategoryChange($event)"
            >
              @for (cat of allCategories; track cat) {
                <option [value]="cat">{{ i18n.t().category }}: {{ i18n.t().categories[cat] }}</option>
              }
            </select>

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
            }
          </div>

          @if (rawMode()) {
            <textarea
              class="mono-editor"
              [ngModel]="rawDraft()"
              (ngModelChange)="onRawChange($event)"
            ></textarea>
          } @else if (note().type === 'text') {
            <textarea
              class="text-editor"
              [ngModel]="plainText()"
              (ngModelChange)="onPlainTextChange($event)"
              [placeholder]="i18n.t().textPlaceholder"
            ></textarea>
          } @else {
            <div>
              @if (note().type === 'checklist' && isGroceryMode() && groupByAisle()) {
                @for (group of groupedAisles(); track group.aisle) {
                  <div class="aisle-header">
                    {{ i18n.t().aisles[group.aisle] }} ({{ group.list.length }})
                  </div>
                  @for (item of group.list; track item.id) {
                    <div class="list-row">
                      <input type="checkbox" [checked]="item.isChecked" (change)="toggleItem(item.id)" />
                      @if (editingItemId() !== item.id && hasBadges(item.text)) {
                        <div
                          style="flex: 1; display: flex; align-items: center; gap: 6px; flex-wrap: wrap; cursor: text;"
                          (click)="editingItemId.set(item.id)"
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
                          [ngModel]="item.text"
                          (ngModelChange)="updateItemText(item.id, $event)"
                          (blur)="editingItemId.set(null)"
                        />
                      }
                      <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                    </div>
                  }
                }
              } @else {
                @for (item of uncheckedItems(); track item.id) {
                  <div class="list-row">
                    @if (note().type === 'checklist') {
                      <input type="checkbox" [checked]="item.isChecked" (change)="toggleItem(item.id)" />
                    } @else {
                      <span style="color: var(--primary); font-weight: 700;">•</span>
                    }
                    <input
                      class="list-row-input"
                      [ngModel]="item.text"
                      (ngModelChange)="updateItemText(item.id, $event)"
                    />
                    <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                  </div>
                }
              }

              <form (ngSubmit)="addItem()" class="list-row" style="margin-top: 8px;">
                <span style="color: var(--primary); font-weight: 700; font-size: 1.1rem;">+</span>
                <input
                  class="list-row-input"
                  name="draftItem"
                  [ngModel]="draftItem()"
                  (ngModelChange)="draftItem.set($event)"
                  [placeholder]="isGroceryMode() ? i18n.t().addGroceryPlaceholder : i18n.t().addItemPlaceholder"
                />
                @if (draftItem().trim().length > 0) {
                  <button type="submit" class="btn btn-primary" style="padding: 5px 10px;">
                    {{ i18n.t().add }}
                  </button>
                }
              </form>

              @if (note().type === 'checklist' && checkedItems().length > 0) {
                <div style="margin-top: 16px;">
                  <div style="display: flex; align-items: center; justify-content: space-between;">
                    <span class="muted">{{ i18n.t().checkedHeader }} ({{ checkedItems().length }})</span>
                    <button
                      type="button"
                      class="btn"
                      style="padding: 4px 10px; font-size: 0.8rem;"
                      (click)="clearChecked()"
                    >
                      {{ i18n.t().clearChecked }}
                    </button>
                  </div>
                  @for (item of checkedItems(); track item.id) {
                    <div class="list-row">
                      <input type="checkbox" checked (change)="toggleItem(item.id)" />
                      <span class="list-row-input preview-item done">{{ item.text }}</span>
                      <button type="button" class="btn btn-ghost" (click)="removeItem(item.id)">✕</button>
                    </div>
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
  readonly note = input.required<Note>();
  readonly remoteUpdateVersion = input(0);
  readonly showLiveUpdatedBadge = input(false);
  readonly updatedBy = input<string | null>(null);
  readonly activePeers = input<LivePeer[]>([]);

  readonly primaryPeer = computed<LivePeer | null>(() => {
    const list = this.activePeers();
    return list.find((p) => p.editing) ?? list[0] ?? null;
  });

  readonly save = output<Note>();
  readonly openShare = output<void>();
  readonly deleteNote = output<void>();
  readonly close = output<void>();

  readonly allColors = NOTE_COLORS;
  readonly allCategories = NOTE_CATEGORIES;

  readonly title = signal('');
  readonly color = signal<NoteColor>('default');
  readonly category = signal<NoteCategory>('none');
  readonly plainText = signal('');
  readonly items = signal<ListItem[]>([]);
  readonly rawMode = signal(false);
  readonly rawDraft = signal('');
  readonly draftItem = signal('');
  readonly groupByAisle = signal(false);
  readonly editingItemId = signal<string | null>(null);

  private loadedNoteId: string | null = null;
  private appliedRemoteVersion = -1;

  readonly isGroceryMode = computed(() => this.note().type === 'checklist' && this.category() === 'grocery');
  readonly uncheckedItems = computed(() => this.items().filter((i) => !i.isChecked));
  readonly checkedItems = computed(() => this.items().filter((i) => i.isChecked));

  readonly groupedAisles = computed<{ aisle: GroceryAisle; list: ListItem[] }[]>(() => {
    if (!this.isGroceryMode() || !this.groupByAisle()) return [];
    const active = this.uncheckedItems();
    return GROCERY_AISLES.map((aisle) => ({
      aisle,
      list: active.filter((it) => classifyGroceryAisle(it.text) === aisle),
    })).filter((g) => g.list.length > 0);
  });

  constructor() {
    effect(() => {
      const n = this.note();
      const version = this.remoteUpdateVersion();
      if (this.loadedNoteId !== n.id || this.appliedRemoteVersion !== version) {
        const isDifferentNote = this.loadedNoteId !== n.id;
        this.loadedNoteId = n.id;
        this.appliedRemoteVersion = version;
        this.title.set(n.title);
        this.color.set(n.color);
        this.category.set(n.category);
        this.plainText.set(n.parsed.plainText);
        this.items.set(n.parsed.items);
        this.rawDraft.set(n.rawMarkdown);
        if (isDifferentNote) {
          this.groupByAisle.set(n.category === 'grocery');
        }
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

  onTitleChange(next: string): void {
    this.title.set(next);
    this.emitCommit({ title: next });
  }

  onColorChange(next: NoteColor): void {
    this.color.set(next);
    this.emitCommit({ color: next });
  }

  onCategoryChange(next: NoteCategory): void {
    this.category.set(next);
    if (next === 'grocery') this.groupByAisle.set(true);
    this.emitCommit({ category: next });
  }

  onPlainTextChange(next: string): void {
    this.plainText.set(next);
    this.emitCommit({ plainText: next });
  }

  onRawChange(next: string): void {
    this.rawDraft.set(next);
    this.emitCommit({ rawMarkdown: next });
  }

  toggleRawMode(): void {
    if (this.rawMode()) {
      const parsed = parseMarkdown(this.rawDraft(), this.note().type);
      this.color.set(parsed.color);
      this.category.set(parsed.category);
      this.plainText.set(parsed.plainText);
      this.items.set(parsed.items);
      this.rawMode.set(false);
      this.emitCommit({ rawMarkdown: this.rawDraft() });
    } else {
      const latest = serializeMarkdown(this.note().type, {
        plainText: this.plainText(),
        items: this.items(),
        color: this.color(),
        category: this.category(),
      });
      this.rawDraft.set(latest);
      this.rawMode.set(true);
    }
  }

  addItem(): void {
    const cleaned = this.draftItem().trim();
    if (!cleaned) return;
    const finalText = this.isGroceryMode()
      ? (() => {
          const parsed = parseQuickGroceryInput(cleaned);
          return formatGroceryItem(parsed.name, parsed.quantity, parsed.note);
        })()
      : cleaned;
    const next = [...this.items(), { id: makeId(), text: finalText, isChecked: false }];
    this.items.set(next);
    this.draftItem.set('');
    this.emitCommit({ items: next });
  }

  toggleItem(id: string): void {
    const next = this.items().map((i) => (i.id === id ? { ...i, isChecked: !i.isChecked } : i));
    this.items.set(next);
    this.emitCommit({ items: next });
  }

  updateItemText(id: string, text: string): void {
    const next = this.items().map((i) => (i.id === id ? { ...i, text } : i));
    this.items.set(next);
    this.emitCommit({ items: next });
  }

  removeItem(id: string): void {
    const next = this.items().filter((i) => i.id !== id);
    this.items.set(next);
    this.emitCommit({ items: next });
  }

  clearChecked(): void {
    const next = this.items().filter((i) => !i.isChecked);
    this.items.set(next);
    this.emitCommit({ items: next });
  }

  private emitCommit(overrides: {
    title?: string;
    color?: NoteColor;
    category?: NoteCategory;
    plainText?: string;
    items?: ListItem[];
    rawMarkdown?: string;
  }): void {
    const current = this.note();
    const nextTitle = overrides.title ?? this.title();
    const nextColor = overrides.color ?? this.color();
    const nextCategory = overrides.category ?? this.category();
    const nextPlain = overrides.plainText ?? this.plainText();
    const nextItems = overrides.items ?? this.items();
    const raw =
      overrides.rawMarkdown ??
      serializeMarkdown(current.type, {
        plainText: nextPlain,
        items: nextItems,
        color: nextColor,
        category: nextCategory,
      });
    const parsed = parseMarkdown(raw, current.type);
    this.save.emit({
      ...current,
      title: nextTitle,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      rawMarkdown: raw,
      parsed,
      updatedAt: Date.now(),
    });
  }
}
