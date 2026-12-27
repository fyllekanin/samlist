import type { ShareContent } from './share-merge.util';

/*
 * A list with a link reaches a device two ways: through the person's cloud and through the link. A copy from the cloud
 * can be older than what the link says (someone removed an item while all your devices were off). Without knowing that,
 * what is in it looks added here, and goes out to everyone again. So each snapshot carries the ids of the versions that
 * led up to it (`versions`, oldest first): content found there is old news, not an edit. Entries are numbered ("12:<id>"), since a list
 * often gets back to what it was before (add something, remove it).
 *
 * MUST stay behaviour-identical to Android `data/sync/ShareVersions.kt` (cases: web/scripts/share-versions.parity.cases.json).
 */

const MAX_VERSIONS = 60;

/** Short id of a version (without personal flags), the same on every device */
export async function shareVersionId(c: ShareContent): Promise<string> {
  const bytes = new TextEncoder().encode(`${c.title.trim()}\n${c.rawMarkdown.trimEnd()}`);
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
  return btoa(String.fromCharCode(...digest.slice(0, 9))).replace(/\+/g, '-').replace(/\//g, '_');
}

const idOf = (entry: string) => entry.slice(entry.indexOf(':') + 1);

/** The versions with these ids added as the latest */
export function withVersions(versions: readonly string[], ids: readonly string[]): string[] {
  const next = [...versions];
  for (const id of ids) {
    const last = next.at(-1);
    if (last !== undefined && idOf(last) === id) continue;
    next.push(`${last === undefined ? 1 : parseInt(last, 10) + 1}:${id}`);
  }
  return next.slice(-MAX_VERSIONS);
}

/** Whether the link has had this content after `since`, the entry this device last synced (null, or no longer there: ever) */
export function hasVersion(versions: readonly string[], id: string, since: string | null): boolean {
  const from = since === null ? -1 : versions.indexOf(since);
  return versions.some((entry, i) => i > from && idOf(entry) === id);
}

/** The versions up to and including the latest with this content */
export function versionsUpTo(versions: readonly string[], id: string): string[] {
  return versions.slice(0, versions.map(idOf).lastIndexOf(id) + 1);
}
