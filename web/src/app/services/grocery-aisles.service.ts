import { Injectable, signal } from '@angular/core';
import { GroceryAisle } from '../models/samlist.models';
import { parseExistingGroceryItem } from '../utils/grocery.util';
import {
  GroceryAisleData,
  GroceryAisleIndex,
  buildGroceryAisleIndex,
  classifyWithIndex,
} from '../utils/grocery-aisles.util';

/**
 * Sorts grocery items into supermarket aisles. The word list (`/grocery/aisles.json`, ~100 KB gzipped) is
 * fetched the first time an item is classified; until then everything is 'other', and views that read
 * `classify()` re-render once it arrives (it is a signal read).
 */
@Injectable({ providedIn: 'root' })
export class GroceryAislesService {
  private readonly index = signal<GroceryAisleIndex | null>(null);
  private loading: Promise<void> | null = null;

  classify(itemText: string): GroceryAisle {
    const index = this.index();
    if (!index) {
      void this.ensureLoaded();
      return 'other';
    }
    return classifyWithIndex(index, parseExistingGroceryItem(itemText).name) ?? 'other';
  }

  ensureLoaded(): Promise<void> {
    this.loading ??= fetch('/grocery/aisles.json')
      .then((res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        return res.json() as Promise<GroceryAisleData>;
      })
      .then((data) => this.index.set(buildGroceryAisleIndex(data)))
      .catch((err) => {
        console.warn('Grocery aisles unavailable', err);
        this.loading = null; // retried on the next classify()
      });
    return this.loading;
  }
}
