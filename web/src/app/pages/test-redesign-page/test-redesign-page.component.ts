import { Component, computed, inject, signal } from '@angular/core';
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
  NoteColor,
  NoteType,
} from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';
import { ThemeService } from '../../services/theme.service';
import {
  classifyGroceryAisle,
  formatGroceryItem,
  parseExistingGroceryItem,
  parseQuickGroceryInput,
} from '../../utils/grocery.util';
import { makeId, serializeMarkdown, splitPastedLines } from '../../utils/markdown.util';

@Component({
  selector: 'sl-test-redesign-page',
  standalone: true,
  imports: [FormsModule, RouterLink],
  template: `
    <div class="nx-shell">
      <!-- Top Bar -->
      <header class="nx-topbar">
        <div class="nx-topbar-left">
          <a routerLink="/" class="nx-brand" [title]="i18n.t().appName">
            <img src="/icon.svg" alt="Samlist" class="nx-logo" />
            <span class="nx-brand-name">Samlist</span>
            <span class="nx-beta-chip">v2 preview</span>
          </a>

          <div class="nx-view-switch nx-desktop-only" role="tablist">
            <button
              type="button"
              class="nx-seg-btn"
              [class.active]="desktopView() === 'split'"
              (click)="desktopView.set('split')"
            >
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <rect x="3" y="3" width="18" height="18" rx="3"/><line x1="9" y1="3" x2="9" y2="21"/>
              </svg>
              {{ i18n.lang() === 'sv' ? 'Fokusvy' : 'Focus' }}
            </button>
            <button
              type="button"
              class="nx-seg-btn"
              [class.active]="desktopView() === 'board'"
              (click)="desktopView.set('board')"
            >
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/>
                <rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>
              </svg>
              {{ i18n.lang() === 'sv' ? 'Översikt' : 'Board' }}
            </button>
          </div>
        </div>

        <div class="nx-topbar-right">
          @if (store.isConnected()) {
            <button
              type="button"
              class="nx-icon-btn"
              [disabled]="store.syncing()"
              [title]="i18n.t().syncNow"
              (click)="store.refreshDrive()"
            >
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/>
                <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16"/><path d="M16 16h5v5"/>
              </svg>
            </button>
          } @else {
            <button type="button" class="nx-pill-cta nx-desktop-only" (click)="store.connectDrive()">
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
              </svg>
              {{ i18n.t().connectDrive }}
            </button>
          }

          <button
            type="button"
            class="nx-icon-btn"
            (click)="theme.cycle()"
            [title]="i18n.t().themeLabel(theme.mode())"
          >
            @if (theme.mode() === 'light') {
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="4"/>
                <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/>
              </svg>
            } @else if (theme.mode() === 'dark') {
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/>
              </svg>
            } @else {
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="9"/><path d="M12 3v18"/><path d="M12 3a9 9 0 0 1 0 18Z" fill="currentColor"/>
              </svg>
            }
          </button>

          <button type="button" class="nx-icon-btn nx-lang-btn" (click)="i18n.toggleLang()" title="SV / EN">
            {{ i18n.lang().toUpperCase() }}
          </button>

          <a routerLink="/" class="nx-ghost-link nx-desktop-only">
            {{ i18n.lang() === 'sv' ? 'Klassisk vy' : 'Classic UI' }} →
          </a>
        </div>
      </header>

      <!-- BODY -->
      <div class="nx-body" [class.nx-mode-board]="desktopView() === 'board'" [class.nx-mobile-editing]="mobileEditorOpen()">
        <!-- LEFT SIDEBAR (Desktop Split) / MOBILE FEED -->
        <aside class="nx-sidebar">
          <div class="nx-search-box">
            <svg class="nx-ic nx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>
            </svg>
            <input
              [ngModel]="search()"
              (ngModelChange)="search.set($event)"
              [placeholder]="i18n.t().searchPlaceholder"
            />
            @if (search().length > 0) {
              <button type="button" class="nx-clear-btn" (click)="search.set('')">✕</button>
            }
          </div>

          <!-- Instant Quick-Add to Pinned/Grocery List (Mobile + Desktop) -->
          @if (quickTargetNote(); as qNote) {
            <form class="nx-quick-capture" (ngSubmit)="submitQuickCapture(qNote)">
              <span class="nx-qc-dot" [style.background]="colorAccent(qNote.color)"></span>
              <input
                name="quickCapture"
                [ngModel]="quickDraft()"
                (ngModelChange)="quickDraft.set($event)"
                [placeholder]="(i18n.lang() === 'sv' ? 'Snabblägg i ' : 'Quick add to ') + (qNote.title || i18n.t().types[qNote.type]) + '…'"
              />
              @if (quickDraft().trim().length > 0) {
                <button type="submit" class="nx-qc-add">
                  <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round">
                    <path d="M12 5v14M5 12h14"/>
                  </svg>
                </button>
              }
            </form>
          }

          <!-- Filter Strip -->
          <div class="nx-filter-row">
            <button
              type="button"
              class="nx-chip"
              [class.active]="filterMode() === 'all'"
              (click)="filterMode.set('all')"
            >
              {{ i18n.t().tabAll }} <span class="nx-chip-num">{{ allActiveNotes().length }}</span>
            </button>
            <button
              type="button"
              class="nx-chip"
              [class.active]="filterMode() === 'shared'"
              (click)="filterMode.set(filterMode() === 'shared' ? 'all' : 'shared')"
            >
              <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
              </svg>
              {{ i18n.t().tabShared }} <span class="nx-chip-num">{{ sharedNotesCount() }}</span>
            </button>
            @if (store.isConnected()) {
              <button type="button" class="nx-chip nx-chip-right" (click)="store.importSharedFromDrive()" [title]="i18n.t().importSharedBtn">
                <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/>
                </svg>
                {{ i18n.t().importSharedShort }}
              </button>
            }
          </div>

          <!-- Collections Strip -->
          @if (filteredCollections().length > 0) {
            <div class="nx-section-label">{{ i18n.lang() === 'sv' ? 'SAMLINGAR' : 'COLLECTIONS' }}</div>
            <div class="nx-col-list">
              @for (col of filteredCollections(); track col.id) {
                <button
                  type="button"
                  class="nx-col-row"
                  [class.active]="selectedCollectionId() === col.id"
                  (click)="toggleCollectionFilter(col.id)"
                >
                  <span class="nx-col-icon" [style.background]="colorTint(col.color)" [style.color]="colorAccent(col.color)">
                    <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z"/>
                    </svg>
                  </span>
                  <span class="nx-col-title">{{ col.title }}</span>
                  <span class="nx-col-meta">{{ notesInCollectionCount(col.id) }}</span>
                  @if (col.sharedWith.length > 0 || col.shareDirection !== 'personal') {
                    <span class="nx-avatar-mini">{{ initialFor(col.ownerName, col.sharedWith) }}</span>
                  }
                </button>
              }
            </div>
          }

          <!-- Lists Feed (Compact Rail on Desktop Split, Rich Inline-Tick Cards on Mobile) -->
          <div class="nx-section-row">
            <span class="nx-section-label">
              @if (selectedCollection(); as activeCol) {
                {{ activeCol.title }}
              } @else {
                {{ i18n.lang() === 'sv' ? 'LISTOR & ANTECKNINGAR' : 'LISTS & NOTES' }}
              }
            </span>
            @if (selectedCollectionId()) {
              <button type="button" class="nx-text-btn" (click)="selectedCollectionId.set(null)">
                {{ i18n.lang() === 'sv' ? 'Visa alla' : 'Show all' }}
              </button>
            }
          </div>

          <div class="nx-feed">
            @for (note of visibleNotes(); track note.id) {
              <article
                class="nx-card"
                [class.nx-card-selected]="selectedNote()?.id === note.id"
                [class.nx-card-shared]="isSharedNote(note)"
                (click)="openNote(note.id)"
              >
                <div class="nx-card-top">
                  <span class="nx-color-dot" [style.background]="colorAccent(note.color)"></span>
                  <h3 class="nx-card-title">{{ note.title || i18n.t().types[note.type] }}</h3>
                  @if (note.isPinned) {
                    <svg class="nx-pin-ic" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                      <path d="M16 3l5 5-4 4 1 5-3 3-4-4-5 5-1-1 5-5-4-4 3-3 5 1 4-4z"/>
                    </svg>
                  }
                  @if (isSharedNote(note)) {
                    <span class="nx-avatar-mini" [title]="sharedLabel(note)">
                      {{ initialFor(note.ownerName, note.sharedWith) }}
                    </span>
                  }
                </div>

                <!-- Inline preview (and 1-tap inline check on Mobile / Board!) -->
                @if (note.type === 'checklist' && note.parsed.items.length > 0) {
                  <div class="nx-card-items">
                    @for (item of previewItems(note); track item.id) {
                      <div class="nx-inline-row" (click)="$event.stopPropagation(); toggleItemInline(note, item.id)">
                        <span class="nx-check-circle" [class.checked]="item.isChecked">
                          @if (item.isChecked) {
                            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
                              <polyline points="20 6 9 17 4 12"/>
                            </svg>
                          }
                        </span>
                        <span class="nx-inline-text" [class.done]="item.isChecked">{{ item.text }}</span>
                      </div>
                    }
                  </div>
                  <div class="nx-card-foot">
                    <div class="nx-progress-wrap">
                      <div class="nx-progress-bar">
                        <div class="nx-progress-fill" [style.width.%]="progressFor(note)"></div>
                      </div>
                      <span class="nx-foot-text">{{ doneCount(note) }}/{{ note.parsed.items.length }}</span>
                    </div>
                    @if (isSharedNote(note)) {
                      <span class="nx-shared-tag">{{ sharedLabel(note) }}</span>
                    }
                  </div>
                } @else if (note.type === 'bullet' && note.parsed.items.length > 0) {
                  <div class="nx-card-snippet">
                    @for (item of note.parsed.items.slice(0, 3); track item.id) {
                      <div class="nx-bullet-preview"><span class="nx-bdot"></span>{{ item.text }}</div>
                    }
                  </div>
                  @if (isSharedNote(note)) {
                    <div class="nx-card-foot">
                      <span class="nx-shared-tag">{{ sharedLabel(note) }}</span>
                    </div>
                  }
                } @else {
                  <p class="nx-card-snippet">{{ note.parsed.plainText.trim() || (i18n.lang() === 'sv' ? 'Tom anteckning' : 'Empty note') }}</p>
                  @if (isSharedNote(note)) {
                    <div class="nx-card-foot">
                      <span class="nx-shared-tag">{{ sharedLabel(note) }}</span>
                    </div>
                  }
                }
              </article>
            } @empty {
              <div class="nx-empty">
                {{ i18n.t().emptyAll }}
              </div>
            }
          </div>

          <!-- Desktop Sidebar New Button -->
          <div class="nx-sidebar-foot nx-desktop-only">
            <button type="button" class="nx-new-wide-btn" (click)="showNewSheet.set(true)">
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round">
                <path d="M12 5v14M5 12h14"/>
              </svg>
              {{ i18n.lang() === 'sv' ? 'Ny lista eller samling' : 'New list or collection' }}
            </button>
          </div>
        </aside>

        <!-- RIGHT CANVAS (Desktop Focus Split + Mobile Full-Screen Slide-In Editor) -->
        <main class="nx-canvas">
          @if (desktopView() === 'board') {
            <!-- OVERVIEW BOARD MODE (Desktop) -->
            <div class="nx-board-wrap">
              <div class="nx-board-header">
                <div>
                  <h1 class="nx-board-title">
                    {{ selectedCollection()?.title || (filterMode() === 'shared' ? i18n.t().tabShared : (i18n.lang() === 'sv' ? 'Alla dina listor' : 'All your lists')) }}
                  </h1>
                  <p class="nx-board-sub">
                    {{ i18n.lang() === 'sv' ? 'Bocka av direkt på korten, eller klicka för fokusläge.' : 'Tick items directly on cards, or click any card to focus.' }}
                  </p>
                </div>
                <button type="button" class="nx-pill-cta" (click)="showNewSheet.set(true)">
                  + {{ i18n.t().newBtn }}
                </button>
              </div>

              <div class="nx-board-grid">
                @for (note of visibleNotes(); track note.id) {
                  <article
                    class="nx-card nx-board-card"
                    [class.nx-card-shared]="isSharedNote(note)"
                    [style.background]="cardSurface(note.color)"
                    (click)="openInFocus(note.id)"
                  >
                    <div class="nx-card-top">
                      <span class="nx-color-dot" [style.background]="colorAccent(note.color)"></span>
                      <h3 class="nx-card-title">{{ note.title || i18n.t().types[note.type] }}</h3>
                      @if (isSharedNote(note)) {
                        <span class="nx-avatar-mini">{{ initialFor(note.ownerName, note.sharedWith) }}</span>
                      }
                    </div>
                    @if (note.type === 'checklist') {
                      <div class="nx-card-items">
                        @for (item of note.parsed.items.slice(0, 6); track item.id) {
                          <div class="nx-inline-row" (click)="$event.stopPropagation(); toggleItemInline(note, item.id)">
                            <span class="nx-check-circle" [class.checked]="item.isChecked">
                              @if (item.isChecked) {
                                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
                                  <polyline points="20 6 9 17 4 12"/>
                                </svg>
                              }
                            </span>
                            <span class="nx-inline-text" [class.done]="item.isChecked">{{ item.text }}</span>
                          </div>
                        }
                      </div>
                      <div class="nx-card-foot">
                        <div class="nx-progress-wrap">
                          <div class="nx-progress-bar">
                            <div class="nx-progress-fill" [style.width.%]="progressFor(note)"></div>
                          </div>
                          <span class="nx-foot-text">{{ doneCount(note) }}/{{ note.parsed.items.length }}</span>
                        </div>
                        @if (isSharedNote(note)) {
                          <span class="nx-shared-tag">{{ sharedLabel(note) }}</span>
                        }
                      </div>
                    } @else if (note.type === 'bullet') {
                      <div class="nx-card-snippet">
                        @for (item of note.parsed.items.slice(0, 5); track item.id) {
                          <div class="nx-bullet-preview"><span class="nx-bdot"></span>{{ item.text }}</div>
                        }
                      </div>
                      @if (isSharedNote(note)) {
                        <div class="nx-card-foot"><span class="nx-shared-tag">{{ sharedLabel(note) }}</span></div>
                      }
                    } @else {
                      <p class="nx-card-snippet">{{ note.parsed.plainText.trim() || '—' }}</p>
                      @if (isSharedNote(note)) {
                        <div class="nx-card-foot"><span class="nx-shared-tag">{{ sharedLabel(note) }}</span></div>
                      }
                    }
                  </article>
                }
              </div>
            </div>
          } @else if (selectedNote(); as note) {
            <!-- FOCUS DOCUMENT EDITOR -->
            <div class="nx-doc-shell" [style.--doc-accent]="colorAccent(note.color)">
              <div class="nx-doc-toolbar">
                <button type="button" class="nx-icon-btn nx-mobile-only" (click)="mobileEditorOpen.set(false)" [title]="i18n.t().back">
                  <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m15 18-6-6 6-6"/>
                  </svg>
                </button>

                <div class="nx-doc-crumbs">
                  <span class="nx-type-tag">{{ i18n.t().types[note.type] }}</span>
                  @if (note.category !== 'none') {
                    <span class="nx-cat-tag">{{ i18n.t().categories[note.category] }}</span>
                  }
                  @if (isSharedNote(note)) {
                    <span class="nx-shared-tag">
                      <span class="nx-live-dot"></span>
                      {{ sharedLabel(note) }}
                    </span>
                  }
                </div>

                <div class="nx-doc-actions">
                  <button
                    type="button"
                    class="nx-icon-btn"
                    [class.active]="note.isPinned"
                    (click)="store.toggleNotePin(note)"
                    [title]="note.isPinned ? 'Unpin' : 'Pin'"
                  >
                    <svg class="nx-ic" viewBox="0 0 24 24" [attr.fill]="note.isPinned ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 17v5"/><path d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"/>
                    </svg>
                  </button>
                  <button type="button" class="nx-share-btn" (click)="store.sharingNoteId.set(note.id)">
                    <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                      <line x1="19" y1="8" x2="19" y2="14"/><line x1="22" y1="11" x2="16" y2="11"/>
                    </svg>
                    <span>{{ i18n.t().share }}</span>
                  </button>
                  <button
                    type="button"
                    class="nx-icon-btn"
                    [class.active]="showDocSettings()"
                    (click)="showDocSettings.set(!showDocSettings())"
                    [title]="i18n.t().customizeList"
                  >
                    <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="3"/>
                      <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"/>
                    </svg>
                  </button>
                </div>
              </div>

              <!-- Optional Collapsible Settings Drawer (Clean Pills, Zero Ugly Selects!) -->
              @if (showDocSettings()) {
                <div class="nx-settings-drawer">
                  <div class="nx-settings-row">
                    <span class="nx-settings-lbl">{{ i18n.lang() === 'sv' ? 'Färg' : 'Color' }}</span>
                    <div class="nx-dot-row">
                      @for (c of allColors; track c) {
                        <button
                          type="button"
                          class="nx-color-swatch"
                          [class.selected]="note.color === c"
                          [style.background]="colorAccent(c)"
                          [title]="i18n.t().colors[c]"
                          (click)="updateNoteMeta(note, { color: c })"
                        ></button>
                      }
                    </div>
                  </div>
                  <div class="nx-settings-row">
                    <span class="nx-settings-lbl">{{ i18n.t().convertType }}</span>
                    <div class="nx-pill-group">
                      @for (tp of allTypes; track tp) {
                        <button
                          type="button"
                          class="nx-mini-pill"
                          [class.active]="note.type === tp"
                          (click)="convertNoteType(note, tp)"
                        >
                          {{ i18n.t().types[tp] }}
                        </button>
                      }
                    </div>
                  </div>
                  <div class="nx-settings-row">
                    <span class="nx-settings-lbl">{{ i18n.t().category }}</span>
                    <div class="nx-pill-group">
                      @for (cat of allCategories; track cat) {
                        <button
                          type="button"
                          class="nx-mini-pill"
                          [class.active]="note.category === cat"
                          (click)="updateNoteMeta(note, { category: cat })"
                        >
                          {{ i18n.t().categories[cat] }}
                        </button>
                      }
                    </div>
                  </div>
                  <div class="nx-settings-actions">
                    <button type="button" class="nx-mini-pill" (click)="store.duplicateNote(note)">
                      {{ i18n.t().duplicateList }}
                    </button>
                    <button type="button" class="nx-mini-pill" (click)="store.copyNoteAsText(note)">
                      {{ i18n.t().copyAsText }}
                    </button>
                    <button type="button" class="nx-mini-pill nx-danger-pill" (click)="deleteAndReset(note)">
                      {{ i18n.t().delete }}
                    </button>
                  </div>
                </div>
              }

              <div class="nx-doc-content">
                <input
                  class="nx-doc-title"
                  [ngModel]="note.title"
                  (ngModelChange)="updateTitle(note, $event)"
                  [placeholder]="i18n.t().titlePlaceholder"
                />

                <!-- Smart Grocery Controls -->
                @if (note.type === 'checklist' && note.category === 'grocery') {
                  <div class="nx-grocery-strip">
                    <button
                      type="button"
                      class="nx-chip"
                      [class.active]="groupByAisle()"
                      (click)="groupByAisle.set(!groupByAisle())"
                    >
                      {{ i18n.t().groupByAisle }}
                    </button>
                    <button type="button" class="nx-chip" (click)="store.sendAtStoreNudge(note)">
                      {{ i18n.t().atStoreBtn }}
                    </button>
                  </div>
                }

                @if (note.type === 'text') {
                  <textarea
                    class="nx-doc-textarea"
                    [ngModel]="note.parsed.plainText"
                    (ngModelChange)="updatePlainText(note, $event)"
                    [placeholder]="i18n.t().textPlaceholder"
                  ></textarea>
                } @else {
                  <!-- Unchecked Items -->
                  @if (note.type === 'checklist' && note.category === 'grocery' && groupByAisle()) {
                    @for (grp of groupedUnchecked(note); track grp.aisle) {
                      <div class="nx-aisle-title">{{ i18n.t().aisles[grp.aisle] }} <span>{{ grp.list.length }}</span></div>
                      @for (item of grp.list; track item.id) {
                        <div class="nx-item-row">
                          <button type="button" class="nx-check-circle" (click)="toggleItemInline(note, item.id)"></button>
                          <div class="nx-item-main">
                            @if (editingRowId() === item.id || !hasBadges(item.text)) {
                              <input
                                class="nx-item-input"
                                [ngModel]="item.text"
                                (ngModelChange)="updateItemText(note, item.id, $event)"
                                (blur)="editingRowId.set(null)"
                              />
                            } @else {
                              <div class="nx-item-formatted" (click)="editingRowId.set(item.id)">
                                <span>{{ parseItem(item.text).name }}</span>
                                @if (parseItem(item.text).quantity; as qty) {
                                  <span class="nx-qty-badge">{{ qty }}</span>
                                }
                                @if (parseItem(item.text).note; as brand) {
                                  <span class="nx-brand-note">{{ brand }}</span>
                                }
                              </div>
                            }
                          </div>
                          <button type="button" class="nx-row-del" (click)="removeItem(note, item.id)">✕</button>
                        </div>
                      }
                    }
                  } @else {
                    @for (item of uncheckedFor(note); track item.id) {
                      <div class="nx-item-row">
                        @if (note.type === 'checklist') {
                          <button type="button" class="nx-check-circle" (click)="toggleItemInline(note, item.id)"></button>
                        } @else {
                          <span class="nx-bdot nx-bdot-lg"></span>
                        }
                        <input
                          class="nx-item-input"
                          [ngModel]="item.text"
                          (ngModelChange)="updateItemText(note, item.id, $event)"
                        />
                        <button type="button" class="nx-row-del" (click)="removeItem(note, item.id)">✕</button>
                      </div>
                    }
                  }

                  <!-- Add Item Row -->
                  <form class="nx-add-row" (ngSubmit)="addEditorItem(note)">
                    <span class="nx-add-plus">+</span>
                    <input
                      name="editorDraft"
                      [ngModel]="editorDraft()"
                      (ngModelChange)="editorDraft.set($event)"
                      [placeholder]="note.category === 'grocery' ? i18n.t().addGroceryPlaceholder : i18n.t().addItemPlaceholder"
                    />
                    @if (editorDraft().trim().length > 0) {
                      <button type="submit" class="nx-pill-cta nx-pill-sm">{{ i18n.t().add }}</button>
                    }
                  </form>

                  <!-- Completed Section -->
                  @if (note.type === 'checklist' && checkedFor(note).length > 0) {
                    <div class="nx-done-section">
                      <div class="nx-done-bar">
                        <button type="button" class="nx-done-toggle" (click)="doneExpanded.set(!doneExpanded())">
                          {{ doneExpanded() ? '▾' : '▸' }} {{ i18n.t().checkedHeader }} ({{ checkedFor(note).length }})
                        </button>
                        <div class="nx-done-actions">
                          <button type="button" class="nx-text-btn" (click)="uncheckAll(note)">{{ i18n.t().uncheckAll }}</button>
                          <button type="button" class="nx-text-btn" (click)="clearChecked(note)">{{ i18n.t().clearChecked }}</button>
                        </div>
                      </div>
                      @if (doneExpanded()) {
                        @for (item of checkedFor(note); track item.id) {
                          <div class="nx-item-row nx-item-done-row">
                            <button type="button" class="nx-check-circle checked" (click)="toggleItemInline(note, item.id)">
                              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
                                <polyline points="20 6 9 17 4 12"/>
                              </svg>
                            </button>
                            <span class="nx-inline-text done">{{ item.text }}</span>
                            <button type="button" class="nx-row-del" (click)="removeItem(note, item.id)">✕</button>
                          </div>
                        }
                      }
                    </div>
                  }
                }
              </div>
            </div>
          } @else {
            <div class="nx-canvas-empty">
              <img src="/icon.svg" alt="" style="width: 56px; height: 56px; opacity: 0.85;" />
              <h2>{{ i18n.lang() === 'sv' ? 'Välj eller skapa en lista' : 'Select or create a list' }}</h2>
              <button type="button" class="nx-pill-cta" (click)="showNewSheet.set(true)">+ {{ i18n.t().newBtn }}</button>
            </div>
          }
        </main>
      </div>

      <!-- Mobile Thumb-Zone Floating Action Button -->
      @if (!mobileEditorOpen()) {
        <button type="button" class="nx-fab nx-mobile-only" (click)="showNewSheet.set(true)">
          <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round">
            <path d="M12 5v14M5 12h14"/>
          </svg>
          <span>{{ i18n.t().newBtn }}</span>
        </button>
      }

      <!-- New Sheet -->
      @if (showNewSheet()) {
        <div class="modal-backdrop" (click)="showNewSheet.set(false)">
          <div class="modal-panel card-color-default" style="max-width: 380px;" (click)="$event.stopPropagation()">
            <div class="modal-header modal-header-nowrap">
              <strong style="flex: 1;">{{ i18n.t().newBtn }}</strong>
              <button type="button" class="btn btn-icon" (click)="showNewSheet.set(false)">✕</button>
            </div>
            <div class="modal-body">
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createAndSelect('checklist')">
                ☑ {{ i18n.t().checklist }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createAndSelect('bullet')">
                • {{ i18n.t().bullet }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createAndSelect('text')">
                ≡ {{ i18n.t().text }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createCollection()">
                📁 {{ i18n.t().newCollection }}
              </button>
            </div>
          </div>
        </div>
      }
    </div>
  `,
  styles: [`
    :host {
      display: block;
      min-height: 100dvh;
    }

    .nx-shell {
      min-height: 100dvh;
      display: flex;
      flex-direction: column;
      background: var(--bg);
      color: var(--text);
    }

    /* Topbar */
    .nx-topbar {
      height: 58px;
      padding: 0 clamp(14px, 2vw, 28px);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
      background: color-mix(in srgb, var(--surface) 88%, transparent);
      backdrop-filter: blur(14px);
      border-bottom: 1px solid var(--border);
      position: sticky;
      top: 0;
      z-index: 30;
    }

    .nx-topbar-left,
    .nx-topbar-right {
      display: flex;
      align-items: center;
      gap: 10px;
    }

    .nx-brand {
      display: inline-flex;
      align-items: center;
      gap: 9px;
      text-decoration: none;
      color: var(--text);
      font-weight: 800;
      font-size: 1.12rem;
      letter-spacing: -0.025em;
    }

    .nx-logo {
      width: 28px;
      height: 28px;
    }

    .nx-beta-chip {
      font-size: 0.68rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.05em;
      padding: 2px 7px;
      border-radius: 999px;
      background: var(--primary-container);
      color: var(--on-primary-container);
    }

    .nx-view-switch {
      display: inline-flex;
      background: var(--surface-variant);
      padding: 3px;
      border-radius: 10px;
      margin-left: 12px;
    }

    .nx-seg-btn {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      border: none;
      background: transparent;
      color: var(--text-muted);
      font-size: 0.82rem;
      font-weight: 600;
      padding: 5px 11px;
      border-radius: 8px;
      cursor: pointer;
      transition: background 0.14s ease, color 0.14s ease;
    }

    .nx-seg-btn.active {
      background: var(--surface);
      color: var(--text);
      box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08);
    }

    .nx-icon-btn {
      width: 34px;
      height: 34px;
      border-radius: 10px;
      border: 1px solid var(--border);
      background: var(--surface);
      color: var(--text);
      display: inline-flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
      transition: background 0.12s ease, border-color 0.12s ease;
    }

    .nx-icon-btn:hover,
    .nx-icon-btn.active {
      background: var(--primary-container);
      color: var(--on-primary-container);
      border-color: transparent;
    }

    .nx-lang-btn {
      font-size: 0.74rem;
      font-weight: 700;
      width: auto;
      padding: 0 10px;
    }

    .nx-pill-cta {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 7px 14px;
      border-radius: 999px;
      border: none;
      background: var(--primary);
      color: var(--on-primary);
      font-size: 0.85rem;
      font-weight: 600;
      cursor: pointer;
      transition: opacity 0.14s ease;
    }

    .nx-pill-cta:hover {
      opacity: 0.92;
    }

    .nx-pill-sm {
      padding: 5px 12px;
      font-size: 0.8rem;
    }

    .nx-ghost-link {
      font-size: 0.82rem;
      font-weight: 600;
      color: var(--text-muted);
      text-decoration: none;
      padding: 6px 8px;
    }

    .nx-ghost-link:hover {
      color: var(--primary);
    }

    .nx-ic {
      width: 16px;
      height: 16px;
      flex-shrink: 0;
    }

    .nx-ic-sm {
      width: 14px;
      height: 14px;
      flex-shrink: 0;
    }

    .nx-muted {
      color: var(--text-muted);
    }

    /* Master-Detail Body */
    .nx-body {
      flex: 1;
      display: grid;
      grid-template-columns: 330px 1fr;
      min-height: calc(100dvh - 58px);
    }

    .nx-body.nx-mode-board {
      grid-template-columns: 1fr;
    }

    .nx-body.nx-mode-board .nx-sidebar {
      display: none;
    }

    /* Sidebar */
    .nx-sidebar {
      border-right: 1px solid var(--border);
      background: color-mix(in srgb, var(--surface) 60%, var(--bg));
      padding: 14px;
      display: flex;
      flex-direction: column;
      gap: 12px;
      overflow-y: auto;
      max-height: calc(100dvh - 58px);
      position: sticky;
      top: 58px;
    }

    .nx-search-box {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 8px 12px;
      border-radius: 12px;
      background: var(--surface);
      border: 1px solid var(--border);
    }

    .nx-search-box input {
      flex: 1;
      min-width: 0;
      border: none;
      background: transparent;
      outline: none;
      font-size: 0.88rem;
    }

    .nx-clear-btn {
      border: none;
      background: transparent;
      color: var(--text-muted);
      cursor: pointer;
      padding: 2px 4px;
      font-size: 0.8rem;
    }

    .nx-quick-capture {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 7px 8px 7px 12px;
      border-radius: 12px;
      background: var(--surface);
      border: 1px dashed color-mix(in srgb, var(--primary) 40%, var(--border));
    }

    .nx-qc-dot {
      width: 8px;
      height: 8px;
      border-radius: 999px;
      flex-shrink: 0;
    }

    .nx-quick-capture input {
      flex: 1;
      min-width: 0;
      border: none;
      background: transparent;
      outline: none;
      font-size: 0.86rem;
    }

    .nx-qc-add {
      width: 26px;
      height: 26px;
      border-radius: 8px;
      border: none;
      background: var(--primary);
      color: var(--on-primary);
      display: inline-flex;
      align-items: center;
      justify-content: center;
      cursor: pointer;
    }

    .nx-filter-row {
      display: flex;
      align-items: center;
      gap: 6px;
    }

    .nx-chip {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      padding: 5px 10px;
      border-radius: 999px;
      border: 1px solid var(--border);
      background: var(--surface);
      font-size: 0.8rem;
      font-weight: 600;
      color: var(--text-muted);
      cursor: pointer;
      white-space: nowrap;
      transition: all 0.12s ease;
    }

    .nx-chip.active {
      background: var(--primary-container);
      color: var(--on-primary-container);
      border-color: transparent;
    }

    .nx-chip-right {
      margin-left: auto;
    }

    .nx-chip-num {
      font-size: 0.72rem;
      opacity: 0.8;
    }

    .nx-section-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-top: 2px;
    }

    .nx-section-label {
      font-size: 0.68rem;
      font-weight: 700;
      letter-spacing: 0.07em;
      color: var(--text-muted);
      padding: 0 4px;
    }

    .nx-text-btn {
      border: none;
      background: transparent;
      color: var(--primary);
      font-size: 0.78rem;
      font-weight: 600;
      cursor: pointer;
      padding: 2px 6px;
    }

    .nx-col-list {
      display: flex;
      flex-direction: column;
      gap: 4px;
    }

    .nx-col-row {
      display: flex;
      align-items: center;
      gap: 9px;
      padding: 7px 9px;
      border-radius: 11px;
      border: 1px solid transparent;
      background: transparent;
      cursor: pointer;
      text-align: left;
      transition: background 0.12s ease;
    }

    .nx-col-row:hover,
    .nx-col-row.active {
      background: var(--surface);
      border-color: var(--border);
    }

    .nx-col-icon {
      width: 26px;
      height: 26px;
      border-radius: 8px;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }

    .nx-col-title {
      flex: 1;
      font-size: 0.88rem;
      font-weight: 600;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .nx-col-meta {
      font-size: 0.76rem;
      color: var(--text-muted);
    }

    /* Feed Cards */
    .nx-feed {
      display: flex;
      flex-direction: column;
      gap: 8px;
      flex: 1;
    }

    .nx-card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 14px;
      padding: 12px 14px;
      cursor: pointer;
      display: flex;
      flex-direction: column;
      gap: 8px;
      transition: border-color 0.14s ease, box-shadow 0.14s ease, transform 0.12s ease;
    }

    .nx-card:hover {
      border-color: color-mix(in srgb, var(--primary) 35%, var(--border));
    }

    .nx-card-shared {
      border-left: 3px solid var(--primary);
    }

    .nx-card-selected {
      border-color: var(--primary);
      box-shadow: 0 0 0 2px color-mix(in srgb, var(--primary) 18%, transparent);
    }

    .nx-card-top {
      display: flex;
      align-items: center;
      gap: 8px;
    }

    .nx-color-dot {
      width: 9px;
      height: 9px;
      border-radius: 999px;
      flex-shrink: 0;
    }

    .nx-card-title {
      margin: 0;
      font-size: 0.94rem;
      font-weight: 700;
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .nx-pin-ic {
      width: 13px;
      height: 13px;
      color: var(--primary);
      flex-shrink: 0;
    }

    .nx-avatar-mini {
      width: 22px;
      height: 22px;
      border-radius: 999px;
      background: var(--primary);
      color: var(--on-primary);
      font-size: 0.7rem;
      font-weight: 800;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }

    .nx-card-items {
      display: flex;
      flex-direction: column;
      gap: 5px;
    }

    .nx-inline-row {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 2px 0;
    }

    .nx-check-circle {
      width: 18px;
      height: 18px;
      border-radius: 999px;
      border: 1.8px solid color-mix(in srgb, var(--text-muted) 55%, transparent);
      background: transparent;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
      cursor: pointer;
      padding: 0;
      color: var(--on-primary);
      transition: all 0.14s ease;
    }

    .nx-check-circle:hover {
      border-color: var(--primary);
    }

    .nx-check-circle.checked {
      background: var(--primary);
      border-color: var(--primary);
    }

    .nx-check-circle svg {
      width: 11px;
      height: 11px;
    }

    .nx-inline-text {
      font-size: 0.86rem;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      flex: 1;
    }

    .nx-inline-text.done {
      text-decoration: line-through;
      color: var(--text-muted);
    }

    .nx-card-snippet {
      margin: 0;
      font-size: 0.84rem;
      color: var(--text-muted);
      display: flex;
      flex-direction: column;
      gap: 3px;
      line-height: 1.45;
    }

    .nx-bullet-preview {
      display: flex;
      align-items: center;
      gap: 7px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .nx-bdot {
      width: 5px;
      height: 5px;
      border-radius: 999px;
      background: var(--primary);
      flex-shrink: 0;
    }

    .nx-bdot-lg {
      width: 7px;
      height: 7px;
    }

    .nx-card-foot {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 8px;
      margin-top: 2px;
    }

    .nx-progress-wrap {
      display: flex;
      align-items: center;
      gap: 7px;
      flex: 1;
      max-width: 130px;
    }

    .nx-progress-bar {
      flex: 1;
      height: 4px;
      border-radius: 999px;
      background: color-mix(in srgb, var(--text) 10%, transparent);
      overflow: hidden;
    }

    .nx-progress-fill {
      height: 100%;
      background: var(--primary);
      border-radius: 999px;
      transition: width 0.2s ease;
    }

    .nx-foot-text {
      font-size: 0.74rem;
      color: var(--text-muted);
      font-weight: 600;
    }

    .nx-shared-tag {
      display: inline-flex;
      align-items: center;
      gap: 5px;
      font-size: 0.73rem;
      font-weight: 600;
      color: var(--on-primary-container);
      background: var(--primary-container);
      padding: 2px 8px;
      border-radius: 999px;
      max-width: 185px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .nx-live-dot {
      width: 6px;
      height: 6px;
      border-radius: 999px;
      background: #16a34a;
      flex-shrink: 0;
    }

    .nx-sidebar-foot {
      padding-top: 8px;
      border-top: 1px solid var(--border);
    }

    .nx-new-wide-btn {
      width: 100%;
      padding: 10px 14px;
      border-radius: 12px;
      border: none;
      background: var(--primary);
      color: var(--on-primary);
      font-size: 0.88rem;
      font-weight: 600;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      cursor: pointer;
    }

    /* Right Canvas */
    .nx-canvas {
      background: var(--bg);
      overflow-y: auto;
      display: flex;
      flex-direction: column;
    }

    .nx-doc-shell {
      max-width: 820px;
      width: 100%;
      margin: 0 auto;
      padding: clamp(16px, 3vw, 34px) clamp(16px, 4vw, 44px) 96px;
      display: flex;
      flex-direction: column;
      gap: 16px;
    }

    .nx-doc-toolbar {
      display: flex;
      align-items: center;
      gap: 8px;
      padding-bottom: 12px;
      border-bottom: 1px solid var(--border);
    }

    .nx-doc-crumbs {
      display: flex;
      align-items: center;
      gap: 6px;
      flex-wrap: wrap;
      flex: 1;
      min-width: 0;
    }

    .nx-type-tag,
    .nx-cat-tag {
      font-size: 0.74rem;
      font-weight: 600;
      padding: 3px 9px;
      border-radius: 999px;
      background: var(--surface);
      border: 1px solid var(--border);
      color: var(--text-muted);
    }

    .nx-doc-actions {
      display: flex;
      align-items: center;
      gap: 6px;
      flex-shrink: 0;
    }

    .nx-share-btn {
      height: 34px;
      padding: 0 12px;
      border-radius: 10px;
      border: none;
      background: var(--primary);
      color: var(--on-primary);
      font-size: 0.82rem;
      font-weight: 600;
      display: inline-flex;
      align-items: center;
      gap: 6px;
      cursor: pointer;
    }

    .nx-settings-drawer {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 14px 16px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }

    .nx-settings-row {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-wrap: wrap;
    }

    .nx-settings-lbl {
      font-size: 0.78rem;
      font-weight: 700;
      color: var(--text-muted);
      min-width: 72px;
    }

    .nx-dot-row,
    .nx-pill-group,
    .nx-settings-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      align-items: center;
    }

    .nx-color-swatch {
      width: 22px;
      height: 22px;
      border-radius: 999px;
      border: 2px solid transparent;
      cursor: pointer;
      transition: transform 0.12s ease;
    }

    .nx-color-swatch.selected {
      transform: scale(1.18);
      box-shadow: 0 0 0 2px var(--surface), 0 0 0 4px var(--primary);
    }

    .nx-mini-pill {
      padding: 4px 10px;
      border-radius: 999px;
      border: 1px solid var(--border);
      background: var(--bg);
      font-size: 0.78rem;
      font-weight: 600;
      color: var(--text);
      cursor: pointer;
    }

    .nx-mini-pill.active {
      background: var(--primary-container);
      color: var(--on-primary-container);
      border-color: transparent;
    }

    .nx-danger-pill {
      color: var(--danger);
      margin-left: auto;
    }

    .nx-doc-content {
      display: flex;
      flex-direction: column;
      gap: 8px;
    }

    .nx-doc-title {
      width: 100%;
      border: none;
      background: transparent;
      outline: none;
      font-size: clamp(1.5rem, 3vw, 2.05rem);
      font-weight: 800;
      letter-spacing: -0.03em;
      padding: 4px 0 8px;
      color: var(--text);
    }

    .nx-grocery-strip {
      display: flex;
      gap: 8px;
      flex-wrap: wrap;
      margin-bottom: 6px;
    }

    .nx-aisle-title {
      font-size: 0.72rem;
      font-weight: 800;
      letter-spacing: 0.06em;
      text-transform: uppercase;
      color: var(--primary);
      margin-top: 12px;
      margin-bottom: 2px;
      display: flex;
      align-items: center;
      gap: 6px;
    }

    .nx-aisle-title span {
      opacity: 0.65;
    }

    .nx-item-row {
      display: flex;
      align-items: center;
      gap: 11px;
      padding: 8px 10px;
      border-radius: 12px;
      background: var(--surface);
      border: 1px solid color-mix(in srgb, var(--border) 75%, transparent);
      transition: border-color 0.12s ease;
    }

    .nx-item-row:focus-within {
      border-color: var(--primary);
    }

    .nx-item-done-row {
      background: transparent;
      border-color: transparent;
      padding: 5px 10px;
    }

    .nx-item-main {
      flex: 1;
      min-width: 0;
    }

    .nx-item-input {
      width: 100%;
      flex: 1;
      min-width: 0;
      border: none;
      background: transparent;
      outline: none;
      font-size: 0.96rem;
    }

    .nx-item-formatted {
      display: flex;
      align-items: center;
      gap: 7px;
      flex-wrap: wrap;
      cursor: text;
      font-size: 0.96rem;
      font-weight: 500;
    }

    .nx-qty-badge {
      font-size: 0.74rem;
      font-weight: 700;
      padding: 2px 8px;
      border-radius: 999px;
      background: var(--primary-container);
      color: var(--on-primary-container);
    }

    .nx-brand-note {
      font-size: 0.82rem;
      color: var(--text-muted);
    }

    .nx-row-del {
      border: none;
      background: transparent;
      color: var(--text-muted);
      opacity: 0.45;
      cursor: pointer;
      padding: 4px 6px;
      font-size: 0.8rem;
      border-radius: 6px;
    }

    .nx-row-del:hover {
      opacity: 1;
      color: var(--danger);
    }

    .nx-add-row {
      display: flex;
      align-items: center;
      gap: 10px;
      padding: 10px 12px;
      margin-top: 6px;
      border-radius: 12px;
      border: 1.5px dashed var(--border);
      background: color-mix(in srgb, var(--surface) 50%, transparent);
    }

    .nx-add-row:focus-within {
      border-color: var(--primary);
      background: var(--surface);
    }

    .nx-add-plus {
      color: var(--primary);
      font-weight: 800;
      font-size: 1.15rem;
      line-height: 1;
    }

    .nx-add-row input {
      flex: 1;
      min-width: 0;
      border: none;
      background: transparent;
      outline: none;
      font-size: 0.95rem;
    }

    .nx-doc-textarea {
      width: 100%;
      min-height: 360px;
      border: none;
      background: var(--surface);
      border-radius: 16px;
      padding: 18px;
      border: 1px solid var(--border);
      outline: none;
      resize: vertical;
      font-size: 1rem;
      line-height: 1.65;
    }

    .nx-done-section {
      margin-top: 16px;
      padding-top: 12px;
      border-top: 1px solid var(--border);
    }

    .nx-done-bar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: 6px;
    }

    .nx-done-toggle {
      border: none;
      background: transparent;
      color: var(--text-muted);
      font-size: 0.84rem;
      font-weight: 600;
      cursor: pointer;
    }

    .nx-done-actions {
      display: flex;
      gap: 8px;
    }

    /* Board Mode */
    .nx-board-wrap {
      max-width: 1680px;
      width: 100%;
      margin: 0 auto;
      padding: 24px clamp(16px, 3vw, 40px) 80px;
    }

    .nx-board-header {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      gap: 16px;
      margin-bottom: 20px;
    }

    .nx-board-title {
      margin: 0;
      font-size: 1.6rem;
      font-weight: 800;
      letter-spacing: -0.025em;
    }

    .nx-board-sub {
      margin: 4px 0 0;
      font-size: 0.88rem;
      color: var(--text-muted);
    }

    .nx-board-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(300px, 100%), 1fr));
      gap: 16px;
    }

    .nx-board-card {
      padding: 16px;
    }

    .nx-canvas-empty,
    .nx-empty {
      margin: auto;
      text-align: center;
      padding: 48px 24px;
      color: var(--text-muted);
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 12px;
    }

    /* Mobile Thumb-Zone FAB */
    .nx-fab {
      position: fixed;
      right: 18px;
      bottom: calc(20px + env(safe-area-inset-bottom));
      z-index: 35;
      height: 52px;
      padding: 0 20px;
      border-radius: 999px;
      border: none;
      background: var(--primary);
      color: var(--on-primary);
      font-size: 0.94rem;
      font-weight: 700;
      display: inline-flex;
      align-items: center;
      gap: 8px;
      box-shadow: 0 10px 28px color-mix(in srgb, var(--primary) 42%, rgba(0, 0, 0, 0.2));
      cursor: pointer;
    }

    .nx-mobile-only {
      display: none !important;
    }

    @media (max-width: 920px) {
      .nx-desktop-only {
        display: none !important;
      }
      .nx-mobile-only {
        display: inline-flex !important;
      }
      .nx-body {
        grid-template-columns: 1fr;
      }
      .nx-sidebar {
        position: static;
        max-height: none;
        border-right: none;
        padding: 14px 14px 96px;
        background: var(--bg);
      }
      .nx-canvas {
        display: none;
      }
      .nx-body.nx-mobile-editing .nx-sidebar {
        display: none;
      }
      .nx-body.nx-mobile-editing .nx-canvas {
        display: flex;
      }
      .nx-brand-name {
        display: none;
      }
    }
  `],
})
export class TestRedesignPageComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly theme = inject(ThemeService);

  readonly desktopView = signal<'split' | 'board'>('split');
  readonly filterMode = signal<'all' | 'shared'>('all');
  readonly search = signal('');
  readonly selectedCollectionId = signal<string | null>(null);
  readonly selectedNoteId = signal<string | null>(null);
  readonly mobileEditorOpen = signal(false);
  readonly showDocSettings = signal(false);
  readonly showNewSheet = signal(false);
  readonly groupByAisle = signal(true);
  readonly doneExpanded = signal(false);
  readonly quickDraft = signal('');
  readonly editorDraft = signal('');
  readonly editingRowId = signal<string | null>(null);

  readonly allColors = NOTE_COLORS;
  readonly allCategories = NOTE_CATEGORIES;
  readonly allTypes: NoteType[] = ['checklist', 'bullet', 'text'];

  readonly allActiveNotes = computed(() =>
    this.store
      .notes()
      .filter((n) => !n.parsed.isArchived)
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt)
  );

  readonly sharedNotesCount = computed(() => this.allActiveNotes().filter((n) => this.isSharedNote(n)).length);

  readonly filteredCollections = computed(() => {
    const mode = this.filterMode();
    return this.store.collections().filter((c) => {
      if (mode === 'shared') return c.shareDirection !== 'personal' || c.sharedWith.length > 0;
      return true;
    });
  });

  readonly selectedCollection = computed(() => {
    const id = this.selectedCollectionId();
    return id ? (this.store.collections().find((c) => c.id === id) ?? null) : null;
  });

  readonly visibleNotes = computed(() => {
    const q = this.search().trim().toLowerCase();
    const mode = this.filterMode();
    const colId = this.selectedCollectionId();
    return this.allActiveNotes().filter((n) => {
      if (colId && n.collectionId !== colId) return false;
      if (mode === 'shared' && !this.isSharedNote(n)) return false;
      if (!q) return true;
      return (
        n.title.toLowerCase().includes(q) ||
        n.rawMarkdown.toLowerCase().includes(q) ||
        n.sharedWith.some((e) => e.toLowerCase().includes(q))
      );
    });
  });

  readonly quickTargetNote = computed(() => {
    const list = this.allActiveNotes();
    return (
      list.find((n) => n.type === 'checklist' && n.category === 'grocery' && n.isPinned) ??
      list.find((n) => n.type === 'checklist' && n.category === 'grocery') ??
      list.find((n) => n.type === 'checklist') ??
      null
    );
  });

  readonly selectedNote = computed<Note | null>(() => {
    const id = this.selectedNoteId();
    const list = this.visibleNotes();
    if (id) {
      const found = this.allActiveNotes().find((n) => n.id === id);
      if (found) return found;
    }
    return list[0] ?? this.allActiveNotes()[0] ?? null;
  });

  isSharedNote(note: Note): boolean {
    return note.shareDirection !== 'personal' || note.sharedWith.length > 0;
  }

  sharedLabel(note: Note): string {
    if (note.shareDirection === 'shared_with_me') {
      return this.i18n.t().sharedBy(note.ownerName || 'Partner');
    }
    if (note.sharedWith.length > 0) {
      const first = note.sharedWith[0].split('@')[0];
      return note.sharedWith.length === 1 ? first : `${first} +${note.sharedWith.length - 1}`;
    }
    return this.i18n.t().tabShared;
  }

  initialFor(ownerName: string | null, sharedWith: string[]): string {
    const raw = (sharedWith[0] || ownerName || 'S').trim();
    return (raw[0] || 'S').toUpperCase();
  }

  notesInCollectionCount(colId: string): number {
    return this.allActiveNotes().filter((n) => n.collectionId === colId).length;
  }

  toggleCollectionFilter(colId: string): void {
    this.selectedCollectionId.set(this.selectedCollectionId() === colId ? null : colId);
  }

  openNote(id: string): void {
    this.selectedNoteId.set(id);
    this.mobileEditorOpen.set(true);
    this.showDocSettings.set(false);
    this.editorDraft.set('');
  }

  openInFocus(id: string): void {
    this.selectedNoteId.set(id);
    this.desktopView.set('split');
    this.mobileEditorOpen.set(true);
  }

  previewItems(note: Note): ListItem[] {
    return [...note.parsed.items].sort((a, b) => Number(a.isChecked) - Number(b.isChecked)).slice(0, 3);
  }

  doneCount(note: Note): number {
    return note.parsed.items.filter((i) => i.isChecked).length;
  }

  progressFor(note: Note): number {
    const total = note.parsed.items.length;
    return total === 0 ? 0 : Math.round((this.doneCount(note) / total) * 100);
  }

  uncheckedFor(note: Note): ListItem[] {
    return note.parsed.items.filter((i) => !i.isChecked);
  }

  checkedFor(note: Note): ListItem[] {
    return note.parsed.items.filter((i) => i.isChecked);
  }

  groupedUnchecked(note: Note): { aisle: GroceryAisle; list: ListItem[] }[] {
    const active = this.uncheckedFor(note);
    return GROCERY_AISLES.map((aisle) => ({
      aisle,
      list: active.filter((it) => classifyGroceryAisle(it.text) === aisle),
    })).filter((g) => g.list.length > 0);
  }

  parseItem(text: string) {
    return parseExistingGroceryItem(text);
  }

  hasBadges(text: string): boolean {
    const p = parseExistingGroceryItem(text);
    return Boolean(p.quantity || p.note);
  }

  submitQuickCapture(note: Note): void {
    const lines = splitPastedLines(this.quickDraft());
    if (lines.length === 0) return;
    this.quickDraft.set('');
    this.appendItems(note, lines);
  }

  addEditorItem(note: Note): void {
    const lines = splitPastedLines(this.editorDraft());
    if (lines.length === 0) return;
    this.editorDraft.set('');
    this.appendItems(note, lines);
  }

  private appendItems(note: Note, lines: string[]): void {
    const isGrocery = note.type === 'checklist' && note.category === 'grocery';
    const next = [...note.parsed.items];
    for (const rawLine of lines) {
      const text = isGrocery
        ? (() => {
            const p = parseQuickGroceryInput(rawLine);
            return formatGroceryItem(p.name, p.quantity, p.note);
          })()
        : rawLine;
      next.push({ id: makeId(), text, isChecked: false });
    }
    this.commitNote(note, { items: next }, true);
  }

  toggleItemInline(note: Note, itemId: string): void {
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, isChecked: !i.isChecked } : i));
    this.commitNote(note, { items: next }, true);
  }

  updateItemText(note: Note, itemId: string, text: string): void {
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, text } : i));
    this.commitNote(note, { items: next }, false);
  }

  removeItem(note: Note, itemId: string): void {
    const next = note.parsed.items.filter((i) => i.id !== itemId);
    this.commitNote(note, { items: next }, true);
  }

  uncheckAll(note: Note): void {
    const next = note.parsed.items.map((i) => ({ ...i, isChecked: false }));
    this.commitNote(note, { items: next }, true);
  }

  clearChecked(note: Note): void {
    const next = note.parsed.items.filter((i) => !i.isChecked);
    this.commitNote(note, { items: next }, true);
  }

  updateTitle(note: Note, title: string): void {
    this.commitNote(note, { title }, false);
  }

  updatePlainText(note: Note, plainText: string): void {
    this.commitNote(note, { plainText }, false);
  }

  updateNoteMeta(note: Note, meta: { color?: NoteColor; category?: NoteCategory }): void {
    this.commitNote(note, meta, true);
  }

  convertNoteType(note: Note, nextType: NoteType): void {
    if (note.type === nextType) return;
    let nextPlain = note.parsed.plainText;
    let nextItems = note.parsed.items;
    if (nextType === 'text') {
      nextPlain = nextItems.map((i) => i.text).join('\n');
      nextItems = [];
    } else if (note.type === 'text') {
      nextItems = nextPlain
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean)
        .map((text) => ({ id: makeId(), text, isChecked: false }));
      nextPlain = '';
    } else if (nextType === 'bullet') {
      nextItems = nextItems.map((i) => ({ ...i, isChecked: false }));
    }
    this.commitNote(note, { type: nextType, plainText: nextPlain, items: nextItems }, true);
  }

  async createAndSelect(type: NoteType): Promise<void> {
    this.showNewSheet.set(false);
    await this.store.createNote(type, this.selectedCollectionId());
    const createdId = this.store.editingNoteId();
    this.store.editingNoteId.set(null);
    if (createdId) {
      this.openNote(createdId);
    }
  }

  async createCollection(): Promise<void> {
    this.showNewSheet.set(false);
    const title = window.prompt(this.i18n.t().collectionPrompt);
    if (title?.trim()) {
      await this.store.createCollection(title);
      this.store.activeCollectionId.set(null);
    }
  }

  deleteAndReset(note: Note): void {
    void this.store.deleteNote(note);
    this.mobileEditorOpen.set(false);
    this.showDocSettings.set(false);
    this.selectedNoteId.set(null);
  }

  private commitNote(
    note: Note,
    patch: {
      title?: string;
      type?: NoteType;
      color?: NoteColor;
      category?: NoteCategory;
      plainText?: string;
      items?: ListItem[];
    },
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
      default: return '#5a27d6';
    }
  }

  colorTint(c: NoteColor): string {
    return `color-mix(in srgb, ${this.colorAccent(c)} 15%, transparent)`;
  }

  cardSurface(c: NoteColor): string {
    return `var(--card-${c})`;
  }
}
