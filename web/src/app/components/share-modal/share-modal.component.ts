import { Component, inject, input, output, signal } from '@angular/core';
import { I18nService } from '../../services/i18n.service';

@Component({
  selector: 'sl-share-modal',
  standalone: true,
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
          @if ((universalShareEnabled() && !readOnly()) || (linkCopyOnly() && shareLinkUrl())) {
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
                {{ linkDescription() || i18n.t().shareLinkDesc }}
              </p>
              @if (shareLinkUrl(); as url) {
                <input
                  type="text"
                  class="input-field"
                  data-testid="share-link-url"
                  readonly
                  [value]="url"
                  (focus)="$any($event.target).select()"
                  (copy)="passedOn.emit()"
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
                  @if (allowReset()) {
                    <button type="button" class="btn" data-testid="share-link-reset" [disabled]="shareLinkBusy()" (click)="confirmResetLink()">
                      {{ i18n.t().resetLink }}
                    </button>
                  }
                  @if (!linkCopyOnly()) {
                    <button type="button" class="btn" style="color: #dc2626;" data-testid="share-link-revoke" [disabled]="shareLinkBusy()" (click)="confirmRevokeLink()">
                      {{ i18n.t().stopSharing }}
                    </button>
                  }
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
          @if (leaveLabel(); as leaveText) {
            <button type="button" class="btn" style="color: #dc2626; align-self: flex-start;" data-testid="share-leave" (click)="leave.emit()">
              {{ leaveText }}
            </button>
          }
          @if (sharedWith().length === 0) {
            @if (!shareLinkUrl() && !leaveLabel()) {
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
            @if (!readOnly() && universalShareEnabled()) {
              <!-- Shared by email earlier: that doesn't reach everyone's app, so offer the link for the same people -->
              <div data-testid="share-migrate" style="padding: 10px 12px; border-radius: 12px; background: rgba(124, 58, 237, 0.08); display: flex; flex-direction: column; gap: 8px;">
                <span style="font-size: 0.8rem;">{{ i18n.t().shareMigrateNote }}</span>
                @if (shareLinkUrl(); as url) {
                  <button type="button" class="btn btn-primary" data-testid="share-migrate-send" (click)="canNativeShare ? sendLink(url) : copyUniversalLink(url)">
                    {{ canNativeShare ? i18n.t().sendLink : (universalCopied() ? i18n.t().linkCopied : i18n.t().copyLink) }}
                  </button>
                } @else {
                  <button type="button" class="btn btn-primary" data-testid="share-migrate-create" [disabled]="shareLinkBusy()" (click)="createShareLink.emit()">
                    {{ i18n.t().shareMigrateAction }}
                  </button>
                }
              </div>
            }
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
  readonly readOnly = input(false);
  readonly error = input<string | null>(null);
  readonly universalShareEnabled = input(false);
  readonly shareLinkUrl = input<string | null>(null);
  readonly shareLinkBusy = input(false);
  /** Title of the list being shared, used by the system share sheet. */
  readonly listTitle = input<string>('');
  /** Collections: their own link description, stop-sharing question, no "new link", and a leave button for guests */
  readonly linkDescription = input<string | null>(null);
  readonly stopSharingConfirm = input<string | null>(null);
  readonly allowReset = input(true);
  readonly leaveLabel = input<string | null>(null);
  /** Show the link to copy and pass on, without stopping it (a member who joined by link) */
  readonly linkCopyOnly = input(false);
  readonly leave = output<void>();

  readonly removeEmail = output<string>();
  readonly createShareLink = output<void>();
  readonly resetShareLink = output<void>();
  readonly revokeShareLink = output<void>();
  readonly close = output<void>();
  /** The link was copied or sent */
  readonly passedOn = output<void>();

  readonly universalCopied = signal(false);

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
    const msg = this.stopSharingConfirm() || this.i18n.t().confirmStopSharingLink;
    if (window.confirm(msg)) {
      this.revokeShareLink.emit();
    }
  }

  readonly canNativeShare = typeof navigator !== 'undefined' && typeof navigator.share === 'function';

  async sendLink(url: string): Promise<void> {
    try {
      await navigator.share({ title: this.listTitle() || undefined, url });
      this.passedOn.emit();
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
      this.passedOn.emit();
      this.universalCopied.set(true);
      setTimeout(() => this.universalCopied.set(false), 2500);
    }
  }

}
