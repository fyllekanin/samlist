import { itemKeys } from './item-keys.util';
import { parseMarkdown, serializeMarkdown } from './markdown.util';

/** Long enough for everyone's sync to have come through, short enough that adding the same thing again later just works */
const REMEMBER_MS = 60_000;

const keysOf = (raw: string | null | undefined): string[] => (raw ? itemKeys(parseMarkdown(raw).items) : []);

/*
 * Items that were added and removed (or renamed) here before the link had heard of them. Others may have got them as a
 * live message and tell the link about them later, as something new: without this they come back.
 *
 * MUST stay behaviour-identical to Android `data/sync/GoneItems.kt` (cases: web/scripts/gone-items.parity.cases.json).
 */
export class GoneItems {
  private readonly lists = new Map<string, Map<string, number>>();

  /** The person changed the list of this link; `known` is what the link was last known to have */
  changed(roomId: string, before: string, after: string, known: string | null | undefined, now = Date.now()): void {
    const gone = this.lists.get(roomId) ?? new Map<string, number>();
    const still = new Set(keysOf(after));
    const told = new Set(keysOf(known));
    for (const key of still) gone.delete(key);
    for (const key of keysOf(before)) if (!still.has(key) && !told.has(key)) gone.set(key, now);
    for (const [key, at] of gone) if (now - at > REMEMBER_MS) gone.delete(key);
    this.lists.set(roomId, gone);
  }

  /** What the link has, without those: not when it had them before (`common`), or they are back on the list here */
  without(roomId: string, remote: string, common: string | null, local: string, now = Date.now()): string {
    const gone = this.lists.get(roomId);
    if (!gone?.size) return remote;
    const fine = new Set([...keysOf(common), ...keysOf(local)]);
    const parsed = parseMarkdown(remote);
    const keys = itemKeys(parsed.items);
    const items = parsed.items.filter((_, i) => fine.has(keys[i]) || now - (gone.get(keys[i]) ?? -Infinity) > REMEMBER_MS);
    return items.length === keys.length ? remote : serializeMarkdown(parsed.type, { ...parsed, items });
  }
}
