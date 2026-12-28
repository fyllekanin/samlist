import { withoutGroups } from './groups.util';
import { itemKeys } from './item-keys.util';
import { parseMarkdown } from './markdown.util';

/*
 * Who ticked what off in a shared list. It travels in the encrypted snapshot of the link, beside the list and never in
 * the file, and app versions that don't know about it just leave it out.
 *
 * MUST stay behaviour-identical to Android `data/sync/CheckMarks.kt` (cases: web/scripts/check-marks.parity.cases.json).
 */
export interface CheckMark {
  /** Empty for someone without an account */
  name: string;
  /** The device, so people without an account still recognise their own */
  by: string;
}
export type CheckMarks = Record<string, CheckMark>;

function done(raw: string): string[] {
  const items = withoutGroups(parseMarkdown(raw).items);
  return itemKeys(items).filter((_, i) => items[i].isChecked);
}

/**
 * The marks for the list as it is now. What was done already keeps its mark (or stays without one, if nobody knows).
 * What isn't done in `before` was ticked off here: `me`, when this device is about to tell the link.
 */
export function checkMarks(now: string, before: string, marks: CheckMarks, me: CheckMark | null): CheckMarks {
  const doneBefore = new Set(done(before));
  const next: CheckMarks = {};
  for (const key of done(now)) {
    const mark = doneBefore.has(key) ? marks[key] : me;
    if (mark) next[key] = mark;
  }
  return next;
}

/** Marks from a snapshot, or null when the version that saved it doesn't know about them */
export function readCheckMarks(value: unknown): CheckMarks | null {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return null;
  const marks: CheckMarks = {};
  for (const [key, mark] of Object.entries(value as Record<string, Partial<CheckMark> | null>)) {
    if (typeof mark?.name === 'string' && typeof mark.by === 'string') marks[key] = { name: mark.name.slice(0, 60), by: mark.by };
  }
  return marks;
}
