import { Component, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { I18nService } from '../../services/i18n.service';

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

@Component({
  selector: 'sl-share-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    <div class="modal-backdrop" (click)="close.emit()">
      <div
        class="modal-panel card-color-default"
        role="dialog"
        aria-modal="true"
        [attr.aria-label]="title()"
        style="max-width: 480px;"
        (click)="$event.stopPropagation()"
      >
        <div class="modal-header modal-header-nowrap">
          <strong style="flex: 1;">{{ title() }}</strong>
          <button type="button" class="btn btn-icon" [title]="i18n.t().close" [attr.aria-label]="i18n.t().close" (click)="close.emit()">✕</button>
        </div>
        <div class="modal-body">
          @if (error()) {
            <div class="nx-banner nx-banner-danger" style="padding: 8px 12px; font-size: 0.84rem; border-radius: 10px;">
              <span>{{ error() }}</span>
            </div>
          }
          @if (universalShareEnabled() && !readOnly()) {
            <div data-testid="share-link-section" style="padding: 12px; border-radius: 12px; border: 1px solid var(--border); background: var(--surface-alt, rgba(128,128,128,0.06)); display: flex; flex-direction: column; gap: 8px;">
              <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px;">
                <strong style="font-size: 0.9rem;">
                  🔗 {{ i18n.t().shareLinkTitle }}
                </strong>
                @if (shareLinkUrl()) {
                  <span class="pill" style="font-size: 0.72rem; padding: 2px 8px; background: rgba(34, 197, 94, 0.16); color: #16a34a;">
                    {{ i18n.t().shareLinkActive }}
                  </span>
                }
              </div>
              <p class="muted" style="margin: 0; font-size: 0.8rem;">
                {{ i18n.t().shareLinkDesc }}
              </p>
              @if (shareLinkUrl(); as url) {
                <input
                  type="text"
                  class="input-field"
                  data-testid="share-link-url"
                  readonly
                  [value]="url"
                  (focus)="$any($event.target).select()"
                  style="font-size: 0.78rem; font-family: monospace;"
                />
                <div style="display: flex; gap: 6px; flex-wrap: wrap;">
                  <button type="button" class="btn btn-primary" style="flex: 1;" data-testid="share-link-copy" [disabled]="shareLinkBusy()" (click)="copyUniversalLink(url)">
                    {{ universalCopied()
                      ? (i18n.t().linkCopied)
                      : (i18n.t().copyLink) }}
                  </button>
                  @if (canNativeShare) {
                    <button type="button" class="btn" data-testid="share-link-send" [disabled]="shareLinkBusy()" (click)="sendLink(url)">
                      {{ i18n.t().sendLink }}
                    </button>
                  }
                  <button type="button" class="btn" data-testid="share-link-reset" [disabled]="shareLinkBusy()" (click)="confirmResetLink()">
                    {{ i18n.t().resetLink }}
                  </button>
                  <button type="button" class="btn" style="color: #dc2626;" data-testid="share-link-revoke" [disabled]="shareLinkBusy()" (click)="confirmRevokeLink()">
                    {{ i18n.t().stopSharing }}
                  </button>
                </div>
              } @else {
                <button type="button" class="btn btn-primary" data-testid="share-link-create" [disabled]="shareLinkBusy()" (click)="createShareLink.emit()">
                  {{ shareLinkBusy()
                    ? (i18n.t().creatingLink)
                    : (i18n.t().createShareLink) }}
                </button>
              }
            </div>
          }
          @if (hint()) {
            <p class="muted" style="margin: 0;">{{ hint() }}</p>
          }
          @if (!readOnly()) {
            @if (universalShareEnabled()) {
              <strong style="font-size: 0.9rem; margin-top: 4px;">✉ {{ i18n.t().inviteByEmailTitle }}</strong>
            }
            <p class="muted" style="margin: 0; font-size: 0.8rem;" data-testid="share-email-provider-note">
              {{ emailProvider() ? i18n.t().inviteByEmailProviderNote(emailProvider()!) : i18n.t().inviteByEmailNotConnected }}
            </p>
            <div style="display: flex; gap: 6px;">
              <button
                type="button"
                class="btn"
                [class.btn-primary]="role() === 'writer'"
                style="padding: 5px 10px; font-size: 0.82rem;"
                (click)="role.set('writer')"
              >
                ✎ {{ i18n.t().shareRoleEditor }}
              </button>
              <button
                type="button"
                class="btn"
                [class.btn-primary]="role() === 'reader'"
                style="padding: 5px 10px; font-size: 0.82rem;"
                (click)="role.set('reader')"
              >
                👁 {{ i18n.t().shareRoleViewer }}
              </button>
            </div>
            <form (ngSubmit)="submit()" style="display: flex; gap: 8px;">
              <input
                type="email"
                class="input-field"
                name="email"
                data-testid="share-email-input"
                [ngModel]="email()"
                (ngModelChange)="email.set($event)"
                [placeholder]="i18n.t().emailPlaceholder"
              />
              <button
                type="submit"
                class="btn btn-primary"
                [disabled]="!isEmailValid()"
              >
                {{ i18n.t().share }}
              </button>
            </form>

            @if (filteredSuggestions().length > 0) {
              <div style="display: flex; flex-direction: column; gap: 6px;">
                <span class="muted" style="font-size: 0.78rem;">{{ i18n.t().shareRecentRecipients }}</span>
                <div class="chip-row">
                  @for (addr of filteredSuggestions(); track addr) {
                    <button
                      type="button"
                      class="btn"
                      style="padding: 4px 10px; font-size: 0.82rem; border-radius: 999px;"
                      (click)="quickShare(addr)"
                    >
                      + {{ addr }}
                    </button>
                  }
                </div>
              </div>
            }
          }

          @if (sharedWith().length === 0) {
            @if (!shareLinkUrl()) {
              <span class="muted">{{ i18n.t().onlyYou }}</span>
            }
          } @else {
            <div style="display: flex; flex-direction: column; gap: 6px;">
              @for (addr of sharedWith(); track addr) {
                <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px;">
                  <span style="overflow: hidden; text-overflow: ellipsis;">{{ addr }}</span>
                  @if (!readOnly()) {
                    <button type="button" class="btn btn-icon" [title]="i18n.t().delete" [attr.aria-label]="i18n.t().delete + ' ' + addr" (click)="confirmRemove(addr)">✕</button>
                  }
                </div>
              }
            </div>
            <button type="button" class="btn" style="margin-top: 6px;" (click)="copyInvite()">
              🔗 {{ copied() ? i18n.t().inviteLinkCopied : (copyFailed() ? (i18n.t().couldNotCopyLink) : i18n.t().copyInviteLink) }}
            </button>
          }
        </div>
      </div>
    </div>
  `,
})
export class ShareModalComponent {
  readonly i18n = inject(I18nService);
  readonly title = input.required<string>();
  readonly hint = input<string | null>(null);
  readonly sharedWith = input.required<string[]>();
  readonly suggestedEmails = input<string[]>([]);
  readonly readOnly = input(false);
  readonly error = input<string | null>(null);
  readonly universalShareEnabled = input(false);
  readonly shareLinkUrl = input<string | null>(null);
  readonly shareLinkBusy = input(false);
  /** Display name of the connected cloud (email invites use its native sharing), or null when not connected. */
  readonly emailProvider = input<string | null>(null);
  /** Title of the list being shared, used by the system share sheet. */
  readonly listTitle = input<string>('');

  readonly addEmail = output<{ email: string; role: 'writer' | 'reader' }>();
  readonly removeEmail = output<string>();
  readonly createShareLink = output<void>();
  readonly resetShareLink = output<void>();
  readonly revokeShareLink = output<void>();
  readonly close = output<void>();

  readonly email = signal('');
  readonly role = signal<'writer' | 'reader'>('writer');
  readonly copied = signal(false);
  readonly universalCopied = signal(false);
  readonly copyFailed = signal(false);

  readonly isEmailValid = computed(() => EMAIL_REGEX.test(this.email().trim()));

  readonly filteredSuggestions = computed(() => {
    const existing = new Set(this.sharedWith().map((e) => e.trim().toLowerCase()));
    const q = this.email().trim().toLowerCase();
    return this.suggestedEmails()
      .filter((addr) => !existing.has(addr.toLowerCase()) && (!q || addr.toLowerCase().includes(q)))
      .slice(0, 8);
  });

  submit(): void {
    const clean = this.email().trim().toLowerCase();
    if (!EMAIL_REGEX.test(clean)) return;
    this.addEmail.emit({ email: clean, role: this.role() });
    this.email.set('');
  }

  quickShare(addr: string): void {
    const clean = addr.trim().toLowerCase();
    if (!EMAIL_REGEX.test(clean)) return;
    this.addEmail.emit({ email: clean, role: this.role() });
    this.email.set('');
  }

  confirmRemove(addr: string): void {
    const msg = this.i18n.t().confirmRemoveAccess(addr);
    if (window.confirm(msg)) {
      this.removeEmail.emit(addr);
    }
  }

  confirmResetLink(): void {
    const msg = this.i18n.t().confirmResetLink;
    if (window.confirm(msg)) {
      this.resetShareLink.emit();
    }
  }

  confirmRevokeLink(): void {
    const msg = this.i18n.t().confirmStopSharingLink;
    if (window.confirm(msg)) {
      this.revokeShareLink.emit();
    }
  }

  readonly canNativeShare = typeof navigator !== 'undefined' && typeof navigator.share === 'function';

  async sendLink(url: string): Promise<void> {
    try {
      await navigator.share({ title: this.listTitle() || undefined, url });
    } catch {
      // Dismissed by the user, or not allowed here: nothing to do.
    }
  }

  async copyUniversalLink(url: string): Promise<void> {
    let ok = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(url);
        ok = true;
      }
    } catch {
      ok = false;
    }
    if (!ok && typeof document !== 'undefined') {
      try {
        const ta = document.createElement('textarea');
        ta.value = url;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        ok = document.execCommand('copy');
        ta.remove();
      } catch {
        ok = false;
      }
    }
    if (ok) {
      this.universalCopied.set(true);
      setTimeout(() => this.universalCopied.set(false), 2500);
    }
  }

  async copyInvite(): Promise<void> {
    const origin = typeof window !== 'undefined' && window.location?.origin
      ? window.location.origin
      : 'https://samlist.app';
    const url = `${origin}/?import=1`;
    let ok = false;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(url);
        ok = true;
      }
    } catch {
      ok = false;
    }
    if (!ok && typeof document !== 'undefined') {
      try {
        const ta = document.createElement('textarea');
        ta.value = url;
        ta.style.position = 'fixed';
        ta.style.opacity = '0';
        document.body.appendChild(ta);
        ta.select();
        ok = document.execCommand('copy');
        ta.remove();
      } catch {
        ok = false;
      }
    }
    if (ok) {
      this.copyFailed.set(false);
      this.copied.set(true);
      setTimeout(() => this.copied.set(false), 2500);
    } else {
      this.copyFailed.set(true);
      setTimeout(() => this.copyFailed.set(false), 3000);
    }
  }
}
