#!/usr/bin/env node
// Builds web/public/grocery/aisles.json: grocery words in Samlist's 10 languages -> supermarket aisle.
// Web (utils/grocery-aisles.util.ts) and Android (data/grocery/GroceryAisleClassifier.kt, which packages
// the same file as an asset) both classify items with it.
//
// Sources:
//   - Wikidata (CC0, public domain: no attribution or share-alike needed): every item under a few food / household
//     classes (fruit, cheese, bread, detergent, …) with its names in our languages, via https://query.wikidata.org.
//   - grocery-aisles.overrides.json next to this script: hand-written words that win over Wikidata.
//
// Usage: node scripts/build-grocery-aisles.mjs [--cache <dir>]
//   --cache keeps the Wikidata answers in <dir> and reuses them on the next run (saves ~1 min of queries).
// Re-run it after editing the overrides, then commit aisles.json.

import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const OUT = join(here, '..', 'public', 'grocery', 'aisles.json');
const OVERRIDES = join(here, 'grocery-aisles.overrides.json');
const SPARQL = 'https://query.wikidata.org/sparql';

export const AISLES = ['produce', 'bakery', 'dairy', 'meat_fish', 'pantry', 'frozen', 'drinks', 'hygiene_home'];
// Samlist's languages, as Wikidata spells them.
const LANGS = ['en', 'sv', 'nb', 'da', 'fi', 'de', 'es', 'fr', 'nl', 'it'];

// Wikidata class -> aisle, in priority order: an item under several classes gets the first one's aisle
// (frozen pizza -> frozen, not pantry; coffee -> pantry, not drinks).
const CLASSES = [
  ['Q751728', 'frozen'], // frozen food
  ['Q866153', 'frozen'], // frozen dessert
  ['Q13233', 'frozen'], // ice cream
  ['Q12372738', 'pantry'], // canned food
  ['Q1365891', 'pantry'], // pickled cucumber
  ['Q8486', 'pantry'], // coffee
  ['Q6097', 'pantry'], // tea
  ['Q185217', 'dairy'], // dairy product
  ['Q8495', 'dairy'], // milk
  ['Q10943', 'dairy'], // cheese
  ['Q13317', 'dairy'], // yogurt
  ['Q34172', 'dairy'], // butter
  ['Q13228', 'dairy'], // cream
  ['Q15260613', 'dairy'], // chicken egg
  ['Q10990', 'meat_fish'], // meat
  ['Q18087876', 'meat_fish'], // poultry meat
  ['Q131419', 'meat_fish'], // sausage
  ['Q170486', 'meat_fish'], // ham
  ['Q192935', 'meat_fish'], // seafood
  ['Q152', 'meat_fish'], // fish
  ['Q6501235', 'meat_fish'], // shellfish
  ['Q7802', 'bakery'], // bread
  ['Q23004', 'bakery'], // bread roll
  ['Q13377687', 'bakery'], // bun
  ['Q477248', 'bakery'], // pastry
  ['Q13276', 'bakery'], // cake
  ['Q147538', 'drinks'], // soft drink
  ['Q20932605', 'drinks'], // fruit juice
  ['Q178921', 'drinks'], // mineral water
  ['Q264554', 'drinks'], // carbonated water
  ['Q154', 'drinks'], // alcoholic beverage
  ['Q56139', 'drinks'], // liquor
  ['Q40050', 'drinks'], // drink
  ['Q13270', 'pantry'], // biscuit
  ['Q13266', 'pantry'], // cookie
  ['Q42527', 'pantry'], // spice
  ['Q2596997', 'pantry'], // condiment
  ['Q178359', 'pantry'], // sauce
  ['Q178', 'pantry'], // pasta
  ['Q192874', 'pantry'], // noodle
  ['Q5090', 'pantry'], // rice
  ['Q36465', 'pantry'], // flour
  ['Q145909', 'pantry'], // legume
  ['Q11009', 'pantry'], // nut
  ['Q5159627', 'pantry'], // confectionery
  ['Q185583', 'pantry'], // candy
  ['Q195', 'pantry'], // chocolate
  ['Q11002', 'pantry'], // sugar
  ['Q10987', 'pantry'], // honey
  ['Q768267', 'pantry'], // breakfast cereal
  ['Q74048276', 'pantry'], // fruit preserves
  ['Q1269', 'pantry'], // jam
  ['Q427457', 'pantry'], // cooking oil
  ['Q4739805', 'pantry'], // vegetable oil
  ['Q41354', 'pantry'], // vinegar
  ['Q1472481', 'pantry'], // spread
  ['Q29476', 'pantry'], // baking powder
  ['Q3314483', 'produce'], // fruit
  ['Q1364', 'produce'], // fruit (botanical: cherries, peaches, … hang here)
  ['Q13184', 'produce'], // berry
  ['Q11004', 'produce'], // vegetable
  ['Q20134', 'produce'], // leaf vegetable
  ['Q20136', 'produce'], // root vegetable
  ['Q10998', 'produce'], // potato
  ['Q654236', 'produce'], // edible mushroom
  ['Q207123', 'produce'], // herb
  ['Q334637', 'hygiene_home'], // detergent
  ['Q910284', 'hygiene_home'], // laundry detergent
  ['Q1517816', 'hygiene_home'], // dishwashing liquid
  ['Q34396', 'hygiene_home'], // soap
  ['Q35855', 'hygiene_home'], // toothpaste
  ['Q180204', 'hygiene_home'], // shampoo
  ['Q309035', 'hygiene_home'], // deodorant
  ['Q5840', 'hygiene_home'], // toilet paper
  ['Q1151042', 'hygiene_home'], // paper towel
  ['Q187359', 'hygiene_home'], // diaper
  ['Q235693', 'hygiene_home'], // sanitary napkin
  ['Q3246832', 'hygiene_home'], // personal care product
  ['Q131207', 'hygiene_home'], // cosmetics
];

// Words too generic (or too ambiguous across languages) to say anything about an aisle.
const STOP_TERMS = new Set([
  'food', 'foods', 'product', 'products', 'mix', 'mixes', 'other', 'others', 'various', 'divers', 'sonstige',
  'snack', 'snacks', 'dessert', 'desserts', 'meal', 'meals', 'ready meal', 'ready meals', 'dish', 'dishes',
  'organic', 'bio', 'light', 'natural', 'nature', 'classic', 'original', 'fresh', 'frais', 'frisch',
  'plain', 'premium', 'extra', 'mini', 'maxi', 'big', 'small', 'gift', 'gifts', 'set', 'sets', 'kit', 'kits',
  // short words that are also everyday words in another of our languages
  'and', 'bar', 'bra', 'far', 'sen', 'son', 'sky', 'mil', 'vet', 'fat', 'fet', 'bay', 'cut', 'bib', 'bot', 'lot',
  'var', 'fyn', 'apa', 'ain', 'ahr', 'vix', 'lbv', 'vdn', 'sar', 'sem', 'is', 'gud', 'gur', 'urd', 'emu', 'ray',
  'kir', 'wei', 'aeg', 'tun', 'man', 'den', 'det', 'die', 'der', 'le', 'la', 'el', 'il', 'un', 'une', 'og', 'och',
  // flour on Wikidata, but the tail of everyday compounds: "musmatta", "dörrmatta", "platta"
  'atta',
]);

/** Same normalisation as the classifiers (`normalizeGroceryText`): lowercase, NFC, punctuation -> space. */
export function normalizeTerm(text) {
  return text
    .normalize('NFC')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

/** Wikidata names need more care than hand-written ones: its aliases include abbreviations and other scripts. */
function usableWikidataName(name, term) {
  if (term.length < 4) return false; // short words come from the overrides ("ost", "ris", "öl")
  if (!/^[\p{Script=Latin} ]+$/u.test(term)) return false; // our 10 languages are all Latin script
  if (name === name.toUpperCase()) return false; // "ACV", "EDT"
  if (term.split(' ').length > 2) return false; // long names are specific products nobody types
  return usableTerm(term);
}

function usableTerm(term) {
  if (term.length < 2 || term.length > 40) return false;
  if (/\d/.test(term)) return false;
  if (term.split(' ').length > 4) return false;
  return !STOP_TERMS.has(term);
}

/** Every subclass (any depth) of a Wikidata class with its names (label + aliases) in our languages. */
async function namesUnder(qid, cacheDir) {
  const cacheFile = cacheDir && join(cacheDir, `${qid}.json`);
  if (cacheFile && existsSync(cacheFile)) return JSON.parse(readFileSync(cacheFile, 'utf8'));
  const langs = LANGS.map((l) => `"${l}"`).join(',');
  const query = `SELECT ?item ?name WHERE {
    ?item wdt:P279* wd:${qid} .
    ?item rdfs:label|skos:altLabel ?name .
    FILTER(LANG(?name) IN (${langs}))
  }`;
  for (let attempt = 1; ; attempt++) {
    const res = await fetch(`${SPARQL}?query=${encodeURIComponent(query)}`, {
      headers: { Accept: 'application/sparql-results+json', 'User-Agent': 'samlist-build-grocery-aisles/1.0' },
    });
    if (res.ok) {
      const json = await res.json();
      const rows = json.results.bindings.map((b) => [b.item.value.replace(/^.*\//, ''), b.name.value]);
      if (cacheFile) writeFileSync(cacheFile, JSON.stringify(rows));
      return rows;
    }
    if (attempt >= 4 || (res.status !== 429 && res.status < 500)) throw new Error(`Wikidata ${qid}: HTTP ${res.status}`);
    await new Promise((r) => setTimeout(r, 5000 * attempt));
  }
}

/** term -> aisle from Wikidata: each item gets the aisle of the first class in CLASSES it falls under. */
async function termsFromWikidata(cacheDir) {
  if (cacheDir) mkdirSync(cacheDir, { recursive: true });
  const itemAisle = new Map();
  const itemNames = new Map();
  for (const [qid, aisle] of CLASSES) {
    for (const [item, name] of await namesUnder(qid, cacheDir)) {
      if (!itemAisle.has(item)) itemAisle.set(item, aisle);
      if (itemAisle.get(item) !== aisle) continue;
      const names = itemNames.get(item) ?? new Set();
      names.add(name);
      itemNames.set(item, names);
    }
  }
  const votes = new Map(); // term -> Map(aisle -> count)
  for (const [item, names] of itemNames) {
    const aisle = itemAisle.get(item);
    for (const name of names) {
      const term = normalizeTerm(name);
      if (!usableWikidataName(name, term)) continue;
      const v = votes.get(term) ?? new Map();
      v.set(aisle, (v.get(aisle) ?? 0) + 1);
      votes.set(term, v);
    }
  }
  const out = new Map();
  for (const [term, v] of votes) {
    // Majority; ties go to the aisle listed first in AISLES
    const best = [...v.entries()].sort((a, b) => b[1] - a[1] || AISLES.indexOf(a[0]) - AISLES.indexOf(b[0]))[0];
    out.set(term, best[0]);
  }
  return { terms: out, items: itemNames.size };
}

/** The Web classifier (src/app/utils/grocery-aisles.util.ts), bundled with esbuild so pruning uses the real thing. */
async function loadClassifier() {
  const { build } = await import('esbuild');
  const result = await build({
    entryPoints: [join(here, '..', 'src', 'app', 'utils', 'grocery-aisles.util.ts')],
    bundle: true,
    format: 'esm',
    platform: 'node',
    write: false,
  });
  const url = 'data:text/javascript;base64,' + Buffer.from(result.outputFiles[0].text).toString('base64');
  return import(url);
}

async function main() {
  const cacheIdx = process.argv.indexOf('--cache');
  const cacheDir = cacheIdx > 0 ? process.argv[cacheIdx + 1] : null;
  const overrides = JSON.parse(readFileSync(OVERRIDES, 'utf8'));
  const { classifyWithIndex } = await loadClassifier();

  // Hand-written words first, then Wikidata's.
  const terms = new Map();
  const fixed = new Set(); // hand-written: never pruned
  const counts = {};
  for (const [aisle, words] of Object.entries(overrides.terms)) {
    if (!AISLES.includes(aisle)) throw new Error(`overrides: unknown aisle "${aisle}"`);
    for (const w of words) {
      terms.set(normalizeTerm(w), aisle);
      fixed.add(normalizeTerm(w));
    }
  }
  counts.overrides = terms.size;
  const wikidata = await termsFromWikidata(cacheDir);
  let added = 0;
  for (const [term, aisle] of wikidata.terms) {
    if (terms.has(term)) continue;
    terms.set(term, aisle);
    added++;
  }
  counts.wikidata = `${added} words from ${wikidata.items} items`;

  const contains = [];
  for (const [aisle, words] of Object.entries(overrides.contains)) {
    if (!AISLES.includes(aisle)) throw new Error(`overrides: unknown aisle "${aisle}"`);
    contains.push([aisle, [...new Set(words.map(normalizeTerm))]]);
  }

  // Drop every word the classifier already gets right without it ("fresh strawberries" -> "strawberries",
  // "jordgubbssylt" -> "sylt"). A word is only ever classified through shorter words (its parts, endings and
  // stems), so going shortest first checks each word against the final set of shorter ones.
  const index = { contains, terms };
  const total = terms.size;
  const candidates = [...terms.keys()]
    .filter((t) => !fixed.has(t))
    .sort((a, b) => a.length - b.length || (a < b ? -1 : 1));
  for (const term of candidates) {
    const aisle = terms.get(term);
    terms.delete(term);
    if (classifyWithIndex(index, term) !== aisle) terms.set(term, aisle);
  }
  counts.pruned = total - terms.size;

  const byAisle = Object.fromEntries(AISLES.map((a) => [a, []]));
  for (const [term, aisle] of terms) byAisle[aisle].push(term);
  for (const a of AISLES) byAisle[a].sort();

  const out = {
    version: 1,
    source: 'Wikidata (CC0, https://www.wikidata.org) + web/scripts/grocery-aisles.overrides.json',
    contains,
    terms: byAisle,
  };
  mkdirSync(dirname(OUT), { recursive: true });
  const json = JSON.stringify(out);
  writeFileSync(OUT, json + '\n');
  console.log(`wrote ${OUT}: ${terms.size} terms, ${(json.length / 1024).toFixed(0)} KiB`);
  for (const [k, v] of Object.entries(counts)) console.log(`  ${k}: ${v}`);
  for (const a of AISLES) console.log(`  ${a}: ${byAisle[a].length}`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
