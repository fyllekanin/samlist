import { Component, DestroyRef, ElementRef, HostListener, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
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
import { AppUpdateService } from '../../services/app-update.service';
import { GroceryAislesService } from '../../services/grocery-aisles.service';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';
import { ThemeService } from '../../services/theme.service';
import {
  formatGroceryItem,
  parseExistingGroceryItem,
  parseQuickGroceryInput,
} from '../../utils/grocery.util';
import { extractUrls, makeId, parseMarkdown, serializeMarkdown, splitPastedLines } from '../../utils/markdown.util';

const DESKTOP_VIEW_KEY = 'samlist_desktop_view_v1';
const GUEST_CLOUD_PROMPT_DISMISSED_KEY = 'samlist_guest_cloud_prompt_dismissed_v1';

@Component({
  selector: 'sl-workspace-page',
  standalone: true,
  imports: [FormsModule, RouterLink],
  template: `
    <div class="nx-shell" [class.nx-shell-landing]="!store.showWorkspace()">
      <!-- Top Bar -->
      <header class="nx-topbar">
        <div class="nx-topbar-left">
          <a routerLink="/" class="nx-brand" [title]="i18n.t().appName" (click)="onBrandClick()">
            <img src="/icon.svg" alt="Samlist" class="nx-logo" />
            <span class="nx-brand-name">Samlist</span>
          </a>

          @if (store.showWorkspace()) {
            <div class="nx-view-switch nx-desktop-only" role="tablist">
              <button
                type="button"
                class="nx-seg-btn"
                [class.active]="desktopView() === 'split'"
                data-testid="view-focus" (click)="chooseDesktopView('split')"
              >
                <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="3" y="3" width="18" height="18" rx="3"/><line x1="9" y1="3" x2="9" y2="21"/>
                </svg>
                {{ i18n.t().viewFocus }}
              </button>
              <button
                type="button"
                class="nx-seg-btn"
                [class.active]="desktopView() === 'board'"
                data-testid="view-board" (click)="chooseDesktopView('board')"
              >
                <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/>
                  <rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>
                </svg>
                {{ i18n.t().viewBoard }}
              </button>
            </div>
          }
        </div>

        <div class="nx-topbar-right">
          @if (!store.isOnline()) {
            @let waiting = store.unsyncedNoteIds().size;
            <span
              class="nx-offline-badge"
              data-testid="offline-badge"
              [title]="waiting > 0 ? i18n.t().offlinePendingLabel(waiting) : i18n.t().offlineLabel"
            >
              <span class="nx-desktop-only">{{ waiting > 0 ? i18n.t().offlinePendingLabel(waiting) : i18n.t().offlineLabel }}</span>
              <span class="nx-mobile-only">Offline{{ waiting > 0 ? ' · ' + waiting : '' }}</span>
            </span>
          }

          @if (store.isConnected()) {
            <button
              type="button"
              class="nx-mini-pill"
              [title]="store.providerDisplayName() + ' · ' + (store.driveUser()?.emailAddress || '')"
              (click)="cloudModalOpen.set(true)"
            >
              <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
              </svg>
              <span class="nx-desktop-only">{{ store.providerDisplayName() }}</span>
            </button>
            <button
              type="button"
              class="nx-icon-btn"
              [disabled]="store.syncing()"
              [title]="store.providerDisplayName() + ' · ' + (store.driveUser()?.emailAddress || '') + ' · ' + i18n.t().syncNow"
              [attr.aria-label]="i18n.t().syncNow"
              (click)="store.refreshDrive()"
            >
              <svg class="nx-ic" [class.nx-spin]="store.syncing()" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/>
                <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16"/><path d="M16 16h5v5"/>
              </svg>
            </button>
          } @else {
            <button type="button" class="nx-pill-cta" [disabled]="store.syncing()" (click)="cloudModalOpen.set(true)">
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
              </svg>
              <span>{{ i18n.t().connectCloud }}</span>
            </button>
          }

          <button
            type="button"
            class="nx-icon-btn"
            (click)="theme.cycle()"
            [title]="i18n.t().themeLabel(theme.mode())"
            [attr.aria-label]="i18n.t().themeLabel(theme.mode())"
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

          <select
            class="nx-icon-btn nx-lang-btn"
            (change)="i18n.setLang($any($event.target).value)"
            [title]="i18n.t().changeLanguage"
            [attr.aria-label]="i18n.t().changeLanguage"
            style="text-align: center; appearance: none; -webkit-appearance: none; padding: 0 8px;"
          >
            @for (opt of i18n.supportedLangs; track opt.code) {
              <option [value]="opt.code" [selected]="opt.code === i18n.lang()">{{ opt.code === i18n.lang() ? opt.code.toUpperCase() : opt.label }}</option>
            }
          </select>
        </div>
      </header>

      <!-- Global Sync / Demo / Import Banners -->
      @if (store.syncError(); as err) {
        <div class="nx-global-banner nx-banner-danger">
          <span>{{ err }}</span>
          <div style="display: flex; align-items: center; gap: 6px; flex-shrink: 0;">
            @if (!store.isConnected()) {
              <button type="button" class="nx-pill-cta nx-pill-sm" (click)="cloudModalOpen.set(true)">{{ i18n.t().connectCloud }}</button>
            }
            <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="store.syncError.set(null)">✕</button>
          </div>
        </div>
      }
      @if (appUpdate.updateReady()) {
        <div class="nx-global-banner nx-banner-accent" data-testid="update-banner">
          <span>{{ i18n.t().updateReadyLabel }}</span>
          <div style="display: flex; align-items: center; gap: 6px; flex-shrink: 0;">
            <button type="button" class="nx-pill-cta nx-pill-sm" (click)="reloadForUpdate()">{{ i18n.t().updateReloadLabel }}</button>
            <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="appUpdate.updateReady.set(false)">✕</button>
          </div>
        </div>
      }
      @if (store.syncNotice(); as notice) {
        <div class="nx-global-banner nx-banner-accent">
          <span>✓ {{ notice }}</span>
          <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="store.syncNotice.set(null)">✕</button>
        </div>
      }
      @if (store.importFlowRequested()) {
        <div class="nx-global-banner nx-banner-accent">
          <span><strong>{{ i18n.t().importFromAndroidBannerTitle }}</strong> — {{ i18n.t().importFromAndroidBannerBody }}</span>
          <div style="display: flex; align-items: center; gap: 6px; flex-shrink: 0;">
            <button type="button" class="nx-pill-cta nx-pill-sm" (click)="store.importSharedFromDrive()">
              {{ i18n.t().importSharedBtn }}
            </button>
            <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="store.importFlowRequested.set(false)">✕</button>
          </div>
        </div>
      }

      @if (!store.showWorkspace()) {
        <main class="main-content" style="flex: 1;">
          <div class="landing-wrap">
            <section class="landing-hero">
              <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap;">
                <img src="/icon.svg" alt="Samlist" style="width: 48px; height: 48px; filter: drop-shadow(0 6px 14px rgba(90, 39, 214, 0.28));" />
                <span class="pill pill-primary">{{ i18n.t().landingEyebrow }}</span>
              </div>
              <h1>{{ i18n.t().landingTitle }}</h1>
              <p class="landing-subtitle">{{ i18n.t().landingSubtitle }}</p>
              <div class="landing-actions">
                <button
                  type="button"
                  class="btn btn-primary btn-lg"
                  data-testid="landing-connect-cloud"
                  [disabled]="store.syncing()"
                  (click)="cloudModalOpen.set(true)"
                >
                  <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
                  </svg>
                  {{ i18n.t().connectCloud }}
                </button>
                <a
                  href="https://github.com/fyllekanin/samlist/releases/latest"
                  target="_blank"
                  rel="noopener noreferrer"
                  class="btn btn-lg"
                  style="text-decoration: none;"
                >
                  📱 {{ i18n.t().landingDownloadAndroid }}
                </a>
              </div>
              <p class="landing-local-start">
                <button type="button" class="inline-link landing-local-btn" data-testid="landing-start-local" (click)="store.startWithoutCloud()">
                  {{ i18n.t().startWithoutCloud }} →
                </button>
                <span>{{ i18n.t().startWithoutCloudHint }}</span>
              </p>
            </section>

            <section class="feature-grid">
              @for (feat of i18n.t().landingFeatures; track feat.title) {
                <div class="feature-card">
                  <span class="feature-icon">{{ feat.icon }}</span>
                  <h2>{{ feat.title }}</h2>
                  <p>{{ feat.body }}</p>
                </div>
              }
            </section>

            <section class="drive-why-card">
              <h2>{{ i18n.t().landingDriveTitle }}</h2>
              <p>{{ i18n.t().landingDriveBody }}</p>
              <div style="margin-top: 4px;">
                <a routerLink="/privacy" class="inline-link">{{ i18n.t().landingPrivacyLink }} →</a>
              </div>
            </section>
          </div>
        </main>

        <footer class="site-footer">
          <div class="site-footer-inner">
            <span>{{ i18n.t().footerServerless }}</span>
            <div class="footer-links">
              <a href="https://github.com/fyllekanin/samlist/releases/latest" target="_blank" rel="noopener noreferrer">
                {{ i18n.t().footerDownloadAndroid }}
              </a>
              <a routerLink="/privacy">{{ i18n.t().footerPrivacy }}</a>
              <a routerLink="/terms">{{ i18n.t().footerTerms }}</a>
              <a href="https://github.com/fyllekanin/samlist" target="_blank" rel="noopener noreferrer">GitHub</a>
            </div>
          </div>
        </footer>
      } @else {
      <!-- BODY -->
      <div class="nx-body" [class.nx-mode-board]="!isMobileViewport() && desktopView() === 'board'" [class.nx-mobile-editing]="isMobileViewport() && mobileEditorOpen()">
        <!-- LEFT SIDEBAR (Desktop Split) / COMPACT MOBILE FEED -->
        <aside class="nx-sidebar">
          <div class="nx-search-box">
            <svg class="nx-ic nx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>
            </svg>
            <input
              #sidebarSearchInput
              [ngModel]="search()"
              (ngModelChange)="search.set($event)"
              [placeholder]="i18n.t().searchPlaceholder"
            />
            @if (search().length > 0) {
              <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="search.set('')">✕</button>
            }
          </div>

          <!-- Instant Quick-Add to Pinned/Grocery List -->
          @if (quickTargetNote(); as qNote) {
            <form class="nx-quick-capture" (ngSubmit)="submitQuickCapture(qNote)">
              <span class="nx-qc-dot" [style.background]="colorAccent(qNote.color)"></span>
              <input
                name="quickCapture"
                [ngModel]="quickDraft()"
                (ngModelChange)="quickDraft.set($event)"
                (paste)="onQuickCapturePaste($event, qNote)"
                [placeholder]="i18n.t().quickAddTo(qNote.title || i18n.t().types[qNote.type])"
              />
              @if (quickDraft().trim().length > 0) {
                <button type="submit" class="nx-qc-add" [title]="i18n.t().add">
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
            @if (store.isConnected() && store.activeProvider() === 'google_drive') {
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
            <div class="nx-section-label">{{ i18n.t().sectionCollections }}</div>
            <div class="nx-col-list">
              @for (col of filteredCollections(); track col.id) {
                <div class="nx-col-row" [class.active]="selectedCollectionId() === col.id" (click)="toggleCollectionFilter(col.id)">
                  <span class="nx-col-icon" [style.background]="colorTint(col.color)" [style.color]="colorAccent(col.color)">
                    <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z"/>
                    </svg>
                  </span>
                  <span class="nx-col-title">{{ col.title }}</span>
                  <span class="nx-col-meta">{{ notesInCollectionCount(col.id) }}</span>
                  @if (col.sharedWith.length > 0 || col.shareDirection !== 'personal') {
                    <button
                      type="button"
                      class="nx-shared-tag nx-shared-btn"
                      [title]="sharedDetails(col.shareDirection, col.ownerName, col.sharedWith)"
                      (click)="$event.stopPropagation(); store.sharingCollectionId.set(col.id)"
                    >
                      <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                        <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                      </svg>
                      {{ i18n.t().sharedBadge }}
                    </button>
                  }
                </div>
              }
            </div>
          }

          <!-- Active Collection Controls (Rename, Color, Share, Delete) -->
          @if (selectedCollection(); as activeCol) {
            <div class="nx-col-manage">
              <div class="nx-col-manage-top">
                <strong class="nx-col-manage-title">{{ activeCol.title }}</strong>
                <button type="button" class="nx-text-btn" (click)="selectedCollectionId.set(null)">
                  {{ i18n.t().showAll }}
                </button>
              </div>
              @if (activeCol.canEdit !== false && activeCol.shareDirection !== 'shared_with_me') {
                <div class="nx-dot-row">
                  @for (c of allColors; track c) {
                    <button
                      type="button"
                      class="nx-color-swatch nx-swatch-sm"
                      [class.selected]="activeCol.color === c"
                      [style.background]="colorAccent(c)"
                      [title]="i18n.t().colors[c]"
                      (click)="store.updateCollectionColor(activeCol, c)"
                    ></button>
                  }
                </div>
              }
              <div class="nx-pill-group">
                @if (activeCol.canEdit !== false && activeCol.shareDirection !== 'shared_with_me') {
                  <button type="button" class="nx-mini-pill" (click)="renameCollection(activeCol)">
                    {{ i18n.t().renameCollection }}
                  </button>
                }
                <button type="button" class="nx-mini-pill" (click)="store.sharingCollectionId.set(activeCol.id)">
                  {{ i18n.t().share }}
                </button>
                @if (activeCol.canEdit !== false && activeCol.shareDirection !== 'shared_with_me') {
                  <button type="button" class="nx-mini-pill nx-danger-pill" (click)="deleteCollection(activeCol)">
                    {{ i18n.t().delete }}
                  </button>
                }
              </div>
            </div>
          } @else {
            <div class="nx-section-row">
              <span class="nx-section-label">
                {{ i18n.t().sectionListsNotes }}
              </span>
            </div>
          }

          <!-- Lists Feed: Stable order, ZERO accidental check-offs on click! -->
          <div class="nx-feed">
            @for (note of visibleNotes(); track note.id) {
              <div
                role="button"
                tabindex="0"
                class="nx-nav-item"
                data-testid="nav-note"
                [class.nx-nav-selected]="!isMobileViewport() && selectedNote()?.id === note.id"
                [class.nx-nav-shared]="isSharedNote(note)"
                (click)="openNote(note.id)"
                (keydown.enter)="openNote(note.id)"
                (keydown.space)="$event.preventDefault(); openNote(note.id)"
              >
                <div class="nx-nav-top">
                  <span class="nx-color-dot" [style.background]="colorAccent(note.color)"></span>
                  <span class="nx-nav-title">{{ note.title || i18n.t().types[note.type] }}</span>
                  @if (store.unsyncedNoteIds().has(note.id)) {
                    <svg
                      class="nx-pending-ic"
                      data-testid="note-pending-sync"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="2"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                      role="img"
                      [attr.aria-label]="i18n.t().pendingSyncLabel"
                    >
                      <title>{{ i18n.t().pendingSyncLabel }}</title>
                      <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
                      <path d="M12 12v3l2 1"/>
                    </svg>
                  }
                  @if (note.isPinned) {
                    <svg class="nx-pin-ic" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                      <path d="M16 3l5 5-4 4 1 5-3 3-4-4-5 5-1-1 5-5-4-4 3-3 5 1 4-4z"/>
                    </svg>
                  }
                  @if (note.type === 'checklist' && note.parsed.items.length > 0) {
                    <span class="nx-nav-count">{{ doneCount(note) }}/{{ note.parsed.items.length }}</span>
                  }
                </div>

                <div class="nx-nav-preview">{{ compactPreview(note) }}</div>

                @if (note.type === 'checklist' && note.parsed.items.length > 0) {
                  <div class="nx-progress-bar nx-progress-thin">
                    <div class="nx-progress-fill" [style.width.%]="progressFor(note)"></div>
                  </div>
                }
                @if (isSharedNote(note) || note.category !== 'none') {
                  <div class="nx-nav-meta-row">
                    @if (isSharedNote(note)) {
                      <button
                        type="button"
                        class="nx-shared-tag nx-shared-btn"
                        [title]="sharedDetails(note.shareDirection, note.ownerName, note.sharedWith)"
                        (click)="$event.stopPropagation(); store.sharingNoteId.set(note.id)"
                        (keydown.enter)="$event.stopPropagation()"
                        (keydown.space)="$event.stopPropagation()"
                      >
                        <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                          <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                          <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                        </svg>
                        {{ i18n.t().sharedBadge }}
                      </button>
                    }
                    @if (note.category !== 'none') {
                      <span class="nx-cat-micro">{{ i18n.t().categories[note.category] }}</span>
                    }
                  </div>
                }
              </div>
            } @empty {
              <div class="nx-empty" style="display: flex; flex-direction: column; align-items: center; gap: 10px;">
                <span>{{ sidebarEmptyMessage() }}</span>
                <div style="display: flex; gap: 8px; flex-wrap: wrap; justify-content: center;">
                  @if (search().trim()) {
                    <button type="button" class="nx-mini-pill" (click)="search.set('')">
                      {{ i18n.t().clearSearch }}
                    </button>
                  } @else if (filterMode() === 'shared' && store.isConnected()) {
                    <button type="button" class="nx-pill-cta nx-pill-sm" (click)="store.importSharedFromDrive()">
                      {{ i18n.t().importSharedShort }}
                    </button>
                  } @else {
                    <button type="button" class="nx-pill-cta nx-pill-sm" (click)="showNewSheet.set(true)">
                      + {{ i18n.t().newList }}
                    </button>
                  }
                </div>
              </div>
            }

            <!-- Collapsible Archived Section -->
            @if (store.archivedNotes().length > 0 && !search().trim()) {
              <div class="nx-archived-wrap">
                <button type="button" class="nx-archived-toggle" (click)="archivedOpen.set(!archivedOpen())">
                  <span>{{ archivedOpen() ? '▾' : '▸' }} {{ i18n.t().archivedHeader(store.archivedNotes().length) }}</span>
                </button>
                @if (archivedOpen()) {
                  @for (note of store.archivedNotes(); track note.id) {
                    <button
                      type="button"
                      class="nx-nav-item nx-nav-archived"
                      [class.nx-nav-selected]="!isMobileViewport() && selectedNote()?.id === note.id"
                      (click)="openNote(note.id)"
                    >
                      <div class="nx-nav-top">
                        <span class="nx-color-dot" [style.background]="colorAccent(note.color)"></span>
                        <span class="nx-nav-title">{{ note.title || i18n.t().types[note.type] }}</span>
                      </div>
                    </button>
                  }
                }
              </div>
            }
          </div>

          <!-- Desktop Sidebar New Button & Compact Links -->
          <div class="nx-sidebar-foot">
            <button type="button" class="nx-new-wide-btn nx-desktop-only" data-testid="new-list" (click)="showNewSheet.set(true)">
              <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round">
                <path d="M12 5v14M5 12h14"/>
              </svg>
              {{ selectedCollection() ? i18n.t().newList : (i18n.t().newListOrCollection) }}
            </button>
            <div class="nx-foot-links">
              @if (store.notes().length > 0) {
                <button type="button" class="nx-foot-link" (click)="store.noteActions.exportAllMarkdown()">
                  {{ i18n.t().exportAllMd }}
                </button>
              }
              <a href="https://github.com/fyllekanin/samlist/releases/latest" target="_blank" rel="noopener noreferrer" class="nx-foot-link">
                Android
              </a>
              <a routerLink="/privacy" class="nx-foot-link">{{ i18n.t().footerPrivacy }}</a>
              <a routerLink="/terms" class="nx-foot-link">{{ i18n.t().footerTerms }}</a>
              <a href="https://github.com/fyllekanin/samlist" target="_blank" rel="noopener noreferrer" class="nx-foot-link">GitHub</a>
            </div>
          </div>
        </aside>

        <!-- RIGHT CANVAS (Desktop Focus Split / Board + Mobile Full-Screen Editor) -->
        <main #canvasScroll class="nx-canvas">
          @if (!isMobileViewport() && desktopView() === 'board') {
            <div class="nx-board-wrap">
              <div class="nx-board-header">
                <div>
                  <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap;">
                    <h1 class="nx-board-title">
                      {{ selectedCollection()?.title || (filterMode() === 'shared' ? i18n.t().tabShared : (i18n.t().allYourLists)) }}
                    </h1>
                    @if (selectedCollection()) {
                      <button type="button" class="nx-chip" (click)="selectedCollectionId.set(null)">
                        ✕ {{ i18n.t().showAll }}
                      </button>
                    }
                  </div>
                  <p class="nx-board-sub">
                    {{ i18n.t().boardHint }}
                  </p>
                </div>
                <div class="nx-board-controls">
                  <div class="nx-search-box" style="width: 240px;">
                    <svg class="nx-ic nx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>
                    </svg>
                    <input [ngModel]="search()" (ngModelChange)="search.set($event)" [placeholder]="i18n.t().searchPlaceholder" />
                    @if (search().length > 0) {
                      <button type="button" class="nx-clear-btn" (click)="search.set('')">✕</button>
                    }
                  </div>
                  <button type="button" class="nx-chip" [class.active]="filterMode() === 'all'" (click)="filterMode.set('all')">
                    {{ i18n.t().tabAll }} <span class="nx-chip-num">{{ allActiveNotes().length }}</span>
                  </button>
                  <button type="button" class="nx-chip" [class.active]="filterMode() === 'shared'" (click)="filterMode.set(filterMode() === 'shared' ? 'all' : 'shared')">
                    {{ i18n.t().tabShared }} <span class="nx-chip-num">{{ sharedNotesCount() }}</span>
                  </button>
                  <button type="button" class="nx-pill-cta" (click)="showNewSheet.set(true)">
                    + {{ i18n.t().newBtn }}
                  </button>
                </div>
              </div>

              <div class="nx-board-grid">
                @for (note of visibleNotes(); track note.id) {
                  <article
                    class="nx-board-card"
                    [class.nx-nav-shared]="isSharedNote(note)"
                    [style.background]="cardSurface(note.color)"
                    (click)="openInFocus(note.id)"
                  >
                    <div class="nx-nav-top">
                      <span class="nx-color-dot" [style.background]="colorAccent(note.color)"></span>
                      <h3 class="nx-board-card-title">{{ note.title || i18n.t().types[note.type] }}</h3>
                    </div>
                    @if (note.type === 'checklist') {
                      <div class="nx-board-items">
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
                      <div style="margin-top: auto; display: flex; flex-direction: column; gap: 6px;">
                        <div class="nx-progress-bar">
                          <div class="nx-progress-fill" [style.width.%]="progressFor(note)"></div>
                        </div>
                        <div class="nx-nav-meta-row">
                          <span class="nx-nav-count">{{ doneCount(note) }}/{{ note.parsed.items.length }}</span>
                          @if (isSharedNote(note)) {
                            <button
                              type="button"
                              class="nx-shared-tag nx-shared-btn"
                              [title]="sharedDetails(note.shareDirection, note.ownerName, note.sharedWith)"
                              (click)="$event.stopPropagation(); store.sharingNoteId.set(note.id)"
                            >
                              <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                                <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                                <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                              </svg>
                              {{ i18n.t().sharedBadge }}
                            </button>
                          }
                        </div>
                      </div>
                    } @else if (note.type === 'bullet') {
                      <div class="nx-board-snippet">
                        @for (item of note.parsed.items.slice(0, 5); track item.id) {
                          <div class="nx-bullet-preview"><span class="nx-bdot"></span>{{ item.text }}</div>
                        }
                      </div>
                      @if (isSharedNote(note)) {
                        <div class="nx-nav-meta-row" style="margin-top: auto;">
                          <button
                            type="button"
                            class="nx-shared-tag nx-shared-btn"
                            [title]="sharedDetails(note.shareDirection, note.ownerName, note.sharedWith)"
                            (click)="$event.stopPropagation(); store.sharingNoteId.set(note.id)"
                          >
                            <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                              <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                              <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                            </svg>
                            {{ i18n.t().sharedBadge }}
                          </button>
                        </div>
                      }
                    } @else {
                      <p class="nx-board-snippet">{{ note.parsed.plainText.trim() || '—' }}</p>
                      @if (isSharedNote(note)) {
                        <div class="nx-nav-meta-row" style="margin-top: auto;">
                          <button
                            type="button"
                            class="nx-shared-tag nx-shared-btn"
                            [title]="sharedDetails(note.shareDirection, note.ownerName, note.sharedWith)"
                            (click)="$event.stopPropagation(); store.sharingNoteId.set(note.id)"
                          >
                            <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                              <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                              <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                            </svg>
                            {{ i18n.t().sharedBadge }}
                          </button>
                        </div>
                      }
                    }
                  </article>
                } @empty {
                  <div class="nx-empty" style="grid-column: 1 / -1;">{{ sidebarEmptyMessage() }}</div>
                }
              </div>
            </div>
          } @else if (selectedNote(); as note) {
            <!-- FOCUS DOCUMENT EDITOR -->
            <div class="nx-doc-shell">
              <div class="nx-doc-toolbar">
                <button type="button" class="nx-icon-btn nx-mobile-only" (click)="closeMobileEditor()" [title]="i18n.t().back" [attr.aria-label]="i18n.t().back">
                  <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m15 18-6-6 6-6"/>
                  </svg>
                </button>

                <div class="nx-doc-crumbs">
                  <span class="nx-type-tag">{{ rawMode() ? i18n.t().rawMd : i18n.t().types[note.type] }}</span>
                  @if (note.category !== 'none') {
                    <span class="nx-cat-tag">{{ i18n.t().categories[note.category] }}</span>
                  }
                  @if (primaryPeer(); as peer) {
                    <span class="nx-peer-pill">
                      <span class="nx-live-dot"></span>
                      @if (peer.focusLine !== null && note.type === 'text') {
                        {{ i18n.t().peerEditingLine(peer.name, peer.focusLine) }}
                      } @else if (peer.editing) {
                        {{ i18n.t().peerEditing(peer.name) }}
                      } @else {
                        {{ i18n.t().peerViewing(peer.name) }}
                      }
                    </span>
                  } @else if (store.liveUpdatedNoteId() === note.id) {
                    <span class="nx-peer-pill">
                      ↻ {{ store.liveUpdatedBy() ? i18n.t().liveUpdatedBy(store.liveUpdatedBy()!) : i18n.t().liveUpdatedBadge }}
                    </span>
                  } @else if (isSharedNote(note)) {
                    <button
                      type="button"
                      class="nx-shared-tag nx-shared-btn"
                      [title]="sharedDetails(note.shareDirection, note.ownerName, note.sharedWith)"
                      (click)="store.sharingNoteId.set(note.id)"
                    >
                      @if (store.liveSync.connected()) {
                        <span class="nx-live-dot"></span>
                      } @else {
                        <svg class="nx-ic-xs" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                          <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                          <path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>
                        </svg>
                      }
                      {{ i18n.t().sharedBadge }}
                    </button>
                  }
                </div>

                <div class="nx-doc-actions">
                  <button
                    type="button"
                    class="nx-icon-btn"
                    [class.active]="showFind()"
                    (click)="toggleFind()"
                    [title]="i18n.t().findInNote"
                    [attr.aria-label]="i18n.t().findInNote"
                  >
                    <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>
                    </svg>
                  </button>
                  <button
                    type="button"
                    class="nx-icon-btn"
                    [class.active]="note.isPinned"
                    data-testid="pin-list"
                    (click)="store.toggleNotePin(note)"
                    [title]="note.isPinned ? (i18n.t().unpin) : (i18n.t().pin)"
                    [attr.aria-label]="note.isPinned ? (i18n.t().unpin) : (i18n.t().pin)"
                  >
                    <svg class="nx-ic" viewBox="0 0 24 24" [attr.fill]="note.isPinned ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 17v5"/><path d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"/>
                    </svg>
                  </button>
                  @if (note.shareLinkRole === 'joined') {
                    <button
                      type="button"
                      class="nx-mini-pill"
                      style="color: #dc2626;"
                      data-testid="leave-list"
                      (click)="onLeaveSharedLink(note)"
                    >
                      {{ i18n.t().leaveList }}
                    </button>
                  } @else {
                    <button type="button" class="nx-share-btn" data-testid="open-share" (click)="store.sharingNoteId.set(note.id)">
                      <svg class="nx-ic-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/>
                        <line x1="19" y1="8" x2="19" y2="14"/><line x1="22" y1="11" x2="16" y2="11"/>
                      </svg>
                      <span>{{ i18n.t().share }}</span>
                    </button>
                  }
                  <button
                    type="button"
                    class="nx-icon-btn"
                    [class.active]="showDocSettings()"
                    data-testid="list-settings" (click)="showDocSettings.set(!showDocSettings())"
                    [title]="i18n.t().customizeList"
                    [attr.aria-label]="i18n.t().customizeList"
                  >
                    <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="3"/>
                      <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"/>
                    </svg>
                  </button>
                </div>
              </div>

              <!-- Editor Status Banners -->
              @if (note.shareLinkRevoked) {
                <div class="nx-banner nx-banner-danger" data-testid="share-revoked-banner">
                  <span>
                    {{ i18n.t().ownerStoppedSharing }}
                  </span>
                  <button type="button" class="nx-mini-pill" data-testid="share-revoked-remove" (click)="store.links.leaveJoinedShareLink(note.id)">
                    {{ i18n.t().remove }}
                  </button>
                </div>
              } @else if (note.canEdit === false) {
                <div class="nx-banner">{{ i18n.t().viewOnlyBanner }}</div>
              }
              @if (!note.shareLinkRevoked && !store.isConnected() && !guestCloudPromptDismissed()) {
                <div class="nx-banner" data-testid="guest-connect-cloud-banner">
                  <span>{{ i18n.t().guestJoinedLocalOnly }}</span>
                  <button type="button" class="nx-pill-cta nx-pill-sm" data-testid="guest-connect-cloud" (click)="cloudModalOpen.set(true)">
                    {{ i18n.t().connectCloud }}
                  </button>
                  <button type="button" class="nx-mini-pill" (click)="dismissGuestCloudPrompt()">
                    {{ i18n.t().dismiss }}
                  </button>
                </div>
              }
              @if (note.parsed.isArchived) {
                <div class="nx-banner">
                  <span>{{ i18n.t().archivedBanner }}</span>
                  <button type="button" class="nx-pill-cta nx-pill-sm" (click)="toggleArchiveSelected(note)">
                    {{ i18n.t().unarchive }}
                  </button>
                </div>
              }
              @if (note.conflictRemoteMarkdown) {
                <div class="nx-banner nx-banner-danger" style="flex-direction: column; align-items: stretch;">
                  <strong>{{ i18n.t().driveConflictTitle }}</strong>
                  <div style="font-size: 0.85rem; opacity: 0.9;">{{ i18n.t().driveConflictBody }}</div>
                  <div style="display: flex; gap: 6px; flex-wrap: wrap; margin-top: 6px;">
                    <button type="button" class="nx-pill-cta nx-pill-sm" (click)="store.resolveDriveConflict(note, 'merge')">{{ i18n.t().driveConflictMerge }}</button>
                    <button type="button" class="nx-mini-pill" (click)="store.resolveDriveConflict(note, 'mine')">{{ i18n.t().liveConflictKeepMine }}</button>
                    <button type="button" class="nx-mini-pill" (click)="store.resolveDriveConflict(note, 'theirs')">{{ i18n.t().driveConflictUseRemote }}</button>
                  </div>
                </div>
              }
              @if (store.liveRowConflict(); as conflict) {
                <div class="nx-banner nx-banner-danger" style="flex-direction: column; align-items: stretch;">
                  <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px;">
                    <strong>{{ conflict.isPlainText ? i18n.t().liveConflictTextTitle(conflict.by) : i18n.t().liveConflictRowTitle(conflict.by) }}</strong>
                    <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="store.live.resolveLiveConflict('mine')">✕</button>
                  </div>
                  <div style="font-size: 0.86rem; opacity: 0.9;">“{{ conflict.remoteText.slice(0, 120) }}”</div>
                  <div style="display: flex; gap: 6px; flex-wrap: wrap; margin-top: 6px;">
                    <button type="button" class="nx-pill-cta nx-pill-sm" (click)="store.live.resolveLiveConflict('both')">{{ i18n.t().liveConflictKeepBoth }}</button>
                    <button type="button" class="nx-mini-pill" (click)="store.live.resolveLiveConflict('mine')">{{ i18n.t().liveConflictKeepMine }}</button>
                    <button type="button" class="nx-mini-pill" (click)="store.live.resolveLiveConflict('theirs')">{{ i18n.t().liveConflictUseTheirs(conflict.by) }}</button>
                  </div>
                </div>
              }

              <!-- Collapsible Settings Drawer -->
              @if (showDocSettings()) {
                <div class="nx-settings-drawer">
                  @if (note.canEdit !== false) {
                    <div class="nx-settings-row">
                      <span class="nx-settings-lbl">{{ i18n.t().colorLabel }}</span>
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
                    @if (store.collections().length > 0) {
                      <div class="nx-settings-row">
                        <span class="nx-settings-lbl">{{ i18n.t().collectionLabel }}</span>
                        <div class="nx-pill-group">
                          <button
                            type="button"
                            class="nx-mini-pill"
                            [class.active]="!note.collectionId"
                            (click)="store.moveNoteToCollection(note, null)"
                          >
                            {{ i18n.t().noCollection }}
                          </button>
                          @for (col of store.collections(); track col.id) {
                            <button
                              type="button"
                              class="nx-mini-pill"
                              [class.active]="note.collectionId === col.id"
                              (click)="store.moveNoteToCollection(note, col.id)"
                            >
                              {{ col.title }}
                            </button>
                          }
                        </div>
                      </div>
                    }
                    @if (otherActiveNotes(note.id).length > 0) {
                      <div class="nx-settings-row">
                        <span class="nx-settings-lbl">{{ i18n.t().sendToList }}</span>
                        <select
                          class="nx-mini-pill"
                          [value]="''"
                          (change)="onSendToSelect(note, $event)"
                        >
                          <option value="">{{ i18n.t().sendToList }}</option>
                          @for (target of otherActiveNotes(note.id); track target.id) {
                            <option [value]="target.id">{{ target.title || i18n.t().types[target.type] }}</option>
                          }
                        </select>
                      </div>
                    }
                  }
                  <div class="nx-settings-actions">
                    @if (note.canEdit !== false && note.type !== 'text' && note.parsed.items.length >= 2) {
                      <button type="button" class="nx-mini-pill" (click)="sortAZ(note)">{{ i18n.t().sortAZ }}</button>
                    }
                    <button type="button" class="nx-mini-pill" (click)="duplicateSelectedNote(note)">{{ i18n.t().duplicateList }}</button>
                    <button type="button" class="nx-mini-pill" (click)="copyAsText(note)">{{ i18n.t().copyAsText }}</button>
                    @if (note.canEdit !== false) {
                      <button type="button" class="nx-mini-pill" data-testid="archive-list" (click)="toggleArchiveSelected(note)">
                        {{ note.parsed.isArchived ? i18n.t().unarchive : i18n.t().archive }}
                      </button>
                    }
                    <button type="button" class="nx-mini-pill" (click)="showAdvancedSettings.set(!showAdvancedSettings())">
                      {{ i18n.t().advanced }} {{ showAdvancedSettings() ? '▾' : '▸' }}
                    </button>
                    @if (showAdvancedSettings()) {
                      <button type="button" class="nx-mini-pill" (click)="toggleRawMode(note)">{{ i18n.t().rawMd }}</button>
                      <button type="button" class="nx-mini-pill" (click)="exportSelectedNote(note)">{{ i18n.t().exportNoteMd }}</button>
                    }
                    @if (note.canEdit !== false) {
                      <button type="button" class="nx-mini-pill nx-danger-pill" data-testid="delete-list" (click)="deleteAndReset(note)">
                        {{ i18n.t().delete }}
                      </button>
                    }
                  </div>
                </div>
              }

              <!-- Find in note bar -->
              @if (showFind()) {
                <div class="nx-search-box">
                  <svg class="nx-ic nx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/>
                  </svg>
                  <input
                    #findInput
                    [ngModel]="findQuery()"
                    (ngModelChange)="onFindQueryChange($event)"
                    (keydown.enter)="note.type === 'text' && jumpTextMatch(note, 1)"
                    [placeholder]="i18n.t().findPlaceholder"
                  />
                  @if (findQuery().trim().length > 0) {
                    <span class="nx-nav-count">{{ i18n.t().findMatches(findMatchCount(note)) }}</span>
                    @if (note.type === 'text' && findMatchCount(note) > 0) {
                      <button type="button" class="nx-clear-btn" (click)="jumpTextMatch(note, -1)" [title]="i18n.t().previous" [attr.aria-label]="i18n.t().previousMatch">‹</button>
                      <button type="button" class="nx-clear-btn" (click)="jumpTextMatch(note, 1)" [title]="i18n.t().next" [attr.aria-label]="i18n.t().nextMatch">›</button>
                    }
                  }
                  <button type="button" class="nx-clear-btn" [title]="i18n.t().close" [attr.aria-label]="i18n.t().close" (click)="toggleFind()">✕</button>
                </div>
              }

              <div class="nx-doc-content">
                <input
                  #docTitleInput
                  class="nx-doc-title"
                  data-testid="list-title"
                  [disabled]="note.canEdit === false"
                  [ngModel]="note.title"
                  (ngModelChange)="updateTitle(note, $event)"
                  [placeholder]="i18n.t().titlePlaceholder"
                />

                @if (note.type === 'checklist' && note.category === 'grocery' && !rawMode()) {
                  <div class="nx-grocery-strip">
                    <button type="button" class="nx-chip" [class.active]="groupByAisle()" (click)="groupByAisle.set(!groupByAisle())">
                      {{ i18n.t().groupByAisle }}
                    </button>
                    <button type="button" class="nx-chip" (click)="sendNudge(note)">
                      {{ i18n.t().atStoreBtn }}
                    </button>
                  </div>
                }

                @if (rawMode()) {
                  <div style="display: flex; justify-content: flex-end;">
                    <button type="button" class="nx-pill-cta nx-pill-sm" (click)="toggleRawMode(note)">
                      {{ i18n.t().applyRawMode }}
                    </button>
                  </div>
                  <textarea
                    class="mono-editor"
                    [readOnly]="note.canEdit === false"
                    [ngModel]="rawDraft()"
                    (ngModelChange)="updateRaw(note, $event)"
                  ></textarea>
                } @else if (note.type === 'text') {
                  @if (urlsFor(note).length > 0) {
                    <div class="nx-grocery-strip">
                      @for (url of urlsFor(note); track url) {
                        <a [href]="url" target="_blank" rel="noopener noreferrer" class="nx-chip" style="text-decoration: none;">
                          {{ urlHost(url) }} ↗
                        </a>
                      }
                    </div>
                  }
                  <textarea
                    #plainTextarea
                    class="nx-doc-textarea"
                    [readOnly]="note.canEdit === false"
                    [ngModel]="note.parsed.plainText"
                    (ngModelChange)="updatePlainText(note, $event)"
                    (keyup)="onTextCursorEvent($event)"
                    (click)="onTextCursorEvent($event)"
                    (focus)="onTextCursorEvent($event)"
                    (blur)="store.live.setLiveFocus(null, null)"
                    [placeholder]="i18n.t().textPlaceholder"
                  ></textarea>
                } @else {
                  @if (allDoneFor(note)) {
                    <div class="nx-banner nx-banner-accent">
                      <strong>{{ i18n.t().allDoneTitle }}</strong> — {{ i18n.t().allDoneSubtitle }}
                    </div>
                  }

                  @if (note.type === 'checklist' && note.category === 'grocery' && groupByAisle()) {
                    @for (grp of groupedUnchecked(note); track grp.aisle) {
                      <div class="nx-aisle-title">{{ i18n.t().aisles[grp.aisle] }} <span>{{ grp.list.length }}</span></div>
                      @for (item of grp.list; track item.id) {
                        <div class="nx-item-row" data-testid="list-item" [attr.data-checked]="item.isChecked" [class.nx-row-peer]="peerOnItem(note, item.id) !== null">
                          <button
                            type="button"
                            role="checkbox"
                            [attr.aria-checked]="item.isChecked"
                            [attr.aria-label]="item.text"
                            class="nx-check-circle"
                            [disabled]="note.canEdit === false"
                            (mousedown)="$event.preventDefault()"
                            (click)="toggleItemInline(note, item.id)"
                          ></button>
                          <div class="nx-item-main">
                            @if (editingRowId() === item.id || !hasBadges(item.text)) {
                              <input
                                class="nx-item-input"
                                [attr.data-row-id]="item.id"
                                [readOnly]="note.canEdit === false"
                                [ngModel]="item.text"
                                (ngModelChange)="updateItemText(note, item.id, $event)"
                                (keydown.enter)="$event.stopPropagation(); editingRowId.set(null); $any($event.target).blur()"
                                (keydown.escape)="$event.stopPropagation(); editingRowId.set(null); $any($event.target).blur()"
                                (focus)="editingRowId.set(item.id); emitRowFocus(note, item.id)"
                                (blur)="editingRowId.set(null); emitRowBlur(note, item.id)"
                              />
                            } @else {
                              <div
                                class="nx-item-formatted"
                                [attr.tabindex]="note.canEdit !== false ? 0 : null"
                                (click)="note.canEdit !== false && startRowEdit(note, item.id)"
                                (keydown.enter)="note.canEdit !== false && startRowEdit(note, item.id)"
                                (keydown.space)="$event.preventDefault(); note.canEdit !== false && startRowEdit(note, item.id)"
                              >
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
                          @if (peerOnItem(note, item.id); as peerName) {
                            <span class="nx-avatar-mini">{{ peerName[0].toUpperCase() }}</span>
                          }
                          @if (note.canEdit !== false) {
                            <button type="button" class="nx-row-del" [title]="i18n.t().delete" [attr.aria-label]="i18n.t().delete + ' ' + item.text" (mousedown)="$event.preventDefault()" (click)="removeItem(note, item.id)">✕</button>
                          }
                        </div>
                      }
                    }
                  } @else {
                    @for (item of uncheckedFor(note); track item.id; let idx = $index; let last = $last) {
                      <div class="nx-item-row" data-testid="list-item" [attr.data-checked]="item.isChecked" [class.nx-row-peer]="peerOnItem(note, item.id) !== null">
                        @if (note.type === 'checklist') {
                          <button
                            type="button"
                            role="checkbox"
                            [attr.aria-checked]="item.isChecked"
                            [attr.aria-label]="item.text"
                            class="nx-check-circle"
                            [disabled]="note.canEdit === false"
                            (click)="toggleItemInline(note, item.id)"
                          ></button>
                        } @else {
                          <span class="nx-bdot nx-bdot-lg"></span>
                        }
                        <input
                          class="nx-item-input"
                          [readOnly]="note.canEdit === false"
                          [ngModel]="item.text"
                          (ngModelChange)="updateItemText(note, item.id, $event)"
                          (focus)="emitRowFocus(note, item.id)"
                          (blur)="emitRowBlur(note, item.id)"
                        />
                        @if (peerOnItem(note, item.id); as peerName) {
                          <span class="nx-avatar-mini">{{ peerName[0].toUpperCase() }}</span>
                        }
                        @if (note.canEdit !== false && !findQuery().trim() && uncheckedFor(note).length > 1) {
                          <button type="button" class="nx-row-move" [disabled]="idx === 0" (mousedown)="$event.preventDefault()" (click)="moveItem(note, item.id, -1)" [title]="i18n.t().moveUp">↑</button>
                          <button type="button" class="nx-row-move" [disabled]="last" (mousedown)="$event.preventDefault()" (click)="moveItem(note, item.id, 1)" [title]="i18n.t().moveDown">↓</button>
                        }
                        @if (note.canEdit !== false) {
                          <button type="button" class="nx-row-del" [title]="i18n.t().delete" (mousedown)="$event.preventDefault()" (click)="removeItem(note, item.id)">✕</button>
                        }
                      </div>
                    }
                  }

                  @for (entry of peerDraftEntries(); track entry.key) {
                    <div class="nx-item-row nx-row-peer">
                      <span class="nx-add-plus">+</span>
                      <span class="nx-inline-text" style="font-style: italic; opacity: 0.8;">{{ entry.text }}</span>
                      <span class="nx-avatar-mini">{{ entry.name[0].toUpperCase() }}</span>
                    </div>
                  }

                  @if (note.canEdit !== false) {
                    <form class="nx-add-row" (ngSubmit)="addEditorItem(note)">
                      <span class="nx-add-plus">+</span>
                      <input
                        name="editorDraft"
                        data-testid="add-item-input"
                        [ngModel]="editorDraft()"
                        (ngModelChange)="onDraftChange($event)"
                        (paste)="onEditorDraftPaste($event, note)"
                        (focus)="store.live.setLiveDraftActivity(editorDraft(), true)"
                        (blur)="store.live.setLiveDraftActivity('', false)"
                        [placeholder]="note.category === 'grocery' ? i18n.t().addGroceryPlaceholder : i18n.t().addItemPlaceholder"
                      />
                      @if (editorDraft().trim().length > 0) {
                        <button type="submit" class="nx-pill-cta nx-pill-sm">{{ i18n.t().add }}</button>
                      }
                    </form>
                  }

                  @if (note.type === 'checklist' && checkedFor(note).length > 0) {
                    <div class="nx-done-section">
                      <div class="nx-done-bar">
                        <button type="button" class="nx-done-toggle" data-testid="done-toggle" [attr.aria-expanded]="doneExpanded()" (click)="doneExpanded.set(!doneExpanded())">
                          {{ doneExpanded() || findQuery().trim().length > 0 ? '▾' : '▸' }} {{ i18n.t().checkedHeader }} ({{ checkedFor(note).length }})
                        </button>
                        @if (note.canEdit !== false) {
                          <div class="nx-done-actions">
                            <button type="button" class="nx-text-btn" (click)="uncheckAll(note)">{{ i18n.t().uncheckAll }}</button>
                            <button type="button" class="nx-text-btn" (click)="clearChecked(note)">{{ i18n.t().clearChecked }}</button>
                          </div>
                        }
                      </div>
                      @if (doneExpanded() || findQuery().trim().length > 0) {
                        @for (item of checkedFor(note); track item.id) {
                          <div class="nx-item-row nx-item-done-row" data-testid="list-item" data-checked="true">
                            <button
                              type="button"
                              role="checkbox"
                              [attr.aria-checked]="true"
                              [attr.aria-label]="item.text"
                              class="nx-check-circle checked"
                              [disabled]="note.canEdit === false"
                              (click)="toggleItemInline(note, item.id)"
                            >
                              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
                                <polyline points="20 6 9 17 4 12"/>
                              </svg>
                            </button>
                            <span class="nx-inline-text done">{{ item.text }}</span>
                            @if (note.canEdit !== false) {
                              <button type="button" class="nx-row-del" [title]="i18n.t().delete" (click)="removeItem(note, item.id)">✕</button>
                            }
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
              <h2>{{ i18n.t().selectOrCreateList }}</h2>
              <button type="button" class="nx-pill-cta" (click)="showNewSheet.set(true)">+ {{ i18n.t().newBtn }}</button>
            </div>
          }
        </main>
      </div>

      <!-- Zero-Layout-Shift Floating Live Whisper / At-The-Store Nudge -->
      @if (store.liveWhisper(); as whisper) {
        <div
          class="nx-whisper-float"
          [class.nx-whisper-nudge]="whisper.isNudge"
          [class.nx-whisper-raised]="!!activeToast() || (isMobileViewport() && !mobileEditorOpen())"
          [class.nx-whisper-double-raised]="!!activeToast() && isMobileViewport() && !mobileEditorOpen()"
          role="status"
          aria-live="polite"
        >
          <span>{{ whisper.text }}</span>
          <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="store.live.dismissLiveWhisper()">✕</button>
        </div>
      }

      <!-- Unified Floating Toast (supports Item Undo, Note Undo, and Quick-Capture feedback without overlapping FAB) -->
      @if (activeToast(); as t) {
        <div class="nx-toast" [class.nx-toast-above-fab]="!mobileEditorOpen()" role="status" aria-live="polite">
          <span>{{ t.message }}</span>
          @if (t.actionLabel && t.onAction) {
            <button type="button" class="nx-pill-cta nx-pill-sm" (click)="t.onAction()">
              {{ t.actionLabel }}
            </button>
          }
          <button type="button" class="nx-clear-btn" [title]="i18n.t().close" (click)="dismissToast()">✕</button>
        </div>
      }

      <!-- Mobile Thumb-Zone Floating Action Button -->
      @if (!mobileEditorOpen()) {
        <button type="button" class="nx-fab nx-mobile-only" (click)="showNewSheet.set(true)">
          <svg class="nx-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round">
            <path d="M12 5v14M5 12h14"/>
          </svg>
          <span>{{ i18n.t().newBtn }}</span>
        </button>
      }

      <!-- Collection Create / Rename Modal -->
      @if (collectionDialog(); as dlg) {
        <div class="modal-backdrop" (click)="collectionDialog.set(null)">
          <div class="modal-panel card-color-default" role="dialog" aria-modal="true" [attr.aria-label]="dlg.mode === 'create' ? i18n.t().newCollection : i18n.t().renameCollection" style="max-width: 400px;" (click)="$event.stopPropagation()">
            <div class="modal-header modal-header-nowrap">
              <strong style="flex: 1;">{{ dlg.mode === 'create' ? i18n.t().newCollection : i18n.t().renameCollection }}</strong>
              <button type="button" class="btn btn-icon" [title]="i18n.t().close" [attr.aria-label]="i18n.t().close" (click)="collectionDialog.set(null)">✕</button>
            </div>
            <form class="modal-body" (ngSubmit)="submitCollectionDialog()">
              <input
                type="text"
                class="input-field"
                name="collectionTitle"
                autofocus
                [ngModel]="collectionDialogTitle()"
                (ngModelChange)="collectionDialogTitle.set($event)"
                [placeholder]="i18n.t().collectionPrompt"
              />
              <div style="display: flex; justify-content: flex-end; gap: 8px; margin-top: 6px;">
                <button type="button" class="btn" (click)="collectionDialog.set(null)">{{ i18n.t().close }}</button>
                <button type="submit" class="btn btn-primary" [disabled]="!collectionDialogTitle().trim()">
                  {{ dlg.mode === 'create' ? i18n.t().add : (i18n.t().save) }}
                </button>
              </div>
            </form>
          </div>
        </div>
      }

      <!-- New Sheet -->
      @if (showNewSheet()) {
        <div class="modal-backdrop" (click)="showNewSheet.set(false)">
          <div class="modal-panel card-color-default" role="dialog" aria-modal="true" [attr.aria-label]="selectedCollection() ? i18n.t().newList : i18n.t().newBtn" style="max-width: 380px;" (click)="$event.stopPropagation()">
            <div class="modal-header modal-header-nowrap">
              <strong style="flex: 1;">{{ selectedCollection() ? i18n.t().newList : i18n.t().newBtn }}</strong>
              <button type="button" class="btn btn-icon" [title]="i18n.t().close" [attr.aria-label]="i18n.t().close" (click)="showNewSheet.set(false)">✕</button>
            </div>
            <div class="modal-body">
              <button type="button" class="btn" style="justify-content: flex-start;" data-testid="new-checklist" (click)="createAndSelect('checklist')">
                ☑ {{ i18n.t().checklist }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createAndSelect('bullet')">
                • {{ i18n.t().bullet }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="createAndSelect('text')">
                ≡ {{ i18n.t().text }}
              </button>
              @if (!selectedCollection()) {
                <button type="button" class="btn" style="justify-content: flex-start;" (click)="createCollection()">
                  📁 {{ i18n.t().newCollection }}
                </button>
              }
            </div>
          </div>
        </div>
      }
      }
      @if (cloudModalOpen()) {
        <div class="modal-backdrop" (click)="cloudModalOpen.set(false)">
          <div
            class="modal-panel card-color-default"
            role="dialog"
            aria-modal="true"
            style="max-width: 460px;"
            (click)="$event.stopPropagation()"
          >
            <div class="modal-header modal-header-nowrap">
              <strong style="flex: 1;">
                {{ i18n.t().cloudModalTitle }}
              </strong>
              <button type="button" class="btn btn-icon" (click)="cloudModalOpen.set(false)">✕</button>
            </div>
            <div class="modal-body" style="display: flex; flex-direction: column; gap: 14px;">
              @if (store.isConnected()) {
                <div style="padding: 12px; border-radius: 12px; border: 1px solid var(--border); display: flex; flex-direction: column; gap: 6px;">
                  <div style="display: flex; align-items: center; justify-content: space-between;">
                    <strong>{{ store.providerDisplayName() }}</strong>
                    <span class="pill" style="font-size: 0.72rem; padding: 2px 8px; background: rgba(34, 197, 94, 0.16); color: #16a34a;">
                      {{ i18n.t().connected }}
                    </span>
                  </div>
                  @if (store.driveUser()?.emailAddress) {
                    <span class="muted" style="font-size: 0.85rem;">{{ store.driveUser()?.emailAddress }}</span>
                  }
                  <div style="display: flex; gap: 8px; margin-top: 6px; flex-wrap: wrap;">
                    <button type="button" class="btn btn-primary" style="flex: 1;" [disabled]="store.syncing()" (click)="store.refreshDrive(); cloudModalOpen.set(false)">
                      {{ i18n.t().syncNow }}
                    </button>
                    <button type="button" class="btn" style="color: #dc2626;" (click)="cloudModalOpen.set(false); onDisconnectDrive()">
                      {{ i18n.t().disconnect }}
                    </button>
                  </div>
                </div>
              } @else {
                <p class="muted" style="margin: 0; font-size: 0.88rem;">
                  {{ i18n.t().cloudChooserIntro }}
                </p>
                <div style="display: grid; grid-template-columns: 1fr 1fr; gap: 10px;">
                  <button
                    type="button"
                    class="btn btn-primary"
                    style="flex-direction: column; padding: 14px 10px; gap: 6px; height: auto;"
                    [disabled]="store.syncing()"
                    (click)="cloudModalOpen.set(false); store.connectDrive()"
                  >
                    <strong>Google Drive</strong>
                    <span style="font-size: 0.74rem; opacity: 0.88; font-weight: 400;">
                      {{ i18n.t().providerDriveHint }}
                    </span>
                  </button>
                  <button
                    type="button"
                    class="btn"
                    style="flex-direction: column; padding: 14px 10px; gap: 6px; height: auto; border: 1px solid var(--border);"
                    [disabled]="store.syncing()"
                    data-testid="cloud-choose-dropbox" (click)="cloudModalOpen.set(false); store.connectDropbox()"
                  >
                    <strong>Dropbox</strong>
                    <span style="font-size: 0.74rem; opacity: 0.75; font-weight: 400;">
                      {{ i18n.t().providerDropboxHint }}
                    </span>
                  </button>
                </div>
              }

              <div style="border-top: 1px solid var(--border); padding-top: 12px; display: flex; flex-direction: column; gap: 8px;">
                <strong style="font-size: 0.88rem;">
                  🔗 {{ i18n.t().joinSharedLinkTitle }}
                </strong>
                <div style="display: flex; gap: 8px;">
                  <input
                    type="url"
                    class="input-field"
                    data-testid="join-link-input"
                    [ngModel]="joinLinkInput()"
                    (ngModelChange)="joinLinkInput.set($event)"
                    placeholder="https://samlist.app/s/...#..."
                  />
                  <button
                    type="button"
                    class="btn btn-primary"
                    data-testid="join-link-submit"
                    [disabled]="!joinLinkInput().trim() || store.syncing()"
                    (click)="onJoinSharedLink()"
                  >
                    {{ i18n.t().join }}
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>
      }
    </div>
  `,
  styles: [`
    :host { display: block; min-height: 100dvh; }
    .nx-shell { min-height: 100dvh; display: flex; flex-direction: column; background: var(--bg); color: var(--text); }

    @keyframes nxSpin { from { transform: rotate(0deg); } to { transform: rotate(360deg); } }
    .nx-spin { animation: nxSpin 1s linear infinite; }

    /* Topbar */
    .nx-topbar {
      height: 56px;
      padding: 0 clamp(14px, 2vw, 26px);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      background: color-mix(in srgb, var(--surface) 88%, transparent);
      backdrop-filter: blur(14px);
      border-bottom: 1px solid var(--border);
      position: sticky;
      top: 0;
      z-index: 30;
    }
    .nx-topbar-left, .nx-topbar-right { display: flex; align-items: center; gap: 8px; }
    .nx-brand { display: inline-flex; align-items: center; gap: 9px; text-decoration: none; color: var(--text); font-weight: 800; font-size: 1.12rem; letter-spacing: -0.025em; }
    .nx-logo { width: 28px; height: 28px; }
    .nx-beta-chip { font-size: 0.66rem; font-weight: 700; text-transform: uppercase; letter-spacing: 0.05em; padding: 2px 7px; border-radius: 999px; background: var(--primary-container); color: var(--on-primary-container); }
    .nx-offline-badge { font-size: 0.74rem; font-weight: 600; padding: 4px 10px; border-radius: 999px; background: var(--surface-variant); color: var(--text-muted); }

    .nx-global-banner {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 10px;
      padding: 8px clamp(14px, 2vw, 26px);
      font-size: 0.84rem;
      background: var(--secondary-container);
      color: var(--on-secondary-container);
      border-bottom: 1px solid var(--border);
    }
    .nx-global-banner > span { flex: 1; min-width: 0; }

    .nx-view-switch { display: inline-flex; background: var(--surface-variant); padding: 3px; border-radius: 10px; margin-left: 10px; }
    .nx-seg-btn { display: inline-flex; align-items: center; gap: 6px; border: none; background: transparent; color: var(--text-muted); font-size: 0.82rem; font-weight: 600; padding: 5px 11px; border-radius: 8px; cursor: pointer; }
    .nx-seg-btn.active { background: var(--surface); color: var(--text); box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08); }

    .nx-icon-btn { width: 34px; height: 34px; border-radius: 10px; border: 1px solid var(--border); background: var(--surface); color: var(--text); display: inline-flex; align-items: center; justify-content: center; cursor: pointer; }
    .nx-icon-btn:hover, .nx-icon-btn.active { background: var(--primary-container); color: var(--on-primary-container); border-color: transparent; }
    .nx-lang-btn { font-size: 0.74rem; font-weight: 700; width: auto; padding: 0 10px; }
    .nx-pill-cta { display: inline-flex; align-items: center; gap: 6px; padding: 7px 14px; border-radius: 999px; border: none; background: var(--primary); color: var(--on-primary); font-size: 0.84rem; font-weight: 600; cursor: pointer; }
    .nx-pill-sm { padding: 5px 12px; font-size: 0.8rem; }
    .nx-ghost-link { font-size: 0.82rem; font-weight: 600; color: var(--text-muted); text-decoration: none; padding: 6px 8px; }
    .nx-ghost-link:hover { color: var(--primary); }
    .nx-ic { width: 16px; height: 16px; flex-shrink: 0; }
    .nx-ic-sm { width: 14px; height: 14px; flex-shrink: 0; }
    .nx-ic-xs { width: 12px; height: 12px; flex-shrink: 0; }
    .nx-muted { color: var(--text-muted); }

    /* Body */
    .nx-body { flex: 1; display: grid; grid-template-columns: 316px 1fr; min-height: 0; }
    .nx-body.nx-mode-board { grid-template-columns: 1fr; }
    .nx-body.nx-mode-board .nx-sidebar { display: none; }

    /* Sidebar */
    .nx-sidebar {
      border-right: 1px solid var(--border);
      background: color-mix(in srgb, var(--surface) 60%, var(--bg));
      padding: 12px;
      display: flex;
      flex-direction: column;
      gap: 10px;
      overflow-y: auto;
      min-height: 0;
    }

    @media (min-width: 921px) {
      .nx-shell:not(.nx-shell-landing) { height: 100dvh; overflow: hidden; }
      .nx-sidebar, .nx-canvas { height: 100%; overflow-y: auto; }
    }

    .nx-search-box { display: flex; align-items: center; gap: 8px; padding: 7px 11px; border-radius: 11px; background: var(--surface); border: 1px solid var(--border); }
    .nx-search-box input { flex: 1; min-width: 0; border: none; background: transparent; outline: none; font-size: 0.86rem; }
    .nx-clear-btn { border: none; background: transparent; color: inherit; opacity: 0.7; cursor: pointer; padding: 2px 5px; font-size: 0.82rem; }
    .nx-clear-btn:hover { opacity: 1; }

    .nx-quick-capture { display: flex; align-items: center; gap: 8px; padding: 6px 8px 6px 11px; border-radius: 11px; background: var(--surface); border: 1px dashed color-mix(in srgb, var(--primary) 42%, var(--border)); }
    .nx-qc-dot { width: 8px; height: 8px; border-radius: 999px; flex-shrink: 0; }
    .nx-quick-capture input { flex: 1; min-width: 0; border: none; background: transparent; outline: none; font-size: 0.85rem; }
    .nx-qc-add { width: 25px; height: 25px; border-radius: 7px; border: none; background: var(--primary); color: var(--on-primary); display: inline-flex; align-items: center; justify-content: center; cursor: pointer; }

    .nx-filter-row { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
    .nx-chip { display: inline-flex; align-items: center; gap: 5px; padding: 5px 10px; border-radius: 999px; border: 1px solid var(--border); background: var(--surface); font-size: 0.79rem; font-weight: 600; color: var(--text-muted); cursor: pointer; white-space: nowrap; }
    .nx-chip.active { background: var(--primary-container); color: var(--on-primary-container); border-color: transparent; }
    .nx-chip-right { margin-left: auto; }
    .nx-chip-num { font-size: 0.72rem; opacity: 0.8; }

    .nx-section-row { display: flex; align-items: center; justify-content: space-between; margin-top: 2px; }
    .nx-section-label { font-size: 0.67rem; font-weight: 700; letter-spacing: 0.07em; color: var(--text-muted); padding: 0 4px; }
    .nx-text-btn { border: none; background: transparent; color: var(--primary); font-size: 0.78rem; font-weight: 600; cursor: pointer; padding: 2px 6px; }

    .nx-col-list { display: flex; flex-direction: column; gap: 3px; }
    .nx-col-row { display: flex; align-items: center; gap: 8px; padding: 6px 8px; border-radius: 10px; border: 1px solid transparent; cursor: pointer; }
    .nx-col-row:hover, .nx-col-row.active { background: var(--surface); border-color: var(--border); }
    .nx-col-icon { width: 24px; height: 24px; border-radius: 7px; display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; }
    .nx-col-title { flex: 1; font-size: 0.86rem; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nx-col-meta { font-size: 0.75rem; color: var(--text-muted); }

    .nx-col-manage { background: var(--surface); border: 1px solid var(--border); border-radius: 12px; padding: 10px 11px; display: flex; flex-direction: column; gap: 8px; }
    .nx-col-manage-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
    .nx-col-manage-title { font-size: 0.86rem; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

    /* Compact, Zero-Accidental-Toggle Sidebar / Feed Items */
    .nx-feed { display: flex; flex-direction: column; gap: 6px; flex: 1; }
    .nx-nav-item {
      width: 100%;
      text-align: left;
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 12px;
      padding: 10px 12px;
      cursor: pointer;
      display: flex;
      flex-direction: column;
      gap: 5px;
      transition: border-color 0.12s ease, background 0.12s ease;
    }
    .nx-nav-item:hover { border-color: color-mix(in srgb, var(--primary) 35%, var(--border)); }
    .nx-nav-shared { border-left: 3px solid var(--primary); }
    .nx-nav-selected { background: color-mix(in srgb, var(--primary-container) 34%, var(--surface)); border-color: var(--primary); }
    .nx-nav-archived { opacity: 0.72; }
    .nx-nav-top { display: flex; align-items: center; gap: 7px; min-width: 0; }
    .nx-color-dot { width: 8px; height: 8px; border-radius: 999px; flex-shrink: 0; }
    .nx-nav-title { font-size: 0.91rem; font-weight: 700; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nx-nav-count { font-size: 0.72rem; font-weight: 700; color: var(--text-muted); flex-shrink: 0; }
    .nx-pin-ic { width: 12px; height: 12px; color: var(--primary); flex-shrink: 0; }
    .nx-pending-ic { width: 13px; height: 13px; color: var(--text-muted); flex-shrink: 0; }
    .nx-avatar-mini { width: 20px; height: 20px; border-radius: 999px; background: var(--primary); color: var(--on-primary); font-size: 0.66rem; font-weight: 800; display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; }
    .nx-nav-preview { font-size: 0.8rem; color: var(--text-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nx-nav-meta-row { display: flex; align-items: center; gap: 6px; margin-top: 1px; }
    .nx-progress-bar { width: 100%; height: 4px; border-radius: 999px; background: color-mix(in srgb, var(--text) 10%, transparent); overflow: hidden; margin-top: 2px; }
    .nx-progress-thin { height: 3px; }
    .nx-progress-fill { height: 100%; background: var(--primary); border-radius: 999px; transition: width 0.2s ease; }
    .nx-shared-tag { display: inline-flex; align-items: center; gap: 4px; font-size: 0.71rem; font-weight: 600; color: var(--on-primary-container); background: var(--primary-container); padding: 2px 8px; border-radius: 999px; max-width: 170px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nx-shared-btn { border: none; cursor: pointer; font-family: inherit; transition: filter 0.12s ease; }
    .nx-shared-btn:hover { filter: brightness(0.94); }
    .nx-cat-micro { font-size: 0.7rem; font-weight: 600; color: var(--on-tertiary-container); background: var(--tertiary-container); padding: 1px 7px; border-radius: 999px; }
    .nx-live-dot { width: 6px; height: 6px; border-radius: 999px; background: #16a34a; flex-shrink: 0; }
    .nx-peer-pill { display: inline-flex; align-items: center; gap: 5px; font-size: 0.73rem; font-weight: 600; color: var(--on-tertiary-container); background: var(--tertiary-container); padding: 3px 9px; border-radius: 999px; }

    .nx-archived-wrap { margin-top: 6px; display: flex; flex-direction: column; gap: 5px; }
    .nx-archived-toggle { border: none; background: transparent; color: var(--text-muted); font-size: 0.78rem; font-weight: 600; text-align: left; padding: 6px 4px; cursor: pointer; }

    .nx-sidebar-foot { padding-top: 8px; border-top: 1px solid var(--border); display: flex; flex-direction: column; gap: 8px; }
    .nx-new-wide-btn { width: 100%; padding: 9px 14px; border-radius: 11px; border: none; background: var(--primary); color: var(--on-primary); font-size: 0.86rem; font-weight: 600; display: inline-flex; align-items: center; justify-content: center; gap: 8px; cursor: pointer; }
    .nx-foot-links { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 4px 10px; padding: 2px 0; }
    .nx-foot-link { border: none; background: transparent; padding: 0; font-size: 0.73rem; color: var(--text-muted); text-decoration: none; cursor: pointer; }
    .nx-foot-link:hover { color: var(--primary); text-decoration: underline; }

    /* Right Canvas */
    .nx-canvas { background: var(--bg); overflow-y: auto; display: flex; flex-direction: column; }
    .nx-doc-shell { max-width: 820px; width: 100%; margin: 0 auto; padding: clamp(14px, 3vw, 32px) clamp(14px, 4vw, 44px) 110px; display: flex; flex-direction: column; gap: 14px; }
    .nx-doc-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-bottom: 12px; min-height: 46px; border-bottom: 1px solid var(--border); flex-wrap: wrap; }
    .nx-doc-crumbs { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; flex: 1; min-width: 0; }
    .nx-type-tag, .nx-cat-tag { font-size: 0.73rem; font-weight: 600; padding: 3px 9px; border-radius: 999px; background: var(--surface); border: 1px solid var(--border); color: var(--text-muted); }
    .nx-doc-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; margin-left: auto; }
    .nx-share-btn { height: 34px; padding: 0 12px; border-radius: 10px; border: none; background: var(--primary); color: var(--on-primary); font-size: 0.82rem; font-weight: 600; display: inline-flex; align-items: center; gap: 6px; cursor: pointer; }

    .nx-banner { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 9px 13px; border-radius: 12px; font-size: 0.84rem; background: var(--secondary-container); color: var(--on-secondary-container); }
    .nx-banner-accent { background: var(--primary-container); color: var(--on-primary-container); }
    .nx-banner-danger { background: var(--danger-bg); color: var(--danger); }

    .nx-settings-drawer { background: var(--surface); border: 1px solid var(--border); border-radius: 15px; padding: 14px 16px; display: flex; flex-direction: column; gap: 11px; }
    .nx-settings-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
    .nx-settings-lbl { font-size: 0.76rem; font-weight: 700; color: var(--text-muted); min-width: 72px; }
    .nx-dot-row, .nx-pill-group, .nx-settings-actions { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
    .nx-color-swatch { width: 22px; height: 22px; border-radius: 999px; border: 2px solid transparent; cursor: pointer; }
    .nx-swatch-sm { width: 18px; height: 18px; }
    .nx-color-swatch.selected { transform: scale(1.15); box-shadow: 0 0 0 2px var(--surface), 0 0 0 4px var(--primary); }
    .nx-mini-pill { padding: 4px 10px; border-radius: 999px; border: 1px solid var(--border); background: var(--bg); font-size: 0.78rem; font-weight: 600; color: var(--text); cursor: pointer; }
    .nx-mini-pill.active { background: var(--primary-container); color: var(--on-primary-container); border-color: transparent; }
    .nx-danger-pill { color: var(--danger); margin-left: auto; }

    .nx-doc-content { display: flex; flex-direction: column; gap: 7px; }
    .nx-doc-title { width: 100%; border: none; background: transparent; outline: none; font-size: clamp(1.45rem, 3vw, 2rem); font-weight: 800; letter-spacing: -0.03em; padding: 2px 0 6px; color: var(--text); }
    .nx-grocery-strip { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 4px; }
    .nx-aisle-title { font-size: 0.72rem; font-weight: 800; letter-spacing: 0.06em; text-transform: uppercase; color: var(--primary); margin-top: 10px; margin-bottom: 2px; display: flex; align-items: center; gap: 6px; }
    .nx-aisle-title span { opacity: 0.65; }

    .nx-item-row { display: flex; align-items: center; gap: 11px; min-height: 44px; padding: 6px 10px; border-radius: 12px; background: var(--surface); border: 1px solid color-mix(in srgb, var(--border) 75%, transparent); }
    .nx-item-row:focus-within { border-color: var(--primary); }
    .nx-row-peer { background: color-mix(in srgb, var(--tertiary-container) 35%, var(--surface)); border-color: color-mix(in srgb, var(--primary) 55%, transparent); }
    .nx-item-done-row { background: transparent; border-color: transparent; min-height: 36px; padding: 4px 10px; }
    .nx-item-main { flex: 1; min-width: 0; display: flex; align-items: center; min-height: 28px; }
    .nx-item-input { width: 100%; flex: 1; min-width: 0; border: none; background: transparent; outline: none; font-size: 0.95rem; line-height: 1.4; }
    .nx-item-formatted { display: flex; align-items: center; gap: 7px; flex-wrap: wrap; cursor: text; font-size: 0.95rem; font-weight: 500; width: 100%; line-height: 1.4; }
    .nx-qty-badge { font-size: 0.74rem; font-weight: 700; padding: 2px 8px; border-radius: 999px; background: var(--primary-container); color: var(--on-primary-container); }
    .nx-brand-note { font-size: 0.82rem; color: var(--text-muted); }

    .nx-row-move, .nx-row-del {
      width: 34px;
      height: 34px;
      border: none;
      background: transparent;
      color: var(--text-muted);
      opacity: 0.72;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      font-size: 0.86rem;
      border-radius: 8px;
      flex-shrink: 0;
    }
    .nx-row-move:hover:not(:disabled) { opacity: 1; background: var(--surface-variant); }
    .nx-row-move:disabled { opacity: 0.25; cursor: default; }
    .nx-row-del:hover { opacity: 1; color: var(--danger); background: color-mix(in srgb, var(--danger-bg) 55%, transparent); }
    @media (hover: none) {
      .nx-row-del, .nx-row-move { opacity: 0.85; }
    }

    .nx-check-circle { position: relative; width: 22px; height: 22px; border-radius: 999px; border: 2px solid color-mix(in srgb, var(--text-muted) 78%, transparent); background: transparent; display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; cursor: pointer; padding: 0; color: var(--on-primary); }
    .nx-check-circle::before { content: ''; position: absolute; inset: -11px; }
    .nx-check-circle:hover { border-color: var(--primary); }
    .nx-check-circle.checked { background: var(--primary); border-color: var(--primary); }
    .nx-check-circle svg { width: 12px; height: 12px; }
    .nx-inline-row { display: flex; align-items: center; gap: 8px; padding: 2px 0; }
    .nx-inline-text { font-size: 0.86rem; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; }
    .nx-inline-text.done { text-decoration: line-through; color: var(--text-muted); }
    .nx-bdot { width: 5px; height: 5px; border-radius: 999px; background: var(--primary); flex-shrink: 0; }
    .nx-bdot-lg { width: 7px; height: 7px; }

    .nx-add-row { display: flex; align-items: center; gap: 10px; min-height: 44px; padding: 7px 12px; margin-top: 6px; border-radius: 12px; border: 1.5px dashed var(--border); background: color-mix(in srgb, var(--surface) 50%, transparent); }
    .nx-add-row:focus-within { border-color: var(--primary); background: var(--surface); }
    .nx-add-plus { color: var(--primary); font-weight: 800; font-size: 1.15rem; line-height: 1; }
    .nx-add-row input { flex: 1; min-width: 0; border: none; background: transparent; outline: none; font-size: 0.94rem; }
    .nx-doc-textarea { width: 100%; min-height: 360px; border: 1px solid var(--border); background: var(--surface); border-radius: 15px; padding: 16px; outline: none; resize: vertical; font-size: 1rem; line-height: 1.65; }

    .nx-done-section { margin-top: 14px; padding-top: 10px; border-top: 1px solid var(--border); }
    .nx-done-bar { display: flex; align-items: center; justify-content: space-between; margin-bottom: 6px; }
    .nx-done-toggle { border: none; background: transparent; color: var(--text-muted); font-size: 0.84rem; font-weight: 600; cursor: pointer; }
    .nx-done-actions { display: flex; gap: 8px; }

    /* Board Mode */
    .nx-board-wrap { max-width: 1680px; width: 100%; margin: 0 auto; padding: 22px clamp(16px, 3vw, 40px) 80px; }
    .nx-board-header { display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; flex-wrap: wrap; margin-bottom: 18px; }
    .nx-board-controls { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
    .nx-board-title { margin: 0; font-size: 1.55rem; font-weight: 800; letter-spacing: -0.025em; }
    .nx-board-sub { margin: 4px 0 0; font-size: 0.88rem; color: var(--text-muted); }
    .nx-board-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(295px, 100%), 1fr)); gap: 15px; }
    .nx-board-card { border: 1px solid var(--border); border-radius: 16px; padding: 15px; cursor: pointer; display: flex; flex-direction: column; gap: 9px; transition: transform 0.12s ease, box-shadow 0.14s ease; }
    .nx-board-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(25, 24, 71, 0.08); }
    .nx-board-card-title { margin: 0; font-size: 0.96rem; font-weight: 700; flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .nx-board-items { display: flex; flex-direction: column; gap: 5px; }
    .nx-board-snippet { margin: 0; font-size: 0.85rem; color: var(--text-muted); display: flex; flex-direction: column; gap: 3px; line-height: 1.45; }
    .nx-bullet-preview { display: flex; align-items: center; gap: 7px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

    .nx-canvas-empty, .nx-empty { margin: auto; text-align: center; padding: 42px 20px; color: var(--text-muted); display: flex; flex-direction: column; align-items: center; gap: 12px; }

    /* Zero-Layout-Shift Floating Live Whisper / At-The-Store Nudge */
    .nx-whisper-float {
      position: fixed;
      bottom: calc(20px + env(safe-area-inset-bottom));
      left: 50%;
      transform: translateX(-50%);
      z-index: 65;
      display: flex;
      align-items: center;
      gap: 10px;
      padding: 9px 15px;
      border-radius: 999px;
      background: var(--surface);
      color: var(--text);
      border: 1px solid var(--border);
      box-shadow: 0 10px 28px rgba(0, 0, 0, 0.18);
      font-size: 0.86rem;
      font-weight: 600;
      max-width: calc(100vw - 32px);
    }
    .nx-whisper-raised {
      bottom: calc(82px + env(safe-area-inset-bottom));
    }
    .nx-whisper-double-raised {
      bottom: calc(144px + env(safe-area-inset-bottom));
    }
    .nx-whisper-nudge {
      background: var(--primary);
      color: var(--on-primary);
      border-color: transparent;
      box-shadow: 0 12px 32px color-mix(in srgb, var(--primary) 45%, rgba(0, 0, 0, 0.25));
    }

    /* Unified Floating Toast */
    .landing-local-start { margin: 14px 0 0; display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: baseline; color: var(--muted, #64748b); font-size: 0.95rem; }
    .landing-local-btn { background: none; border: 0; padding: 0; font: inherit; font-weight: 600; cursor: pointer; }
    .nx-toast {
      position: fixed;
      bottom: calc(20px + env(safe-area-inset-bottom));
      left: 50%;
      transform: translateX(-50%);
      z-index: 60;
      background: var(--text);
      color: var(--bg);
      padding: 9px 15px;
      border-radius: 14px;
      display: flex;
      align-items: center;
      gap: 12px;
      box-shadow: 0 10px 28px rgba(0, 0, 0, 0.28);
      font-size: 0.88rem;
      max-width: calc(100vw - 32px);
    }

    .nx-toast .nx-pill-cta {
      background: var(--bg);
      color: var(--text);
    }

    /* Mobile Thumb-Zone FAB */
    .nx-fab { position: fixed; right: 18px; bottom: calc(20px + env(safe-area-inset-bottom)); z-index: 35; height: 50px; padding: 0 18px; border-radius: 999px; border: none; background: var(--primary); color: var(--on-primary); font-size: 0.92rem; font-weight: 700; display: inline-flex; align-items: center; gap: 8px; box-shadow: 0 10px 28px color-mix(in srgb, var(--primary) 42%, rgba(0, 0, 0, 0.2)); cursor: pointer; }

    .nx-mobile-only { display: none !important; }
    @media (max-width: 920px) {
      .nx-desktop-only { display: none !important; }
      .nx-mobile-only { display: inline-flex !important; }
      .nx-body { grid-template-columns: 1fr; }
      .nx-sidebar { position: static; max-height: none; border-right: none; padding: 12px 12px 104px; background: var(--bg); }
      .nx-foot-links { justify-content: flex-start; padding-right: 108px; }
      .nx-canvas { display: none; }
      .nx-body.nx-mobile-editing .nx-sidebar { display: none; }
      .nx-body.nx-mobile-editing .nx-canvas { display: flex; }
      .nx-brand-name { display: none; }
      .nx-doc-crumbs { order: 3; flex: 1 0 100%; padding-top: 4px; }
      .nx-toast-above-fab { bottom: calc(82px + env(safe-area-inset-bottom)); }
    }
  `],
})
export class WorkspacePageComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly theme = inject(ThemeService);
  private readonly groceryAisles = inject(GroceryAislesService);
  readonly appUpdate = inject(AppUpdateService);
  private readonly destroyRef = inject(DestroyRef);

  readonly sidebarSearchInput = viewChild<ElementRef<HTMLInputElement>>('sidebarSearchInput');
  readonly findInput = viewChild<ElementRef<HTMLInputElement>>('findInput');
  readonly canvasScroll = viewChild<ElementRef<HTMLElement>>('canvasScroll');
  readonly docTitleInput = viewChild<ElementRef<HTMLInputElement>>('docTitleInput');
  readonly plainTextarea = viewChild<ElementRef<HTMLTextAreaElement>>('plainTextarea');

  readonly isMobileViewport = signal(typeof window !== 'undefined' ? window.innerWidth <= 920 : false);
  readonly desktopView = signal<'split' | 'board'>(
    localStorage.getItem(DESKTOP_VIEW_KEY) === 'board' ? 'board' : 'split'
  );

  /** Focus / Board chosen by the user: remembered across visits (opening or creating a list still jumps to Focus). */
  chooseDesktopView(view: 'split' | 'board'): void {
    this.desktopView.set(view);
    localStorage.setItem(DESKTOP_VIEW_KEY, view);
  }
  readonly filterMode = signal<'all' | 'shared'>('all');
  readonly search = signal('');
  readonly selectedCollectionId = signal<string | null>(null);
  readonly selectedNoteId = signal<string | null>(null);
  readonly mobileEditorOpen = signal(false);
  readonly showDocSettings = signal(false);
  readonly showAdvancedSettings = signal(false);
  readonly showNewSheet = signal(false);
  readonly collectionDialog = signal<{ mode: 'create' } | { mode: 'rename'; col: NoteCollection } | null>(null);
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
  readonly editingRowId = signal<string | null>(null);

  private readonly localToast = signal<{ message: string; actionLabel?: string; onAction?: () => void } | null>(null);
  private undoRemovedNoteId: string | null = null;
  private undoRemovedItems: ListItem[] = [];
  private undoRemovedIndex: number | null = null;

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
  private pushedMobileHistory = false;
  private toastTimer: ReturnType<typeof setTimeout> | null = null;
  private editOpTimer: ReturnType<typeof setTimeout> | null = null;
  private titleOpTimer: ReturnType<typeof setTimeout> | null = null;
  private textOpTimer: ReturnType<typeof setTimeout> | null = null;
  private draftOpTimer: ReturnType<typeof setTimeout> | null = null;

  readonly allColors = NOTE_COLORS;
  readonly allCategories = NOTE_CATEGORIES;
  readonly allTypes: NoteType[] = ['checklist', 'bullet', 'text'];

  readonly primaryPeer = computed(() => {
    const peers = this.store.liveSync.peers();
    return peers.find((p) => p.editing) ?? peers[0] ?? null;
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
        : this.desktopView() === 'split';
      const note = isEditingSurfaceVisible ? this.selectedNote() : null;
      this.store.editingNoteId.set(note?.id ?? null);
    });

    this.destroyRef.onDestroy(() => {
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

  @HostListener('window:popstate')
  onWindowPopState(): void {
    if (this.mobileEditorOpen()) {
      this.pushedMobileHistory = false;
      this.closeMobileEditor(true);
    }
  }

  onBrandClick(): void {
    if (this.mobileEditorOpen()) {
      this.closeMobileEditor(true);
    }
    this.selectedCollectionId.set(null);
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

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (event.defaultPrevented || !this.store.showWorkspace()) return;
    const hasShareModal = Boolean(this.store.sharingNoteId() || this.store.sharingCollectionId());
    if (hasShareModal) return;

    if (event.key === 'Escape') {
      if (this.showNewSheet()) {
        this.showNewSheet.set(false);
      } else if (this.showDocSettings()) {
        this.showDocSettings.set(false);
      } else if (this.showFind()) {
        this.toggleFind();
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
      const editorVisible = (this.isMobileViewport() ? this.mobileEditorOpen() : this.desktopView() === 'split') && Boolean(this.selectedNote());
      if (editorVisible) {
        event.preventDefault();
        this.showFind.set(true);
        setTimeout(() => this.findInput()?.nativeElement.focus(), 20);
      }
    }
  }

  private clearOpTimers(): void {
    if (this.editOpTimer) {
      clearTimeout(this.editOpTimer);
      this.editOpTimer = null;
    }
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
  readonly joinLinkInput = signal('');

  async onJoinSharedLink(): Promise<void> {
    const raw = this.joinLinkInput().trim();
    if (!raw) return;
    const ok = await this.store.links.joinShareLinkFromUrl(raw);
    if (ok) {
      this.joinLinkInput.set('');
      this.cloudModalOpen.set(false);
    }
  }

  onLeaveSharedLink(note: Note): void {
    const msg =
      this.i18n.t().confirmLeaveList(note.title);
    if (window.confirm(msg)) {
      this.store.links.leaveJoinedShareLink(note.id);
    }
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
    if (this.mobileEditorOpen()) this.closeMobileEditor();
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
    const active = note.parsed.items.filter((i) => !i.isChecked).map((i) => i.text);
    if (active.length === 0) {
      return note.parsed.items.length > 0 ? this.i18n.t().allDoneTitle : (this.i18n.t().emptyList);
    }
    return active.slice(0, 3).join(' · ');
  }

  toggleCollectionFilter(colId: string): void {
    this.editingRowId.set(null);
    this.selectedCollectionId.set(this.selectedCollectionId() === colId ? null : colId);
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
      await this.store.createCollection(title);
      this.store.activeCollectionId.set(null);
      const created = this.store.collections().find((c) => !beforeIds.has(c.id));
      if (created) this.selectedCollectionId.set(created.id);
    }
  }

  async deleteCollection(col: NoteCollection): Promise<void> {
    await this.store.deleteCollection(col);
    if (!this.store.collections().some((c) => c.id === col.id)) {
      this.selectedCollectionId.set(null);
    }
  }

  openNote(id: string): void {
    const prevId = this.selectedNoteId();
    if (prevId && prevId !== id) {
      this.clearOpTimers();
      void this.store.flushPendingNoteSave(prevId);
    }
    const isMobile = this.isMobileViewport();
    const wasMobileClosed = isMobile && !this.mobileEditorOpen();
    this.selectedNoteId.set(id);
    if (isMobile) {
      this.mobileEditorOpen.set(true);
      if (wasMobileClosed && !this.pushedMobileHistory && typeof window !== 'undefined') {
        window.history.pushState({ samlistMobileEditor: id }, '');
        this.pushedMobileHistory = true;
      }
    }
    this.showDocSettings.set(false);
    this.rawMode.set(false);
    this.showFind.set(false);
    this.findQuery.set('');
    this.editorDraft.set('');
    this.editingRowId.set(null);
    const canvas = this.canvasScroll()?.nativeElement;
    if (canvas) canvas.scrollTop = 0;
  }

  closeMobileEditor(fromPopState = false): void {
    this.clearOpTimers();
    const id = this.selectedNoteId();
    if (id) void this.store.flushPendingNoteSave(id);
    this.mobileEditorOpen.set(false);
    if (!fromPopState && this.pushedMobileHistory && typeof window !== 'undefined') {
      this.pushedMobileHistory = false;
      window.history.back();
    }
  }

  openInFocus(id: string): void {
    this.openNote(id);
    this.desktopView.set('split');
  }

  doneCount(note: Note): number {
    return note.parsed.items.filter((i) => i.isChecked).length;
  }

  progressFor(note: Note): number {
    const total = note.parsed.items.length;
    return total === 0 ? 0 : Math.round((this.doneCount(note) / total) * 100);
  }

  allDoneFor(note: Note): boolean {
    return note.type === 'checklist' && note.parsed.items.length > 0 && note.parsed.items.every((i) => i.isChecked) && !this.findQuery().trim();
  }

  filteredItems(note: Note): ListItem[] {
    const q = this.findQuery().trim().toLowerCase();
    return q ? note.parsed.items.filter((i) => i.text.toLowerCase().includes(q)) : note.parsed.items;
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

  /** Saves anything still waiting in the debounce, then loads the new version. */
  async reloadForUpdate(): Promise<void> {
    await Promise.race([this.store.flushPendingNoteSave(), new Promise((r) => setTimeout(r, 3000))]);
    location.reload();
  }

  groupedUnchecked(note: Note): { aisle: GroceryAisle; list: ListItem[] }[] {
    const active = this.uncheckedFor(note);
    return GROCERY_AISLES.map((aisle) => ({
      aisle,
      list: active.filter((it) => this.groceryAisles.classify(it.text) === aisle),
    })).filter((g) => g.list.length > 0);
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

  hasBadges(text: string): boolean {
    const p = parseExistingGroceryItem(text);
    return Boolean(p.quantity || p.note);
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
    this.editingRowId.set(itemId);
    this.emitRowFocus(note, itemId);
    setTimeout(() => {
      const el = document.querySelector<HTMLInputElement>(`input[data-row-id="${itemId}"]`);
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
    this.editorDraft.set('');
    this.store.live.setLiveDraftActivity('', true);
    this.smartAppendItems(note, lines, true, false);
  }

  submitQuickCapture(note: Note): void {
    const lines = splitPastedLines(this.quickDraft());
    if (lines.length === 0) return;
    this.quickDraft.set('');
    this.smartAppendItems(note, lines, note.id === this.selectedNote()?.id, true);
  }

  addEditorItem(note: Note): void {
    const lines = splitPastedLines(this.editorDraft());
    if (lines.length === 0) return;
    this.editorDraft.set('');
    this.store.live.setLiveDraftActivity('', true);
    this.smartAppendItems(note, lines, true, false);
  }

  private smartAppendItems(note: Note, lines: string[], emitLive: boolean, showOpenAction: boolean): void {
    if (note.canEdit === false) return;
    const isGrocery = note.type === 'checklist' && note.category === 'grocery';
    const next = [...note.parsed.items];
    const normalizeKey = (t: string) =>
      isGrocery ? parseExistingGroceryItem(t).name.trim().toLowerCase() : t.trim().toLowerCase();

    let addedCount = 0;
    let uncheckedName: string | null = null;
    let duplicateName: string | null = null;

    for (const rawLine of lines) {
      const itemText = isGrocery
        ? (() => {
            const p = parseQuickGroceryInput(rawLine);
            return formatGroceryItem(p.name, p.quantity, p.note);
          })()
        : rawLine;
      const key = normalizeKey(itemText);
      const checkedIdx = next.findIndex((it) => it.isChecked && normalizeKey(it.text) === key);
      const activeExists = next.some((it) => !it.isChecked && normalizeKey(it.text) === key);

      if (checkedIdx >= 0) {
        const prevText = next[checkedIdx].text;
        next[checkedIdx] = { ...next[checkedIdx], text: itemText, isChecked: false };
        if (emitLive) {
          this.store.live.sendLiveOp({ op: 'toggle', index: checkedIdx, text: prevText, checked: false });
          if (prevText !== itemText) {
            this.store.live.sendLiveOp({ op: 'edit', index: checkedIdx, text: itemText });
          }
        }
        uncheckedName = itemText;
        addedCount++;
      } else if (activeExists) {
        duplicateName = itemText;
      } else {
        next.push({ id: makeId(), text: itemText, isChecked: false });
        if (emitLive) this.store.live.sendLiveOp({ op: 'add', text: itemText, checked: false });
        addedCount++;
      }
    }

    if (addedCount > 0) {
      this.commitNote(note, { items: next }, true);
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
    if (note.canEdit === false) return;
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const target = idx >= 0 ? note.parsed.items[idx] : null;
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, isChecked: !i.isChecked } : i));
    if (target && note.id === this.selectedNote()?.id) {
      this.store.live.sendLiveOp({ op: 'toggle', index: idx, text: target.text, checked: !target.isChecked });
    }
    this.commitNote(note, { items: next }, true);
  }

  updateItemText(note: Note, itemId: string, text: string): void {
    if (note.canEdit === false) return;
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const next = note.parsed.items.map((i) => (i.id === itemId ? { ...i, text } : i));
    this.commitNote(note, { items: next }, false);
    if (idx >= 0) {
      if (this.editOpTimer) clearTimeout(this.editOpTimer);
      const targetNoteId = note.id;
      this.editOpTimer = setTimeout(() => {
        if (this.selectedNote()?.id === targetNoteId) {
          this.store.live.sendLiveOp({ op: 'edit', index: idx, text });
        }
      }, 160);
    }
  }

  moveItem(note: Note, itemId: string, direction: -1 | 1): void {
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
    this.store.live.sendLiveOp({ op: 'reorder', from, to });
    this.commitNote(note, { items: list }, true);
  }

  removeItem(note: Note, itemId: string): void {
    if (note.canEdit === false) return;
    if (this.editingRowId() === itemId) this.editingRowId.set(null);
    const idx = note.parsed.items.findIndex((i) => i.id === itemId);
    const target = idx >= 0 ? note.parsed.items[idx] : null;
    const next = note.parsed.items.filter((i) => i.id !== itemId);
    if (target) {
      this.undoRemovedNoteId = note.id;
      this.undoRemovedItems = [target];
      this.undoRemovedIndex = idx;
      this.store.live.sendLiveOp({ op: 'delete', index: idx, text: target.text });
    }
    this.commitNote(note, { items: next }, true);
    this.showToast(this.i18n.t().itemRemoved, {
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
    this.undoRemovedItems = removed;
    this.undoRemovedIndex = null;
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
    const restoreIdx = this.undoRemovedIndex;
    this.undoRemovedNoteId = null;
    this.undoRemovedItems = [];
    this.undoRemovedIndex = null;
    this.localToast.set(null);
    if (!targetNoteId || toRestore.length === 0) return;
    const note = this.store.notes().find((n) => n.id === targetNoteId);
    if (!note || note.canEdit === false) return;
    const next = [...note.parsed.items];
    if (toRestore.length === 1 && restoreIdx !== null && restoreIdx >= 0 && restoreIdx <= next.length) {
      next.splice(restoreIdx, 0, toRestore[0]);
    } else {
      next.push(...toRestore);
    }
    if (targetNoteId === this.selectedNote()?.id) {
      if (toRestore.length === 1 && restoreIdx !== null && restoreIdx < next.length - 1) {
        this.store.live.sendLiveOp({ op: 'replace_items', items: next.map((i) => ({ text: i.text, checked: i.isChecked })) });
      } else {
        for (const item of toRestore) {
          this.store.live.sendLiveOp({ op: 'add', text: item.text, checked: item.isChecked });
        }
      }
    }
    this.commitNote(note, { items: next }, true);
  }

  onSendToSelect(note: Note, event: Event): void {
    const select = event.target as HTMLSelectElement | null;
    if (!select) return;
    const targetId = select.value;
    select.value = '';
    if (!targetId) return;
    this.showDocSettings.set(false);
    const res = this.store.noteActions.sendItemsToNote(note, targetId);
    if (res) {
      this.showToast(this.i18n.t().sentToList(res.count, res.targetTitle));
    }
  }

  sortAZ(note: Note): void {
    if (note.canEdit === false) return;
    const cmp = (a: ListItem, b: ListItem) =>
      a.text.trim().localeCompare(b.text.trim(), this.i18n.lang(), { sensitivity: 'base' });
    const next = [
      ...note.parsed.items.filter((i) => !i.isChecked).sort(cmp),
      ...note.parsed.items.filter((i) => i.isChecked).sort(cmp),
    ];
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

  updateTitle(note: Note, title: string): void {
    if (note.canEdit === false) return;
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
        this.desktopView.set('split');
        this.openNote(created.id);
      }
    });
    const createdNow = this.store.notes().find((n) => !beforeIds.has(n.id));
    if (createdNow) {
      this.rankAtTop(createdNow.id);
      this.desktopView.set('split');
      this.openNote(createdNow.id);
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

  createAndSelect(type: NoteType): void {
    this.showNewSheet.set(false);
    const beforeIds = new Set(this.store.notes().map((n) => n.id));
    void this.store.createNote(type, this.selectedCollectionId());
    const created = this.store.notes().find((n) => !beforeIds.has(n.id));
    if (created) {
      if (this.filterMode() === 'shared' && !this.isSharedNote(created)) {
        this.filterMode.set('all');
      }
      if (this.search().trim()) this.search.set('');
      this.rankAtTop(created.id);
      this.desktopView.set('split');
      this.openNote(created.id);
      setTimeout(() => this.docTitleInput()?.nativeElement.focus(), 30);
    }
  }

  createCollection(): void {
    this.showNewSheet.set(false);
    this.collectionDialogTitle.set('');
    this.collectionDialog.set({ mode: 'create' });
  }

  deleteAndReset(note: Note): void {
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
    this.undoRemovedIndex = null;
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
      this.undoRemovedIndex = null;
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
