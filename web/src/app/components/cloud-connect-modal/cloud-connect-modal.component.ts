import { Component, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

/** "Connect cloud" chooser: Google Drive / Dropbox, the connected account, and joining a list by share link. */
@Component({
  selector: 'sl-cloud-connect-modal',
  standalone: true,
  imports: [FormsModule],
  templateUrl: './cloud-connect-modal.component.html',
})
export class CloudConnectModalComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);

  readonly close = output<void>();
  /** The page clears its own selection state before disconnecting, so it handles this. */
  readonly disconnect = output<void>();

  readonly joinLinkInput = signal('');

  async onJoinSharedLink(): Promise<void> {
    const raw = this.joinLinkInput().trim();
    if (!raw) return;
    const ok = await this.store.links.joinShareLinkFromUrl(raw);
    if (ok) {
      this.joinLinkInput.set('');
      this.close.emit();
    }
  }
}
