import { Injectable, inject, signal } from '@angular/core';
import { SwUpdate } from '@angular/service-worker';

/**
 * Service worker updates (production builds only; `ngsw-config.json`). The worker keeps the app shell cached so
 * samlist.app opens offline; a new deploy is downloaded in the background and `updateReady` turns on, so the UI can
 * offer a reload instead of switching versions under the user's fingers.
 */
@Injectable({ providedIn: 'root' })
export class AppUpdateService {
  private readonly swUpdate = inject(SwUpdate);
  readonly updateReady = signal(false);

  constructor() {
    if (!this.swUpdate.isEnabled) return;
    this.swUpdate.versionUpdates.subscribe((event) => {
      if (event.type === 'VERSION_READY') this.updateReady.set(true);
    });
    // The cached version is broken (files evicted, deploy mismatch): only a reload gets a working app back
    this.swUpdate.unrecoverable.subscribe(() => this.updateReady.set(true));
    const check = () => {
      if (navigator.onLine) void this.swUpdate.checkForUpdate().catch(() => undefined);
    };
    setInterval(check, 60 * 60 * 1000);
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden) check();
    });
  }
}
