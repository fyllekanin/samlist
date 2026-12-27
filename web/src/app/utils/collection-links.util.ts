/**
 * Collection links: a whole collection shared through the relay, like a list link.
 *
 * The collection's room holds an encrypted snapshot like a list's ({title, rawMarkdown, ...}); its `rawMarkdown` is
 * the collection's index (`CollectionManifest`): every list in it, each with its own list link (room + key), so
 * opening the collection link joins every list, and lists anyone adds later.
 *
 * Each person's devices remember their collection links in `/Samlist/.samlist-collection-links.json` (separate from
 * the list-link records so older app versions never mistake a collection room for a list).
 *
 * MUST stay format- and behaviour-compatible with Android `data/remote/CollectionLinks.kt`
 * (cases: web/scripts/collection-links.parity.cases.json).
 */

export const COLLECTION_MANIFEST_MARKER = '<!-- samlist:collection-link v1 -->';
export const COLLECTION_LINK_RECORDS_FILE = '.samlist-collection-links.json';
const LINK_ON_ITS_WAY_MS = 2 * 60 * 1000;
const TOMBSTONE_TTL_MS = 180 * 24 * 60 * 60 * 1000;

export interface CollectionManifestEntry {
  /** List link room and key */
  roomId: string;
  key: string;
  /** The list's cloud file id at its owner: lets someone who already has the file (shared by email) skip joining */
  fileId: string | null;
  addedAt: number;
  /** The list's earlier link, stopped when it moved here: whoever still has that one drops it for this */
  replaces?: string;
}

export interface CollectionManifest {
  v: 1;
  color: string;
  /** The owner's cloud folder of the collection: matches a copy shared by email */
  folderId: string | null;
  /** Name of the person who shared the collection, shown to everyone who joins */
  ownerName: string | null;
  lists: CollectionManifestEntry[];
  /** List roomId -> when it was taken out of the collection */
  removed: Record<string, number>;
}

const str = (v: unknown): string | null => (typeof v === 'string' && v.length > 0 ? v : null);
/** Plain character order (like Kotlin's), not locale order: both platforms must write the same text */
const byCodePoint = (a: string, b: string): number => (a < b ? -1 : a > b ? 1 : 0);
const num = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) ? v : 0);

export function emptyManifest(): CollectionManifest {
  return { v: 1, color: 'default', folderId: null, ownerName: null, lists: [], removed: {} };
}

export function isCollectionManifest(raw: string | null | undefined): boolean {
  return typeof raw === 'string' && raw.startsWith(COLLECTION_MANIFEST_MARKER);
}

export function parseManifest(raw: string | null | undefined): CollectionManifest {
  if (!isCollectionManifest(raw)) return emptyManifest();
  try {
    const data = JSON.parse(raw!.slice(COLLECTION_MANIFEST_MARKER.length)) as Record<string, unknown>;
    const lists = Array.isArray(data['lists']) ? (data['lists'] as Record<string, unknown>[]) : [];
    const removedRaw = data['removed'] && typeof data['removed'] === 'object' ? (data['removed'] as Record<string, unknown>) : {};
    const removed: Record<string, number> = {};
    for (const [roomId, ts] of Object.entries(removedRaw)) {
      if (num(ts) > 0) removed[roomId] = num(ts);
    }
    const seen = new Set<string>();
    return {
      v: 1,
      color: str(data['color']) ?? 'default',
      folderId: str(data['folderId']),
      ownerName: str(data['ownerName']),
      lists: lists.flatMap((l) => {
        const roomId = str(l['roomId']);
        const key = str(l['key']);
        if (!roomId || !key || seen.has(roomId)) return [];
        seen.add(roomId);
        const replaces = str(l['replaces']);
        return [{ roomId, key, fileId: str(l['fileId']), addedAt: num(l['addedAt']), ...(replaces ? { replaces } : {}) }];
      }),
      removed,
    };
  } catch {
    return emptyManifest();
  }
}

/** Deterministic text (sorted), so "did anything change?" is a string compare. */
export function serializeManifest(m: CollectionManifest): string {
  const lists = [...m.lists]
    .sort((a, b) => byCodePoint(a.roomId, b.roomId))
    .map((l) => ({ roomId: l.roomId, key: l.key, fileId: l.fileId, addedAt: l.addedAt, ...(l.replaces ? { replaces: l.replaces } : {}) }));
  const removed: Record<string, number> = {};
  for (const roomId of Object.keys(m.removed).sort()) removed[roomId] = m.removed[roomId];
  return `${COLLECTION_MANIFEST_MARKER}${JSON.stringify({ v: 1, color: m.color, folderId: m.folderId, ownerName: m.ownerName, lists, removed })}`;
}

/**
 * Merges this device's index with the relay's: every list either side has, minus lists either side took out
 * (unless the list was put back in after that). Color: this device's if it changed
 * since `baseColor` (the last one synced here), else the relay's. The owner's folder id and name are kept from
 * whichever has them (the relay's first).
 */
export function mergeManifests(
  local: CollectionManifest,
  remote: CollectionManifest,
  baseColor: string | null,
  now = Date.now()
): CollectionManifest {
  const removed: Record<string, number> = {};
  for (const src of [remote.removed, local.removed]) {
    for (const [roomId, ts] of Object.entries(src)) {
      if (now - ts > TOMBSTONE_TTL_MS) continue;
      removed[roomId] = Math.max(removed[roomId] ?? 0, ts);
    }
  }
  const lists = new Map<string, CollectionManifestEntry>();
  for (const entry of [...remote.lists, ...local.lists]) {
    if (entry.roomId in removed && entry.addedAt <= removed[entry.roomId]) continue;
    const prev = lists.get(entry.roomId);
    const replaces = prev?.replaces ?? entry.replaces;
    lists.set(
      entry.roomId,
      prev
        ? { ...prev, fileId: prev.fileId ?? entry.fileId, addedAt: Math.min(prev.addedAt, entry.addedAt), ...(replaces ? { replaces } : {}) }
        : entry
    );
  }
  for (const roomId of lists.keys()) delete removed[roomId];
  return {
    v: 1,
    color: baseColor !== null && local.color !== baseColor ? local.color : remote.color,
    folderId: remote.folderId ?? local.folderId,
    ownerName: remote.ownerName ?? local.ownerName,
    lists: [...lists.values()],
    removed,
  };
}

// ---- Records of a person's collection links, shared by their devices --------------------------------------------

export interface OwnedCollectionLinkRecord {
  roomId: string;
  key: string;
  ownerToken: string;
  /** Cloud folder of the collection (stable across devices; local collection ids are not) */
  folderId: string | null;
  collectionId: string;
  /** List-link rooms this collection created for the owner's own lists: stopped with the collection */
  createdLists: string[];
  changedAt: number;
}

export interface JoinedCollectionLinkRecord {
  roomId: string;
  key: string;
  /** Cloud folder this person keeps the collection in (their own, or the owner's when it was also shared by email) */
  folderId: string | null;
  collectionId: string;
  createdLists: string[];
  revoked: boolean;
  changedAt: number;
}

export interface CollectionLinkRecordSet {
  v: 1;
  owned: OwnedCollectionLinkRecord[];
  joined: JoinedCollectionLinkRecord[];
  removed: Record<string, number>;
}

export function emptyCollectionRecordSet(): CollectionLinkRecordSet {
  return { v: 1, owned: [], joined: [], removed: {} };
}

const strList = (v: unknown): string[] =>
  Array.isArray(v) ? [...new Set(v.filter((x): x is string => typeof x === 'string' && x.length > 0))].sort() : [];

export function parseCollectionRecordSet(raw: string | null): CollectionLinkRecordSet {
  if (!raw) return emptyCollectionRecordSet();
  try {
    const data = JSON.parse(raw) as Record<string, unknown>;
    const owned = Array.isArray(data['owned']) ? (data['owned'] as Record<string, unknown>[]) : [];
    const joined = Array.isArray(data['joined']) ? (data['joined'] as Record<string, unknown>[]) : [];
    const removedRaw = data['removed'] && typeof data['removed'] === 'object' ? (data['removed'] as Record<string, unknown>) : {};
    const removed: Record<string, number> = {};
    for (const [roomId, ts] of Object.entries(removedRaw)) {
      if (num(ts) > 0) removed[roomId] = num(ts);
    }
    return {
      v: 1,
      owned: owned.flatMap((o) => {
        const roomId = str(o['roomId']);
        const key = str(o['key']);
        const ownerToken = str(o['ownerToken']);
        if (!roomId || !key || !ownerToken) return [];
        return [{
          roomId,
          key,
          ownerToken,
          folderId: str(o['folderId']),
          collectionId: str(o['collectionId']) ?? '',
          createdLists: strList(o['createdLists']),
          changedAt: num(o['changedAt']),
        }];
      }),
      joined: joined.flatMap((j) => {
        const roomId = str(j['roomId']);
        const key = str(j['key']);
        if (!roomId || !key) return [];
        return [{
          roomId,
          key,
          folderId: str(j['folderId']),
          collectionId: str(j['collectionId']) ?? '',
          createdLists: strList(j['createdLists']),
          revoked: j['revoked'] === true,
          changedAt: num(j['changedAt']),
        }];
      }),
      removed,
    };
  } catch {
    return emptyCollectionRecordSet();
  }
}

export function serializeCollectionRecordSet(set: CollectionLinkRecordSet): string {
  const owned = [...set.owned]
    .sort((a, b) => byCodePoint(a.roomId, b.roomId))
    .map((o) => ({
      roomId: o.roomId,
      key: o.key,
      ownerToken: o.ownerToken,
      folderId: o.folderId,
      collectionId: o.collectionId,
      createdLists: [...o.createdLists].sort(),
      changedAt: o.changedAt,
    }));
  const joined = [...set.joined]
    .sort((a, b) => byCodePoint(a.roomId, b.roomId))
    .map((j) => ({
      roomId: j.roomId,
      key: j.key,
      folderId: j.folderId,
      collectionId: j.collectionId,
      createdLists: [...j.createdLists].sort(),
      revoked: j.revoked,
      changedAt: j.changedAt,
    }));
  const removed: Record<string, number> = {};
  for (const roomId of Object.keys(set.removed).sort()) removed[roomId] = set.removed[roomId];
  return JSON.stringify({ v: 1, owned, joined, removed }, null, 2);
}

/**
 * Union of two devices' records: the newest change per roomId wins, keeping the folder id and every list link the
 * collection created from both; tombstones beat older records; owning a room beats having joined it.
 */
export function mergeCollectionRecordSets(
  a: CollectionLinkRecordSet,
  b: CollectionLinkRecordSet,
  now = Date.now()
): CollectionLinkRecordSet {
  const removed: Record<string, number> = {};
  for (const src of [a.removed, b.removed]) {
    for (const [roomId, ts] of Object.entries(src)) {
      if (now - ts > TOMBSTONE_TTL_MS) continue;
      removed[roomId] = Math.max(removed[roomId] ?? 0, ts);
    }
  }
  const alive = (roomId: string, changedAt: number) => !(roomId in removed) || changedAt > removed[roomId];
  const union = (x: string[], y: string[]) => [...new Set([...x, ...y])].sort();

  const owned = new Map<string, OwnedCollectionLinkRecord>();
  for (const rec of [...a.owned, ...b.owned]) {
    const prev = owned.get(rec.roomId);
    if (!prev) {
      owned.set(rec.roomId, { ...rec, createdLists: [...rec.createdLists].sort() });
      continue;
    }
    const newer = rec.changedAt > prev.changedAt ? rec : prev;
    owned.set(rec.roomId, {
      ...newer,
      folderId: newer.folderId ?? rec.folderId ?? prev.folderId,
      createdLists: union(prev.createdLists, rec.createdLists),
    });
  }
  const joined = new Map<string, JoinedCollectionLinkRecord>();
  for (const rec of [...a.joined, ...b.joined]) {
    const prev = joined.get(rec.roomId);
    if (!prev) {
      joined.set(rec.roomId, { ...rec, createdLists: [...rec.createdLists].sort() });
      continue;
    }
    const newer = rec.changedAt > prev.changedAt ? rec : prev;
    joined.set(rec.roomId, {
      ...newer,
      folderId: newer.folderId ?? rec.folderId ?? prev.folderId,
      createdLists: union(prev.createdLists, rec.createdLists),
    });
  }
  const liveOwned = [...owned.values()].filter((o) => alive(o.roomId, o.changedAt));
  const ownedRooms = new Set(liveOwned.map((o) => o.roomId));
  return {
    v: 1,
    owned: liveOwned,
    joined: [...joined.values()].filter((j) => alive(j.roomId, j.changedAt) && !ownedRooms.has(j.roomId)),
    removed,
  };
}

/**
 * Whether another of your devices made this list's link moments ago (the index has its cloud file) but hasn't told your
 * devices yet: wait for it, as a second link would give everyone the list twice. After that, see `linkOfFile`.
 */
export function linkOnItsWay(manifest: CollectionManifest, fileId: string | null | undefined, now: number): boolean {
  if (!fileId) return false;
  return manifest.lists.some(
    (l) => l.fileId === fileId && !(l.roomId in manifest.removed) && Math.abs(now - l.addedAt) < LINK_ON_ITS_WAY_MS
  );
}

/**
 * The link a list of yours already has in this collection, by its cloud file (the newest, if there are several). Another
 * device made it but never got to tell your other devices, say because the app was closed: go on with that one, never
 * make a second.
 */
export function linkOfFile(manifest: CollectionManifest, fileId: string | null | undefined): CollectionManifestEntry | null {
  if (!fileId) return null;
  const all = manifest.lists.filter((l) => l.fileId === fileId && !(l.roomId in manifest.removed));
  return all.reduce<CollectionManifestEntry | null>((best, l) => (!best || isNewerEntry(l, best) ? l : best), null);
}

/** Which of two links of the same list stays: the same answer on every device */
export function isNewerEntry(a: CollectionManifestEntry, b: CollectionManifestEntry): boolean {
  return a.addedAt > b.addedAt || (a.addedAt === b.addedAt && a.roomId > b.roomId);
}

export function parseCollectionLinkUrl(raw: string): { roomId: string; key: string } | null {
  const match = raw.trim().match(/\/c\/([A-Za-z0-9_-]{16,64})#([A-Za-z0-9_-]{32,128})/);
  return match ? { roomId: match[1], key: match[2] } : null;
}

export function buildCollectionLinkUrl(roomId: string, key: string): string {
  const origin =
    typeof window !== 'undefined' && window.location.origin.startsWith('http') ? window.location.origin : 'https://samlist.app';
  return `${origin}/c/${roomId}#${key}`;
}
