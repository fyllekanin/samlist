/** Checksums the clouds publish for a file, worked out here: the same means there is nothing new to download. */

const DROPBOX_BLOCK = 4 * 1024 * 1024;

const hex = (buf: ArrayBuffer) => Array.from(new Uint8Array(buf), (b) => b.toString(16).padStart(2, '0')).join('');

/** Google Drive's `sha256Checksum` */
export async function driveContentHash(text: string): Promise<string> {
  return hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
}

/** What an upload sent, to recognize its file by; `hash` (as Dropbox counts it) is null for a folder */
export interface StartedUpload {
  title: string;
  hash: string | null;
}

/** Dropbox's `content_hash`: SHA-256 of the SHA-256 of every 4 MB */
export async function dropboxContentHash(text: string): Promise<string> {
  const bytes = new TextEncoder().encode(text);
  const blocks: Uint8Array[] = [];
  for (let i = 0; i < bytes.length; i += DROPBOX_BLOCK) {
    blocks.push(new Uint8Array(await crypto.subtle.digest('SHA-256', bytes.slice(i, i + DROPBOX_BLOCK))));
  }
  const all = new Uint8Array(blocks.length * 32);
  blocks.forEach((b, i) => all.set(b, i * 32));
  return hex(await crypto.subtle.digest('SHA-256', all));
}
