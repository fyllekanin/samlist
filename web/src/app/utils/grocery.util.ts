import { cleanAmount, findAmount } from './amount.util';

export interface GroceryItemDetails {
  name: string;
  quantity?: string;
  note?: string;
}

const STRUCTURED_REGEX = /^\s*(.+?)(?:\s+[—–-]\s+([^()]+?))?(?:\s*\(([^)]+)\))?\s*$/;
/** As the app writes it: goes by the last long dash, so names with a hyphen stay whole */
const WRITTEN_REGEX = /^\s*(.+)\s+—\s+([^()—]+?)(?:\s*\(([^)]+)\))?\s*$/;
/** In an ordinary checklist only a number counts as an amount: "Call mum — tomorrow" is just text */
const PLAIN_LIST_REGEX = /^\s*(.+)\s+—\s+(\d[^\s()—]*(?:\s+[^\s()—]+){0,2})(?:\s*\(([^)]+)\))?\s*$/;
function capFirst(text: string): string {
  return text ? text.charAt(0).toUpperCase() + text.slice(1) : text;
}

export function formatGroceryItem(name: string, quantity?: string, note?: string): string {
  const n = name.trim();
  const q = quantity?.trim();
  const c = note?.trim();
  let out = n;
  if (q) out += ` — ${q}`;
  if (c) out += ` (${c})`;
  return out;
}

export function parseExistingGroceryItem(raw: string): GroceryItemDetails {
  const trimmed = raw.trim();
  if (!trimmed) return { name: '' };
  const m = WRITTEN_REGEX.exec(trimmed) ?? STRUCTURED_REGEX.exec(trimmed);
  if (!m) return { name: trimmed };
  return {
    name: m[1].trim() || trimmed,
    quantity: m[2]?.trim() || undefined,
    note: m[3]?.trim() || undefined,
  };
}

/**
 * Key for what the user chose for an item (its aisle): the name without quantity or note, lowercased, with single
 * spaces, so "Mjölk — 2 liter (Arla)" and "mjölk" share one choice. Same as Android `GroceryItemFormatter.normalizeName`
 * (cases in `scripts/grocery-names.parity.cases.json`). Whitespace is Java's `\s` (ASCII only) to match it.
 */
export function normalizeGroceryName(text: string): string {
  return parseExistingGroceryItem(text).name.trim().toLowerCase().replace(/[ \t\n\x0B\f\r]+/g, ' ');
}

/** Name, amount and note of an item in an ordinary checklist */
export function parsePlainItem(text: string): GroceryItemDetails {
  const m = PLAIN_LIST_REGEX.exec(text);
  return m ? { name: m[1].trim(), quantity: m[2], note: m[3]?.trim() || undefined } : { name: text };
}

/** The item with another amount (empty = none); name and note stay */
export function withAmount(text: string, amount: string, isGrocery: boolean): string {
  const now = isGrocery ? parseExistingGroceryItem(text) : parsePlainItem(text);
  return formatGroceryItem(now.name, cleanAmount(amount), now.note);
}

/** The item with this amount and comment (empty = none) */
export function withDetails(text: string, amount: string, note: string): string {
  return formatGroceryItem(parseExistingGroceryItem(text).name, cleanAmount(amount), cleanNote(note));
}

/** It is written between ( ), on one line */
export function cleanNote(note: string): string {
  return note.replace(/[()\s]+/g, ' ').trim();
}

export function parseQuickGroceryInput(input: string, lang: string): GroceryItemDetails {
  const trimmed = input.trim();
  if (!trimmed) return { name: '' };
  if (trimmed.includes('—') || trimmed.includes('–') || trimmed.includes('(')) {
    return parseExistingGroceryItem(trimmed);
  }
  const found = findAmount(trimmed, lang);
  return found ? { name: capFirst(found.name.trim()), quantity: found.amount } : { name: capFirst(trimmed) };
}
