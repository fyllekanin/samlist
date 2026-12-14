import { Component, ElementRef, HostListener, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink, RouterOutlet } from '@angular/router';
import { NoteEditorModalComponent } from './components/note-editor-modal/note-editor-modal.component';
import { ShareModalComponent } from './components/share-modal/share-modal.component';
import { NoteType } from './models/samlist.models';
import { I18nService } from './services/i18n.service';
import { SamlistStoreService } from './services/samlist-store.service';
import { ThemeService } from './services/theme.service';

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
      @if (!isTestRoute()) {
        <header class="topbar">
        <div class="topbar-inner">
          <div class="brand" (click)="goHome()" [title]="i18n.t().appName">
            <img src="/icon.svg" [alt]="i18n.t().appName" />
            <span class="brand-text">{{ i18n.t().appName }}</span>
          </div>

          @if (isHomeRoute() && store.showWorkspace() && !store.activeCollection()) {
            <div class="search-wrap">
              <span style="opacity: 0.6;">🔍</span>
              <input
                #searchInput
                [ngModel]="store.search()"
                (ngModelChange)="store.search.set($event)"
                [placeholder]="i18n.t().searchPlaceholder"
              />
              @if (store.search().length > 0) {
                <button
                  type="button"
                  class="btn btn-ghost"
                  style="padding: 2px 4px; font-size: 0.82rem; opacity: 0.7;"
                  [title]="i18n.t().close"
                  (click)="store.search.set('')"
                >
                  ✕
                </button>
              }
            </div>
          }

          <div class="topbar-actions">
            @if (!store.isOnline()) {
              <span class="pill pill-neutral topbar-offline-pill" [title]="i18n.t().offlineLabel">
                📡 <span class="hide-mobile">{{ i18n.t().offlineLabel }}</span>
              </span>
            }
            @if (store.isConnected()) {
              <button
                type="button"
                class="btn topbar-btn"
                [disabled]="store.syncing()"
                [title]="(store.driveUser()?.emailAddress || '') + ' · ' + i18n.t().syncNow"
                (click)="store.refreshDrive()"
              >
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/>
                  <path d="M3 3v5h5"/>
                  <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16"/>
                  <path d="M16 16h5v5"/>
                </svg>
                <span class="hide-mobile">{{ i18n.t().syncNow }}</span>
              </button>
              <button
                type="button"
                class="btn topbar-btn"
                [title]="i18n.t().disconnect"
                (click)="store.disconnectDrive()"
              >
                <svg class="ui-icon show-mobile-inline" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/>
                  <polyline points="16 17 21 12 16 7"/>
                  <line x1="21" y1="12" x2="9" y2="12"/>
                </svg>
                <span class="hide-mobile">{{ i18n.t().disconnect }}</span>
              </button>
            } @else {
              <button
                type="button"
                class="btn btn-primary topbar-btn"
                [disabled]="store.syncing()"
                (click)="connectAndGoHome()"
              >
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"/>
                </svg>
                <span>{{ i18n.t().connectDrive }}</span>
              </button>
            }

            <button
              type="button"
              class="btn btn-icon topbar-btn"
              (click)="theme.cycle()"
              [title]="i18n.t().themeLabel(theme.mode())"
            >
              @if (theme.mode() === 'light') {
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <circle cx="12" cy="12" r="4"/>
                  <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/>
                </svg>
              } @else if (theme.mode() === 'dark') {
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/>
                </svg>
              } @else {
                <svg class="ui-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <circle cx="12" cy="12" r="9"/>
                  <path d="M12 3v18"/>
                  <path d="M12 3a9 9 0 0 1 0 18Z" fill="currentColor"/>
                </svg>
              }
            </button>

            <button
              type="button"
              class="btn btn-icon topbar-btn"
              (click)="i18n.toggleLang()"
              title="Switch language (SV / EN)"
            >
              <svg class="ui-icon hide-mobile" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <circle cx="12" cy="12" r="10"/>
                <path d="M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20"/>
                <path d="M2 12h20"/>
              </svg>
              <strong style="font-size: 0.78rem;">{{ i18n.lang().toUpperCase() }}</strong>
            </button>

            @if (isHomeRoute() && store.showWorkspace()) {
              <button type="button" class="btn btn-primary topbar-btn" (click)="showCreateMenu.set(true)">
                + {{ store.activeCollection() ? i18n.t().newList : i18n.t().newBtn }}
              </button>
            }
          </div>
        </div>
      </header>
      }

      <router-outlet />

      @if (!isTestRoute()) {
      <footer class="site-footer">
        <div class="site-footer-inner">
          <span>{{ i18n.t().footerServerless }}</span>
          <div class="footer-links">
            @if (store.showWorkspace() && store.notes().length > 0) {
              <button type="button" class="link-btn" (click)="store.exportAllMarkdown()">
                {{ i18n.t().exportAllMd }}
              </button>
            }
            <a href="https://github.com/fyllekanin/samlist/releases/latest" target="_blank" rel="noopener noreferrer">
              {{ i18n.t().footerDownloadAndroid }}
            </a>
            <a routerLink="/privacy">{{ i18n.t().footerPrivacy }}</a>
            <a routerLink="/terms">{{ i18n.t().footerTerms }}</a>
            <a href="https://github.com/fyllekanin/samlist" target="_blank" rel="noopener noreferrer">GitHub</a>
          </div>
        </div>
      </footer>
      }

      @if (showCreateMenu()) {
        <div class="modal-backdrop" (click)="showCreateMenu.set(false)">
          <div class="modal-panel card-color-default" style="max-width: 380px;" (click)="$event.stopPropagation()">
            <div class="modal-header modal-header-nowrap">
              <strong style="flex: 1;">{{ store.activeCollection() ? i18n.t().newList : i18n.t().newBtn }}</strong>
              <button type="button" class="btn btn-icon" (click)="showCreateMenu.set(false)" [title]="i18n.t().close">
                ✕
              </button>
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

      @if (!isTestRoute() && store.deletedNoteUndo(); as deleted) {
        <div class="undo-toast">
          <span>{{ i18n.t().noteDeleted }}</span>
          <button type="button" class="btn btn-primary" style="padding: 4px 12px; font-size: 0.84rem;" (click)="store.undoDeleteNote()">
            {{ i18n.t().undo }}
          </button>
        </div>
      }

      @if (!isTestRoute() && store.editingNote(); as note) {
        <sl-note-editor-modal
          [note]="note"
          [collections]="store.collections()"
          [otherNotes]="store.otherActiveNotesFor(note.id)"
          [remoteUpdateVersion]="store.remoteUpdateVersion()"
          [showLiveUpdatedBadge]="store.liveUpdatedNoteId() === note.id"
          [updatedBy]="store.liveUpdatedBy()"
          [activePeers]="store.liveSync.peers()"
          [peerDrafts]="store.peerDrafts()"
          [liveConflict]="store.liveRowConflict()"
          [liveWhisper]="store.liveWhisper()"
          [isOnline]="store.isOnline()"
          (save)="store.saveNote($event.note, $event.immediate)"
          (liveOp)="store.sendLiveOp($event)"
          (focusChange)="store.setLiveFocus($event.focusIndex, $event.focusLine, $event.blurredIndex)"
          (draftActivity)="store.setLiveDraftActivity($event.text, $event.focused)"
          (resolveConflict)="store.resolveLiveConflict($event)"
          (moveCollection)="store.moveNoteToCollection(note, $event)"
          (sendToNote)="store.sendItemsToNote(note, $event)"
          (atStoreNudge)="store.sendAtStoreNudge(note)"
          (dismissWhisper)="store.dismissLiveWhisper()"
          (toggleArchive)="store.toggleArchiveNote(note)"
          (copyAsText)="store.copyNoteAsText(note)"
          (duplicateNote)="store.duplicateNote(note)"
          (exportNote)="store.exportNoteMarkdown(note)"
          (openShare)="store.sharingNoteId.set(note.id)"
          (deleteNote)="store.deleteNote(note)"
          (close)="store.closeEditor()"
        />
      }

      @if (store.sharingNote(); as note) {
        <sl-share-modal
          [title]="i18n.t().shareNoteTitle"
          [sharedWith]="note.sharedWith"
          [suggestedEmails]="store.suggestedShareEmails()"
          [readOnly]="note.shareDirection === 'shared_with_me'"
          (addEmail)="store.shareNoteWithEmail(note, $event.email, $event.role)"
          (removeEmail)="store.revokeNoteShare(note, $event)"
          (close)="store.sharingNoteId.set(null)"
        />
      }

      @if (store.sharingCollection(); as col) {
        <sl-share-modal
          [title]="i18n.t().shareCollectionTitle"
          [hint]="i18n.t().shareCollectionHint"
          [sharedWith]="col.sharedWith"
          [suggestedEmails]="store.suggestedShareEmails()"
          [readOnly]="col.shareDirection === 'shared_with_me'"
          (addEmail)="store.shareCollectionWithEmail(col, $event.email, $event.role)"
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
  readonly theme = inject(ThemeService);
  private readonly router = inject(Router);
  readonly showCreateMenu = signal(false);
  readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (this.isTestRoute()) {
      if (event.key === 'Escape') {
        if (this.store.sharingNoteId()) {
          event.preventDefault();
          this.store.sharingNoteId.set(null);
        } else if (this.store.sharingCollectionId()) {
          event.preventDefault();
          this.store.sharingCollectionId.set(null);
        }
      }
      return;
    }

    if (event.key === 'Escape') {
      if (this.store.sharingNoteId()) {
        this.store.sharingNoteId.set(null);
      } else if (this.store.sharingCollectionId()) {
        this.store.sharingCollectionId.set(null);
      } else if (this.showCreateMenu()) {
        this.showCreateMenu.set(false);
      } else if (this.store.editingNoteId()) {
        this.store.closeEditor();
      }
      return;
    }

    const hasSubModal = Boolean(this.store.sharingNoteId() || this.store.sharingCollectionId() || this.showCreateMenu());

    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k' && !hasSubModal && !this.store.editingNoteId()) {
      event.preventDefault();
      this.searchInput()?.nativeElement.focus();
      return;
    }

    if ((event.metaKey || event.ctrlKey) && event.key === 'Enter' && this.store.editingNoteId() && !hasSubModal) {
      event.preventDefault();
      this.store.closeEditor();
    }
  }

  isHomeRoute(): boolean {
    const path = this.router.url.split(/[?#]/)[0];
    return path === '/' || path === '';
  }

  isTestRoute(): boolean {
    const path = this.router.url.split(/[?#]/)[0];
    return path === '/test';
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
