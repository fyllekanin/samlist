// Turns pasted text or an AI's answer into rows to choose from in "Add many".
// Keep identical to Android `data/markdown/AddManyParser.kt`; shared cases: web/scripts/add-many.parity.cases.json

export interface AddManyRow {
  text: string;
  /** Ticked to begin with. Headings and chat around a list are shown, but not ticked. */
  on: boolean;
}

const MARKER = /^(?:[-*+–—•▪◦●○·]\s+|[-–—](?=\p{L})|[•▪◦●○]|\d{1,3}[.)]\s+|\[[ xX✓✔]?\]\s*|[☐☑☒✓✔✅⬜]\ufe0f?\s*)/u;
const HEADING = /^#{1,6}\s+/;
const BOLD_LINE = /^(?:\*\*[^*]+\*\*|__[^_]+__):?$/;
const RULE = /^(?:[-*_=]\s*){3,}$/;

export function parseAddMany(raw: string, andWord: string): AddManyRow[] {
  const lines = raw
    .replace(/[\u00a0\u2007\u202f]/g, ' ')
    .replace(/[\u200b\u2060\ufeff]/g, '')
    .split(/\r\n|[\n\r\u0085\u2028\u2029]/)
    .map((l) => l.trim())
    .filter((l) => l && !l.startsWith('```') && !RULE.test(l));

  const found = lines
    .map((line) => {
      const heading = HEADING.test(line);
      let text = line.replace(HEADING, '');
      let marked = false;
      for (let i = 0; i < 2; i++) {
        // "- " alone has lost its trailing space above
        const next = /^[-*+–—]$/.test(text) ? '' : text.replace(MARKER, '').trim();
        if (next !== text) marked = true;
        text = next;
      }
      const bold = !marked && BOLD_LINE.test(text);
      text = withoutMarkdown(text);
      return { text, marked, title: heading || bold || text.endsWith(':') };
    })
    .filter((r) => r.text);

  if (found.length === 1 && !found[0].marked && !found[0].title) {
    return unique(splitSentence(found[0].text, andWord).map((text) => ({ text, on: true })));
  }
  const marked = found.filter((r) => r.marked).length;
  const isBulleted = marked >= 2 && marked * 2 >= found.filter((r) => !r.title).length;
  const rows = found.map((r) => ({ text: r.text, on: !r.title && (!isBulleted || r.marked) }));
  return unique(rows.some((r) => r.on) ? rows : rows.map((r) => ({ ...r, on: true })));
}

function withoutMarkdown(text: string): string {
  return text
    .replace(/\[([^\]]+)\]\([^)\s]+\)/g, '$1')
    .replace(/\*\*(.+?)\*\*/g, '$1')
    .replace(/__(.+?)__/g, '$1')
    .replace(/`(.+?)`/g, '$1')
    .replace(/(^|\s)\*(\S(?:[^*]*\S)?)\*(?=\s|$)/g, '$1$2')
    .trim();
}

/** "milk, eggs and bread" → three things. Without a comma it is one thing ("salt and pepper"). */
function splitSentence(text: string, andWord: string): string[] {
  const parts = text.split(/[,;]\s+/).map((p) => p.trim()).filter(Boolean);
  if (parts.length < 2) return [text];
  const and = andWord.toLowerCase();
  let last = parts.pop()!.replace(/\.$/, '');
  if (last.toLowerCase().startsWith(`${and} `)) last = last.slice(and.length + 1);
  const at = last.toLowerCase().indexOf(` ${and} `);
  const tail = at > 0 ? [last.slice(0, at), last.slice(at + and.length + 2)] : [last];
  return [...parts, ...tail].map((p) => p.trim()).filter(Boolean);
}

function unique(rows: AddManyRow[]): AddManyRow[] {
  const seen = new Set<string>();
  return rows.filter((r) => {
    const key = r.text.toLowerCase();
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}
