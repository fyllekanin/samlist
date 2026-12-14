import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CollectionCardComponent } from '../../components/collection-card/collection-card.component';
import { NoteCardComponent } from '../../components/note-card/note-card.component';
import { NOTE_COLORS, NoteCollection } from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

@Component({
  selector: 'sl-workspace-page',
  standalone: true,
  imports: [RouterLink, NoteCardComponent, CollectionCardComponent],
  template: `
    @if (!store.showWorkspace()) {
      <main class="main-content">
        @if (store.syncError(); as err) {
          <div class="info-banner info-banner-error">
            <span>{{ err }}</span>
          </div>
        }

        @if (store.importFlowRequested()) {
          <div class="info-banner">
            <div>
              <strong>{{ i18n.t().importFromAndroidBannerTitle }}</strong>
              <div style="font-size: 0.9rem; opacity: 0.92;">{{ i18n.t().importFromAndroidBannerBody }}</div>
            </div>
            <button
              type="button"
              class="btn btn-primary"
              [disabled]="store.syncing()"
              (click)="store.importSharedFromDrive()"
            >
              📥 {{ i18n.t().importSharedBtn }}
            </button>
          </div>
        }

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
                [disabled]="store.syncing()"
                (click)="store.connectDrive()"
              >
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
                </svg>
                {{ i18n.t().connectDrive }}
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
              <button type="button" class="btn btn-lg" (click)="store.demoMode.set(true)">
                ✨ {{ i18n.t().landingTryDemo }}
              </button>
            </div>
          </section>

          <section class="feature-grid">
            @for (feat of i18n.t().landingFeatures; track feat.title) {
              <div class="feature-card">
                <span class="feature-icon">{{ feat.icon }}</span>
                <h3>{{ feat.title }}</h3>
                <p>{{ feat.body }}</p>
              </div>
            }
          </section>

          <section class="drive-why-card">
            <h3>{{ i18n.t().landingDriveTitle }}</h3>
            <p>{{ i18n.t().landingDriveBody }}</p>
            <div style="margin-top: 4px;">
              <a routerLink="/privacy" class="inline-link">{{ i18n.t().landingPrivacyLink }} →</a>
            </div>
          </section>
        </div>
      </main>
    } @else {
      @if (!store.activeCollection() && (store.sharedCount() > 0 || store.isConnected())) {
        <nav class="workspace-filter-bar">
          @if (store.sharedCount() > 0) {
            <button
              type="button"
              class="tab-pill"
              [class.active]="store.tab() === 'all'"
              (click)="store.tab.set('all')"
            >
              📂 {{ i18n.t().tabAll }}
              <span class="badge-count badge-count-muted">{{ store.totalCount() }}</span>
            </button>
            <button
              type="button"
              class="tab-pill"
              [class.active]="store.tab() === 'shared'"
              (click)="store.tab.set(store.tab() === 'shared' ? 'all' : 'shared')"
            >
              👥 {{ i18n.t().tabShared }}
              <span class="badge-count">{{ store.sharedCount() }}</span>
            </button>
          }
          @if (store.isConnected()) {
            <button
              type="button"
              class="btn import-shared-btn"
              [title]="i18n.t().importSharedBtn"
              [disabled]="store.syncing()"
              (click)="store.importSharedFromDrive()"
            >
              <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/>
                <polyline points="7 10 12 15 17 10"/>
                <line x1="12" y1="15" x2="12" y2="3"/>
              </svg>
              <span class="hide-mobile">{{ i18n.t().importSharedBtn }}</span>
              <span class="show-mobile-inline">{{ i18n.t().importSharedShort }}</span>
            </button>
          }
        </nav>
      }

      <main class="main-content">
        @if (store.syncError(); as err) {
          <div class="info-banner info-banner-error">
            <span>{{ err }}</span>
          </div>
        }

        @if (store.syncNotice(); as notice) {
          <div class="info-banner">
            <span>✓ {{ notice }}</span>
            <button type="button" class="btn btn-ghost" (click)="store.syncNotice.set(null)">✕</button>
          </div>
        }

        @if (store.isConnected() && !store.activeCollection() && store.importFlowRequested()) {
          <div class="info-banner">
            <div>
              <strong>{{ i18n.t().importFromAndroidBannerTitle }}</strong>
              <div style="font-size: 0.88rem; opacity: 0.9;">{{ i18n.t().importFromAndroidBannerBody }}</div>
            </div>
            <button
              type="button"
              class="btn btn-primary"
              [disabled]="store.syncing()"
              (click)="store.importSharedFromDrive()"
            >
              📥 {{ i18n.t().importSharedBtn }}
            </button>
          </div>
        }

        @if (!store.isConnected() && !store.activeCollection()) {
          <div class="info-banner">
            <div>
              <strong>{{ i18n.t().driveBannerTitle }}</strong>
              <div style="font-size: 0.88rem; opacity: 0.9;">{{ i18n.t().driveBannerBody }}</div>
            </div>
            <div style="display: flex; gap: 8px; flex-wrap: wrap;">
              <button type="button" class="btn" (click)="store.demoMode.set(false)">
                {{ i18n.t().landingBackToOverview }}
              </button>
              <button type="button" class="btn btn-primary" (click)="store.connectDrive()">
                {{ i18n.t().connectDrive }}
              </button>
            </div>
          </div>
        }

        @if (store.activeCollection(); as col) {
          <div>
            <div class="collection-header">
              <div class="collection-header-bar">
                <button type="button" class="btn" (click)="store.activeCollectionId.set(null)">
                  ← {{ i18n.t().back }}
                </button>
                <div class="collection-header-actions">
                  <button type="button" class="btn" [title]="i18n.t().renameCollection" (click)="onRenameCollection(col)">
                    ✎ <span class="hide-mobile">{{ i18n.t().renameCollection }}</span>
                  </button>
                  <button type="button" class="btn btn-primary" (click)="store.sharingCollectionId.set(col.id)">
                    👥 {{ i18n.t().share }}
                  </button>
                  <button type="button" class="btn btn-icon btn-danger" [title]="i18n.t().delete" (click)="store.deleteCollection(col)">
                    🗑
                  </button>
                </div>
              </div>
              <h2 class="collection-header-title">{{ col.title }}</h2>
              <div style="display: flex; gap: 8px; align-items: center; flex-wrap: wrap;">
                @for (c of allColors; track c) {
                  <button
                    type="button"
                    [class]="'swatch card-color-' + c + (col.color === c ? ' selected' : '')"
                    [title]="i18n.t().colors[c]"
                    (click)="store.updateCollectionColor(col, c)"
                  ></button>
                }
              </div>
            </div>

            @if (store.collectionNotes().length === 0) {
              <div class="empty-box">{{ i18n.t().emptyCollection }}</div>
            } @else {
              <div class="cards-grid">
                @for (note of store.collectionNotes(); track note.id) {
                  <sl-note-card
                    [note]="note"
                    (open)="store.editingNoteId.set(note.id)"
                    (togglePin)="store.toggleNotePin(note)"
                  />
                }
              </div>
            }
          </div>
        } @else {
          @if (
            store.visibleCollections().length === 0 &&
            store.visibleStandaloneNotes().length === 0 &&
            !(store.tab() === 'all' && store.archivedNotes().length > 0 && !store.search().trim())
          ) {
            <div class="empty-box">
              @switch (store.tab()) {
                @case ('shared') {
                  <div>{{ i18n.t().emptyShared }}</div>
                  @if (store.isConnected()) {
                    <div style="margin-top: 14px;">
                      <button
                        type="button"
                        class="btn btn-primary"
                        [disabled]="store.syncing()"
                        (click)="store.importSharedFromDrive()"
                      >
                        📥 {{ i18n.t().importSharedBtn }}
                      </button>
                    </div>
                  }
                }
                @case ('personal') { {{ i18n.t().emptyPersonal }} }
                @default { {{ i18n.t().emptyAll }} }
              }
            </div>
          } @else {
            <div class="cards-grid">
              @for (col of store.visibleCollections(); track col.id) {
                <sl-collection-card
                  [collection]="col"
                  [childNotes]="store.notesForCollection(col.id)"
                  (open)="store.activeCollectionId.set(col.id)"
                  (togglePin)="store.toggleCollectionPin(col)"
                />
              }
              @for (note of store.visibleStandaloneNotes(); track note.id) {
                <sl-note-card
                  [note]="note"
                  (open)="store.editingNoteId.set(note.id)"
                  (togglePin)="store.toggleNotePin(note)"
                />
              }
            </div>

            @if (store.tab() === 'all' && store.archivedNotes().length > 0 && !store.search().trim()) {
              <div style="margin-top: 22px;">
                <button
                  type="button"
                  class="btn"
                  style="width: 100%; justify-content: space-between;"
                  (click)="archivedOpen.set(!archivedOpen())"
                >
                  <span>📦 {{ i18n.t().archivedHeader(store.archivedNotes().length) }}</span>
                  <span>{{ archivedOpen() ? '▴' : '▾' }}</span>
                </button>
                @if (archivedOpen()) {
                  <div class="cards-grid" style="margin-top: 12px;">
                    @for (note of store.archivedNotes(); track note.id) {
                      <sl-note-card
                        [note]="note"
                        (open)="store.editingNoteId.set(note.id)"
                        (togglePin)="store.toggleNotePin(note)"
                      />
                    }
                  </div>
                }
              </div>
            }
          }
        }
      </main>
    }
  `,
})
export class WorkspacePageComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly allColors = NOTE_COLORS;
  readonly archivedOpen = signal(false);

  onRenameCollection(col: NoteCollection): void {
    const next = window.prompt(this.i18n.t().renameCollection, col.title);
    if (next?.trim()) {
      void this.store.renameCollection(col, next);
    }
  }
}
