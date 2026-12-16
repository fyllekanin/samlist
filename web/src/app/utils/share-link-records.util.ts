/**
 * Share-link records synced between a user's devices through a small JSON file in their own cloud
 * (`/Samlist/.samlist-share-links.json`). Keyed by roomId: the only id that is identical on every
 * device and platform (local note ids differ; owned lists are matched by cloud `driveFileId`).
 *
 * MUST stay format- and behaviour-compatible with Android `data/remote/ShareLinkRecords.kt`.
 */

export const SHARE_LINK_RECORDS_FILE = '.samlist-share-links.json';
const TOMBSTONE_TTL_MS = 180 * 24 * 60 * 60 * 1000;

export interface OwnedLinkRecord {
  roomId: string;
  key: string;
  ownerToken: string;
  driveFileId: string | null;
  noteId: string;
  changedAt: number;
}

export interface JoinedLinkRecord {
  roomId: string;
  key: string;
  revoked: boolean;
  changedAt: number;
}

export interface ShareLinkRecordSet {
  v: 1;
  owned: OwnedLinkRecord[];
  joined: JoinedLinkRecord[];
  /** roomId -> time it was revoked / left. Drops any record not changed after that. */
  removed: Record<string, number>;
}

export function emptyRecordSet(): ShareLinkRecordSet {
  return { v: 1, owned: [], joined: [], removed: {} };
}

const str = (v: unknown): string | null => (typeof v === 'string' && v.length > 0 ? v : null);
const num = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) ? v : 0);

export function parseRecordSet(raw: string | null): ShareLinkRecordSet {
  if (!raw) return emptyRecordSet();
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
        return [{ roomId, key, ownerToken, driveFileId: str(o['driveFileId']), noteId: str(o['noteId']) ?? '', changedAt: num(o['changedAt']) }];
      }),
      joined: joined.flatMap((j) => {
        const roomId = str(j['roomId']);
        const key = str(j['key']);
        if (!roomId || !key) return [];
        return [{ roomId, key, revoked: j['revoked'] === true, changedAt: num(j['changedAt']) }];
      }),
      removed,
    };
  } catch {
    return emptyRecordSet();
  }
}

/** Deterministic JSON (sorted), so "did anything change?" is a string compare. */
export function serializeRecordSet(set: ShareLinkRecordSet): string {
  const owned = [...set.owned]
    .sort((a, b) => a.roomId.localeCompare(b.roomId))
    .map((o) => ({ roomId: o.roomId, key: o.key, ownerToken: o.ownerToken, driveFileId: o.driveFileId, noteId: o.noteId, changedAt: o.changedAt }));
  const joined = [...set.joined]
    .sort((a, b) => a.roomId.localeCompare(b.roomId))
    .map((j) => ({ roomId: j.roomId, key: j.key, revoked: j.revoked, changedAt: j.changedAt }));
  const removed: Record<string, number> = {};
  for (const roomId of Object.keys(set.removed).sort()) removed[roomId] = set.removed[roomId];
  return JSON.stringify({ v: 1, owned, joined, removed }, null, 2);
}

/** Union of two devices' views: newest change per roomId wins; tombstones beat older records. */
export function mergeRecordSets(a: ShareLinkRecordSet, b: ShareLinkRecordSet, now = Date.now()): ShareLinkRecordSet {
  const removed: Record<string, number> = {};
  for (const src of [a.removed, b.removed]) {
    for (const [roomId, ts] of Object.entries(src)) {
      if (now - ts > TOMBSTONE_TTL_MS) continue;
      removed[roomId] = Math.max(removed[roomId] ?? 0, ts);
    }
  }
  const alive = (roomId: string, changedAt: number) => !(roomId in removed) || changedAt > removed[roomId];

  const owned = new Map<string, OwnedLinkRecord>();
  for (const rec of [...a.owned, ...b.owned]) {
    const prev = owned.get(rec.roomId);
    if (!prev) {
      owned.set(rec.roomId, rec);
      continue;
    }
    const newer = rec.changedAt > prev.changedAt ? rec : prev;
    owned.set(rec.roomId, { ...newer, driveFileId: newer.driveFileId ?? rec.driveFileId ?? prev.driveFileId });
  }
  const joined = new Map<string, JoinedLinkRecord>();
  for (const rec of [...a.joined, ...b.joined]) {
    const prev = joined.get(rec.roomId);
    if (!prev || rec.changedAt > prev.changedAt) joined.set(rec.roomId, rec);
  }
  const liveOwned = [...owned.values()].filter((o) => alive(o.roomId, o.changedAt));
  const ownedRooms = new Set(liveOwned.map((o) => o.roomId));
  return {
    v: 1,
    owned: liveOwned,
    // You can't be a guest in your own room: owned wins over a joined twin
    joined: [...joined.values()].filter((j) => alive(j.roomId, j.changedAt) && !ownedRooms.has(j.roomId)),
    removed,
  };
}
