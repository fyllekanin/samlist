// Runs the case files shared with Android, so the two implementations cannot drift apart:
//  - share-merge.parity.cases.json          <-> Android ShareSnapshotMergerTest.kt
//  - share-personal-flags.parity.cases.json <-> Android SharePersonalFlagsTest.kt
//  - own-flags.parity.cases.json            <-> Android SharePersonalFlagsTest.kt
//  - share-link-records.parity.cases.json   <-> Android ShareLinkRecordsTest.kt
//  - grocery-aisles.parity.cases.json       <-> Android GroceryAisleClassifierTest.kt (with public/grocery/aisles.json)
//  - grocery-names.parity.cases.json        <-> Android GroceryItemFormatterTest.kt
//  - collection-links.parity.cases.json     <-> Android CollectionLinksTest.kt
//  - move-plan.parity.cases.json            <-> Android MovePlanTest.kt
//  - cloud-file-names.parity.cases.json     <-> Android CloudFileNamesTest.kt
//  - add-many.parity.cases.json              <-> Android AddManyParserTest.kt
//  - live-ops.parity.cases.json              <-> Android LiveListOpsTest.kt
//  - share-versions.parity.cases.json        <-> Android ShareVersionsTest.kt
//  - check-marks.parity.cases.json          <-> Android CheckMarksTest.kt
//  - gone-items.parity.cases.json           <-> Android GoneItemsTest.kt
//  - recent-saves.parity.cases.json         <-> Android RecentSavesTest.kt
//  - row-ids.parity.cases.json              <-> Android RowIdsTest.kt
//  - cloud-merge.parity.cases.json          <-> Android CloudMergeTest.kt
//  - groups.parity.cases.json               <-> Android ListGroupsTest.kt
//  - amounts.parity.cases.json              <-> Android AmountsTest.kt
//  - grocery-suggestions.parity.cases.json  <-> Android GroceryHistoryTest.kt
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { parseAddMany } from './add-many.util';
import { stepAmount, unitChoices, withUnit } from './amount.util';
import { checkMarks, readCheckMarks } from './check-marks.util';
import {
  linkOfFile, linkOnItsWay,
  mergeCollectionRecordSets,
  mergeManifests,
  parseCollectionRecordSet,
  parseManifest,
  serializeCollectionRecordSet,
  serializeManifest,
} from './collection-links.util';
import { fileNameToTitle, noteFileToTitle, titleToFileName } from './cloud-file-name.util';
import { GroceryHistory, grocerySuggestions } from './grocery-history.util';
import { buildGroceryAisleIndex, classifyWithIndex } from './grocery-aisles.util';
import { GoneItems } from './gone-items.util';
import { addPosition, moveBefore, sortInGroups } from './groups.util';
import { normalizeGroceryName, parsePlainItem, parseQuickGroceryInput, withAmount } from './grocery.util';
import { applyLiveItemOp } from './live-op.util';
import { canMoveList, planMove, stopsLink } from './move-plan.util';
import { dropDuplicateOwned, mergeRecordSets, parseRecordSet, serializeRecordSet } from './share-link-records.util';
import { parseMarkdown, serializeMarkdown } from './markdown.util';
import { mergeCloudCopies, mergeShareSnapshots, mergeWithoutBase, withOwnFlags, withPersonalFlagsFrom, withoutPersonalFlags } from './share-merge.util';
import { RecentSaves } from './recent-saves.util';
import { keepRowIds, rememberCloudVersion } from './row-ids.util';
import { hasVersion, shareVersionId, versionsUpTo, withVersions } from './share-versions.util';

const web = resolve(__dirname, '../../..');
const cases = (name: string): any[] => JSON.parse(readFileSync(resolve(web, 'scripts', name), 'utf8'));

describe('share merge (shared with Android)', () => {
  it.each(cases('share-merge.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const merged = c.base ? mergeShareSnapshots(c.base, c.local, c.remote) : mergeWithoutBase(c.local, c.remote, c.localIsNewer);
    expect(merged).toEqual(c.expected);
  });
});

describe('saves another device saved over (shared with Android)', () => {
  const list = (items: string) => ({ title: 'List', rawMarkdown: `<!-- samlist:type=checklist -->\n${items}` });
  it.each(cases('recent-saves.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const recent = new RecentSaves();
    for (const [at, start, saved] of c.saves) recent.saved('file', list(start), list(saved), at);
    expect(recent.putBack('file', list(c.cloud), c.later).rawMarkdown.trimEnd()).toBe(list(c.result).rawMarkdown.trimEnd());
  });

  it('two devices that disagree do not go on forever', () => {
    const [one, two] = [new RecentSaves(), new RecentSaves()];
    one.saved('file', list(''), { ...list(''), title: 'One' }, 0);
    two.saved('file', list(''), { ...list(''), title: 'Two' }, 0);
    let cloud = one.putBack('file', { ...list(''), title: 'Two' }, 1000);
    one.saved('file', { ...list(''), title: 'Two' }, cloud, 1000);
    cloud = two.putBack('file', cloud, 9000);
    two.saved('file', list(''), cloud, 9000);
    expect(one.putBack('file', cloud, 11_000)).toEqual(cloud);
    expect(two.putBack('file', cloud, 11_000)).toEqual(cloud);
  });
});

describe('amounts (shared with Android)', () => {
  const all = JSON.parse(readFileSync(resolve(web, 'scripts/amounts.parity.cases.json'), 'utf8'));
  it.each<any>(all.typed)('typed: $text', (c) => {
    const p = parseQuickGroceryInput(c.text, c.lang);
    expect([p.name, p.quantity ?? null]).toEqual([c.name, c.amount]);
  });
  it.each<any>(all.plain)('in an ordinary list: $text', (c) => {
    const p = parsePlainItem(c.text);
    expect([p.name, p.quantity ?? null, p.note ?? null]).toEqual([c.name, c.amount, c.note]);
  });
  it('steps, units and writing it down', () => {
    for (const c of all.step) expect([c.amount, stepAmount(c.amount, c.up, c.lang)]).toEqual([c.amount, c.expected]);
    for (const c of all.unit) {
      const choice = unitChoices(c.lang).find((u) => u[0] === c.choice)!;
      expect(withUnit(c.amount, choice, c.lang)).toBe(c.expected);
    }
    for (const c of all.set) expect(withAmount(c.text, c.amount, c.grocery)).toBe(c.expected);
    for (const [lang, units] of Object.entries(all.choices)) expect(unitChoices(lang).map((u) => u.join('/'))).toEqual(units);
  });
});

describe('versions behind a link (shared with Android)', () => {
  const all = JSON.parse(readFileSync(resolve(web, 'scripts/share-versions.parity.cases.json'), 'utf8'));
  it('ids, order and what is old news', async () => {
    for (const c of all.ids) expect(await shareVersionId(c)).toBe(c.id);
    for (const c of all.add) expect(withVersions(c.versions, c.added)).toEqual(c.expected);
    for (const c of all.has) expect(hasVersion(c.versions, c.id, c.since)).toBe(c.expected);
    for (const c of all.upTo) expect(versionsUpTo(c.versions, c.id)).toEqual(c.expected);
    expect(withVersions(Array.from({ length: 60 }, (_, i) => `${i}`), ['new'])).toHaveLength(60);
  });
});

describe('add many (shared with Android)', () => {
  it.each(cases('add-many.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(parseAddMany(c.raw, c.and).map((r) => (r.on ? '+' : '-') + r.text)).toEqual(c.rows);
  });
});

describe('live messages (shared with Android)', () => {
  it.each(cases('live-ops.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const items = c.items.map((t: string, i: number) => ({ id: `${i}`, text: t.replace(/^\+/, ''), isChecked: t.startsWith('+') }));
    const after = applyLiveItemOp(items, c.op);
    expect(after && after.map((i) => (i.isChecked ? '+' : '') + i.text)).toEqual(c.expected);
  });
});

describe('moving lists (shared with Android)', () => {
  it.each(cases('move-plan.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(planMove(c.lists, c.toShared)).toEqual(c.plan);
    expect(c.lists.map(canMoveList)).toEqual(c.canMove);
    expect(c.lists.map((l: any) => stopsLink(l, false))).toEqual(c.stopsIfKeep);
    expect(c.lists.map((l: any) => stopsLink(l, true))).toEqual(c.stopsIfStop);
  });
});

describe('personal flags (shared with Android)', () => {
  it.each(cases('share-personal-flags.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(withoutPersonalFlags(c.raw)).toBe(c.stripped);
    expect(withPersonalFlagsFrom(c.raw, c.localRaw)).toBe(c.withLocalFlags);
  });
  it.each(cases('own-flags.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(withOwnFlags(c.raw, c.mine, c.base, c.cloud, c.unsaved)).toBe(c.result);
  });
});

describe('share link records (shared with Android)', () => {
  it.each(cases('share-link-records.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    let merged = mergeRecordSets(parseRecordSet(JSON.stringify(c.a)), parseRecordSet(JSON.stringify(c.b)), c.now);
    if (c.dropDuplicates) merged = dropDuplicateOwned(merged, c.now).set;
    expect(serializeRecordSet(merged)).toBe(serializeRecordSet(parseRecordSet(JSON.stringify(c.expected))));
  });

  it('a link taken over from an index stays on this device and gives way to a real one', () => {
    const link = (roomId: string, ownerToken: string, changedAt: number) => ({ roomId, key: 'k', ownerToken, driveFileId: 'f', noteId: 'n', changedAt });
    const set = (...owned: ReturnType<typeof link>[]) => ({ v: 1 as const, owned, joined: [], removed: {} });
    expect(serializeRecordSet(set(link('A', '', 9)))).toBe(serializeRecordSet(set()));
    expect(mergeRecordSets(set(link('A', '', 9)), set(link('A', 't', 5)), 10).owned[0]?.ownerToken).toBe('t');
    const { set: kept, dropped } = dropDuplicateOwned(set(link('A', '', 9), link('B', 't', 5)), 10);
    expect(kept.owned.map((o) => o.roomId)).toEqual(['B']);
    expect(dropped.map((o) => o.roomId)).toEqual(['A']);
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

  it('a list without a title comes back without one', () => {
    const names = ['Food.md', 'Untitled Note.md', 'Untitled Note (2).md', 'Untitled Note to self.md'];
    expect(names.map(noteFileToTitle)).toEqual(['Food', '', '', 'Untitled Note to self']);
  });
});

describe('collection links (shared with Android)', () => {
  const file = JSON.parse(readFileSync(resolve(web, 'scripts', 'collection-links.parity.cases.json'), 'utf8'));
  const manifest = (m: any) => parseManifest(serializeManifest({ v: 1, ...m }));

  it.each((file.linkOnItsWay as any[]).map((c) => [c.name, c] as [string, any]))('link on its way: %s', (_name, c: any) => {
    expect(linkOnItsWay(manifest(c.manifest), c.fileId, c.now)).toBe(c.expected);
  });

  it.each((file.linkOfFile as any[]).map((c) => [c.name, c] as [string, any]))('link of a file: %s', (_name, c: any) => {
    expect(linkOfFile(manifest(c.manifest), c.fileId)?.roomId ?? null).toBe(c.expected);
  });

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

describe('own groups in a list (shared with Android)', () => {
  const all = JSON.parse(readFileSync(resolve(web, 'scripts/groups.parity.cases.json'), 'utf8'));
  const items = (texts: string[]) => texts.map((t) => ({ id: t, text: t.replace(/^\[x] /, ''), isChecked: t.startsWith('[x] ') }));
  const names = (list: { text: string; isChecked: boolean }[]) => list.map((i) => (i.isChecked ? `[x] ${i.text}` : i.text));
  it.each<any>(all.parse)('file: $name', (c) => {
    const parsed = parseMarkdown(c.raw);
    expect(names(parsed.items)).toEqual(c.items);
    expect(serializeMarkdown(parsed.type, { items: parsed.items })).toBe(c.saved);
  });
  it.each<any>(all.add)('add: $name', (c) => expect(addPosition(items(c.items), c.group)).toBe(c.at));
  it.each<any>(all.move)('move: $name', (c) => expect(names(moveBefore(items(c.items), c.id, c.before))).toEqual(c.result));
  it.each<any>(all.sort)('sort: $name', (c) =>
    expect(names(sortInGroups(items(c.items), (a, b) => (a.text < b.text ? -1 : a.text > b.text ? 1 : 0)))).toEqual(c.result));
});

describe('who ticked it off (shared with Android)', () => {
  const header = '<!-- samlist:type=checklist -->\n';
  const marks = (names: Record<string, string>) => Object.fromEntries(Object.entries(names).map(([k, name]) => [k, { name, by: 'x' }]));
  it.each(cases('check-marks.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    expect(checkMarks(header + c.now, header + c.before, marks(c.marks), c.me && { name: c.me, by: 'x' })).toEqual(marks(c.result));
  });
  it('reads only what makes sense', () => {
    expect(readCheckMarks(undefined)).toBeNull();
    expect(readCheckMarks([])).toBeNull();
    expect(readCheckMarks({ a: { name: 'Anna', by: '1' }, b: 'Eva', c: null, d: { name: 1, by: '2' } })).toEqual({ a: { name: 'Anna', by: '1' } });
  });
});

describe('added and removed before anyone knew (shared with Android)', () => {
  const header = '<!-- samlist:type=checklist -->\n';
  it.each(cases('gone-items.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const gone = new GoneItems();
    gone.changed('room', header + c.before, header + c.after, header + c.known, 0);
    expect(gone.without('room', header + c.remote, header + c.common, header + c.local, c.later)).toBe(header + c.result);
  });
});

describe('rows keep their identity (shared with Android)', () => {
  const all = JSON.parse(readFileSync(resolve(web, 'scripts/row-ids.parity.cases.json'), 'utf8'));
  it.each<any>(all.cases)('$name', (c) => {
    const old = c.old.map((text: string, i: number) => ({ id: `${i}`, text, isChecked: false }));
    const kept = keepRowIds(old, c.new.map((text: string) => ({ id: 'new', text, isChecked: false })));
    expect(kept.map((i) => i.text)).toEqual(c.new);
    expect(kept.map((i) => (i.id === 'new' ? null : Number(i.id)))).toEqual(c.kept);
  });
});

describe('one list changed on two devices (shared with Android)', () => {
  it.each(cases('cloud-merge.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const list = (items: string, flags = '') => ({ title: 'L', rawMarkdown: `<!-- samlist:type=${c.type ?? 'checklist'}${flags} -->\n${items}` });
    const both = mergeCloudCopies(list(c.base, c.baseFlags), list(c.local, c.localFlags), list(c.remote, c.remoteFlags));
    expect(both && { ...both, rawMarkdown: both.rawMarkdown.trimEnd() }).toEqual(c.result && list(c.result, c.resultFlags));
  });

  it('remembers what the cloud had at the first change only', () => {
    const note = (rawMarkdown: string, more = {}) => ({ id: 'n', title: 'L', rawMarkdown, driveMd5Checksum: 'x', ...more }) as any;
    const [first] = rememberCloudVersion([note('a')], [note('b')], () => false);
    expect(first.cloudBase).toEqual({ title: 'L', rawMarkdown: 'a', checksum: 'x' });
    const [second] = rememberCloudVersion([first], [{ ...first, rawMarkdown: 'c' }], () => true);
    expect(second.cloudBase?.rawMarkdown).toBe('a');
    // Changed by an older version of the app already: not known what it started from
    expect(rememberCloudVersion([note('b')], [note('c')], () => true)[0].cloudBase).toBeUndefined();
  });
});

describe('what to buy again (shared with Android)', () => {
  const DAY = 24 * 60 * 60_000;
  it.each(cases('grocery-suggestions.parity.cases.json').map((c) => [c.name, c]))('%s', (_name, c) => {
    const history: GroceryHistory = {};
    for (const h of c.history) {
      history[normalizeGroceryName(h.name)] = {
        name: h.name,
        count: h.count,
        addedAt: h.added * DAY,
        checkedAt: h.checked === undefined ? undefined : h.checked * DAY,
        favorite: h.favorite,
        everyDays: h.every,
      };
    }
    const { due, favorites } = grocerySuggestions(history, c.onList, c.now * DAY);
    expect({ due: due.map((i) => i.name), favorites: favorites.map((i) => i.name) }).toEqual({ due: c.due, favorites: c.favorites });
  });
});
