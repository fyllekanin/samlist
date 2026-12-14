import { Component, HostListener, inject } from '@angular/core';
import { Router, RouterLink, RouterOutlet } from '@angular/router';
import { ShareModalComponent } from './components/share-modal/share-modal.component';
import { I18nService } from './services/i18n.service';
import { SamlistStoreService } from './services/samlist-store.service';
import { ThemeService } from './services/theme.service';
import { SeoService } from './services/seo.service';

@Component({
  selector: 'sl-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, ShareModalComponent],
  template: `
    <div class="app-shell">
      @if (!isHomeRoute()) {
        <header class="topbar">
          <div class="topbar-inner">
            <a routerLink="/" class="brand" style="text-decoration: none; color: inherit;" [title]="i18n.t().appName">
              <img src="/icon.svg" [alt]="i18n.t().appName" />
              <span class="brand-text">{{ i18n.t().appName }}</span>
            </a>

            <div class="topbar-actions">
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
                <strong style="font-size: 0.78rem;">{{ i18n.lang().toUpperCase() }}</strong>
              </button>
            </div>
          </div>
        </header>
      }

      <router-outlet />

      @if (!isHomeRoute()) {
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
      }

      @if (store.sharingNote(); as note) {
        <sl-share-modal
          [title]="i18n.t().shareNoteTitle"
          [hint]="note.shareDirection === 'shared_with_me' ? i18n.t().sharedBy(note.ownerName || 'Partner') : null"
          [sharedWith]="note.sharedWith"
          [suggestedEmails]="store.suggestedShareEmails()"
          [readOnly]="note.shareDirection === 'shared_with_me'"
          [isDemoMode]="!store.isConnected()"
          [error]="store.syncError()"
          (addEmail)="store.shareNoteWithEmail(note, $event.email, $event.role)"
          (removeEmail)="store.revokeNoteShare(note, $event)"
          (close)="store.sharingNoteId.set(null)"
        />
      }

      @if (store.sharingCollection(); as col) {
        <sl-share-modal
          [title]="i18n.t().shareCollectionTitle"
          [hint]="col.shareDirection === 'shared_with_me' ? i18n.t().sharedBy(col.ownerName || 'Partner') : i18n.t().shareCollectionHint"
          [sharedWith]="col.sharedWith"
          [suggestedEmails]="store.suggestedShareEmails()"
          [readOnly]="col.shareDirection === 'shared_with_me'"
          [isDemoMode]="!store.isConnected()"
          [error]="store.syncError()"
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
  private readonly seo = inject(SeoService);

  @HostListener('window:keydown', ['$event'])
  onKeyDown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      if (this.store.sharingNoteId()) {
        event.preventDefault();
        this.store.sharingNoteId.set(null);
      } else if (this.store.sharingCollectionId()) {
        event.preventDefault();
        this.store.sharingCollectionId.set(null);
      }
    }
  }

  isHomeRoute(): boolean {
    const path = this.router.url.split(/[?#]/)[0];
    return path === '/' || path === '';
  }
}
