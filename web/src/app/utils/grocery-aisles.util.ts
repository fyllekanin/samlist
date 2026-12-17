import { GroceryAisle } from '../models/samlist.models';

/**
 * Supermarket aisle classifier over the generated word list `public/grocery/aisles.json`
 * (built by `scripts/build-grocery-aisles.mjs` from Wikidata + hand-written overrides).
 *
 * MUST stay behaviour-identical to Android `data/grocery/GroceryAisleClassifier.kt`
 * (shared cases: `scripts/grocery-aisles.parity.cases.json`).
 *
 * Matching, on the normalized item name:
 * 1. `contains` patterns anywhere in the name (aisle order as listed in the file).
 * 2. If the name reads "X de/d'/with/med … Y", X is tried first (the head of the phrase), then the whole name.
 * 3. Longest exact phrase of up to 4 words; for equal length the rightmost wins ("orange juice" -> juice).
 * 4. Per word, right to left: the word minus an inflection ending ("tomater" -> "tomat"), else the longest
 *    known word it ends with ("korvbröd" -> "bröd").
 */

export interface GroceryAisleData {
  contains: Array<[string, string[]]>;
  terms: Record<string, string[]>;
}

export interface GroceryAisleIndex {
  contains: Array<[GroceryAisle, string[]]>;
  terms: Map<string, GroceryAisle>;
}

const MAX_PHRASE_WORDS = 4;
const MIN_SUFFIX_LENGTH = 3;
const MIN_COMPOUND_PREFIX = 2;
const MIN_STEM_LENGTH = 4;
/** Plural / inflection endings in our languages, longest first ("tomater" -> "tomat", "pommes" -> "pomme"). */
const ENDINGS = ['ene', 'ien', 'es', 'en', 'er', 'ar', 'or', 'na', 'ne', 'et', 'e', 's', 'n', 'r', 't', 'a', 'ä', 'i'];
const HEAD_SEPARATORS = new Set([
  'de', 'd', 'di', 'du', 'des', 'del', 'della', 'dello', 'delle', 'dei', 'degli',
  'with', 'med', 'mit', 'met', 'avec', 'con', 'au', 'aux', 'alla', 'al',
]);

export function normalizeGroceryText(text: string): string {
  return text
    .normalize('NFC')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

export function buildGroceryAisleIndex(data: GroceryAisleData): GroceryAisleIndex {
  const terms = new Map<string, GroceryAisle>();
  for (const [aisle, words] of Object.entries(data.terms)) {
    for (const w of words) terms.set(w, aisle as GroceryAisle);
  }
  return {
    contains: data.contains.map(([aisle, patterns]) => [aisle as GroceryAisle, patterns]),
    terms,
  };
}

/** The aisle for an item name, or null when nothing matched. */
export function classifyWithIndex(index: GroceryAisleIndex, itemName: string): GroceryAisle | null {
  const name = normalizeGroceryText(itemName);
  if (!name) return null;
  for (const [aisle, patterns] of index.contains) {
    for (const p of patterns) {
      if (name.includes(p)) return aisle;
    }
  }
  const words = name.split(' ');
  const sep = words.findIndex((w, i) => i > 0 && HEAD_SEPARATORS.has(w));
  if (sep > 0) {
    const head = matchWords(index.terms, words.slice(0, sep));
    if (head) return head;
  }
  return matchWords(index.terms, words);
}

function matchWords(terms: Map<string, GroceryAisle>, words: string[]): GroceryAisle | null {
  for (let n = Math.min(MAX_PHRASE_WORDS, words.length); n >= 1; n--) {
    for (let start = words.length - n; start >= 0; start--) {
      const hit = terms.get(words.slice(start, start + n).join(' '));
      if (hit) return hit;
    }
  }
  for (let i = words.length - 1; i >= 0; i--) {
    const hit = matchWord(terms, words[i]);
    if (hit) return hit;
  }
  return null;
}

function matchWord(terms: Map<string, GroceryAisle>, word: string): GroceryAisle | null {
  // The word minus an inflection ending: "tomater" -> "tomat", "äpplen" -> "äpple"
  for (const ending of ENDINGS) {
    if (word.length - ending.length >= MIN_STEM_LENGTH && word.endsWith(ending)) {
      const hit = terms.get(word.slice(0, word.length - ending.length));
      if (hit) return hit;
    }
  }
  // A compound ending in a known word (the last part names the thing): "korvbröd" -> "bröd"
  for (let i = MIN_COMPOUND_PREFIX; word.length - i >= MIN_SUFFIX_LENGTH; i++) {
    const hit = terms.get(word.slice(i));
    if (hit) return hit;
  }
  return null;
}
