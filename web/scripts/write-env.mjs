import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));
const outPath = resolve(__dirname, '../src/app/config/env.generated.ts');

const clientId = (
  process.env.GOOGLE_CLIENT_ID ||
  process.env.NG_APP_GOOGLE_CLIENT_ID ||
  ''
).trim();

const apiKey = (
  process.env.GOOGLE_API_KEY ||
  process.env.NG_APP_GOOGLE_API_KEY ||
  ''
).trim();

const dropboxAppKey = (
  process.env.DROPBOX_APP_KEY ||
  process.env.NG_APP_DROPBOX_APP_KEY ||
  ''
).trim();

const onedriveClientId = (
  process.env.ONEDRIVE_CLIENT_ID ||
  process.env.NG_APP_ONEDRIVE_CLIENT_ID ||
  ''
).trim();

mkdirSync(dirname(outPath), { recursive: true });
writeFileSync(
  outPath,
  `// Auto-generated before build by scripts/write-env.mjs
export const ENV = {
  googleClientId: ${JSON.stringify(clientId)},
  googleApiKey: ${JSON.stringify(apiKey)},
  dropboxAppKey: ${JSON.stringify(dropboxAppKey)},
  onedriveClientId: ${JSON.stringify(onedriveClientId)},
} as const;
`,
  'utf8'
);
