import { describe, expect, it } from 'vitest';
import { driveContentHash, dropboxContentHash } from './content-hash.util';

describe('content hashes', () => {
  it('match the checksums the clouds publish', async () => {
    expect(await driveContentHash('abc')).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
    // SHA-256 of the 32 bytes above
    expect(await dropboxContentHash('abc')).toBe('4f8b42c22dd3729b519ba6f68d2da7cc5b2d606d05daed5ad5128cc03e6c6358');
  });

  it('differ for any other text, also in letters beyond ASCII', async () => {
    expect(await dropboxContentHash('Mjölk')).not.toBe(await dropboxContentHash('Mjolk'));
    expect(await dropboxContentHash('')).toBe(await driveContentHash(''));
  });
});
