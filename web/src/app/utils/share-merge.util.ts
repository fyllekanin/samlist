import { ListItem } from '../models/samlist.models';
import { makeId, parseMarkdown, serializeMarkdown } from './markdown.util';

/** A share-link snapshot's user-visible content. */
export interface ShareContent {
  title: string;
  rawMarkdown: string;
}

interface Entry {
  text: string;
  checked: boolean;
}

/**
 * Three-way merge for share-link snapshots (concurrent edits from different users / devices).
 *
 * MUST stay behaviour-identical to Android `data/sync/ShareSnapshotMerger.kt`.
 *
 * - Scalars (title, type, color, category, archived, pinned): local wins if it changed vs base, else remote.
 * - Items (checklist/bullet) and lines (text): matched by normalized text (+ occurrence index for duplicates).
 *   Deleted on either side -> deleted. Added on either side -> kept (remote additions placed next to their
 *   remote neighbour). Checked state: local wins if it changed vs base, else remote.
 * - If the two sides disagree on the note type, the side that changed type wins whole.
 */
export function mergeShareSnapshots(base: ShareContent, local: ShareContent, remote: ShareContent): ShareContent {
  const title = pick(base.title, local.title, remote.title);
  const b = parseMarkdown(base.rawMarkdown);
  const l = parseMarkdown(local.rawMarkdown, b.type);
  const r = parseMarkdown(remote.rawMarkdown, b.type);

  if (l.type !== r.type) {
    return { title, rawMarkdown: l.type !== b.type ? local.rawMarkdown : remote.rawMarkdown };
  }
  const type = l.type;
  const color = pick(b.color, l.color, r.color);
  const category = pick(b.category, l.category, r.category);
  const isArchived = pick(Boolean(b.isArchived), Boolean(l.isArchived), Boolean(r.isArchived));
  const isPinned = pick(Boolean(b.isPinned), Boolean(l.isPinned), Boolean(r.isPinned));

  if (type === 'text') {
    const merged = mergeEntries(
      textEntries(b.type === 'text' ? b.plainText : ''),
      textEntries(l.plainText),
      textEntries(r.plainText)
    );
    return {
      title,
      rawMarkdown: serializeMarkdown(type, {
        plainText: merged.map((e) => e.text).join('\n'),
        color,
        category,
        isArchived,
        isPinned,
      }),
    };
  }

  const toEntries = (items: ListItem[]): Entry[] => items.map((i) => ({ text: i.text, checked: i.isChecked }));
  const merged = mergeEntries(
    b.type === type ? toEntries(b.items) : [],
    toEntries(l.items),
    toEntries(r.items)
  );
  return {
    title,
    rawMarkdown: serializeMarkdown(type, {
      items: merged.map((e) => ({ id: makeId(), text: e.text, isChecked: e.checked })),
      color,
      category,
      isArchived,
      isPinned,
    }),
  };
}

/**
 * Both sides exist but not what they had in common (e.g. another of your devices just made the link): nothing either
 * side has is dropped, since what looks deleted may simply never have been here. Title, type and color: the newest.
 */
export function mergeWithoutBase(local: ShareContent, remote: ShareContent, localIsNewer: boolean): ShareContent {
  const older = localIsNewer ? remote : local;
  const p = parseMarkdown(older.rawMarkdown);
  const empty = serializeMarkdown(p.type, { plainText: '', items: [], color: p.color, category: p.category });
  const both = mergeShareSnapshots({ title: older.title, rawMarkdown: empty }, local, remote);
  return { ...both, title: both.title.trim() ? both.title : older.title }; // no title yet never replaces one
}

export function sameShareContent(a: ShareContent, b: ShareContent): boolean {
  return a.title === b.title && a.rawMarkdown === b.rawMarkdown;
}

function pick<T>(base: T, local: T, remote: T): T {
  return local !== base ? local : remote;
}

function textEntries(text: string): Entry[] {
  if (text.length === 0) return [];
  return text.replace(/\r\n/g, '\n').split('\n').map((t) => ({ text: t, checked: false }));
}

function normalize(text: string): string {
  return text.trim().replace(/\s+/g, ' ').toLowerCase();
}

function keyed(entries: Entry[]): Array<[string, Entry]> {
  const seen = new Map<string, number>();
  return entries.map((e) => {
    const n = normalize(e.text);
    const idx = seen.get(n) ?? 0;
    seen.set(n, idx + 1);
    return [`${n}#${idx}`, e];
  });
}

/**
 * "Milk" -> "Milk 2 liters" is one item reworded; "Soap" -> "Eggs" is one removed and another added. Taking the second
 * for the first lost items: two people who both removed the last item and added one each kept only one of the two.
 */
function looksReworded(from: string, to: string): boolean {
  const a = from.slice(0, from.lastIndexOf('#'));
  const b = to.slice(0, to.lastIndexOf('#'));
  const shortest = Math.min(a.length, b.length);
  let start = 0;
  while (start < shortest && a[start] === b[start]) start++;
  let end = 0;
  while (end < shortest - start && a[a.length - 1 - end] === b[b.length - 1 - end]) end++;
  return (start + end) * 3 > shortest * 2;
}

/**
 * Edits on one side: base entry -> its replacement. An edit is the classic diff "replace": exactly one base entry
 * disappeared and exactly one new entry appeared between the same two surviving neighbours, and they look alike.
 */
function findEdits(bList: Array<[string, Entry]>, sList: Array<[string, Entry]>): Map<string, string> {
  const bIndex = new Map(bList.map(([k], i) => [k, i]));
  const sKeys = new Set(sList.map(([k]) => k));
  const edits = new Map<string, string>();
  let prevBase = -1; // index in base of the last surviving entry seen in this side
  let added: string[] = [];
  const flush = (nextBase: number) => {
    const removed = bList.slice(prevBase + 1, nextBase).map(([k]) => k).filter((k) => !sKeys.has(k));
    if (removed.length === 1 && added.length === 1 && looksReworded(removed[0], added[0])) edits.set(removed[0], added[0]);
    added = [];
  };
  for (const [key] of sList) {
    const bi = bIndex.get(key);
    if (bi === undefined) {
      added.push(key);
    } else if (bi > prevBase) {
      flush(bi);
      prevBase = bi;
    }
  }
  flush(bList.length);
  return edits;
}

export function mergeEntries(base: Entry[], local: Entry[], remote: Entry[]): Entry[] {
  const bList = keyed(base);
  const lList = keyed(local);
  const rList = keyed(remote);
  const bMap = new Map(bList);
  const lMap = new Map(lList);
  const rMap = new Map(rList);

  // The same entry edited on both sides becomes one entry (local = latest edit wins), not two
  const lEdits = findEdits(bList, lList);
  const rEdits = findEdits(bList, rList);
  const droppedRemote = new Set<string>();
  /** Replacement key -> base key it edited (for carrying the other side's checkbox change over). */
  const editedFrom = new Map<string, string>();
  for (const [baseKey, lKey] of lEdits) {
    editedFrom.set(lKey, baseKey);
    const rKey = rEdits.get(baseKey);
    if (rKey !== undefined && rKey !== lKey) droppedRemote.add(rKey);
  }
  for (const [baseKey, rKey] of rEdits) {
    if (!lEdits.has(baseKey)) editedFrom.set(rKey, baseKey);
  }

  const order: string[] = [];
  for (const [key] of lList) {
    const deletedRemotely = bMap.has(key) && !rMap.has(key);
    if (!deletedRemotely) order.push(key);
  }
  rList.forEach(([key], i) => {
    if (lMap.has(key)) return;
    if (bMap.has(key)) return; // deleted locally
    if (droppedRemote.has(key)) return; // remote edit of an entry we edited too
    // A neighbour we edited locally still anchors the remote addition (via its new text)
    const anchor = (k: string): string | undefined => {
      if (order.includes(k)) return k;
      const edited = lEdits.get(k);
      return edited !== undefined && order.includes(edited) ? edited : undefined;
    };
    let prev: string | undefined;
    for (let j = i - 1; j >= 0; j--) {
      const a = anchor(rList[j][0]);
      if (a !== undefined) {
        prev = a;
        break;
      }
    }
    if (prev !== undefined) {
      order.splice(order.indexOf(prev) + 1, 0, key);
      return;
    }
    let next: string | undefined;
    for (let j = i + 1; j < rList.length; j++) {
      const a = anchor(rList[j][0]);
      if (a !== undefined) {
        next = a;
        break;
      }
    }
    if (next !== undefined) order.splice(order.indexOf(next), 0, key);
    else order.push(key);
  });

  return order.map((key) => {
    const b = bMap.get(key);
    const l = lMap.get(key);
    const r = rMap.get(key);
    let checked: boolean;
    if (l && r) {
      if (!b) checked = l.checked || r.checked;
      else if (l.checked !== b.checked) checked = l.checked;
      else checked = r.checked;
    } else {
      checked = (l ?? r)!.checked;
      // An edited entry keeps the checkbox change the other side made to the original
      const fromKey = editedFrom.get(key);
      const original = fromKey !== undefined ? bMap.get(fromKey) : undefined;
      if (fromKey !== undefined && original) {
        const editSide = l ?? r!;
        const otherVersion = l ? (rMap.get(fromKey) ?? (rEdits.get(fromKey) ? rMap.get(rEdits.get(fromKey)!) : undefined))
                               : lMap.get(fromKey);
        if (editSide.checked === original.checked && otherVersion && otherVersion.checked !== original.checked) {
          checked = otherVersion.checked;
        }
      }
    }
    // Matched whatever the capitals: a change of only those on the other side counts too
    const text = b && l && r && l.text === b.text ? r.text : (l ?? r)!.text;
    return { text, checked };
  });
}

/*
 * Pinned / archived are personal choices: they stay in each person's own copy and never travel
 * through a share link (a guest pinning a list must not pin it in the owner's cloud file, and an
 * owner archiving their list must not archive it for every guest). Type, color and category are
 * properties of the list and are shared.
 *
 * MUST stay behaviour-identical to Android `ShareSnapshotMerger.withoutPersonalFlags` / `withPersonalFlagsFrom`.
 */
const SHARE_HEADER_REGEX = /^\s*<!--\s*samlist:.*-->\s*$/;
const PERSONAL_FLAG_REGEX = /\s+(?:pinned|archived)=[A-Za-z0-9_-]+/g;

function splitFirstLine(raw: string): [string, string] {
  const nl = raw.indexOf('\n');
  return nl === -1 ? [raw, ''] : [raw.slice(0, nl), raw.slice(nl)];
}

export function withoutPersonalFlags(raw: string): string {
  const [first, rest] = splitFirstLine(raw);
  if (!SHARE_HEADER_REGEX.test(first)) return raw;
  return first.replace(PERSONAL_FLAG_REGEX, '') + rest;
}

/** `raw` (shared content) with the pinned/archived flags of `localRaw` (this device's copy). */
export function withPersonalFlagsFrom(raw: string, localRaw: string): string {
  const stripped = withoutPersonalFlags(raw);
  const [localFirst] = splitFirstLine(localRaw);
  if (!SHARE_HEADER_REGEX.test(localFirst)) return stripped;
  const flags = ['archived', 'pinned'].filter((f) => new RegExp(`\\s${f}=true(?=\\s|-->)`).test(localFirst));
  if (flags.length === 0) return stripped;
  const [first, rest] = splitFirstLine(stripped);
  if (!SHARE_HEADER_REGEX.test(first)) return stripped;
  return first.replace(/\s*-->\s*$/, ` ${flags.map((f) => `${f}=true`).join(' ')} -->`) + rest;
}

/** Share-link view of a list: its content without this device's personal flags. */
export function sharedContent(c: ShareContent): ShareContent {
  return { title: c.title, rawMarkdown: withoutPersonalFlags(c.rawMarkdown) };
}

/**
 * A list changed here and on another device since both had the cloud's version `base`: one list with both changes. Null
 * for running text, where two versions of one line can't be put together: the person chooses.
 */
export function mergeCloudCopies(base: ShareContent, local: ShareContent, remote: ShareContent): ShareContent | null {
  if (parseMarkdown(remote.rawMarkdown).type === 'text' || parseMarkdown(local.rawMarkdown).type === 'text') return null;
  const both = mergeShareSnapshots(sharedContent(base), sharedContent(local), sharedContent(remote));
  return { title: both.title, rawMarkdown: withOwnFlags(both.rawMarkdown, local.rawMarkdown, base.rawMarkdown, remote.rawMarkdown, true) };
}

/**
 * `raw` with this person's own pin and archive choice. Their devices share it through the cloud's copy, so that decides,
 * unless it was changed here (since `base`, the cloud's version before that) and isn't saved yet.
 */
export function withOwnFlags(raw: string, mine: string, base: string | null, cloud: string, unsaved: boolean): string {
  const flags = (from: string) => withPersonalFlagsFrom(raw, from);
  const changedHere = unsaved && (base === null || flags(mine) !== flags(base));
  return flags(changedHere ? mine : cloud);
}
