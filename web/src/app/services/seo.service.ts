import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject, signal } from '@angular/core';
import { Meta, Title } from '@angular/platform-browser';
import { NavigationEnd, Router } from '@angular/router';
import { filter } from 'rxjs';
import { I18nService } from './i18n.service';

const ORIGIN = 'https://samlist.app';

type SeoPage = 'home' | 'privacy' | 'terms';

const COPY: Record<'en' | 'sv', Record<SeoPage, { title: string; description: string }>> = {
  en: {
    home: {
      title: 'Samlist — Shared lists, groceries & notes in your Google Drive',
      description:
        'Samlist is a free, ad-free shared list app for Web and Android. Share checklists, grocery lists, notes and whole collections with family and friends — stored as plain Markdown files in your own Google Drive.',
    },
    privacy: {
      title: 'Privacy Policy — Samlist',
      description:
        'How Samlist handles your data: lists are stored in your own Google Drive using the limited drive.file scope. No ads, no tracking, no selling of data.',
    },
    terms: {
      title: 'Terms of Service — Samlist',
      description: 'The terms for using Samlist, the free shared list and notes app for Web and Android.',
    },
  },
  sv: {
    home: {
      title: 'Samlist — Delade listor, inköpslistor & anteckningar i din Google Drive',
      description:
        'Samlist är en gratis, reklamfri app för delade listor på webben och Android. Dela checklistor, inköpslistor, anteckningar och hela samlingar med familj och vänner — sparade som Markdown-filer i din egen Google Drive.',
    },
    privacy: {
      title: 'Integritetspolicy — Samlist',
      description:
        'Så hanterar Samlist din data: listorna sparas i din egen Google Drive med det begränsade drive.file-behörigheten. Ingen reklam, ingen spårning.',
    },
    terms: {
      title: 'Användarvillkor — Samlist',
      description: 'Villkoren för att använda Samlist, den gratis appen för delade listor och anteckningar.',
    },
  },
};

/** Keeps <title>, meta description, canonical and social tags in sync with the current route + language. */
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
    effect(() => this.apply(this.path(), this.i18n.lang() === 'sv' ? 'sv' : 'en'));
  }

  private apply(path: string, lang: 'en' | 'sv'): void {
    const page: SeoPage = path === '/privacy' ? 'privacy' : path === '/terms' ? 'terms' : 'home';
    const canonicalPath = page === 'home' ? '/' : `/${page}`;
    const url = `${ORIGIN}${canonicalPath}`;
    const { title, description } = COPY[lang][page];

    this.title.setTitle(title);
    this.meta.updateTag({ name: 'description', content: description });
    this.meta.updateTag({ property: 'og:title', content: title });
    this.meta.updateTag({ property: 'og:description', content: description });
    this.meta.updateTag({ property: 'og:url', content: url });
    this.meta.updateTag({ property: 'og:locale', content: lang === 'sv' ? 'sv_SE' : 'en_US' });
    this.meta.updateTag({ name: 'twitter:title', content: title });
    this.meta.updateTag({ name: 'twitter:description', content: description });

    let link = this.doc.querySelector<HTMLLinkElement>('link[rel="canonical"]');
    if (!link) {
      link = this.doc.createElement('link');
      link.rel = 'canonical';
      this.doc.head.appendChild(link);
    }
    link.href = url;
  }
}
