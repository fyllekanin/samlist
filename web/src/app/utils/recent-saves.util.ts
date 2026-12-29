import { mergeCloudCopies, type ShareContent } from './share-merge.util';

const REMEMBER_MS = 10_000;

/*
 * What this device changed with its saves of the last moments. Google Drive can't refuse a save when the file has just
 * changed (and app versions up to 1.8.0 don't ask Dropbox to), so another device of the same person can save right over
 * them. What was changed here is then done again on what it saved: added, removed, ticked off.
 *
 * MUST stay behaviour-identical to Android `data/sync/RecentSaves.kt` (cases: web/scripts/recent-saves.parity.cases.json).
 */
export class RecentSaves {
  private readonly saves = new Map<string, { at: number; start: ShareContent; saved: ShareContent }[]>();
  private readonly restored = new Map<string, ShareContent>();

  /** `saved` is in the cloud now; `start` is what the cloud had before those changes */
  saved(fileId: string, start: ShareContent, saved: ShareContent, now = Date.now()): void {
    // Only puts something back: counted as new, two devices that disagree would go on overruling each other
    const back = this.restored.get(fileId);
    if (back && back.title === saved.title && back.rawMarkdown === saved.rawMarkdown) return;
    const recent = (this.saves.get(fileId) ?? []).filter((s) => now - s.at < REMEMBER_MS);
    this.saves.set(fileId, [...recent, { at: now, start, saved }]);
  }

  has(fileId: string, now = Date.now()): boolean {
    return (this.saves.get(fileId) ?? []).some((s) => now - s.at < REMEMBER_MS);
  }

  /** What another device saved over them, with those changes in it again. Running text stays as it is. */
  putBack(fileId: string, cloud: ShareContent, now = Date.now()): ShareContent {
    let both: ShareContent = { title: cloud.title, rawMarkdown: cloud.rawMarkdown };
    for (const s of this.saves.get(fileId) ?? []) if (now - s.at < REMEMBER_MS) both = mergeCloudCopies(s.start, s.saved, both) ?? both;
    if (both.title !== cloud.title || both.rawMarkdown !== cloud.rawMarkdown) this.restored.set(fileId, both);
    return both;
  }
}
