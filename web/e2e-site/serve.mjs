/**
 * Serves the production build the way Cloudflare Pages does (_redirects, _headers, 404.html), with Cloudflare's own tool.
 * That tool belongs to sync/, but run from there it takes the relay's wrangler.toml for the site's: so it runs from a copy
 * (hard links, no extra disk space).
 */
import { spawn, spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const web = fileURLToPath(new URL('..', import.meta.url));
const run = `${web}/dist/site-check`;
if (!existsSync(`${web}/dist/samlist-web/browser/404.html`)) throw new Error('Run `npm run build` first');
rmSync(run, { recursive: true, force: true });
mkdirSync(run, { recursive: true });
const copied = spawnSync('cp', ['-al', `${web}/../sync/node_modules`, `${run}/node_modules`], { stdio: 'inherit' });
if (copied.status !== 0) throw new Error('Could not copy sync/node_modules (run `npm ci` in sync/ first)');
cpSync(`${web}/dist/samlist-web/browser`, `${run}/site`, { recursive: true });
writeFileSync(`${run}/wrangler.toml`, 'name = "site-check"\npages_build_output_dir = "./site"\ncompatibility_date = "2026-01-01"\n');
const child = spawn(`${run}/node_modules/.bin/wrangler`, ['pages', 'dev', '--port', '8799', '--ip', '127.0.0.1', '--inspector-port', '9299'], {
  cwd: run,
  stdio: 'inherit',
  env: { ...process.env, WRANGLER_SEND_METRICS: 'false' },
});
for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => child.kill(signal));
child.on('exit', (code) => process.exit(code ?? 0));
