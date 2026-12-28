import {
  ListItem,
  NOTE_CATEGORIES,
  NOTE_COLORS,
  Note,
  NoteCategory,
  NoteColor,
  NoteType,
  ParsedNoteContent,
} from '../models/samlist.models';
import { groupName, groupText } from './groups.util';

const HEADER_REGEX = /^\s*<!--\s*samlist:(.+?)\s*-->\s*$/;
const ATTR_REGEX = /([a-zA-Z_-]+)=([a-zA-Z0-9_-]+)/g;
const CHECKLIST_REGEX = /^\s*(?:[-*+•]\s*)?\[([ xX✓✔]?)]\s*(.*)$/s;
const BULLET_REGEX = /^\s*[-*+•]\s+(.*)$/s;
/** Also the invisible ones some apps put in copied text: an item is always one line */
const LINE_BREAKS = /\r\n|[\n\r\u0085\u2028\u2029]/g;

export function makeId(): string {
  return typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

/** What the person wrote, without the hidden settings line: a search for "list" must not find `type=checklist` */
export function withoutHeader(rawMarkdown: string): string {
  return rawMarkdown.replace(/^\s*<!--\s*samlist:.*?-->\s*$/gm, '');
}

export function serializeMarkdown(
  type: NoteType,
  opts: {
    plainText?: string;
    items?: ListItem[];
    color?: NoteColor;
    category?: NoteCategory;
    isArchived?: boolean;
    isPinned?: boolean;
  } = {}
): string {
  const color = opts.color ?? 'default';
  const category = opts.category ?? 'none';
  const attrs = [`type=${type}`];
  if (color !== 'default') attrs.push(`color=${color}`);
  if (category !== 'none') attrs.push(`category=${category}`);
  if (opts.isArchived) attrs.push('archived=true');
  if (opts.isPinned) attrs.push('pinned=true');
  const header = `<!-- samlist:${attrs.join(' ')} -->`;

  let body = '';
  if (type === 'text') {
    body = (opts.plainText ?? '').replace(/\r\n/g, '\n').trimEnd();
  } else if (type === 'bullet') {
    body = (opts.items ?? [])
      .filter((i) => i.text.trim().length > 0)
      .map((i) => itemLine(i.text, '- '))
      .join('\n');
  } else {
    body = (opts.items ?? [])
      .filter((i) => i.text.trim().length > 0)
      .map((i) => itemLine(i.text, `- [${i.isChecked ? 'x' : ' '}] `))
      .join('\n');
  }

  return body.length === 0 ? `${header}\n` : `${header}\n${body}\n`;
}

/** A group is a heading line in the file, everything else a list line */
function itemLine(text: string, mark: string): string {
  const line = text.replace(LINE_BREAKS, ' ').trim();
  return groupName(line) === null ? mark + line : line;
}

export function parseMarkdown(
  rawMarkdown: string,
  fallbackType: NoteType = 'text'
): ParsedNoteContent {
  const normalized = rawMarkdown.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  const lines = normalized.split('\n');
  const warnings: string[] = [];

  let explicitType: NoteType | null = null;
  let color: NoteColor = 'default';
  let category: NoteCategory = 'none';
  let isArchived = false;
  let isPinned = false;
  let bodyStart = 0;

  const firstNonBlank = lines.findIndex((l) => l.trim().length > 0);
  if (firstNonBlank >= 0) {
    const match = HEADER_REGEX.exec(lines[firstNonBlank]);
    if (match) {
      const attrs: Record<string, string> = {};
      for (const m of match[1].matchAll(ATTR_REGEX)) {
        attrs[m[1].toLowerCase()] = m[2].toLowerCase();
      }
      if (attrs['type'] === 'checklist' || attrs['type'] === 'bullet' || attrs['type'] === 'text') {
        explicitType = attrs['type'];
      }
      if (attrs['color'] && NOTE_COLORS.includes(attrs['color'] as NoteColor)) {
        color = attrs['color'] as NoteColor;
      }
      if (attrs['category'] && NOTE_CATEGORIES.includes(attrs['category'] as NoteCategory)) {
        category = attrs['category'] as NoteCategory;
      }
      if (attrs['archived'] === 'true') {
        isArchived = true;
      }
      if (attrs['pinned'] === 'true') {
        isPinned = true;
      }
      bodyStart = firstNonBlank + 1;
    }
  }

  const bodyLines = lines.slice(bodyStart);
  while (bodyLines.length > 0 && bodyLines[bodyLines.length - 1] === '') {
    bodyLines.pop();
  }

  const resolvedType = explicitType ?? inferType(bodyLines, fallbackType);

  if (resolvedType === 'text') {
    return {
      type: 'text',
      color,
      category,
      isArchived,
      isPinned,
      plainText: bodyLines.join('\n'),
      items: [],
      rawMarkdown,
      warnings,
    };
  }

  const items: ListItem[] = [];
  const addGroup = (text: string): boolean => {
    const name = groupName(text);
    if (name !== null) items.push({ id: makeId(), text: groupText(name), isChecked: false });
    return name !== null;
  };
  if (resolvedType === 'checklist') {
    bodyLines.forEach((line, idx) => {
      if (!line.trim() || addGroup(line)) return;
      const m = CHECKLIST_REGEX.exec(line);
      if (m) {
        const mark = m[1];
        const isChecked = mark === 'x' || mark === 'X' || mark === '✓' || mark === '✔';
        const text = m[2].trim();
        if (text && !addGroup(text)) items.push({ id: makeId(), text, isChecked });
      } else {
        const bm = BULLET_REGEX.exec(line);
        const text = (bm ? bm[1] : line).trim();
        if (text) items.push({ id: makeId(), text, isChecked: false });
        warnings.push(`Line ${bodyStart + idx + 1} was kept safely as an unchecked item.`);
      }
    });
  } else {
    bodyLines.forEach((line, idx) => {
      if (!line.trim() || addGroup(line)) return;
      const bm = BULLET_REGEX.exec(line);
      const cm = explicitType === 'bullet' ? null : CHECKLIST_REGEX.exec(line);
      if (cm) {
        const text = cm[2].trim();
        if (text) items.push({ id: makeId(), text, isChecked: false });
        warnings.push(`Line ${bodyStart + idx + 1} looked like a checklist item and was preserved.`);
      } else if (bm) {
        const text = bm[1].trim();
        if (text) items.push({ id: makeId(), text, isChecked: false });
      } else {
        items.push({ id: makeId(), text: line.trim(), isChecked: false });
        warnings.push(`Line ${bodyStart + idx + 1} was preserved safely.`);
      }
    });
  }

  return {
    type: resolvedType,
    color,
    category,
    isArchived,
    isPinned,
    plainText: bodyLines.join('\n'),
    items,
    rawMarkdown,
    warnings,
  };
}

function inferType(bodyLines: string[], fallback: NoteType): NoteType {
  const nonBlank = bodyLines.filter((l) => l.trim().length > 0);
  if (nonBlank.length === 0) return fallback;
  const checkCount = nonBlank.filter((l) => CHECKLIST_REGEX.test(l)).length;
  if (checkCount > 0 && checkCount * 2 >= nonBlank.length) return 'checklist';
  const bulletCount = nonBlank.filter((l) => BULLET_REGEX.test(l) && !CHECKLIST_REGEX.test(l)).length;
  if (bulletCount > 0 && bulletCount * 2 >= nonBlank.length) return 'bullet';
  return 'text';
}

const LEADING_DECORATION_REGEX = /^\s*(?:[-*+•▪◦–—]\s*(?:\[[ xX✓✔]?]\s*)?|\d+[.)]\s+|\[[ xX✓✔]?]\s*|[☐☑✓✔]\s*)/;

export function splitPastedLines(raw: string): string[] {
  return raw
    .replace(LINE_BREAKS, '\n')
    .split('\n')
    .map((line) => line.replace(LEADING_DECORATION_REGEX, '').trim())
    .filter((line) => line.length > 0);
}

function headingLine(text: string): string | null {
  const name = groupName(text);
  return name === null ? null : `\n${name}:`;
}

export function formatShareableText(note: Note): string {
  const parts: string[] = [];
  const title = note.title.trim();
  if (title) parts.push(title);

  if (note.type === 'checklist') {
    const unchecked = note.parsed.items.filter((i) => !i.isChecked);
    const checked = note.parsed.items.filter((i) => i.isChecked);
    const lines = [
      ...unchecked.map((i) => headingLine(i.text) ?? `☐ ${i.text}`),
      ...checked.map((i) => `☑ ${i.text}`),
    ];
    if (lines.length > 0) parts.push(lines.join('\n'));
  } else if (note.type === 'bullet') {
    const lines = note.parsed.items.map((i) => headingLine(i.text) ?? `• ${i.text}`);
    if (lines.length > 0) parts.push(lines.join('\n'));
  } else {
    const text = note.parsed.plainText.trim();
    if (text) parts.push(text);
  }

  return parts.join('\n\n').trim();
}

const URL_REGEX = /https?:\/\/[^\s<>()[\]"']+/g;

export function extractUrls(text: string): string[] {
  const matches = text.match(URL_REGEX) ?? [];
  const cleaned = matches.map((u) => u.replace(/[.,;:!?]+$/, ''));
  return Array.from(new Set(cleaned));
}
