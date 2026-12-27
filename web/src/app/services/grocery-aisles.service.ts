import { Injectable, signal } from '@angular/core';
import { GROCERY_AISLES, GroceryAisle } from '../models/samlist.models';
import { normalizeGroceryName, parseExistingGroceryItem } from '../utils/grocery.util';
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
 *
 * The user can move an item to another aisle; that choice is remembered per item name (`normalizeGroceryName`, the
 * same key as Android's `GroceryHistoryEntity`) on this device and wins over the word list, in every grocery list.
 */
@Injectable({ providedIn: 'root' })
export class GroceryAislesService {
  private readonly index = signal<GroceryAisleIndex | null>(null);
  private loading: Promise<void> | null = null;
  /** Item key -> aisle the user picked. */
  readonly customAisles = signal<Record<string, GroceryAisle>>(readCustomAisles());

  constructor() {
    // Picked in another tab
    window.addEventListener('storage', (e) => e.key === CUSTOM_AISLES_KEY && this.customAisles.set(readCustomAisles()));
  }

  classify(itemText: string): GroceryAisle {
    const custom = this.customAisleFor(itemText);
    if (custom) return custom;
    return this.autoAisle(itemText);
  }

  /** The aisle the user picked for this item, or null when it is sorted automatically. */
  customAisleFor(itemText: string): GroceryAisle | null {
    return this.customAisles()[normalizeGroceryName(itemText)] ?? null;
  }

  /** Remembers `aisle` for this item (null: back to automatic). */
  setCustomAisle(itemText: string, aisle: GroceryAisle | null): void {
    const key = normalizeGroceryName(itemText);
    if (!key) return;
    const next = { ...this.customAisles() };
    if (aisle) next[key] = aisle;
    else delete next[key];
    this.customAisles.set(next);
    try {
      localStorage.setItem(CUSTOM_AISLES_KEY, JSON.stringify(next));
    } catch {
      // storage full or blocked: the choice still applies until reload
    }
  }

  /** Where the word list puts this item, ignoring the user's choice. */
  autoAisle(itemText: string): GroceryAisle {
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

const CUSTOM_AISLES_KEY = 'samlist_grocery_custom_aisles_v1';

function readCustomAisles(): Record<string, GroceryAisle> {
  try {
    const raw = JSON.parse(localStorage.getItem(CUSTOM_AISLES_KEY) ?? '{}');
    const out: Record<string, GroceryAisle> = {};
    if (raw && typeof raw === 'object') {
      for (const [key, aisle] of Object.entries(raw)) {
        if (GROCERY_AISLES.includes(aisle as GroceryAisle)) out[key] = aisle as GroceryAisle;
      }
    }
    return out;
  } catch {
    return {};
  }
}
