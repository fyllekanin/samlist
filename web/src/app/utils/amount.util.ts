// Amounts of list items ("2 liter", "3 burkar"). Same as Android `data/grocery/Amounts.kt`: cases in
// `scripts/amounts.parity.cases.json`.

/** The units offered as buttons: for one, and for several */
const CHOICES: Record<string, [string, string][]> = {
  sv: [['st', 'st'], ['kg', 'kg'], ['g', 'g'], ['liter', 'liter'], ['dl', 'dl'], ['paket', 'paket'], ['burk', 'burkar'], ['flaska', 'flaskor'], ['påse', 'påsar']],
  en: [['kg', 'kg'], ['g', 'g'], ['liter', 'liters'], ['pack', 'packs'], ['can', 'cans'], ['bottle', 'bottles'], ['bag', 'bags'], ['lb', 'lb'], ['oz', 'oz']],
  da: [['stk', 'stk'], ['kg', 'kg'], ['g', 'g'], ['liter', 'liter'], ['dl', 'dl'], ['pakke', 'pakker'], ['dåse', 'dåser'], ['flaske', 'flasker'], ['pose', 'poser']],
  nb: [['stk', 'stk'], ['kg', 'kg'], ['g', 'g'], ['liter', 'liter'], ['dl', 'dl'], ['pakke', 'pakker'], ['boks', 'bokser'], ['flaske', 'flasker'], ['pose', 'poser']],
  de: [['Stück', 'Stück'], ['kg', 'kg'], ['g', 'g'], ['Liter', 'Liter'], ['Packung', 'Packungen'], ['Dose', 'Dosen'], ['Flasche', 'Flaschen'], ['Beutel', 'Beutel'], ['Glas', 'Gläser']],
  es: [['kg', 'kg'], ['g', 'g'], ['l', 'l'], ['paquete', 'paquetes'], ['lata', 'latas'], ['botella', 'botellas'], ['bolsa', 'bolsas'], ['bote', 'botes']],
  fi: [['kpl', 'kpl'], ['kg', 'kg'], ['g', 'g'], ['l', 'l'], ['paketti', 'pakettia'], ['tölkki', 'tölkkiä'], ['pullo', 'pulloa'], ['pussi', 'pussia'], ['purkki', 'purkkia']],
  fr: [['kg', 'kg'], ['g', 'g'], ['l', 'l'], ['paquet', 'paquets'], ['boîte', 'boîtes'], ['bouteille', 'bouteilles'], ['sachet', 'sachets'], ['pot', 'pots']],
  it: [['kg', 'kg'], ['g', 'g'], ['l', 'l'], ['confezione', 'confezioni'], ['lattina', 'lattine'], ['bottiglia', 'bottiglie'], ['sacchetto', 'sacchetti'], ['vasetto', 'vasetti']],
  nl: [['stuk', 'stuks'], ['kg', 'kg'], ['g', 'g'], ['liter', 'liter'], ['pak', 'pakken'], ['blik', 'blikken'], ['fles', 'flessen'], ['zak', 'zakken'], ['pot', 'potten']],
};

/** Other ways to write a unit, and what they become */
const SAME_AS: Record<string, string> = {
  styck: 'st', stycken: 'st', pkt: 'paket', gram: 'g', gr: 'g', grams: 'g', gramm: 'g', gramme: 'g', grammes: 'g', gramos: 'g', grammi: 'g', grammaa: 'g',
  kilo: 'kg', kilos: 'kg', kiloa: 'kg', chilo: 'kg', hekto: 'hg',
};

/** Understood when typed, but not offered */
const ALSO =
  'förp förpackning förpackningar ask askar pk hg ml cl dl pc pcs lbs pound pounds ounce ounces tin tins jar jars box boxes carton cartons ' +
  'pack packs litre litres litro litros litri litraa päckchen becher kiste kisten caja cajas tarro tarros boite boites brique briques ' +
  'pacco pacchi scatola scatole pakje pakjes rasia rasiaa';

/** Things to buy in another language ("pak choi", "pot noodles"), so only a unit in their own */
const OWN_LANGUAGE_ONLY = new Set(['pak', 'pakken', 'pot', 'pots', 'potten', 'bote', 'botes', 'glas']);

const KNOWN = new Set([
  ...ALSO.split(' '),
  ...Object.values(CHOICES).flat(2).map((w) => w.toLowerCase()).filter((w) => !OWN_LANGUAGE_ONLY.has(w)),
]);

const NUMBER = String.raw`\d+(?:[.,]\d+)?`;
const LEADING = new RegExp(`^(${NUMBER})(\\s*)(.+)$`);
const FIRST_WORD = /^(\S+)\s+(.+)$/;
const TRAILING = new RegExp(`^(.+?)\\s+(${NUMBER})\\s*(\\S+)$`);
const TRAILING_TIMES = /^(.+?)\s+[x×]\s*(\d+)$/i;
const TIMES = /^[x×]$/i;
/** "2 bottles of water", "2 bouteilles d'eau" */
const JOINING = /^(?:(?:of|de|di|du)\s+|d['’]\s*)(?=\S)/i;
const AMOUNT = new RegExp(`^(${NUMBER})(?:\\s*([^\\s\\d.,/-].*))?$`);
const SMALL = new Set(['g', 'ml']);

const language = (lang: string): string => (lang === 'no' ? 'nb' : lang);

export function unitChoices(lang: string): [string, string][] {
  return CHOICES[language(lang)] ?? CHOICES['en'];
}

/** What a bare count is written with ("3 äpplen" → "3 st"); most languages just use the number. */
export function countUnit(lang: string): string {
  return lang === 'sv' ? ' st' : ['da', 'nb', 'no'].includes(lang) ? ' stk' : '';
}

/** The unit as we write it, or null when the word isn't one */
function unitOf(word: string, lang: string): string | null {
  const typed = word.toLowerCase().replace(/\.$/, '');
  const w = SAME_AS[typed] ?? typed;
  if (w === 'l' || w === 'liter') return unitChoices(lang).flat().find((u) => ['l', 'liter'].includes(u.toLowerCase())) ?? 'liter';
  return unitChoices(lang).flat().find((u) => u.toLowerCase() === w) ?? (KNOWN.has(w) ? w : null);
}

/** Finds an amount typed before or after the name: "2 liter mjölk", "nötfärs 800g", "2x milk", "milk x2" */
export function findAmount(text: string, lang: string): { name: string; amount: string } | null {
  const count = (n: string) => n + countUnit(lang);
  const lead = LEADING.exec(text);
  if (lead) {
    const [, number, space, rest] = lead;
    const words = FIRST_WORD.exec(rest);
    if (words && TIMES.test(words[1])) return { name: words[2], amount: count(number) };
    const unit = words && !/^pac?k cho[iy]/i.test(rest) ? unitOf(words[1], lang) : null;
    if (words && unit) return { name: words[2].replace(JOINING, ''), amount: `${number} ${unit}` };
    return space ? { name: rest, amount: count(number) } : null;
  }
  const times = TRAILING_TIMES.exec(text);
  if (times) return { name: times[1], amount: count(times[2]) };
  const trail = TRAILING.exec(text);
  if (!trail) return null;
  if (TIMES.test(trail[3])) return { name: trail[1], amount: count(trail[2]) };
  const unit = unitOf(trail[3], lang);
  return unit ? { name: trail[1], amount: `${trail[2]} ${unit}` } : null;
}

/** An amount as typed in its own field, without what would break "name — amount (note)" */
export function cleanAmount(text: string): string {
  const plain = text.replace(/[()—\r\n]/g, ' ').replace(/\s+/g, ' ').trim();
  const m = AMOUNT.exec(plain);
  return m?.[2] ? `${m[1]} ${m[2]}` : plain;
}

function read(amount: string): { n: number; comma: boolean; unit: string } | null {
  const m = AMOUNT.exec(cleanAmount(amount));
  return m && { n: Number(m[1].replace(',', '.')), comma: m[1].includes(','), unit: m[2] ?? '' };
}

/** "1 burk", "2 burkar": the unit follows the number when it is one we know both forms of */
function write(n: number, unit: string, comma: boolean, lang: string): string {
  const forms = unitChoices(lang).find((u) => u.includes(unit));
  const number = String(Math.round(n * 100) / 100);
  return `${comma ? number.replace('.', ',') : number} ${forms ? forms[n > 1 ? 1 : 0] : unit}`.trim();
}

/** One more or one less; grams and millilitres in bigger steps. Empty = no amount. */
export function stepAmount(amount: string, up: boolean, lang: string): string {
  if (!cleanAmount(amount)) return up ? `1${countUnit(lang)}` : '';
  const now = read(amount);
  if (!now) return amount;
  const { n } = now;
  let next = up ? n + 1 : n - 1;
  if (SMALL.has(now.unit)) {
    if (up) next = n < 50 ? 50 : n < 100 ? 100 : Math.floor(n / 100) * 100 + 100;
    else next = n > 100 ? Math.ceil(n / 100) * 100 - 100 : n > 50 ? 50 : 0;
  }
  return next > 0 ? write(next, now.unit, now.comma, lang) : '';
}

export function hasUnit(amount: string, choice: [string, string]): boolean {
  const unit = read(amount)?.unit;
  return unit !== undefined && choice.includes(unit);
}

/** Chooses a unit, or takes it away again when it was chosen already */
export function withUnit(amount: string, choice: [string, string], lang: string): string {
  const now = read(amount) ?? { n: 1, comma: false, unit: '' };
  if (choice.includes(now.unit)) return write(now.n, '', now.comma, lang);
  let { n } = now;
  if (SMALL.has(choice[0]) && !SMALL.has(now.unit) && n < 10) n = 100; // nobody buys 1 g
  if (!SMALL.has(choice[0]) && SMALL.has(now.unit)) n = 1;
  return write(n, choice[0], now.comma, lang);
}
