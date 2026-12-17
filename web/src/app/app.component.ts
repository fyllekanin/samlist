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

              <select
                class="btn btn-icon topbar-btn"
                [value]="i18n.lang()"
                (change)="i18n.setLang($any($event.target).value)"
                title="Language"
                aria-label="Language"
                style="font-size: 0.78rem; font-weight: 700; width: auto; padding: 0 8px; appearance: none; -webkit-appearance: none; text-align: center;"
              >
                @for (opt of i18n.supportedLangs; track opt.code) {
                  <option [value]="opt.code">{{ opt.code === i18n.lang() ? opt.code.toUpperCase() : opt.label }}</option>
                }
              </select>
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
        @defer (on immediate) {
          <sl-share-modal
            [title]="note.title ? i18n.t().share + ' · ' + note.title : i18n.t().shareNoteTitle"
            [hint]="note.shareDirection === 'shared_with_me' ? i18n.t().sharedBy(note.ownerName || 'Partner') : null"
            [sharedWith]="note.sharedWith"
            [suggestedEmails]="store.noteShareSuggestions(note)"
            [readOnly]="note.shareDirection === 'shared_with_me'"
            [error]="store.syncError()"
            [universalShareEnabled]="note.shareLinkRole !== 'joined'"
            [shareLinkUrl]="store.links.getShareLinkUrlForNote(note.id)"
            [shareLinkBusy]="store.shareLinkBusy()"
            [listTitle]="note.title"
            [emailProvider]="store.isConnected() ? store.providerDisplayName() : null"
            (addEmail)="store.emailSharing.shareNoteWithEmail(note, $event.email, $event.role)"
            (removeEmail)="store.emailSharing.revokeNoteShare(note, $event)"
            (createShareLink)="store.links.createOrGetShareLink(note.id)"
            (resetShareLink)="store.links.resetShareLink(note.id)"
            (revokeShareLink)="store.links.revokeShareLink(note.id)"
            (close)="store.sharingNoteId.set(null)"
          />
        }
      }

      @if (store.sharingCollection(); as col) {
        @defer (on immediate) {
          <sl-share-modal
            [title]="i18n.t().shareCollectionTitle"
            [hint]="col.shareDirection === 'shared_with_me' ? i18n.t().sharedBy(col.ownerName || 'Partner') : i18n.t().shareCollectionHint"
            [sharedWith]="col.sharedWith"
            [suggestedEmails]="store.shareSuggestionsExcluding(col.sharedWith)"
            [emailProvider]="store.isConnected() ? store.providerDisplayName() : null"
            [readOnly]="col.shareDirection === 'shared_with_me'"
            [error]="store.syncError()"
            (addEmail)="store.emailSharing.shareCollectionWithEmail(col, $event.email, $event.role)"
            (removeEmail)="store.emailSharing.revokeCollectionShare(col, $event)"
            (close)="store.sharingCollectionId.set(null)"
          />
        }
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
    return path === '/' || path === '' || path.startsWith('/s/');
  }
}
