import { Injectable, effect, signal } from '@angular/core';

export type ThemeMode = 'system' | 'light' | 'dark';

const STORAGE_THEME = 'samlist_theme_v1';

@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly mode = signal<ThemeMode>(this.loadInitial());

  constructor() {
    effect(() => {
      const m = this.mode();
      localStorage.setItem(STORAGE_THEME, m);
      if (typeof document !== 'undefined') {
        if (m === 'system') {
          document.documentElement.removeAttribute('data-theme');
        } else {
          document.documentElement.setAttribute('data-theme', m);
        }
      }
    });
  }

  cycle(): void {
    this.mode.update((m) => (m === 'system' ? 'light' : m === 'light' ? 'dark' : 'system'));
  }

  icon(): string {
    const m = this.mode();
    return m === 'light' ? '☀' : m === 'dark' ? '🌙' : '◐';
  }

  private loadInitial(): ThemeMode {
    const saved = localStorage.getItem(STORAGE_THEME);
    if (saved === 'system' || saved === 'light' || saved === 'dark') return saved;
    return 'system';
  }
}
