import type { BrowserContext } from '@playwright/test';

/** What a scenario can break, whichever cloud it runs against */
export type CloudOp = 'list' | 'get' | 'download' | 'upload' | 'move' | 'delete';

/** One account in a faked cloud; install it on several browser contexts to simulate one person's devices. */
export interface FakeCloud {
  /** No connection (Playwright's own offline mode doesn't reach requests answered by a route). */
  offline: boolean;
  /** Skips `after` calls of this kind, then answers the next `times` with an error status. */
  failNext(op: CloudOp, status: number, times?: number, after?: number): void;
  /** Slow connection: calls are answered with what was true when they were made, once released. */
  hold(op: CloudOp): () => void;
  install(context: BrowserContext): Promise<void>;
  /** Files outside the trash, path → content. */
  files(): Map<string, string>;
  fileContaining(text: string): string | undefined;
  /** As if deleted on another device or in the cloud's own app */
  deleteElsewhere(path: string): void;
  editElsewhere(path: string, change: (content: string) => string): void;
}
