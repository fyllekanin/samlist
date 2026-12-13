import { Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { I18nService } from '../../services/i18n.service';

@Component({
  selector: 'sl-share-modal',
  standalone: true,
  imports: [FormsModule],
  template: `
    <div class="modal-backdrop" (click)="close.emit()">
      <div class="modal-panel card-color-default" style="max-width: 460px;" (click)="$event.stopPropagation()">
        <div class="modal-header">
          <strong style="flex: 1;">{{ title() }}</strong>
          <button type="button" class="btn btn-icon" (click)="close.emit()">✕</button>
        </div>
        <div class="modal-body">
          @if (hint()) {
            <p class="muted" style="margin: 0;">{{ hint() }}</p>
          }
          <form (ngSubmit)="submit()" style="display: flex; gap: 8px;">
            <input
              type="email"
              class="input-field"
              name="email"
              [ngModel]="email()"
              (ngModelChange)="email.set($event)"
              [placeholder]="i18n.t().emailPlaceholder"
            />
            <button
              type="submit"
              class="btn btn-primary"
              [disabled]="!email().includes('@')"
            >
              {{ i18n.t().share }}
            </button>
          </form>

          @if (sharedWith().length === 0) {
            <span class="muted">{{ i18n.t().onlyYou }}</span>
          } @else {
            <div style="display: flex; flex-direction: column; gap: 6px;">
              @for (addr of sharedWith(); track addr) {
                <div style="display: flex; align-items: center; justify-content: space-between;">
                  <span>{{ addr }}</span>
                  <button type="button" class="btn btn-icon" (click)="removeEmail.emit(addr)">✕</button>
                </div>
              }
            </div>
            <button type="button" class="btn" style="margin-top: 6px;" (click)="copyInvite()">
              🔗 {{ copied() ? i18n.t().inviteLinkCopied : i18n.t().copyInviteLink }}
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

  readonly addEmail = output<string>();
  readonly removeEmail = output<string>();
  readonly close = output<void>();

  readonly email = signal('');
  readonly copied = signal(false);

  submit(): void {
    const clean = this.email().trim().toLowerCase();
    if (!clean.includes('@')) return;
    this.addEmail.emit(clean);
    this.email.set('');
  }

  copyInvite(): void {
    const url = 'https://samlist.app/?import=1';
    void navigator.clipboard?.writeText(url);
    this.copied.set(true);
    setTimeout(() => this.copied.set(false), 2500);
  }
}
