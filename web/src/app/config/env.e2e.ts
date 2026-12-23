// Used by the `e2e` build configuration (angular.json fileReplacements) instead of env.generated.ts.
// The relay is a local `wrangler dev` started by playwright.config.ts; the clouds are faked in e2e/fakes.
export const ENV = {
  googleClientId: 'e2e-google-client',
  googleApiKey: '',
  dropboxAppKey: 'e2e-dropbox-app-key',
  syncUrl: 'http://127.0.0.1:8787',
} as const;
