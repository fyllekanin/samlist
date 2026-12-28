import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createList, createShareLink, openAsCloudUser, openAsGuest, openList } from './support';

const anna = () => new FakeDropbox({ displayName: 'Anna', email: 'anna@example.test' });

/** Everything in the open list from top to bottom, groups as "# name" */
const rows = (page: Page) =>
  page.locator('[data-sort-id]').evaluateAll((els) =>
    els.map((el) => ('sortGroup' in (el as HTMLElement).dataset ? '# ' : '') + el.querySelector('textarea')!.value));

async function drag(page: Page, name: string, to: string, edge: 'above' | 'below'): Promise<void> {
  const row = (text: string) => page.locator('[data-sort-id]').filter({ has: page.getByRole('button', { name: `Drag to move: ${text}`, exact: true }) });
  const from = (await row(name).getByTestId('drag-handle').boundingBox())!;
  const target = (await row(to).boundingBox())!;
  const x = from.x + from.width / 2;
  await page.mouse.move(x, from.y + from.height / 2);
  await page.mouse.down();
  await page.mouse.move(x, from.y + from.height / 2 + 8);
  await page.mouse.move(x, edge === 'above' ? target.y + 4 : target.y + target.height - 4, { steps: 8 });
  await page.mouse.up();
}

async function newGroup(page: Page, name: string): Promise<void> {
  await page.getByTestId('new-group').click();
  await page.getByTestId('new-group-name').fill(name);
  await page.getByTestId('new-group-name').press('Enter');
  await expect(page.getByTestId('add-item-input')).toBeFocused();
}

test('items are dragged into place, and it is saved', async ({ browser }) => {
  const box = anna();
  const { page } = await openAsCloudUser(browser, box);
  await createChecklist(page, 'Trip', ['One', 'Two', 'Three', 'Four']);
  await drag(page, 'Four', 'One', 'above');
  await expect.poll(() => rows(page)).toEqual(['Four', 'One', 'Two', 'Three']);
  await drag(page, 'Four', 'Two', 'below');
  await expect.poll(() => rows(page)).toEqual(['One', 'Two', 'Four', 'Three']);
  // Letting go is not a tap: no arrows
  await expect(page.getByTestId('move-up')).toHaveCount(0);
  await expect.poll(() => box.fileContaining('One')).toMatch(/One\n.*Two\n.*Four\n.*Three/);

  // Escape puts it back
  const handle = page.getByRole('button', { name: 'Drag to move: One', exact: true });
  const at = (await handle.boundingBox())!;
  await page.mouse.move(at.x + 5, at.y + 5);
  await page.mouse.down();
  await page.mouse.move(at.x + 5, at.y + 120, { steps: 4 });
  await page.keyboard.press('Escape');
  await page.mouse.up();
  await expect.poll(() => rows(page)).toEqual(['One', 'Two', 'Four', 'Three']);
});

test('without dragging: a tap on the handle, or the arrow keys', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, anna());
  await createChecklist(page, 'Trip', ['One', 'Two', 'Three']);
  await page.getByRole('button', { name: 'Drag to move: Three', exact: true }).click();
  await page.getByTestId('move-up').click();
  await expect.poll(() => rows(page)).toEqual(['One', 'Three', 'Two']);
  await page.getByRole('button', { name: 'Drag to move: One', exact: true }).focus();
  await page.keyboard.press('ArrowDown');
  await expect.poll(() => rows(page)).toEqual(['Three', 'One', 'Two']);
  await expect(page.getByRole('button', { name: 'Drag to move: One', exact: true })).toBeFocused();
  await page.keyboard.press('ArrowDown');
  await expect.poll(() => rows(page)).toEqual(['Three', 'Two', 'One']);
});

for (const type of ['checklist', 'bullet'] as const) {
  test(`own groups in a ${type}`, async ({ browser }) => {
    const box = anna();
    const { page } = await openAsCloudUser(browser, box);
    await createList(page, type, 'Packing');
    await addItem(page, 'Passport');
    await newGroup(page, 'Clothes');
    await addItem(page, 'Socks');
    await newGroup(page, 'Tent');
    await addItem(page, 'Pegs');
    await addItem(page, 'Socks'); // the same thing in another group is fine
    await expect.poll(() => rows(page)).toEqual(['Passport', '# Clothes', 'Socks', '# Tent', 'Pegs', 'Socks']);

    // Straight into a group further up, until told otherwise
    await page.getByTestId('list-group').first().getByTestId('add-to-group').click();
    await expect(page.getByTestId('adding-to-group')).toHaveText(/Clothes/);
    await addItem(page, 'Hat');
    await addItem(page, 'Gloves');
    await page.getByTestId('adding-to-group').click();
    await addItem(page, 'Rope');
    const all = ['Passport', '# Clothes', 'Socks', 'Hat', 'Gloves', '# Tent', 'Pegs', 'Socks', 'Rope'];
    await expect.poll(() => rows(page)).toEqual(all);
    await expect.poll(() => box.fileContaining('Passport')).toMatch(/## Clothes\n- .*Socks\n- .*Hat\n- .*Gloves\n## Tent\n/);

    // An item to another group, and a whole group
    await drag(page, 'Pegs', 'Hat', 'above');
    await expect.poll(() => rows(page)).toEqual(['Passport', '# Clothes', 'Socks', 'Pegs', 'Hat', 'Gloves', '# Tent', 'Socks', 'Rope']);
    await drag(page, 'Tent', 'Clothes', 'above');
    await expect.poll(() => rows(page)).toEqual(['Passport', '# Tent', 'Socks', 'Rope', '# Clothes', 'Socks', 'Pegs', 'Hat', 'Gloves']);

    // Another name; and without the group its items stay
    const name = page.getByTestId('list-group').first().locator('textarea');
    await name.fill('Shelter');
    await name.press('Enter');
    await expect.poll(() => box.fileContaining('Passport')).toContain('## Shelter');
    await page.getByTestId('remove-group').first().click();
    await expect.poll(() => rows(page)).toEqual(['Passport', 'Socks', 'Rope', '# Clothes', 'Socks', 'Pegs', 'Hat', 'Gloves']);
    await page.getByRole('button', { name: 'Undo' }).click();
    await expect(page.getByTestId('list-group')).toHaveCount(2);

    await page.reload();
    await openList(page, 'Packing');
    await expect.poll(() => rows(page)).toEqual(['Passport', '# Shelter', 'Socks', 'Rope', '# Clothes', 'Socks', 'Pegs', 'Hat', 'Gloves']);
  });
}

test('a new group is put above items that were in none, and takes them in', async ({ browser }) => {
  const box = anna();
  const { page } = await openAsCloudUser(browser, box);
  await createList(page, 'checklist', 'Packing');
  await addItem(page, 'Belt');
  await addItem(page, 'Charger');
  await newGroup(page, 'Per');
  await drag(page, 'Per', 'Belt', 'above');
  await expect.poll(() => rows(page)).toEqual(['# Per', 'Belt', 'Charger']);
  await expect.poll(() => box.fileContaining('Belt')).toMatch(/## Per\n- .*Belt\n- .*Charger/);

  // The same with the arrow keys, for a group further down
  await newGroup(page, 'Eva');
  await expect.poll(() => rows(page)).toEqual(['# Per', 'Belt', 'Charger', '# Eva']);
  await drag(page, 'Per', 'Eva', 'below');
  await expect.poll(() => rows(page)).toEqual(['# Eva', '# Per', 'Belt', 'Charger']);
  await drag(page, 'Belt', 'Eva', 'above');
  await expect.poll(() => rows(page)).toEqual(['Belt', '# Eva', '# Per', 'Charger']);
  await page.getByRole('button', { name: 'Drag to move: Eva', exact: true }).focus();
  await page.keyboard.press('ArrowUp');
  await expect.poll(() => rows(page)).toEqual(['# Eva', 'Belt', '# Per', 'Charger']);
});

test('groups are not things to tick off, and reach the others', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, anna());
  await createList(page, 'checklist', 'Packing');
  await newGroup(page, 'Clothes');
  await addItem(page, 'Socks');
  await addItem(page, 'Hat');
  await page.getByRole('checkbox', { name: 'Socks' }).click();
  await expect(page.getByTestId('nav-note').filter({ hasText: 'Packing' })).toContainText('1/2');

  const guest = await openAsGuest(browser);
  await guest.page.goto(await createShareLink(page));
  await expect.poll(() => rows(guest.page)).toEqual(['# Clothes', 'Hat']);
  await guest.page.getByTestId('add-to-group').click();
  await addItem(guest.page, 'Scarf');
  await expect.poll(() => rows(page)).toEqual(['# Clothes', 'Hat', 'Scarf']);
  await page.getByRole('checkbox', { name: 'Hat' }).click();
  await page.getByRole('checkbox', { name: 'Scarf' }).click();
  await expect(page.locator('.nx-banner-accent')).toBeVisible(); // all done
});

test('a grocery list keeps its aisles instead', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, anna());
  await createList(page, 'grocery', 'Food');
  await addItem(page, 'Milk');
  await expect(page.getByTestId('new-group')).toHaveCount(0);
});
