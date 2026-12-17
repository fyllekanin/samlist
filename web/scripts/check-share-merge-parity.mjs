// Runs the shared merge cases against the Web implementations:
//  - share-merge.parity.cases.json        <-> Android ShareSnapshotMergerTest.kt
//  - share-link-records.parity.cases.json <-> Android ShareLinkRecordsTest.kt
//  - share-personal-flags.parity.cases.json <-> Android ShareSnapshotMergerTest.kt
//  - grocery-aisles.parity.cases.json     <-> Android GroceryAisleClassifierTest.kt (with public/grocery/aisles.json)
// Usage: node scripts/check-share-merge-parity.mjs   (from web/)
import { build } from 'esbuild';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const outDir = mkdtempSync(join(tmpdir(), 'samlist-merge-'));
const outFile = join(outDir, 'share-merge.mjs');
try {
  const entry = join(outDir, 'entry.ts');
  writeFileSync(
    entry,
    `export { mergeShareSnapshots, withoutPersonalFlags, withPersonalFlagsFrom } from ${JSON.stringify(resolve(here, '../src/app/utils/share-merge.util.ts'))};\n` +
      `export { mergeRecordSets, parseRecordSet, serializeRecordSet } from ${JSON.stringify(resolve(here, '../src/app/utils/share-link-records.util.ts'))};\n` +
      `export { buildGroceryAisleIndex, classifyWithIndex } from ${JSON.stringify(resolve(here, '../src/app/utils/grocery-aisles.util.ts'))};\n`
  );
  const result = await build({
    entryPoints: [entry],
    bundle: true,
    format: 'esm',
    platform: 'node',
    write: false,
  });
  writeFileSync(outFile, result.outputFiles[0].text);
  const {
    mergeShareSnapshots,
    withoutPersonalFlags,
    withPersonalFlagsFrom,
    mergeRecordSets,
    parseRecordSet,
    serializeRecordSet,
    buildGroceryAisleIndex,
    classifyWithIndex,
  } = await import(pathToFileURL(outFile).href);
  const cases = JSON.parse(readFileSync(resolve(here, 'share-merge.parity.cases.json'), 'utf8'));
  let failed = 0;
  for (const c of cases) {
    const got = mergeShareSnapshots(c.base, c.local, c.remote);
    const ok = got.title === c.expected.title && got.rawMarkdown === c.expected.rawMarkdown;
    if (!ok) {
      failed++;
      console.error(`FAIL: ${c.name}\n  expected ${JSON.stringify(c.expected)}\n  got      ${JSON.stringify(got)}`);
    } else {
      console.log(`ok: ${c.name}`);
    }
  }
  const flagCases = JSON.parse(readFileSync(resolve(here, 'share-personal-flags.parity.cases.json'), 'utf8'));
  for (const c of flagCases) {
    const stripped = withoutPersonalFlags(c.raw);
    const withFlags = withPersonalFlagsFrom(c.raw, c.localRaw);
    if (stripped !== c.stripped || withFlags !== c.withLocalFlags) {
      failed++;
      console.error(`FAIL (flags): ${c.name}\n  stripped ${JSON.stringify(stripped)}\n  withFlags ${JSON.stringify(withFlags)}`);
    } else {
      console.log(`ok (flags): ${c.name}`);
    }
  }
  const recordCases = JSON.parse(readFileSync(resolve(here, 'share-link-records.parity.cases.json'), 'utf8'));
  for (const c of recordCases) {
    const a = parseRecordSet(JSON.stringify(c.a));
    const b = parseRecordSet(JSON.stringify(c.b));
    const got = serializeRecordSet(mergeRecordSets(a, b, c.now));
    const want = serializeRecordSet(parseRecordSet(JSON.stringify(c.expected)));
    if (got !== want) {
      failed++;
      console.error(`FAIL (records): ${c.name}\n  expected ${want}\n  got      ${got}`);
    } else {
      console.log(`ok (records): ${c.name}`);
    }
  }
  // Must read the compact format Android writes
  const fromAndroid =
    '{"v":1,"owned":[{"roomId":"R9","key":"k","ownerToken":"t","driveFileId":null,"noteId":"n","changedAt":5}],"joined":[],"removed":{"R8":7}}';
  const parsed = parseRecordSet(fromAndroid);
  if (parsed.owned[0]?.roomId !== 'R9' || parsed.owned[0]?.driveFileId !== null || parsed.removed['R8'] !== 7) {
    failed++;
    console.error('FAIL (records): cannot parse Android-format file');
  } else {
    console.log('ok (records): parses Android-format file');
  }
  const aisles = buildGroceryAisleIndex(JSON.parse(readFileSync(resolve(here, '../public/grocery/aisles.json'), 'utf8')));
  const aisleCases = JSON.parse(readFileSync(resolve(here, 'grocery-aisles.parity.cases.json'), 'utf8'));
  let aisleFailed = 0;
  for (const c of aisleCases) {
    const got = classifyWithIndex(aisles, c.text) ?? 'other';
    if (got !== c.aisle) {
      aisleFailed++;
      console.error(`FAIL (aisles): ${JSON.stringify(c.text)} expected ${c.aisle}, got ${got}`);
    }
  }
  failed += aisleFailed;
  console.log(`${aisleFailed ? 'FAIL' : 'ok'} (aisles): ${aisleCases.length - aisleFailed}/${aisleCases.length} items`);
  if (failed) process.exit(1);
} finally {
  rmSync(outDir, { recursive: true, force: true });
}
