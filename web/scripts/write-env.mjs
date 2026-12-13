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

mkdirSync(dirname(outPath), { recursive: true });
writeFileSync(
  outPath,
  `// Auto-generated before build by scripts/write-env.mjs\nexport const ENV = {\n  googleClientId: ${JSON.stringify(clientId)},\n} as const;\n`,
  'utf8'
);
