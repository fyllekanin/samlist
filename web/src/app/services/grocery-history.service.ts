import { Injectable, signal } from '@angular/core';
import {
  GroceryHistory,
  GroceryHistoryItem,
  GroceryPreferences,
  readGroceryHistory,
  recordAdded,
  recordChecked,
  withPreferences,
} from '../utils/grocery-history.util';
import { normalizeGroceryName } from '../utils/grocery.util';

const KEY = 'samlist_grocery_history_v1';

/** What this browser has seen bought, like Android's `grocery_history` table. Stays on this device. */
@Injectable({ providedIn: 'root' })
export class GroceryHistoryService {
  readonly history = signal<GroceryHistory>(readGroceryHistory(localStorage.getItem(KEY)));

  constructor() {
    window.addEventListener('storage', (e) => e.key === KEY && this.history.set(readGroceryHistory(e.newValue)));
  }

  of(text: string): GroceryHistoryItem | undefined {
    return this.history()[normalizeGroceryName(text)];
  }

  added(texts: string[]): void {
    const now = Date.now();
    this.save(texts.reduce((h, text) => recordAdded(h, text, now), this.latest()));
  }

  checked(text: string): void {
    this.save(recordChecked(this.latest(), text, Date.now()));
  }

  setPreferences(text: string, prefs: GroceryPreferences): void {
    this.save(withPreferences(this.latest(), text, prefs, Date.now()));
  }

  /** Another tab may have written a moment ago */
  private latest(): GroceryHistory {
    const stored = localStorage.getItem(KEY);
    return stored ? readGroceryHistory(stored) : this.history();
  }

  private save(next: GroceryHistory): void {
    this.history.set(next);
    try {
      localStorage.setItem(KEY, JSON.stringify(next));
    } catch {
      // storage full or blocked: only suggestions are lost
    }
  }
}
