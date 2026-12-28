import { signal, untracked, WritableSignal } from '@angular/core';
import type { ListItem, Note } from '../models/samlist.models';
import { itemKeys } from './item-keys.util';

/**
 * Items have no id in the file, so a list read anew (someone else changed it) gets new ones. On screen a row would then
 * be another row: the field being typed in loses the keyboard, a drag stops, the group being added to is forgotten.
 * So items that are still there keep the id they had: the same text, or one edited between the same neighbours.
 *
 * MUST stay behaviour-identical to Android `data/markdown/RowIds.kt` (cases: web/scripts/row-ids.parity.cases.json).
 */
export function keepRowIds(old: readonly ListItem[], next: ListItem[]): ListItem[] {
  if (old.length === 0 || next.length === 0) return next;
  const oldAt = new Map(itemKeys(old).map((key, at) => [key, at]));
  const match = itemKeys(next).map((key) => oldAt.get(key) ?? null);
  const taken = new Set(match.filter((at) => at !== null));
  // A run of new texts between two known rows, as long as the run of old ones that is gone there: edited
  let start = 0;
  while (start < match.length) {
    if (match[start] !== null) {
      start++;
      continue;
    }
    let end = start;
    while (end < match.length && match[end] === null) end++;
    const from = start === 0 ? 0 : match[start - 1]! + 1;
    const to = end === match.length ? old.length : match[end]!;
    let isFree = to - from === end - start;
    for (let at = from; at < to; at++) if (taken.has(at)) isFree = false;
    if (isFree) {
      for (let i = start; i < end; i++) {
        match[i] = from + i - start;
        taken.add(from + i - start);
      }
    }
    start = end;
  }
  return next.map((item, i) => (match[i] === null ? item : { ...item, id: old[match[i]].id }));
}

/** For every place that puts a newly read list in the store: lists edited here share ids with before and stay as they are */
export function keepRowIdsInNotes(before: readonly Note[], after: Note[]): Note[] {
  if (before === after || before.length === 0) return after;
  const known = new Map(before.map((n) => [n.id, n]));
  let changed = false;
  const next = after.map((note) => {
    const old = known.get(note.id)?.parsed.items;
    const items = note.parsed.items;
    if (!old || old === items || old.length === 0 || items.length === 0) return note;
    const oldIds = new Set(old.map((i) => i.id));
    if (items.some((i) => oldIds.has(i.id))) return note;
    changed = true;
    return { ...note, parsed: { ...note.parsed, items: keepRowIds(old, items) } };
  });
  return changed ? next : after;
}

/** First change since the cloud's version: remembered, so what another device saves meanwhile can be merged with it */
export function rememberCloudVersion(before: readonly Note[], after: Note[], isDirty: (id: string) => boolean): Note[] {
  if (before === after) return after;
  const known = new Map(before.map((n) => [n.id, n]));
  let changed = false;
  const next = after.map((note) => {
    const old = known.get(note.id);
    const checksum = note.driveMd5Checksum;
    if (!old || old === note || !checksum || old.driveMd5Checksum !== checksum || note.cloudBase?.checksum === checksum) return note;
    if (isDirty(note.id) || (old.rawMarkdown === note.rawMarkdown && old.title === note.title)) return note;
    changed = true;
    return { ...note, cloudBase: { title: old.title, rawMarkdown: old.rawMarkdown, checksum } };
  });
  return changed ? next : after;
}

/** The lists as a signal in which rows keep their identity and unsaved changes know where they started, whoever writes to it */
export function notesSignal(first: Note[], isDirty: (id: string) => boolean): WritableSignal<Note[]> {
  const notes = signal(first);
  const set = notes.set.bind(notes);
  notes.set = (next) => {
    const before = untracked(notes);
    set(rememberCloudVersion(before, keepRowIdsInNotes(before, next), isDirty));
  };
  notes.update = (change) => notes.set(change(untracked(notes)));
  return notes;
}
