import { formatGroceryItem, normalizeGroceryName, parseExistingGroceryItem } from './grocery.util';

const DAY = 24 * 60 * 60_000;
const MAX_REMEMBERED = 600;

/** What was bought before, for "Running low?" and the favorites above a grocery list */
export interface GroceryHistoryItem {
  name: string;
  amount?: string;
  note?: string;
  /** Times put on a list */
  count: number;
  addedAt: number;
  checkedAt?: number;
  favorite?: boolean;
  /** Buy again every so many days */
  everyDays?: number;
}

/** By `normalizeGroceryName` */
export type GroceryHistory = Record<string, GroceryHistoryItem>;

export interface GroceryPreferences {
  favorite: boolean;
  everyDays: number | null;
}

export function recordAdded(history: GroceryHistory, text: string, now: number): GroceryHistory {
  return change(history, text, now, (old, said) => ({
    ...old,
    name: said.name,
    amount: said.quantity ?? old.amount,
    note: said.note ?? old.note,
    count: old.count + 1,
    addedAt: now,
  }));
}

export function recordChecked(history: GroceryHistory, text: string, now: number): GroceryHistory {
  return change(history, text, now, (old, said) => ({ ...old, name: said.name, count: Math.max(1, old.count), checkedAt: now }));
}

/** Set in the item's details, along with its amount and comment */
export function withPreferences(history: GroceryHistory, text: string, prefs: GroceryPreferences, now: number): GroceryHistory {
  return change(history, text, now, (old, said) => ({
    ...old,
    name: said.name,
    amount: said.quantity,
    note: said.note,
    count: Math.max(1, old.count),
    favorite: prefs.favorite,
    everyDays: prefs.everyDays ?? undefined,
  }));
}

function change(
  history: GroceryHistory,
  text: string,
  now: number,
  to: (old: GroceryHistoryItem, said: { name: string; quantity?: string; note?: string }) => GroceryHistoryItem
): GroceryHistory {
  const key = normalizeGroceryName(text);
  if (!key) return history;
  const said = parseExistingGroceryItem(text);
  const next = { ...history, [key]: to(history[key] ?? { name: said.name, amount: said.quantity, note: said.note, count: 0, addedAt: now }, said) };
  const keys = Object.keys(next);
  if (keys.length > MAX_REMEMBERED) {
    const used = (i: GroceryHistoryItem) => (i.favorite || i.everyDays ? Infinity : Math.max(i.addedAt, i.checkedAt ?? 0));
    const oldest = keys.filter((k) => k !== key).reduce((a, b) => (used(next[b]) < used(next[a]) ? b : a));
    delete next[oldest];
  }
  return next;
}

/**
 * What to offer above a grocery list: what is due (bought every so often, or bought often and a week ago) and the
 * favorites, without what is on the list. Same as Android `GrocerySuggestions` (cases in
 * `scripts/grocery-suggestions.parity.cases.json`).
 */
export function grocerySuggestions(
  history: GroceryHistory,
  onList: string[],
  now: number
): { due: GroceryHistoryItem[]; favorites: GroceryHistoryItem[] } {
  const there = new Set(onList.map(normalizeGroceryName));
  const rest = Object.entries(history)
    .filter(([key]) => !there.has(key))
    .map(([, item]) => item)
    .sort((a, b) => Number(b.favorite ?? false) - Number(a.favorite ?? false) || b.count - a.count || b.addedAt - a.addedAt);
  const due = rest.filter((i) => isDue(i, now)).slice(0, 6);
  return { due, favorites: rest.filter((i) => i.favorite && !due.includes(i)).slice(0, 8) };
}

function isDue(item: GroceryHistoryItem, now: number): boolean {
  if (item.everyDays) {
    const last = item.checkedAt ?? item.addedAt;
    return last > 0 && now - last >= item.everyDays * DAY;
  }
  return item.checkedAt !== undefined && item.count >= 3 && now - item.checkedAt >= 7 * DAY;
}

export function historyItemText(item: GroceryHistoryItem): string {
  return formatGroceryItem(item.name, item.amount, item.note);
}

export function readGroceryHistory(raw: string | null): GroceryHistory {
  try {
    const out: GroceryHistory = {};
    for (const [key, i] of Object.entries(JSON.parse(raw ?? '{}') as Record<string, GroceryHistoryItem>)) {
      if (i && typeof i.name === 'string' && typeof i.count === 'number' && typeof i.addedAt === 'number') out[key] = i;
    }
    return out;
  } catch {
    return {};
  }
}
