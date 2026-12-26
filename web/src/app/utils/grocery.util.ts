export interface GroceryItemDetails {
  name: string;
  quantity?: string;
  note?: string;
}

const STRUCTURED_REGEX = /^\s*(.+?)(?:\s+[—–-]\s+([^()]+?))?(?:\s*\(([^)]+)\))?\s*$/;
const UNIT_PATTERN =
  'st|styck|stycken|paket|pkt|förp|g|gram|hg|kg|kilo|ml|cl|dl|l|liter|burk|burkar|flaska|flaskor|påse|påsar|pack|pcs|lb|oz';
const LEADING_QTY = new RegExp(`^\\s*(\\d+(?:[.,]\\d+)?)\\s*(${UNIT_PATTERN})?\\s+(.+)$`, 'i');
const TRAILING_QTY = new RegExp(`^\\s*(.+?)\\s+(\\d+(?:[.,]\\d+)?)\\s*(${UNIT_PATTERN})\\s*$`, 'i');

function normalizeUnit(raw: string): string {
  switch (raw.trim().toLowerCase()) {
    case '':
      return '';
    case 'l':
    case 'liter':
      return 'liter';
    case 'pkt':
    case 'paket':
      return 'paket';
    case 'g':
    case 'gram':
      return 'g';
    case 'kg':
    case 'kilo':
      return 'kg';
    case 'st':
    case 'styck':
    case 'stycken':
      return 'st';
    default:
      return raw.trim().toLowerCase();
  }
}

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
  const m = STRUCTURED_REGEX.exec(trimmed);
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

/** What a bare count is written with ("3 äpplen" → "3 st"); most languages just use the number. Same as Android. */
function countUnit(lang: string): string {
  return lang === 'sv' ? ' st' : lang === 'da' || lang === 'nb' ? ' stk' : '';
}

export function parseQuickGroceryInput(input: string, lang: string): GroceryItemDetails {
  const trimmed = input.trim();
  if (!trimmed) return { name: '' };
  if (trimmed.includes('—') || trimmed.includes('–') || trimmed.includes('(')) {
    return parseExistingGroceryItem(trimmed);
  }
  const lead = LEADING_QTY.exec(trimmed);
  if (lead) {
    const unit = normalizeUnit(lead[2] ?? '');
    return {
      name: capFirst(lead[3].trim()),
      quantity: unit ? `${lead[1]} ${unit}` : `${lead[1]}${countUnit(lang)}`,
    };
  }
  const trail = TRAILING_QTY.exec(trimmed);
  if (trail) {
    const unit = normalizeUnit(trail[3]);
    return {
      name: capFirst(trail[1].trim()),
      quantity: `${trail[2]} ${unit}`,
    };
  }
  return { name: capFirst(trimmed) };
}
