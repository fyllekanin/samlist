import { GroceryAisle } from '../models/samlist.models';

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

export function parseQuickGroceryInput(input: string): GroceryItemDetails {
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
      quantity: unit ? `${lead[1]} ${unit}` : `${lead[1]} st`,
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

const PRIORITY_RULES: [string, GroceryAisle][] = [
  ['fryst', 'frozen'],
  ['frozen', 'frozen'],
  ['ice cream', 'frozen'],
  ['pommes', 'frozen'],
  ['krossade tomater', 'pantry'],
  ['tomatpuré', 'pantry'],
  ['kokosmjölk', 'pantry'],
  ['olivolja', 'pantry'],
  ['korvbröd', 'bakery'],
  ['hamburgerbröd', 'bakery'],
  ['knäckebröd', 'bakery'],
  ['toalettpapper', 'hygiene_home'],
  ['hushållspapper', 'hygiene_home'],
  ['diskmedel', 'hygiene_home'],
  ['tvättmedel', 'hygiene_home'],
  ['tandkräm', 'hygiene_home'],
  ['havremjölk', 'dairy'],
  ['oat milk', 'dairy'],
  ['crème fraiche', 'dairy'],
  ['creme fraiche', 'dairy'],
];

const KEYWORD_RULES: [string, GroceryAisle][] = [
  ['äpple', 'produce'], ['apple', 'produce'], ['banan', 'produce'], ['tomat', 'produce'],
  ['gurka', 'produce'], ['paprika', 'produce'], ['sallad', 'produce'], ['spenat', 'produce'],
  ['potatis', 'produce'], ['morot', 'produce'], ['lök', 'produce'], ['vitlök', 'produce'],
  ['avokado', 'produce'], ['avocado', 'produce'], ['citron', 'produce'], ['broccoli', 'produce'],
  ['bröd', 'bakery'], ['bread', 'bakery'], ['surdeg', 'bakery'], ['fralla', 'bakery'],
  ['tortilla', 'bakery'], ['bulle', 'bakery'],
  ['mjölk', 'dairy'], ['milk', 'dairy'], ['yoghurt', 'dairy'], ['smör', 'dairy'],
  ['butter', 'dairy'], ['bregott', 'dairy'], ['grädde', 'dairy'], ['ägg', 'dairy'],
  ['egg', 'dairy'], ['ost', 'dairy'], ['cheese', 'dairy'], ['kvarg', 'dairy'], ['juice', 'dairy'],
  ['köttfärs', 'meat_fish'], ['nötfärs', 'meat_fish'], ['kyckling', 'meat_fish'], ['chicken', 'meat_fish'],
  ['bacon', 'meat_fish'], ['korv', 'meat_fish'], ['skinka', 'meat_fish'], ['lax', 'meat_fish'],
  ['salmon', 'meat_fish'], ['fisk', 'meat_fish'], ['räkor', 'meat_fish'], ['beef', 'meat_fish'],
  ['pasta', 'pantry'], ['ris', 'pantry'], ['rice', 'pantry'], ['mjöl', 'pantry'],
  ['socker', 'pantry'], ['havregryn', 'pantry'], ['kaffe', 'pantry'], ['coffee', 'pantry'],
  ['te', 'pantry'], ['tea', 'pantry'], ['olja', 'pantry'], ['ketchup', 'pantry'],
  ['bönor', 'pantry'], ['chips', 'pantry'], ['choklad', 'pantry'], ['salt', 'pantry'],
  ['glass', 'frozen'], ['pizza', 'frozen'], ['ärtor', 'frozen'],
  ['läsk', 'drinks'], ['cola', 'drinks'], ['bubbelvatten', 'drinks'], ['vatten', 'drinks'],
  ['öl', 'drinks'], ['beer', 'drinks'], ['vin', 'drinks'], ['wine', 'drinks'],
  ['tvål', 'hygiene_home'], ['soap', 'hygiene_home'], ['schampo', 'hygiene_home'],
  ['shampoo', 'hygiene_home'], ['deo', 'hygiene_home'], ['soppås', 'hygiene_home'],
];

export function classifyGroceryAisle(itemText: string): GroceryAisle {
  const name = parseExistingGroceryItem(itemText).name.trim().toLowerCase();
  if (!name) return 'other';
  for (const [pat, aisle] of PRIORITY_RULES) {
    if (name.includes(pat)) return aisle;
  }
  const tokens = name.split(/[\s,./()\-—]+/).filter(Boolean);
  for (const [kw, aisle] of KEYWORD_RULES) {
    if (kw.length <= 3) {
      if (tokens.includes(kw)) return aisle;
    } else if (name.includes(kw)) {
      return aisle;
    }
  }
  return 'other';
}
