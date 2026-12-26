import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject, signal } from '@angular/core';
import { Meta, Title } from '@angular/platform-browser';
import { NavigationEnd, Router } from '@angular/router';
import { filter } from 'rxjs';
import { I18nService } from './i18n.service';

const ORIGIN = 'https://samlist.app';

/**
 * Keeps <title>, description, canonical and social tags in sync with the current route and language. What search engines
 * read before the app has started comes from scripts/pages/build-pages.mjs, with the same texts.
 */
@Injectable({ providedIn: 'root' })
export class SeoService {
  private readonly title = inject(Title);
  private readonly meta = inject(Meta);
  private readonly doc = inject(DOCUMENT);
  private readonly router = inject(Router);
  private readonly i18n = inject(I18nService);
  private readonly path = signal('/');

  constructor() {
    this.router.events.pipe(filter((e): e is NavigationEnd => e instanceof NavigationEnd)).subscribe((e) => {
      this.path.set(e.urlAfterRedirects.split(/[?#]/)[0] || '/');
    });
    effect(() => this.apply(this.path()));
  }

  private apply(path: string): void {
    const t = this.i18n.t();
    const link = this.doc.querySelector<HTMLLinkElement>('link[rel="canonical"]');
    if (/^\/[sc]\//.test(path)) {
      // Someone's shared list: nothing to describe or index
      this.meta.updateTag({ name: 'robots', content: 'noindex' });
      link?.remove();
      return;
    }
    const legal = path === '/privacy' ? t.privacyTitle : path === '/terms' ? t.termsTitle : null;
    const title = legal ? `${legal} | Samlist` : t.seoTitle;
    const description = path === '/privacy' ? t.landingFeatures[3].body : t.seoDescription;
    const url = `${ORIGIN}${legal ? path : '/'}`;

    this.title.setTitle(title);
    this.meta.updateTag({ name: 'description', content: description });
    this.meta.updateTag({ property: 'og:title', content: title });
    this.meta.updateTag({ property: 'og:description', content: description });
    this.meta.updateTag({ property: 'og:url', content: url });
    if (link) link.href = url;
  }
}
