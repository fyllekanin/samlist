import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { FakeDrive } from './fakes/fake-drive';
import { createChecklist, createShareLink, openAsCloudUser, openAsGuest, openList } from './support';

/*
 * Several people changing one shared list at the same moment, over slow connections that sometimes fail. Whatever the
 * order: everyone ends up with the same list, nothing lost, nothing twice, nothing back that was removed.
 * What happens follows from the seed. More of them: STORM_SEEDS=11,12,13 STORM_STEPS=40 npx playwright test e2e/storm.spec.ts
 */
const SEEDS = (process.env['STORM_SEEDS'] ?? '1,2').split(',').map(Number);
const STEPS = Number(process.env['STORM_STEPS'] ?? 12);

function dice(seed: number): () => number {
  let a = seed * 0x9e3779b9;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** A phone on a bad line: every call to the relay takes a while, some never arrive, some answers get lost */
async function badLine(page: Page, random: () => number, on: { bad: boolean }): Promise<void> {
  await page.context().route(/localhost:8787\/share\//, async (route) => {
    if (!on.bad) return route.continue().catch(() => {});
    await new Promise((r) => setTimeout(r, random() * 1500));
    const luck = random();
    if (luck < 0.08) return route.abort().catch(() => {});
    if (luck < 0.14) {
      // It arrived, but the answer didn't
      await route.fetch().catch(() => {});
      return route.abort().catch(() => {});
    }
    return route.continue().catch(() => {});
  });
}

const rows = async (page: Page) => {
  const done = page.getByTestId('done-toggle');
  if ((await done.isVisible()) && (await done.getAttribute('aria-expanded')) !== 'true') await done.click();
  return page.getByTestId('list-item').evaluateAll((all) =>
    all.map((r) => `${r.getAttribute('data-checked') === 'true' ? 'x' : ' '} ${(r.querySelector('textarea') as HTMLTextAreaElement | null)?.value ?? r.querySelector('.nx-inline-text')?.textContent?.trim()}`)
  );
};

for (const seed of SEEDS) {
  test(`everyone changes the list at once, on bad connections (${seed})`, async ({ browser }) => {
    test.setTimeout(90_000);
    const random = dice(seed);
    const line = { bad: false };
    const account = { displayName: 'Anna', email: `anna${seed}@example.test` };
    const cloud = seed % 2 ? new FakeDropbox(account) : new FakeDrive(account);
    const anna = await openAsCloudUser(browser, cloud);
    const start = Array.from({ length: 12 }, (_, i) => `start${i}`);
    await createChecklist(anna.page, 'Storm', start);
    const link = await createShareLink(anna.page);
    await expect.poll(() => cloud.fileContaining('start11')).toBeTruthy();
    // Half of the times the phone opens the list before it can know about the link, else after
    if (seed % 4 > 1) await expect.poll(() => [...cloud.files().keys()].concat(cloud.fileContaining('"owned"') ?? '').join().includes('ownerToken')).toBe(true);
    const annasPhone = await openAsCloudUser(browser, cloud);
    await openList(annasPhone.page, 'Storm');
    const guests = [await openAsGuest(browser), await openAsGuest(browser)];
    for (const g of guests) await g.page.goto(link);
    const people = [anna, annasPhone, ...guests].map((p) => p.page);
    for (const p of people) {
      await expect(p.getByTestId('list-item')).toHaveCount(12);
      p.setDefaultTimeout(5000);
      await badLine(p, random, line);
    }

    // Each works on things of their own, so what the outcome must be is known; the list and the moment are shared
    const expected = new Map<string, boolean>(start.map((s) => [s, false]));
    const row = (p: Page, text: string) => p.getByTestId('list-item').and(p.locator(`:has([aria-label="${text}"])`)).first();
    const log: string[] = [];
    line.bad = true;
    await Promise.all(
      people.map(async (page, who) => {
        const mine = start.filter((_, i) => i % 4 === who);
        for (let step = 0; step < STEPS; step++) {
          const luck = random();
          const at = Math.floor(random() * mine.length);
          const text = mine[at];
          log.push(`${who} ${step} ${luck.toFixed(2)} ${text}`);
          if (luck < 0.45 || !text) {
            const name = `new${who}-${step}`;
            const field = page.getByTestId('add-item-input');
            await field.pressSequentially(name, { delay: random() * 40 });
            await expect(field).toHaveValue(name, { timeout: 2000 }); // nobody else's change may touch what is being typed
            await field.press('Enter');
            mine.push(name);
            expected.set(name, false);
          } else if (luck < 0.65) {
            await row(page, text).getByRole('checkbox').click();
            expected.set(text, true);
            mine.splice(at, 1);
          } else if (luck < 0.8) {
            await row(page, text).getByRole('button', { name: `Delete ${text}` }).click();
            expected.delete(text);
            mine.splice(at, 1);
          } else if (luck < 0.92) {
            const field = row(page, text).locator('textarea');
            await field.click();
            // By keyboard, as people do: what is typed must stay in this row, whatever others change meanwhile
            await page.keyboard.press('End');
            await page.keyboard.type('-edited', { delay: random() * 60 });
            await page.keyboard.press('Enter');
            mine[at] = `${text}-edited`;
            expected.delete(text);
            expected.set(mine[at], false);
          } else {
            const handle = row(page, text).getByTestId('drag-handle');
            await handle.focus();
            await handle.press(random() < 0.5 ? 'ArrowUp' : 'ArrowDown');
          }
          await page.waitForTimeout(random() * 700);
        }
      })
    ).catch((e) => {
      throw new Error(`${e}\n${log.slice(-12).join('\n')}`);
    });
    line.bad = false;

    const want = [...expected].map(([text, done]) => `${done ? 'x' : ' '} ${text}`).sort();
    for (const [who, p] of people.entries()) {
      await expect.poll(async () => (await rows(p)).sort(), { message: `person ${who}`, timeout: 35_000 }).toEqual(want);
    }
    const file = () => (cloud.fileContaining('start') ?? cloud.fileContaining('new') ?? '').split('\n').filter((l) => l.startsWith('- ['));
    await expect.poll(() => file().map((l) => `${l[3]} ${l.slice(6)}`).sort(), { message: 'the file', timeout: 20_000 }).toEqual(want);
    // The order too
    const order = (await rows(people[0])).join('\n');
    for (const p of people) await expect.poll(async () => (await rows(p)).join('\n'), { message: 'same order' }).toBe(order);
  });
}
