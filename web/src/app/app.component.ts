import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink, RouterOutlet } from '@angular/router';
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
    RouterOutlet,
    RouterLink,
    NoteEditorModalComponent,
    ShareModalComponent,
  ],
  template: `
    <div class="app-shell">
      <header class="topbar">
        <div class="topbar-inner">
          <div class="brand" (click)="goHome()">
            <img src="/icon.svg" alt="Samlist" />
            <span>{{ i18n.t().appName }}</span>
          </div>

          @if (isHomeRoute() && store.showWorkspace() && !store.activeCollection()) {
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
                (click)="connectAndGoHome()"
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

            @if (isHomeRoute() && store.showWorkspace()) {
              <button type="button" class="btn btn-primary" (click)="showCreateMenu.set(true)">
                + {{ store.activeCollection() ? i18n.t().newList : i18n.t().newBtn }}
              </button>
            }
          </div>
        </div>
      </header>

      <router-outlet />

      <footer
        class="site-footer"
        [class.site-footer-has-mobile-nav]="isHomeRoute() && store.showWorkspace() && !store.activeCollection()"
      >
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
          [remoteUpdateVersion]="store.remoteUpdateVersion()"
          [showLiveUpdatedBadge]="store.liveUpdatedNoteId() === note.id"
          [updatedBy]="store.liveUpdatedBy()"
          [activePeers]="store.liveSync.peers()"
          [liveConflict]="store.liveRowConflict()"
          (save)="store.saveNote($event)"
          (liveOp)="store.sendLiveOp($event)"
          (focusChange)="store.setLiveFocus($event.focusIndex, $event.focusLine)"
          (resolveConflict)="store.resolveLiveConflict($event)"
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
  private readonly router = inject(Router);
  readonly showCreateMenu = signal(false);

  isHomeRoute(): boolean {
    return this.router.url === '/' || this.router.url === '';
  }

  goHome(): void {
    this.store.activeCollectionId.set(null);
    void this.router.navigateByUrl('/');
  }

  connectAndGoHome(): void {
    if (!this.isHomeRoute()) {
      void this.router.navigateByUrl('/');
    }
    void this.store.connectDrive();
  }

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
