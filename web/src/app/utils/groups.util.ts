import type { ListItem } from '../models/samlist.models';

/*
 * A person's own groups in a list ("Clothes", "Tent"). A group is a heading line in the file (`## Clothes`) and belongs
 * to everything below it, up to the next one. In memory it is an item whose text starts with "## ", so syncing, merging
 * and live messages treat it as any other line, and app versions that don't know groups keep it as an ordinary item.
 *
 * MUST stay behaviour-identical to Android `data/markdown/ListGroups.kt` (cases: web/scripts/groups.parity.cases.json).
 */
const GROUP_REGEX = /^##\s+(\S.*)$/;

/** The name of a group, or null for an ordinary item */
export function groupName(text: string): string | null {
  return GROUP_REGEX.exec(text.trim())?.[1].trim() ?? null;
}

export function groupText(name: string): string {
  return `## ${name.replace(/\s+/g, ' ').trim()}`;
}

/** The things on the list, without the group headings: for counting, previews and "all done" */
export function withoutGroups<T extends { text: string }>(items: readonly T[]): T[] {
  return items.filter((i) => groupName(i.text) === null);
}

/** Where the group that starts at `start` ends (the row after its last one) */
function endOfGroup(items: readonly { text: string }[], start: number): number {
  let end = start + 1;
  while (end < items.length && groupName(items[end].text) === null) end++;
  return end;
}

/** Where something added to this group goes: last in it. Without a group (or one that is gone): last in the list. */
export function addPosition(items: readonly ListItem[], groupId: string | null): number {
  const start = groupId === null ? -1 : items.findIndex((i) => i.id === groupId);
  return start < 0 ? items.length : endOfGroup(items, start);
}

/** What the group holds: nothing outside the groups counts as being in one */
export function itemsInGroup(items: readonly ListItem[], groupId: string): ListItem[] {
  const start = items.findIndex((i) => i.id === groupId);
  return start < 0 ? [] : items.slice(start + 1, endOfGroup(items, start));
}

/** Puts an item right before another one (null = last). A group takes everything in it along and never
 *  splits another one; put above items in no group, it takes those in, as everything below a heading belongs to it. */
export function moveBefore(items: readonly ListItem[], id: string, beforeId: string | null): ListItem[] {
  const from = items.findIndex((i) => i.id === id);
  if (from < 0 || id === beforeId) return [...items];
  const isGroup = groupName(items[from].text) !== null;
  const moved = items.slice(from, isGroup ? endOfGroup(items, from) : from + 1);
  if (moved.some((i) => i.id === beforeId)) return [...items];
  const rest = items.filter((i) => !moved.includes(i));
  let to = beforeId === null ? rest.length : rest.findIndex((i) => i.id === beforeId);
  if (to < 0) to = rest.length;
  if (isGroup && rest.slice(0, to).some((i) => groupName(i.text) !== null)) while (to < rest.length && groupName(rest[to].text) === null) to++;
  return [...rest.slice(0, to), ...moved, ...rest.slice(to)];
}

/** Sorted within each group; what is done goes last there */
export function sortInGroups(items: readonly ListItem[], compare: (a: ListItem, b: ListItem) => number): ListItem[] {
  const sorted = (part: readonly ListItem[]) => [
    ...part.filter((i) => !i.isChecked).sort(compare),
    ...part.filter((i) => i.isChecked).sort(compare),
  ];
  const next: ListItem[] = [];
  let start = 0;
  while (start < items.length) {
    const heading = groupName(items[start].text) !== null;
    const end = heading ? endOfGroup(items, start) : endOfGroup(items, start - 1);
    if (heading) next.push(items[start]);
    next.push(...sorted(items.slice(heading ? start + 1 : start, end)));
    start = end;
  }
  return next;
}
