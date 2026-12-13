import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { CollectionCardComponent } from './components/collection-card/collection-card.component';
import { NoteCardComponent } from './components/note-card/note-card.component';
import { NoteEditorModalComponent } from './components/note-editor-modal/note-editor-modal.component';
import { ShareModalComponent } from './components/share-modal/share-modal.component';
import { NoteType } from './models/samlist.models';
import { I18nService } from './services/i18n.service';
import { SamlistStoreService } from './services/samlist-store.service';

@Component({
  selector: 'sl-root',
  standalone: true,
  imports: [
    FormsModule,
    NoteCardComponent,
    CollectionCardComponent,
    NoteEditorModalComponent,
    ShareModalComponent,
  ],
  template: `
    <div class="app-shell">
      <header class="topbar">
        <div class="topbar-inner">
          <div class="brand" (click)="store.activeCollectionId.set(null)">
            <img src="/icon.svg" alt="Samlist" />
            <span>{{ i18n.t().appName }}</span>
          </div>

          @if (!store.activeCollection()) {
            <div class="search-wrap">
              <span style="opacity: 0.6;">🔍</span>
              <input
                [ngModel]="store.search()"
                (ngModelChange)="store.search.set($event)"
                [placeholder]="i18n.t().searchPlaceholder"
              />
            </div>
          }

          <div class="topbar-actions">
            @if (store.isConnected()) {
              <button
                type="button"
                class="btn"
                [disabled]="store.syncing()"
                [title]="store.driveUser()?.emailAddress || ''"
                (click)="store.refreshDrive()"
              >
                ☁ {{ i18n.t().syncNow }}
              </button>
              <button type="button" class="btn" (click)="store.disconnectDrive()">
                {{ i18n.t().disconnect }}
              </button>
            } @else {
              <button
                type="button"
                class="btn btn-primary"
                [disabled]="store.syncing()"
                (click)="store.connectDrive()"
              >
                ☁ {{ i18n.t().connectDrive }}
              </button>
            }

            <button
              type="button"
              class="btn btn-icon"
              (click)="i18n.toggleLang()"
              title="Switch language (SV / EN)"
            >
              🌐 <strong style="font-size: 0.78rem;">{{ i18n.lang().toUpperCase() }}</strong>
            </button>

            <button type="button" class="btn btn-primary" (click)="showCreateMenu.set(true)">
              + {{ store.activeCollection() ? i18n.t().newList : i18n.t().newBtn }}
            </button>
          </div>
        </div>
      </header>

      @if (!store.activeCollection()) {
        <nav class="desktop-tabs">
          <button
            type="button"
            class="tab-pill"
            [class.active]="store.tab() === 'shared'"
            (click)="store.tab.set('shared')"
          >
            👥 {{ i18n.t().tabShared }}
            @if (store.sharedCount() > 0) {
              <span class="badge-count">{{ store.sharedCount() }}</span>
            }
          </button>
          <button
            type="button"
            class="tab-pill"
            [class.active]="store.tab() === 'personal'"
            (click)="store.tab.set('personal')"
          >
            👤 {{ i18n.t().tabPersonal }}
          </button>
          <button
            type="button"
            class="tab-pill"
            [class.active]="store.tab() === 'all'"
            (click)="store.tab.set('all')"
          >
            📂 {{ i18n.t().tabAll }}
          </button>
        </nav>
      }

      <main class="main-content">
        @if (store.syncError(); as err) {
          <div class="info-banner info-banner-error">
            <span>{{ err }}</span>
          </div>
        }

        @if (!store.isConnected() && !store.activeCollection()) {
          <div class="info-banner">
            <div>
              <strong>{{ i18n.t().driveBannerTitle }}</strong>
              <div style="font-size: 0.88rem; opacity: 0.9;">{{ i18n.t().driveBannerBody }}</div>
            </div>
            <button type="button" class="btn btn-primary" (click)="store.connectDrive()">
              {{ i18n.t().connectDrive }}
            </button>
          </div>
        }

        @if (store.activeCollection(); as col) {
          <div>
            <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 16px; flex-wrap: wrap;">
              <button type="button" class="btn" (click)="store.activeCollectionId.set(null)">
                ← {{ i18n.t().back }}
              </button>
              <h2 style="margin: 0; flex: 1;">{{ col.title }}</h2>
              <button type="button" class="btn btn-primary" (click)="store.sharingCollectionId.set(col.id)">
                👥 {{ i18n.t().share }}
              </button>
              <button type="button" class="btn btn-danger" (click)="store.deleteCollection(col)">
                🗑
              </button>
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
          @if (store.visibleCollections().length === 0 && store.visibleStandaloneNotes().length === 0) {
            <div class="empty-box">
              @switch (store.tab()) {
                @case ('shared') { {{ i18n.t().emptyShared }} }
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
          }
        }
      </main>

      @if (!store.activeCollection()) {
        <nav class="mobile-bottom-nav">
          <button
            type="button"
            class="mobile-nav-btn"
            [class.active]="store.tab() === 'shared'"
            (click)="store.tab.set('shared')"
          >
            <span>👥</span>
            <span>{{ i18n.t().tabShared }}</span>
          </button>
          <button
            type="button"
            class="mobile-nav-btn"
            [class.active]="store.tab() === 'personal'"
            (click)="store.tab.set('personal')"
          >
            <span>👤</span>
            <span>{{ i18n.t().tabPersonal }}</span>
          </button>
          <button
            type="button"
            class="mobile-nav-btn"
            [class.active]="store.tab() === 'all'"
            (click)="store.tab.set('all')"
          >
            <span>📂</span>
            <span>{{ i18n.t().tabAll }}</span>
          </button>
        </nav>
      }

      @if (showCreateMenu()) {
        <div class="modal-backdrop" (click)="showCreateMenu.set(false)">
          <div class="modal-panel card-color-default" style="max-width: 380px;" (click)="$event.stopPropagation()">
            <div class="modal-header">
              <strong>{{ store.activeCollection() ? i18n.t().newList : i18n.t().newBtn }}</strong>
            </div>
            <div class="modal-body">
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="onCreateNote('checklist')">
                ☑ {{ i18n.t().checklist }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="onCreateNote('bullet')">
                • {{ i18n.t().bullet }}
              </button>
              <button type="button" class="btn" style="justify-content: flex-start;" (click)="onCreateNote('text')">
                ≡ {{ i18n.t().text }}
              </button>
              @if (!store.activeCollection()) {
                <button type="button" class="btn" style="justify-content: flex-start;" (click)="onCreateCollection()">
                  📁 {{ i18n.t().newCollection }}
                </button>
              }
            </div>
          </div>
        </div>
      }

      @if (store.editingNote(); as note) {
        <sl-note-editor-modal
          [note]="note"
          (save)="store.saveNote($event)"
          (openShare)="store.sharingNoteId.set(note.id)"
          (deleteNote)="store.deleteNote(note)"
          (close)="store.editingNoteId.set(null)"
        />
      }

      @if (store.sharingNote(); as note) {
        <sl-share-modal
          [title]="i18n.t().shareNoteTitle"
          [sharedWith]="note.sharedWith"
          (addEmail)="store.shareNoteWithEmail(note, $event)"
          (removeEmail)="store.revokeNoteShare(note, $event)"
          (close)="store.sharingNoteId.set(null)"
        />
      }

      @if (store.sharingCollection(); as col) {
        <sl-share-modal
          [title]="i18n.t().shareCollectionTitle"
          [hint]="i18n.t().shareCollectionHint"
          [sharedWith]="col.sharedWith"
          (addEmail)="store.shareCollectionWithEmail(col, $event)"
          (removeEmail)="store.revokeCollectionShare(col, $event)"
          (close)="store.sharingCollectionId.set(null)"
        />
      }
    </div>
  `,
})
export class AppComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly showCreateMenu = signal(false);

  onCreateNote(type: NoteType): void {
    this.showCreateMenu.set(false);
    void this.store.createNote(type);
  }

  onCreateCollection(): void {
    this.showCreateMenu.set(false);
    const title = window.prompt(this.i18n.t().collectionPrompt);
    if (title?.trim()) {
      void this.store.createCollection(title);
    }
  }
}
