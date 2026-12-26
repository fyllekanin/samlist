/**
 * Pages that search engines (and people coming from them) read without running the app. Runs after `ng build`
 * (`postbuild`) and writes into the build output:
 *   /sv, /de…              the start page in each language (English is `/`, the app itself)
 *   /packing-list…         pages about one use (TOPICS in copy.mjs)
 *   /privacy, /terms       the app, with the right title and text before it has started
 *   /shared                the app, served for /s/* and /c/* links (public/_redirects): own preview, never indexed
 *   /404.html              any other address; without it Cloudflare Pages answers every address with the app
 *   /sitemap.xml
 *
 * `--index` rewrites the marked parts of src/index.html instead. The service worker keeps a checksum of index.html,
 * so that file can't be changed after the build; the build stops if it is out of date.
 */
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { LANGS, TOPICS } from './copy.mjs';

const web = fileURLToPath(new URL('../..', import.meta.url));
const dist = `${web}/dist/samlist-web/browser`;
const ORIGIN = 'https://samlist.app';
const GITHUB = 'https://github.com/fyllekanin/samlist';
const ANDROID = `${GITHUB}/releases/latest`;

const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const json = (o) => JSON.stringify(o).replace(/</g, '\\u003c');
const path = (lang) => (lang === 'en' ? '/' : `/${lang}`);
const shotLang = (lang) => (lang === 'sv' ? 'sv' : 'en');

const T = {};
for (const lang of Object.keys(LANGS)) {
  T[lang] = (await import(`../../src/app/services/i18n-locales/${lang}.ts`)).TRANSLATIONS;
}

const startPages = Object.keys(LANGS).map((lang) => ({ lang, path: path(lang) }));
const topicPath = (lang, topic) => `${lang === 'en' ? '' : `/${lang}`}/${topic.path}`;

function head({ lang, title, description, url, alternates, ld }) {
  return [
    `<title>${esc(title)}</title>`,
    `<meta name="description" content="${esc(description)}" />`,
    '<meta name="robots" content="index, follow, max-image-preview:large" />',
    `<link rel="canonical" href="${ORIGIN}${url}" />`,
    ...alternates.map((a) => `<link rel="alternate" hreflang="${a.lang}" href="${ORIGIN}${a.path}" />`),
    ...(alternates.length ? [`<link rel="alternate" hreflang="x-default" href="${ORIGIN}${alternates[0].path}" />`] : []),
    '<meta property="og:type" content="website" />',
    '<meta property="og:site_name" content="Samlist" />',
    `<meta property="og:url" content="${ORIGIN}${url}" />`,
    `<meta property="og:title" content="${esc(title)}" />`,
    `<meta property="og:description" content="${esc(description)}" />`,
    `<meta property="og:image" content="${ORIGIN}/pages/og-${lang}.jpg" />`,
    '<meta property="og:image:width" content="1200" />',
    '<meta property="og:image:height" content="630" />',
    `<meta property="og:image:alt" content="${esc(T[lang].landingTitle)}" />`,
    `<meta property="og:locale" content="${LANGS[lang].locale}" />`,
    '<meta name="twitter:card" content="summary_large_image" />',
    ...(ld ? [`<script type="application/ld+json">${json({ '@context': 'https://schema.org', '@graph': ld })}</script>`] : []),
  ].join('\n    ');
}

const faqLd = (faq) => ({
  '@type': 'FAQPage',
  mainEntity: faq.map(({ q, a }) => ({ '@type': 'Question', name: q, acceptedAnswer: { '@type': 'Answer', text: a } })),
});

function startLd(lang) {
  const t = T[lang];
  return [
    { '@type': 'WebSite', '@id': `${ORIGIN}/#website`, url: `${ORIGIN}/`, name: 'Samlist', inLanguage: Object.keys(LANGS) },
    {
      '@type': 'SoftwareApplication',
      '@id': `${ORIGIN}/#app`,
      name: 'Samlist',
      url: `${ORIGIN}${path(lang)}`,
      image: `${ORIGIN}/pages/og-${lang}.jpg`,
      screenshot: `${ORIGIN}/pages/groceries-${shotLang(lang)}.webp`,
      applicationCategory: 'LifestyleApplication',
      operatingSystem: 'Web, Android',
      description: t.seoDescription,
      inLanguage: Object.keys(LANGS),
      isAccessibleForFree: true,
      offers: { '@type': 'Offer', price: '0', priceCurrency: 'USD' },
      downloadUrl: ANDROID,
      sameAs: [GITHUB],
      featureList: t.landingFeatures.map((f) => f.title),
    },
    faqLd(t.landingFaq),
  ];
}

const startHead = (lang) =>
  head({
    lang,
    title: T[lang].seoTitle,
    description: T[lang].seoDescription,
    url: path(lang),
    alternates: startPages,
    ld: startLd(lang),
  });

const faqHtml = (title, faq) => `<section class="faq">
      <h2>${esc(title)}</h2>
      ${faq.map(({ q, a }) => `<h3>${esc(q)}</h3>\n      <p>${esc(a)}</p>`).join('\n      ')}
    </section>`;

function footer(lang, alternates) {
  const t = T[lang];
  const c = LANGS[lang];
  return `<footer>
    <nav aria-label="${esc(c.languages)}">${alternates
      .map((a) => `<a href="${a.path}" hreflang="${a.lang}" lang="${a.lang}"${a.lang === lang ? ' aria-current="true"' : ''}>${LANGS[a.lang].name}</a>`)
      .join(' ')}</nav>
    <nav aria-label="Samlist"><a href="${path(lang)}">Samlist</a> ${t.landingTopics
      .map((l) => `<a href="${l.href}">${esc(l.label)}</a>`)
      .join(' ')} <a href="/privacy">${esc(t.footerPrivacy)}</a> <a href="/terms">${esc(t.footerTerms)}</a> <a href="${GITHUB}">GitHub</a></nav>
  </footer>`;
}

function page({ lang, head: headHtml, main, alternates, open = `/?lang=${lang}` }) {
  return `<!doctype html>
<html lang="${lang}">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover" />
    ${headHtml}
    <meta name="theme-color" content="#5A27D6" />
    <link rel="icon" type="image/svg+xml" href="/icon.svg" />
    <link rel="icon" type="image/png" sizes="48x48" href="/favicon-48.png" />
    <link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon.png" />
    <link rel="manifest" href="/manifest.webmanifest" />
    <link rel="stylesheet" href="/pages/pages.css" />
  </head>
  <body>
  <header><a class="brand" href="${path(lang)}"><img src="/icon.svg" alt="" width="32" height="32" />Samlist</a><a class="open" href="${open}">${esc(LANGS[lang].open)}</a></header>
  <main>
    ${main}
  </main>
  ${footer(lang, alternates)}
  </body>
</html>
`;
}

const actions = (lang) => `<p class="actions"><a class="cta" href="/?lang=${lang}">${esc(LANGS[lang].open)}</a> <a href="${ANDROID}">${esc(LANGS[lang].android)}</a></p>`;
const phone = (lang, name, alt) =>
  `<img class="phone" src="/pages/${name}-${shotLang(lang)}.webp" alt="${esc(alt)}" width="560" height="1218" />`;

function startPage(lang) {
  const t = T[lang];
  return page({
    lang,
    head: startHead(lang),
    alternates: startPages,
    main: `<section class="hero"><div>
      <p class="eyebrow">${esc(t.landingEyebrow)}</p>
      <h1>${esc(t.landingTitle)}</h1>
      <p class="lead">${esc(t.landingSubtitle)}</p>
      ${actions(lang)}
    </div>${phone(lang, 'groceries', LANGS[lang].shot)}</section>
    <section>
      <h2>${esc(t.landingHow)}</h2>
      <ol class="steps">${t.landingSteps.map((s) => `<li>${esc(s)}</li>`).join('')}</ol>
    </section>
    <section class="features">
      ${t.landingFeatures.map((f) => `<div><h2><span aria-hidden="true">${f.icon}</span> ${esc(f.title)}</h2><p>${esc(f.body)}</p></div>`).join('\n      ')}
    </section>
    ${faqHtml(t.landingFaqTitle, t.landingFaq)}
    <section>
      <h2>${esc(t.landingDriveTitle)}</h2>
      <p>${esc(t.landingDriveBody)} <a href="/privacy">${esc(t.landingPrivacyLink)}</a></p>
    </section>`,
  });
}

/** Copies the list as Samlist (and most other apps) reads it: headings apart from the things to tick off. */
function copyButton({ groups, copy, copied }) {
  const text = groups.map(([h, items]) => `${h}:\n${items.map((i) => `- ${i}`).join('\n')}`).join('\n\n');
  return `<button type="button" class="copy" hidden data-text="${esc(text)}" data-copied="${esc(copied)}">${esc(copy)}</button>
      <script>
        (function () {
          var button = document.querySelector('.copy');
          var label = button.textContent;
          button.hidden = !(navigator.clipboard && navigator.clipboard.writeText);
          button.addEventListener('click', function () {
            navigator.clipboard.writeText(button.dataset.text).then(function () {
              button.textContent = button.dataset.copied;
              setTimeout(function () { button.textContent = label; }, 4000);
            });
          });
        })();
      </script>`;
}

function topicPage(lang, topic, alternates) {
  const t = T[lang];
  const url = topicPath(lang, topic);
  const label = t.landingTopics.find((l) => l.href === url)?.label;
  if (!label) throw new Error(`landingTopics in ${lang}.ts has no link to ${url}`);
  const faq = topic.faq.map(([q, a]) => ({ q, a }));
  const crumbs = {
    '@type': 'BreadcrumbList',
    itemListElement: [
      { '@type': 'ListItem', position: 1, name: 'Samlist', item: `${ORIGIN}${path(lang)}` },
      { '@type': 'ListItem', position: 2, name: label, item: `${ORIGIN}${url}` },
    ],
  };
  return page({
    lang,
    head: head({ lang, title: topic.title, description: topic.description, url, alternates, ld: [crumbs, faqLd(faq)] }),
    alternates,
    main: `<section class="hero"><div>
      <h1>${esc(topic.h1)}</h1>
      <p class="lead">${esc(topic.lead)}</p>
      ${actions(lang)}
    </div>${topic.list ? phone(lang, 'trip', topic.h1) : phone(lang, 'groceries', LANGS[lang].shot)}</section>
    ${
      topic.list
        ? `<section class="copy-list" id="list">
      <h2>${esc(topic.list.h)}</h2>
      ${copyButton(topic.list)}
      ${topic.list.groups.map(([h, items]) => `<div><h3>${esc(h)}:</h3><ul>${items.map((i) => `<li>${esc(i)}</li>`).join('')}</ul></div>`).join('\n      ')}
    </section>`
        : ''
    }
    ${topic.sections.map((s) => `<section>\n      <h2>${esc(s.h)}</h2>\n      ${s.p.map((p) => `<p>${esc(p)}</p>`).join('\n      ')}\n    </section>`).join('\n    ')}
    ${faqHtml(t.landingFaqTitle, faq)}
    <section class="end">${actions(lang)}<p><a href="${path(lang)}">${esc(LANGS[lang].more)}</a></p></section>`,
  });
}

/** What the app's own start page says, for `/` before the app has started */
function indexBody() {
  const t = T.en;
  return `<div id="sl-static" class="app-shell">
        <main class="main-content" style="flex: 1">
          <div class="landing-wrap">
            <section class="landing-hero">
              <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap">
                <img src="/icon.svg" alt="Samlist logo" width="48" height="48" />
                <span class="pill pill-primary">${esc(t.landingEyebrow)}</span>
              </div>
              <h1>${esc(t.landingTitle)}</h1>
              <p class="landing-subtitle">${esc(t.landingSubtitle)}</p>
            </section>
            <section class="drive-why-card">
              <h2>${esc(t.landingHow)}</h2>
              <ol class="landing-steps">${t.landingSteps.map((s) => `<li>${esc(s)}</li>`).join('')}</ol>
            </section>
            <section class="feature-grid">
              ${t.landingFeatures.map((f) => `<div class="feature-card"><span class="feature-icon">${f.icon}</span><h2>${esc(f.title)}</h2><p>${esc(f.body)}</p></div>`).join('\n              ')}
            </section>
            <section class="landing-faq">
              <h2>${esc(t.landingFaqTitle)}</h2>
              ${t.landingFaq.map(({ q, a }) => `<h3>${esc(q)}</h3><p>${esc(a)}</p>`).join('\n              ')}
            </section>
            <section class="drive-why-card">
              <h2>${esc(t.landingDriveTitle)}</h2>
              <p>${esc(t.landingDriveBody)}</p>
              <a href="/privacy" class="inline-link">${esc(t.landingPrivacyLink)}</a>
            </section>
          </div>
        </main>
        <footer class="site-footer">
          <div class="site-footer-inner">
            <div class="footer-links">
              ${[
                ...t.landingTopics.map((l) => `<a href="${l.href}">${esc(l.label)}</a>`),
                ...startPages.filter((p) => p.lang !== 'en').map((p) => `<a href="${p.path}" hreflang="${p.lang}">${LANGS[p.lang].name}</a>`),
                `<a href="/privacy">${esc(t.footerPrivacy)}</a>`,
                `<a href="/terms">${esc(t.footerTerms)}</a>`,
                `<a href="${GITHUB}">GitHub</a>`,
              ].join('\n              ')}
            </div>
          </div>
        </footer>
      </div>`;
}

const mark = (name) => new RegExp(`(<!-- pages:${name} -->)[\\s\\S]*?(<!-- /pages:${name} -->)`);
function fill(html, name, content) {
  if (!mark(name).test(html)) throw new Error(`No "pages:${name}" part in index.html`);
  return html.replace(mark(name), (_, a, b) => `${a}\n    ${content}\n    ${b}`);
}

const indexFile = `${web}/src/index.html`;
const index = readFileSync(indexFile, 'utf8');
const wanted = fill(fill(index, 'head', startHead('en')), 'body', indexBody());

if (process.argv.includes('--index')) {
  writeFileSync(indexFile, wanted);
} else {
  if (index !== wanted) throw new Error('src/index.html is out of date: run `node scripts/pages/build-pages.mjs --index`');

  const write = (file, html) => {
    mkdirSync(dirname(`${dist}/${file}`), { recursive: true });
    writeFileSync(`${dist}/${file}`, html);
  };
  // The app with its built script and style names, but its own head and text
  const built = readFileSync(`${dist}/index.html`, 'utf8');
  const app = (headHtml, body) =>
    built
      .replace(/<!-- pages:head -->[\s\S]*?<!-- \/pages:head -->/, () => headHtml)
      .replace(/<!-- pages:body -->[\s\S]*?<!-- \/pages:body -->/, () => body);
  if (app('', '') === built || /pages:(head|body)/.test(app('', ''))) throw new Error('The build dropped the pages: marks from index.html');

  const urls = [];
  for (const { lang, path: p } of startPages) {
    if (lang !== 'en') write(`${lang}.html`, startPage(lang));
    urls.push({ path: p, alternates: startPages });
  }
  for (const topic of TOPICS) {
    const alternates = Object.keys(topic).map((lang) => ({ lang, path: topicPath(lang, topic[lang]) }));
    for (const [lang, copy] of Object.entries(topic)) {
      write(`${topicPath(lang, copy).slice(1)}.html`, topicPage(lang, copy, alternates));
      urls.push({ path: topicPath(lang, copy), alternates });
    }
  }
  for (const [name, title, sections] of [
    ['privacy', T.en.privacyTitle, T.en.privacySections],
    ['terms', T.en.termsTitle, T.en.termsSections],
  ]) {
    const description = sections[0].body.length > 160 ? `${sections[0].body.slice(0, 157).replace(/\s+\S*$/, '')}…` : sections[0].body;
    write(
      `${name}.html`,
      app(
        head({ lang: 'en', title: `${title} | Samlist`, description, url: `/${name}`, alternates: [] }),
        `<div id="sl-static"><main class="main-content"><article class="legal-card"><h1>${esc(title)}</h1>${sections
          .map((s) => `<section class="legal-section"><h2>${esc(s.heading)}</h2><p>${esc(s.body)}</p></section>`)
          .join('')}</article></main></div>`
      )
    );
    urls.push({ path: `/${name}`, alternates: [] });
  }
  write(
    'shared.html',
    app(
      [
        '<title>Samlist</title>',
        '<meta name="robots" content="noindex" />',
        '<meta property="og:type" content="website" />',
        '<meta property="og:site_name" content="Samlist" />',
        '<meta property="og:title" content="A list shared with you" />',
        '<meta property="og:description" content="Open it to see the list, add things and tick them off. No account needed." />',
        `<meta property="og:image" content="${ORIGIN}/pages/og-en.jpg" />`,
        '<meta name="twitter:card" content="summary_large_image" />',
      ].join('\n    '),
      ''
    )
  );
  write(
    '404.html',
    page({
      lang: 'en',
      head: '<title>Page not found | Samlist</title>\n    <meta name="robots" content="noindex" />',
      alternates: startPages,
      open: '/',
      main: `<section class="end"><h1>This page doesn’t exist</h1><p class="lead">The address may be misspelled, or the page has moved.</p><p class="actions"><a class="cta" href="/">Go to Samlist</a></p></section>`,
    })
  );
  write(
    'sitemap.xml',
    `<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">
${urls
  .map(
    (u) =>
      `  <url><loc>${ORIGIN}${u.path}</loc>${u.alternates.map((a) => `<xhtml:link rel="alternate" hreflang="${a.lang}" href="${ORIGIN}${a.path}"/>`).join('')}</url>`
  )
  .join('\n')}
</urlset>
`
  );
  console.log(`Pages: ${urls.length} addresses in the sitemap`);
}
