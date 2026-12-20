import { Component, inject, output } from '@angular/core';
import { AppUpdateService } from '../../services/app-update.service';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

/** Banners across the top: sync errors, app update ready, sync notices, import-from-Android prompt. */
@Component({
  selector: 'sl-global-banners',
  standalone: true,
  imports: [],
  templateUrl: './global-banners.component.html',
  styleUrl: './global-banners.component.css',
})
export class GlobalBannersComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly appUpdate = inject(AppUpdateService);

  readonly openCloud = output<void>();

  /** Saves anything still waiting in the debounce, then loads the new version. */
  async reloadForUpdate(): Promise<void> {
    await Promise.race([this.store.flushPendingNoteSave(), new Promise((r) => setTimeout(r, 3000))]);
    location.reload();
  }

  /** Hands the link to the Samlist app (a custom scheme, so not a plain link: Angular would mark it unsafe) */
  openInApp(appLink: string): void {
    window.location.href = appLink;
  }
}
