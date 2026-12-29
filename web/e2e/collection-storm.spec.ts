import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import { badLine, createChecklist, createCollection, dice, inApp, openAsCloudUser, openAsGuest, shareCollection } from './support';

/*
 * Five devices of three people in one shared collection, all at once and over bad connections: they add lists, write in
 * each other's, tick and remove items, take lists out and put them back, delete them. In the end everyone has the same
 * lists, in the right place, with everything in them. Android's CollectionStormTest does the same with phones.
 * What happens follows from the seed. More of them: STORM_SEEDS=11,12,13 npx playwright test e2e/collection-storm.spec.ts
 */
const SEEDS = (process.env['STORM_SEEDS'] ?? '1,2').split(',').map(Number);
const STEPS = Number(process.env['STORM_STEPS'] ?? 10);

/** Whose each device is: the owner's two, a guest's two, and somebody without a cloud */
const PERSON = [0, 0, 1, 1, 2];

interface Made {
  title: string;
  device: number;
  inside: boolean;
  /** Taken out or put in: what others wrote in it at that very moment goes with their copy */
  moved: boolean;
  deleted: boolean;
  /** Written in by another device after it was deleted: then it may stay */
  mayStay: boolean;
  items: Map<string, { device: number; ticked: boolean; removed: boolean }>;
}

interface Seen {
  title: string;
  inside: boolean;
  items: string[];
}

const lists = (page: Page) =>
  inApp(page, (store) => {
    const trip = store.collections().find((c: any) => store.collectionLinks.linkFor(c));
    return store.notes().map((n: any) => ({
      title: n.title,
      inside: Boolean(trip) && n.collectionId === trip.id,
      items: n.rawMarkdown.split('\n').filter((l: string) => l.startsWith('- [')).map((l: string) => l.slice(3)),
    }));
  }) as Promise<Seen[]>;

/** Changes one line of a list as the editor would; false when the list or the line isn't there */
const edit = (page: Page, title: string, from: string | null, to: string | null) =>
  inApp(
    page,
    (store, a: { title: string; from: string | null; to: string | null }) => {
      const n = store.notes().find((x: any) => x.title === a.title);
      if (!n || n.canEdit === false) return false;
      const lines = n.rawMarkdown.trimEnd().split('\n');
      const at = a.from === null ? lines.length : lines.indexOf(a.from);
      if (at < 0) return false;
      lines.splice(at, a.from === null ? 0 : 1, ...(a.to === null ? [] : [a.to]));
      store.saveNote(store.links.withContent(n, { title: n.title, rawMarkdown: lines.join('\n') + '\n' }));
      return true;
    },
    { title, from, to }
  ) as Promise<boolean>;

const syncNow = (page: Page) =>
  inApp(page, async (store) => {
    await store.refreshDrive(true);
    await store.collectionLinks.syncAll();
    await store.links.syncAllShareLinks();
  });

for (const seed of SEEDS) {
  test(`everyone works in one shared collection at once (${seed})`, async ({ browser }) => {
    test.setTimeout(150_000);
    const random = dice(seed);
    const line = { bad: false };
    const cloud = (name: string, dropbox: boolean) => {
      const account = { displayName: name, email: `${name}${seed}@example.test` };
      return dropbox ? new FakeDropbox(account) : new FakeDrive(account);
    };
    const [hers, his] = [cloud('Olivia', seed % 2 === 0), cloud('Gus', seed % 4 > 1)];
    const owner = await openAsCloudUser(browser, hers);
    await createCollection(owner.page, 'Trip');
    await createChecklist(owner.page, 'Start', ['Tent']);
    const url = await shareCollection(owner.page);
    const people = [owner, await openAsCloudUser(browser, hers), await openAsCloudUser(browser, his), await openAsCloudUser(browser, his), await openAsGuest(browser)];
    const pages = people.map((p) => p.page);
    for (const i of [2, 4]) await pages[i].goto(url);
    // Your second device finds the collection by itself
    for (const p of pages) {
      await expect.poll(async () => (await syncNow(p).catch(() => {}), (await lists(p).catch(() => [])).filter((l) => l.inside).length), { timeout: 30_000 }).toBe(1);
      await badLine(p, random, line);
    }

    const made: Made[] = [];
    const log: string[] = [];
    const pick = <T>(all: T[]): T | undefined => all[Math.floor(random() * all.length)];
    line.bad = true;
    await Promise.all(
      pages.map(async (page, i) => {
        for (let step = 0; step < STEPS; step++) {
          const luck = random();
          const mine = made.filter((l) => l.device === i && !l.deleted);
          const name = `${i}-${step}`;
          if (luck < 0.25 || made.length === 0) {
            const inside = random() < 0.6;
            await inApp(
              page,
              (store, a: { title: string; item: string; inside: boolean }) => {
                const trip = store.collections().find((c: any) => store.collectionLinks.linkFor(c));
                void store.createNote('checklist', a.inside ? trip.id : null);
                const n = store.notes()[0];
                store.saveNote(store.links.withContent(n, { title: a.title, rawMarkdown: `${n.rawMarkdown.trimEnd()}\n- [ ] ${a.item}\n` }));
                store.editingNoteId.set(null);
              },
              { title: `L${name}`, item: `first${name}`, inside }
            );
            made.push({ title: `L${name}`, device: i, inside, moved: false, deleted: false, mayStay: false, items: new Map([[`first${name}`, { device: i, ticked: false, removed: false }]]) });
            log.push(`${i} adds L${name} ${inside ? 'in' : 'out'}`);
          } else if (luck < 0.75) {
            const here = await lists(page);
            const list = pick(made.filter((l) => here.some((h) => h.title === l.title)));
            const shown = here.find((h) => h.title === list?.title);
            // Only what this device wrote is ticked or removed here, so what must come out of it is known
            const open = shown && list && pick(shown.items.filter((x) => x.startsWith(' ') && list.items.get(x.slice(3))?.device === i));
            if (list && luck < 0.55) {
              if (await edit(page, list.title, null, `- [ ] item${name}`)) {
                list.items.set(`item${name}`, { device: i, ticked: false, removed: false });
                log.push(`${i} writes item${name} in ${list.title}`);
              } else continue;
            } else if (list && open) {
              const text = open.slice(3);
              const removes = luck > 0.66;
              if (await edit(page, list.title, `- [ ] ${text}`, removes ? null : `- [x] ${text}`)) {
                Object.assign(list.items.get(text)!, removes ? { removed: true } : { ticked: true });
                log.push(`${i} ${removes ? 'removes' : 'ticks'} ${text} in ${list.title}`);
              }
            }
            if (list?.deleted && list.device !== i) list.mayStay = true;
          } else if (luck < 0.88) {
            const list = pick(mine);
            if (list) {
              list.inside = !list.inside;
              list.moved = true;
              log.push(`${i} moves ${list.title} ${list.inside ? 'in' : 'out'}`);
              await inApp(
                page,
                (store, a: { title: string; inside: boolean }) => {
                  const trip = store.collections().find((c: any) => store.collectionLinks.linkFor(c));
                  return store.moves.move([store.notes().find((n: any) => n.title === a.title && n.shareLinkRole !== 'joined').id], a.inside ? trip.id : null, true);
                },
                { title: list.title, inside: list.inside }
              );
            }
          } else if (luck < 0.92) {
            const list = pick(mine);
            if (list) {
              list.deleted = true;
              log.push(`${i} deletes ${list.title}`);
              await inApp(page, (store, title: string) => store.deleteNote(store.notes().find((n: any) => n.title === title && n.shareLinkRole !== 'joined')), list.title);
            }
          } else await syncNow(page);
          await page.waitForTimeout(random() * 900);
        }
      })
    ).catch((e) => {
      throw new Error(`${e}\n${log.join('\n')}`);
    });
    line.bad = false;

    /** What is wrong, if anything */
    // Something lost is told before anything else that is wrong
    const wrong = async (): Promise<string> => {
      const lost: string[] = [];
      const odd: string[] = [];
      const missing = (want: string, has: string) => want.split(',').some((t) => t && !has.split(',').includes(t));
      const stays = made.filter((l) => !l.deleted);
      const maybe = new Set(made.filter((l) => l.mayStay).map((l) => l.title));
      for (const [i, page] of pages.entries()) {
        const here = (await lists(page)).filter((l) => l.title !== 'Start' && !maybe.has(l.title));
        const titles = (inside: boolean) => here.filter((l) => l.inside === inside).map((l) => l.title).sort().join();
        const inside = stays.filter((l) => l.inside).map((l) => l.title).sort().join();
        if (titles(true) !== inside) (missing(inside, titles(true)) ? lost : odd).push(`device ${i} has ${titles(true)} in Trip, not ${inside}`);
        const loose = stays.filter((l) => !l.inside && PERSON[l.device] === PERSON[i]).map((l) => l.title).sort().join();
        if (titles(false) !== loose) (missing(loose, titles(false)) ? lost : odd).push(`device ${i} has ${titles(false)} outside Trip, not ${loose}`);
        for (const l of here) {
          const list = made.find((m) => m.title === l.title);
          if (!list) continue;
          const texts = l.items.map((x) => x.slice(3));
          if (new Set(texts).size !== texts.length) odd.push(`device ${i} has items twice in ${l.title}: ${texts}`);
          for (const [text, item] of list.items) {
            if (list.moved && PERSON[item.device] !== PERSON[list.device]) continue;
            // Moved, and changed on your other device before that one heard of it: it stays, rather than getting lost
            const unsure = list.moved && item.device !== list.device;
            if (item.removed && texts.includes(text) && !unsure) odd.push(`device ${i} still has ${text} in ${l.title}`);
            if (!item.removed && !texts.includes(text)) lost.push(`device ${i} misses ${text} in ${l.title}`);
            else if (item.ticked && !item.removed && !l.items.includes(`x] ${text}`)) odd.push(`device ${i} has ${text} not ticked in ${l.title}`);
          }
        }
      }
      return [...lost, ...odd][0] ?? '';
    };
    await expect
      .poll(async () => (await Promise.all(pages.map((p) => syncNow(p).catch(() => {}))), await wrong()), { timeout: 60_000, message: log.join('\n') })
      .toBe('');
  });
}
