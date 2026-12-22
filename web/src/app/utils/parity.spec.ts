// Runs the case files shared with Android, so the two implementations cannot drift apart:
//  - share-merge.parity.cases.json          <-> Android ShareSnapshotMergerTest.kt
//  - share-personal-flags.parity.cases.json <-> Android SharePersonalFlagsTest.kt
//  - share-link-records.parity.cases.json   <-> Android ShareLinkRecordsTest.kt
//  - grocery-aisles.parity.cases.json       <-> Android GroceryAisleClassifierTest.kt (with public/grocery/aisles.json)
//  - grocery-names.parity.cases.json        <-> Android GroceryItemFormatterTest.kt
//  - collection-links.parity.cases.json     <-> Android CollectionLinksTest.kt
//  - cloud-file-names.parity.cases.json     <-> Android CloudFileNamesTest.kt
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import {
  mergeCollectionRecordSets,
  mergeManifests,
  parseCollectionRecordSet,
  parseManifest,
  serializeCollectionRecordSet,
  serializeManifest,
} from './collection-links.util';
import { fileNameToTitle, titleToFileName } from './cloud-file-name.util';
import { buildGroceryAisleIndex, classifyWithIndex } from './grocery-aisles.util';
import { normalizeGroceryName } from './grocery.util';
import { mergeRecordSets, parseRecordSet, serializeRecordSet } from './share-link-records.util';
import { mergeShareSnapshots, withPersonalFlagsFrom, withoutPersonalFlags } from './share-merge.util';

const web = resolve(__dirname, '../../..');
const cases = (name: string): any[] => JSON.parse(readFileSync(resolve(web, 'scripts', name), 'utf8'));

describe('share merge (shared with Android)', () => {
  it.each(cases('share-merge.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(mergeShareSnapshots(c.base, c.local, c.remote)).toEqual(c.expected);
  });
});

describe('personal flags (shared with Android)', () => {
  it.each(cases('share-personal-flags.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(withoutPersonalFlags(c.raw)).toBe(c.stripped);
    expect(withPersonalFlagsFrom(c.raw, c.localRaw)).toBe(c.withLocalFlags);
  });
});

describe('share link records (shared with Android)', () => {
  it.each(cases('share-link-records.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const merged = mergeRecordSets(parseRecordSet(JSON.stringify(c.a)), parseRecordSet(JSON.stringify(c.b)), c.now);
    expect(serializeRecordSet(merged)).toBe(serializeRecordSet(parseRecordSet(JSON.stringify(c.expected))));
  });

  it('reads the compact format Android writes', () => {
    const parsed = parseRecordSet(
      '{"v":1,"owned":[{"roomId":"R9","key":"k","ownerToken":"t","driveFileId":null,"noteId":"n","changedAt":5}],"joined":[],"removed":{"R8":7}}'
    );
    expect(parsed.owned[0]?.roomId).toBe('R9');
    expect(parsed.owned[0]?.driveFileId).toBeNull();
    expect(parsed.removed['R8']).toBe(7);
  });
});

describe('grocery aisles (shared with Android)', () => {
  it('classifies every shared case like Android', () => {
    const index = buildGroceryAisleIndex(JSON.parse(readFileSync(resolve(web, 'public/grocery/aisles.json'), 'utf8')));
    const wrong = cases('grocery-aisles.parity.cases.json')
      .map((c) => ({ text: c.text, expected: c.aisle, got: classifyWithIndex(index, c.text) ?? 'other' }))
      .filter((r) => r.got !== r.expected);
    expect(wrong).toEqual([]);
  });
});

describe('grocery item keys (shared with Android)', () => {
  it.each(cases('grocery-names.parity.cases.json').map((c) => [JSON.stringify(c.text), c]))('%s', (_name, c) => {
    expect(normalizeGroceryName(c.text)).toBe(c.key);
  });
});

describe('Dropbox file names (shared with Android)', () => {
  it.each(cases('cloud-file-names.parity.cases.json').map((c) => [JSON.stringify(c.title), c]))('%s', (_name, c) => {
    expect(titleToFileName(c.title)).toBe(c.file);
    expect(fileNameToTitle(c.file)).toBe(c.back);
  });
});

describe('collection links (shared with Android)', () => {
  const file = JSON.parse(readFileSync(resolve(web, 'scripts', 'collection-links.parity.cases.json'), 'utf8'));
  const manifest = (m: any) => parseManifest(serializeManifest({ v: 1, ...m }));

  it.each((file.manifestMerge as any[]).map((c) => [c.name, c] as [string, any]))('index merge: %s', (_name, c: any) => {
    const merged = mergeManifests(manifest(c.local), manifest(c.remote), c.baseColor, c.now);
    expect(serializeManifest(merged)).toBe(serializeManifest(manifest(c.expected)));
  });

  it.each((file.manifestText as any[]).map((c) => [c.name, c] as [string, any]))('index text: %s', (_name, c: any) => {
    expect(serializeManifest({ v: 1, ...c.manifest })).toBe(c.text);
    expect(serializeManifest(parseManifest(c.text))).toBe(c.text);
  });

  it.each((file.recordMerge as any[]).map((c) => [c.name, c] as [string, any]))('records: %s', (_name, c: any) => {
    const merged = mergeCollectionRecordSets(parseCollectionRecordSet(JSON.stringify(c.a)), parseCollectionRecordSet(JSON.stringify(c.b)), c.now);
    expect(serializeCollectionRecordSet(merged)).toBe(serializeCollectionRecordSet(parseCollectionRecordSet(JSON.stringify(c.expected))));
  });
});
