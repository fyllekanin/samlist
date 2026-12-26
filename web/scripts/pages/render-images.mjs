/**
 * Pictures for the pages: `node scripts/pages/render-images.mjs`, by hand when a text or the app's look changes.
 * Share image per language (public/pages/og-<lang>.jpg) and phone screenshots cut out of docs/play-store.
 */
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { chromium } from '@playwright/test';
import { LANGS } from './copy.mjs';

const web = fileURLToPath(new URL('../..', import.meta.url));
const out = `${web}/public/pages`;
mkdirSync(out, { recursive: true });
const dataUrl = (path, type) => `data:${type};base64,${readFileSync(path).toString('base64')}`;
const icon = dataUrl(`${web}/public/icon.svg`, 'image/svg+xml');

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1200, height: 630 } });

for (const [lang, folder] of [['en', 'en-US'], ['sv', 'sv-SE']]) {
  for (const [name, file] of [['groceries', '2-shop'], ['trip', '6-trip'], ['home', '1-home']]) {
    const src = dataUrl(`${web}/../docs/play-store/${folder}/${file}.png`, 'image/png');
    // The phone in the store picture, without its background
    const webp = await page.evaluate(async (url) => {
      const img = new Image();
      img.src = url;
      await img.decode();
      const [x, y, w, h] = [184, 318, 712, 1548];
      const canvas = document.createElement('canvas');
      canvas.width = 560;
      canvas.height = Math.round((560 * h) / w);
      const ctx = canvas.getContext('2d');
      ctx.roundRect(0, 0, canvas.width, canvas.height, (64 * 560) / w);
      ctx.clip();
      ctx.imageSmoothingQuality = 'high';
      ctx.drawImage(img, x, y, w, h, 0, 0, canvas.width, canvas.height);
      return canvas.toDataURL('image/webp', 0.82);
    }, src);
    writeFileSync(`${out}/${name}-${lang}.webp`, Buffer.from(webp.split(',')[1], 'base64'));
  }
}

for (const lang of Object.keys(LANGS)) {
  const { TRANSLATIONS: t } = await import(`../../src/app/services/i18n-locales/${lang}.ts`);
  const phone = dataUrl(`${out}/groceries-${lang === 'sv' ? 'sv' : 'en'}.webp`, 'image/webp');
  await page.setContent(`<html lang="${lang}"><style>
    body{margin:0;width:1200px;height:630px;overflow:hidden;position:relative;color:#fff;font-family:Inter,Roboto,Arial,sans-serif;background:linear-gradient(135deg,#5a27d6,#3b5fe0 65%,#36bcd6)}
    .l{position:absolute;left:72px;top:0;height:630px;width:650px;display:flex;flex-direction:column;justify-content:center;gap:28px}
    .b{display:flex;align-items:center;gap:20px;font-size:44px;font-weight:700}.b span{background:#fff;border-radius:20px;padding:12px;display:flex}
    h1{margin:0;font-size:52px;line-height:1.14;letter-spacing:-.02em}p{margin:0;font-size:27px;opacity:.92}
    .p{position:absolute;right:84px;top:64px;width:330px;filter:drop-shadow(0 24px 40px rgba(10,5,50,.45))}
  </style><div class="l"><div class="b"><span><img src="${icon}" width="56" height="56"></span>Samlist</div><h1></h1><p></p></div><img class="p" src="${phone}"></html>`);
  await page.evaluate(([h, p]) => {
    document.querySelector('h1').textContent = h;
    document.querySelector('p').textContent = p;
  }, [t.landingTitle, t.landingEyebrow]);
  await page.evaluate(() => Promise.all([...document.images].map((i) => i.decode())));
  await page.screenshot({ path: `${out}/og-${lang}.jpg`, type: 'jpeg', quality: 82 });
}
await browser.close();
