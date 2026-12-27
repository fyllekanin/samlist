import type { ListItem } from '../models/samlist.models';
import type { LiveOp } from '../services/live-sync.service';
import { makeId } from './markdown.util';

/*
 * Live messages between devices that have the same list open. They only make changes show up sooner: the list itself
 * is synced right after. So a message about an item that isn't here (yet, or any more) must do nothing. Falling back on
 * the row number would change some other item, for everyone.
 *
 * MUST stay behaviour-identical to Android `data/sync/LiveListOps.kt` (cases: web/scripts/live-ops.parity.cases.json).
 */

/** Row of the item a message is about, or -1. The number is only a hint, used when the same text is there twice. */
export function liveOpTarget(items: readonly ListItem[], index: number | null | undefined, text: string | null | undefined): number {
  if (typeof text !== 'string') return -1; // versions up to 1.10.0 don't always say which item
  const wanted = text.trim();
  if (typeof index === 'number' && items[index]?.text.trim() === wanted) return index;
  return items.findIndex((i) => i.text.trim() === wanted);
}

/** The items after a message, or null if it changes nothing here */
export function applyLiveItemOp(items: readonly ListItem[], op: LiveOp): ListItem[] | null {
  switch (op.op) {
    case 'toggle': {
      const at = liveOpTarget(items, op.index, op.text);
      if (at < 0 || typeof op.checked !== 'boolean' || items[at].isChecked === op.checked) return null;
      return items.map((it, i) => (i === at ? { ...it, isChecked: op.checked! } : it));
    }
    case 'edit': {
      const at = liveOpTarget(items, op.index, op.was);
      if (at < 0 || typeof op.text !== 'string' || items[at].text === op.text) return null;
      return items.map((it, i) => (i === at ? { ...it, text: op.text! } : it));
    }
    case 'add': {
      const text = op.text?.trim();
      // The sync can be quicker than the message: then it is here already
      if (!text || liveOpTarget(items, null, text) >= 0) return null;
      return [...items, { id: makeId(), text, isChecked: Boolean(op.checked) }];
    }
    case 'delete': {
      const at = liveOpTarget(items, op.index, op.text);
      return at < 0 ? null : items.filter((_, i) => i !== at);
    }
    case 'reorder': {
      const from = liveOpTarget(items, op.from, op.text);
      const to = op.to ?? -1;
      if (from < 0 || to < 0 || to >= items.length || from === to) return null;
      const next = [...items];
      const [moved] = next.splice(from, 1);
      next.splice(to, 0, moved);
      return next;
    }
    case 'replace_items': {
      if (!Array.isArray(op.items)) return null;
      const mine = [...items];
      const next = op.items.map((it) => {
        const at = liveOpTarget(mine, null, it.text);
        const id = at >= 0 ? mine.splice(at, 1)[0].id : makeId();
        return { id, text: it.text, isChecked: Boolean(it.checked) };
      });
      // What the other one doesn't have may just not have reached them yet
      return [...next, ...mine];
    }
    default:
      return null;
  }
}
