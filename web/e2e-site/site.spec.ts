import AxeBuilder from '@axe-core/playwright';
import { expect, test, type APIRequestContext, type Page } from '@playwright/test';

const ORIGIN = 'https://samlist.app';
const START = ['/', '/sv', '/nb', '/da', '/fi', '/de', '/es', '/fr', '/nl', '/it'];
const TOPICS = ['/shared-grocery-list', '/sv/delad-inkopslista', '/packing-list', '/sv/packlista'];
const ALL = [...START, ...TOPICS, '/privacy', '/terms'];

const status = async (request: APIRequestContext, path: string) => (await request.get(path, { maxRedirects: 0 })).status();

/** What a search engine sees without running any script */
function read(page: Page) {
  return page.evaluate(() => ({
    title: document.title,
    description: document.querySelector<HTMLMetaElement>('meta[name=description]')?.content ?? '',
    robots: [...document.querySelectorAll<HTMLMetaElement>('meta[name=robots]')].map((m) => m.content),
    canonical: [...document.querySelectorAll('link[rel=canonical]')].map((l) => l.getAttribute('href')),
    alternates: [...document.querySelectorAll('link[hreflang]')].map((l) => [l.getAttribute('hreflang')!, new URL((l as HTMLLinkElement).href).pathname]),
    image: document.querySelector<HTMLMetaElement>('meta[property="og:image"]')?.content ?? '',
    lang: document.documentElement.lang,
    headings: document.querySelectorAll('h1').length,
    words: document.body.innerText.split(/\s+/).length,
    data: [...document.querySelectorAll('script[type="application/ld+json"]')].flatMap((s) => JSON.parse(s.textContent!)['@graph'].map((x: { '@type': string }) => x['@type'])),
    links: [...document.querySelectorAll('a[href^="/"]')].map((a) => a.getAttribute('href')!),
    pictures: [...document.images].filter((i) => !i.hasAttribute('alt') || !i.complete || !i.naturalWidth).map((i) => i.src),
  }));
}

test.describe('without running scripts', () => {
  test.use({ javaScriptEnabled: false });

  test('every page says what it is, in its own language, and the languages point at each other', async ({ page, request }) => {
    const seen: Record<string, Awaited<ReturnType<typeof read>>> = {};
    for (const path of ALL) {
      expect((await page.goto(path))!.status(), path).toBe(200);
      seen[path] = await read(page);
    }
    for (const [path, p] of Object.entries(seen)) {
      expect.soft(p.canonical, path).toEqual([ORIGIN + path]);
      expect.soft(p.robots.join(), path).toContain('index, follow');
      expect.soft(p.title.length, `${path}: ${p.title}`).toBeLessThanOrEqual(62);
      expect.soft(p.description.length, `${path}: ${p.description}`).toBeGreaterThan(90);
      expect.soft(p.description.length, `${path}: ${p.description}`).toBeLessThanOrEqual(170);
      expect.soft(p.headings, path).toBe(1);
      expect.soft(p.words, path).toBeGreaterThan(150);
      expect.soft(p.pictures, path).toEqual([]);
      for (const [lang, other] of p.alternates) {
        expect.soft(seen[other]?.alternates.some((a) => a[1] === path), `${path} ↔ ${other}`).toBe(true);
        if (lang !== 'x-default') expect.soft(seen[other]?.lang, other).toBe(lang);
      }
      for (const link of p.links) expect.soft(await status(request, link), `${path} links to ${link}`).toBe(200);
      const image = await request.get(p.image.replace(ORIGIN, ''));
      expect.soft(image.headers()['content-type'], path).toBe('image/jpeg');
      expect.soft((await image.body()).length, `${path}: some apps skip big previews`).toBeLessThan(300_000);
    }
    for (const path of START) {
      expect.soft(seen[path].alternates.length, path).toBe(START.length + 1);
      expect.soft(seen[path].data, path).toEqual(['WebSite', 'SoftwareApplication', 'FAQPage']);
    }
    for (const path of TOPICS) expect.soft(seen[path].data, path).toEqual(['BreadcrumbList', 'FAQPage']);
    expect(new Set(Object.values(seen).map((p) => p.title)).size, 'no two pages with the same title').toBe(ALL.length);

    const sitemap = await (await request.get('/sitemap.xml')).text();
    expect([...sitemap.matchAll(/<loc>([^<]*)/g)].map((m) => m[1].replace(ORIGIN, '')).sort()).toEqual([...ALL].sort());
    expect(await (await request.get('/robots.txt')).text()).toContain(`${ORIGIN}/sitemap.xml`);
  });

  test('the plain pages are readable for everyone, light and dark, and fit a small phone', async ({ page }) => {
    await page.setViewportSize({ width: 320, height: 700 });
    for (const path of ['/fi', '/de', '/sv/packlista', '/shared-grocery-list']) {
      for (const colorScheme of ['light', 'dark'] as const) {
        await page.emulateMedia({ colorScheme });
        await page.goto(path);
        expect(await page.evaluate(() => document.documentElement.scrollWidth), path).toBeLessThanOrEqual(320);
      }
    }
  });
});

test('the plain pages pass the accessibility checks, light and dark', async ({ page }) => {
  for (const path of ['/sv', '/packing-list', '/no-such-page']) {
    for (const colorScheme of ['light', 'dark'] as const) {
      await page.emulateMedia({ colorScheme });
      await page.goto(path);
      const { violations } = await new AxeBuilder({ page }).analyze();
      expect.soft(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`), `${path} ${colorScheme}`).toEqual([]);
    }
  }
});

test('addresses that do not exist say so; shared links open the app and stay out of search engines', async ({ request }) => {
  for (const path of ['/no-such-page', '/sv/no-such-page', '/privacy/x']) expect.soft(await status(request, path), path).toBe(404);
  for (const path of ['/s/abcdefghijklmnop', '/c/abcdefghijklmnop']) {
    const answer = await request.get(path);
    expect(answer.status()).toBe(200);
    expect(answer.headers()['x-robots-tag']).toBe('noindex');
    const html = await answer.text();
    expect(html).toContain('<sl-root');
    expect(html).toContain('A list shared with you');
    expect(html).not.toContain('rel="canonical"');
  }
  // Android checks this file before links may open in the app
  expect((await (await request.get('/.well-known/assetlinks.json')).json())[0].target.package_name).toBe('app.samlist');
});

test('from a language page into the app in that language, without errors, and it stays that language', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'en-US' });
  const page = await context.newPage();
  const errors: string[] = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => m.type() === 'error' && errors.push(m.text()));
  await page.goto('/de');
  await page.locator('.open').click();
  await expect(page.getByTestId('landing-start-local')).toBeVisible();
  await expect(page.locator('html')).toHaveAttribute('lang', 'de');
  await expect(page).toHaveURL('/');
  await page.reload();
  await expect(page.locator('html')).toHaveAttribute('lang', 'de');
  expect(errors).toEqual([]);
});

test('a chosen language is kept, whatever page someone comes from', async ({ page }) => {
  await page.goto('/?lang=fi');
  await expect(page.locator('html')).toHaveAttribute('lang', 'fi');
  for (const path of ['/packing-list', '/sv']) {
    await page.goto(path);
    await page.locator('.open').click();
    await expect(page.getByTestId('landing-start-local')).toBeVisible();
    await expect(page.locator('html')).toHaveAttribute('lang', 'fi');
  }
});

test('no flash of English before the app is shown in another language', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'fr-FR' });
  const page = await context.newPage();
  await page.addInitScript(() => {
    const seen: string[] = ((window as any).seenHeadings = []);
    new MutationObserver(() => {
      const text = document.querySelector('sl-landing h1')?.textContent?.trim();
      if (text && seen.at(-1) !== text) seen.push(text);
    }).observe(document, { subtree: true, childList: true, characterData: true });
  });
  await page.goto('/');
  await expect(page.getByTestId('landing-start-local')).toBeVisible();
  expect(await page.evaluate(() => (window as any).seenHeadings)).toEqual([await page.locator('h1').innerText()]);
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
});

test('the packing list can be copied straight into "Add many": things to pack ticked, headings not', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'sv-SE', permissions: ['clipboard-read', 'clipboard-write'] });
  const page = await context.newPage();
  await page.goto('/sv/packlista');
  const things = await page.locator('.copy-list li').count();
  await page.locator('.copy').click();
  await expect(page.locator('.copy')).toHaveText('Kopierad. Klistra in den i Samlist');
  await page.locator('.open').click();
  await page.getByTestId('landing-start-local').click();
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-checklist').click();
  await expect(page.getByTestId('list-title')).toBeFocused();
  await page.getByRole('button', { name: 'Lägg till flera' }).first().click();
  await page.getByTestId('add-many-paste').click();
  await expect(page.getByTestId('add-many').locator('input[type="checkbox"]:checked')).toHaveCount(things);
});

test('lists open without internet, and the plain pages are still themselves for someone who uses the app', async ({ browser }) => {
  const context = await browser.newContext({ locale: 'en-US' });
  const page = await context.newPage();
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-checklist').click();
  await expect(page.getByTestId('list-title')).toBeFocused();
  await page.getByTestId('list-title').fill('Cabin');
  // The service worker starts once the page has gone quiet, then keeps the app for offline use
  await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
  await expect.poll(() => page.evaluate(() => navigator.serviceWorker.controller !== null || caches.keys().then((k) => k.some((n) => n.includes('assets:app'))))).toBe(true);
  await page.reload();
  await expect.poll(() => page.evaluate(() => navigator.serviceWorker.controller !== null)).toBe(true);
  await page.goto('/sv');
  await expect(page.locator('h1')).toHaveText('Delade listor för inköp, packning och allt annat');
  await page.goto('/');
  await context.setOffline(true);
  await page.reload();
  await expect(page.getByTestId('nav-note').filter({ hasText: 'Cabin' })).toBeVisible();
});
