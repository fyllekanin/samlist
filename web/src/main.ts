import { inject, isDevMode, provideAppInitializer, provideZonelessChangeDetection } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { provideServiceWorker } from '@angular/service-worker';
import { AppComponent } from './app/app.component';
import { APP_ROUTES } from './app/app.routes';
import { I18nService } from './app/services/i18n.service';

bootstrapApplication(AppComponent, {
  providers: [
    // No zone.js: every bit of state the templates show is a signal, which tells Angular what to redraw
    provideZonelessChangeDetection(),
    provideRouter(APP_ROUTES),
    provideAppInitializer(() => inject(I18nService).ready()),
    // Offline app shell (production builds; see ngsw-config.json and services/app-update.service.ts)
    provideServiceWorker('ngsw-worker.js', {
      enabled: !isDevMode(),
      registrationStrategy: 'registerWhenStable:30000',
    }),
  ],
}).catch((err) => console.error(err));
