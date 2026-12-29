// Titles as Dropbox file and folder names. Must stay identical to Android `CloudFileNames.kt`
// (shared cases: scripts/cloud-file-names.parity.cases.json).

/** Not allowed in file names (Dropbox, or Windows once synced) → a full-width lookalike, turned back when reading */
const LOOKALIKES: Record<string, string> = {
  '/': '／',
  '\\': '＼',
  ':': '：',
  '*': '＊',
  '?': '？',
  '"': '＂',
  '<': '＜',
  '>': '＞',
  '|': '｜',
};
const ORIGINALS = Object.fromEntries(Object.entries(LOOKALIKES).map(([k, v]) => [v, k]));

/** File systems stop at 255 bytes; leaves room for " (12).md" */
const MAX_BYTES = 240;

export function titleToFileName(title: string): string {
  const encoder = new TextEncoder();
  let out = '';
  let bytes = 0;
  // By character, not UTF-16 unit: never cuts an emoji in half
  for (const c of title.trim().replace(/[/\\:*?"<>|]/g, (x) => LOOKALIKES[x])) {
    bytes += encoder.encode(c).length;
    if (bytes > MAX_BYTES) break;
    out += c;
  }
  return out || 'Untitled';
}

export function fileNameToTitle(name: string): string {
  return name.replace(/[／＼：＊？＂＜＞｜]/g, (x) => ORIGINALS[x]);
}

/** The title of a list from its file's name. A list without one is saved as "Untitled Note": that is no title. */
export function noteFileToTitle(name: string): string {
  const title = name.replace(/\.md$/i, '').trim();
  return /^Untitled Note( \(\d+\))?$/i.test(title) ? '' : title;
}
