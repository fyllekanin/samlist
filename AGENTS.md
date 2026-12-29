# AGENTS.md — Samlist

Guide for AI agents and new contributors. Read this first; `README.md` is the user-facing overview.

## What it is

Samlist ("samla + lista") is a privacy-first, offline-first **shared lists & notes** app
(checklists, bullet lists, plain text, grocery mode) for **Android** and **Web** (samlist.app).
There is **no backend database**: every list is a plain `.md` file in the user's own cloud
(**Google Drive or Dropbox**, one active at a time, under a `/Samlist` folder; Collections = subfolders).
A tiny Cloudflare Worker (`sync.samlist.app`) only relays **E2E-encrypted** traffic.

## Repo layout

| Path | What | Stack |
|---|---|---|
| `app/` | Android app | Kotlin, Jetpack Compose, Material 3, Room, WorkManager, OkHttp, kotlinx.serialization |
| `web/` | Web app (SPA, Cloudflare Pages) | Angular 22 standalone components + Signals, no UI lib, no NgRx |
| `sync/` | Relay worker | Cloudflare Workers + Durable Objects (SQLite-backed), TypeScript |
| `docs/` | Setup guides (Google OAuth, Dropbox app, Play Store listing) | |
| `.github/workflows/` | `android-release.yml` (tag `vX.Y.Z` → all tests → signed APK/AAB + GitHub Release → `publish.yml`), `publish.yml` (relay + samlist.app live; also by hand on `main` for a web fix) | |

## Build / verify (run these after changes)

```bash
./gradlew testDebugUnitTest            # Android unit tests (Gradle fetches its own Java 25); results in app/build/test-results/
./gradlew assembleDebug                # Android debug APK
cd web  && npx ng build --configuration development   # Web compile check (skips prebuild env write)
cd web  && npm start                   # dev server :4200 (prestart runs scripts/write-env.mjs)
cd sync && npm run typecheck && npm test   # Worker: type check, and tests against the real worker run locally
./gradlew lintDebug                    # Android lint; errors stop CI
cd web  && npm run build && npm run e2e:site   # the finished site: addresses, search engine pages, offline
```

- **Web unit tests**: `cd web && npm test` (Vitest, `src/**/*.spec.ts` next to the file they test; typechecked by
  `tsconfig.spec.json`). They cover the framework-free code in `utils/`; there are no component tests. The Worker's
  tests are in `sync/test/` (Node's test runner; `--var SHARE_TTL_MS:…` makes lists run out quickly). Android tests live in `app/src/test/`.
- **CI** (`.github/workflows/ci.yml`, every push to `main` and every PR): Android unit tests + lint, Web unit tests + build,
  Worker typecheck + tests. Releases and publishes skip tests that already passed on `main` for the same commit (`already-tested.yml`).
- **Web E2E** (`cd web && npm run e2e`, Playwright, Chromium): multi-user share-link scenarios in `web/e2e/`. Starts the real relay
  locally (`wrangler dev` on :8787, throwaway storage) and the app with the `e2e` build configuration (`src/app/config/env.e2e.ts`
  swaps in the local relay URL) on :4200 — stop your own `npm start` first. Both clouds are faked in-process (`e2e/fakes/fake-dropbox.ts`,
  `fake-drive.ts`, shared interface `fake-cloud.ts`, incl. `failNext` for errors halfway): one `FakeDropbox` / `FakeDrive` = one account,
  install it on several browser contexts to simulate one person's devices. `cloud-safety.spec.ts` runs every data-safety scenario on both:
  add new ones there, not for one cloud. Helpers in
  `e2e/support.ts`; select elements by `data-testid`. Three tests run at a time (`workers`; four was no faster on GitHub, nor is a prebuilt site
  instead of `ng serve`), on two machines with half the tests each. A test that only passed the second time is named on the run's page: look into it,
  so a test may only touch accounts, contexts and rooms it made itself. Import `test` from `e2e/fixtures.ts`, not from Playwright:
  it closes the windows a test opened, or they pile up until the machine runs out of memory. Runs in CI (`.github/workflows/web-e2e.yml`) on changes to `web/` or `sync/`.
- `e2e/storm.spec.ts`: four devices change one list at random over bad connections, and all must end with the same, right list. After touching anything
  that syncs or merges, run more of them: `STORM_SEEDS=11,12,13,14,15,16 npx playwright test e2e/storm.spec.ts`.
- `e2e/collection-storm.spec.ts`: the same for a whole shared collection (five devices of three people add, write, tick, remove, move and delete),
  like Android's `CollectionStormTest`. `STORM_SEEDS=…` works there too. Stop a long run with `--global-timeout`, not `timeout`: that leaves the servers running.
- `e2e/accessibility.spec.ts` checks the main screens with axe (light/dark, computer/phone); add new screens there. Tests tagged `@safari`
  also run in WebKit in CI (`E2E_SAFARI=1`). Without its system libraries, use the `mcr.microsoft.com/playwright` container of the same version.
- **Finished site** (`web/e2e-site/`, `playwright.site.config.ts`): the production build served by Cloudflare's own tool on :8799.
- **Android against a local relay** (manual cross-device testing with the Web E2E setup): `SAMLIST_SYNC_URL=http://localhost:8787 ./gradlew assembleDebug`,
  then `adb reverse tcp:8787 tcp:8787` (debug builds allow cleartext to localhost only, `app/src/debug/`). Default is `https://sync.samlist.app`
  (`BuildConfig.SYNC_URL`). An emulator AVD `samlist_test` (Android 15) exists on the dev machine; it needs `/dev/kvm` access
  (`wsl -u root chmod 666 /dev/kvm` from Windows after a WSL restart). Open share links with
  `adb shell am start -a android.intent.action.VIEW -d '<url>' -n app.samlist/.MainActivity`.
- Cross-platform parity: `cd web && npm test` (`src/app/utils/parity.spec.ts`). It runs the shared case files
  `web/scripts/*.parity.cases.json`, which Android's `ShareLinkRecordsTest` also reads. Add cases there, not in one platform only.
- `npm run build` / `npm start` regenerate `web/src/app/config/env.generated.ts` from env vars
  (`GOOGLE_CLIENT_ID`, `DROPBOX_APP_KEY`, `SAMLIST_SYNC_URL` — relay, default `https://sync.samlist.app`). Don't commit a version containing real keys by accident.
- Android reads `DROPBOX_APP_KEY` from env at build time into `BuildConfig`. Version comes from `-PsamlistVersionName/-PsamlistVersionCode` (code = MAJOR*10000+MINOR*100+PATCH); without them, the last git tag.
- Test APK for a real phone, without a tag: `.github/workflows/android-test-apk.yml` (pushes to `main` touching the Android app, or
  run by hand on any branch). Release-signed, version `<last tag>-test.<commit>`; download from the run's summary page.
- The Play bundle is built apart from the GitHub APK, with `-PsamlistPlayBuild=true` (`BuildConfig.PLAY_BUILD`): it never offers
  updates from GitHub (`AppUpdateChecker`). Always pass it when building an AAB for Play by hand.
- Releases: push a tag `vX.Y.Z` on a commit in `main`. Nothing to bump: the tag is the only place the version lives
  (`web/package.json` stays 0.0.0).
- **Staging and production**: Cloudflare Pages builds every push to `main` as the staging site
  (`staging.samlist.app`) and samlist.app only from the
  `production` branch, which `publish.yml` moves (forward only; never push to it by hand). Staging uses the live relay.

## Architecture — key files

### Data model
- A note = `.md` file with a metadata comment header, e.g. `<!-- samlist:type=checklist color=sage category=grocery pinned=true archived=true -->`.
- Parsers must stay in sync: `web/src/app/utils/markdown.util.ts` ⇄ `app/.../data/markdown/MarkdownNoteParser.kt` (defensive; tolerate hand edits).
- Web `Note` model: `web/src/app/models/samlist.models.ts`. Android: `data/local/NoteEntity.kt` (Room) + `data/model/NoteModels.kt`.
- `driveFileId` is used for **both** providers (Drive file id or Dropbox `id:…`). Dropbox note ids are `dbx-<id>`.

### Web (`web/src/app/`)
- `services/samlist-store.service.ts` (~1.7k lines) — **the** app state (signals) + cloud sync core: session/OAuth, refresh,
  saving notes to Drive/Dropbox, CRUD. Local persistence in `localStorage` (`samlist_web_notes_v1` when not connected,
  `samlist_drive_cache_*` when connected), dirty queue, debounced saves (900 ms), conflict handling.
  Feature areas live in `services/store/` as plain classes the store creates with itself as host (`store.links`,
  `store.live`, `store.emailSharing`, `store.noteActions`): share links (`share-links.feature.ts`), live collaboration
  (`live-collab.feature.ts`), email sharing, one-off list actions. State (signals) stays on the store; features read and
  write it through `this.store`. Storage keys and shared types: `store/store-shared.ts`. Put new logic in the matching
  feature (or a new one), not in the store.
- **Zoneless** (no zone.js, `provideZonelessChangeDetection()` in `main.ts`): Angular redraws when a signal changes or
  a template event fires. Anything a template shows must be a signal (or computed from one); a plain field set in a
  `setTimeout`, `fetch().then` or socket callback will not appear on screen.
- `cloudApi()` returns `DriveApiService` or `DropboxApiService` based on `activeProvider` — both expose the same method shape (`fetchAllData`, `saveNote`, `trashItem`, `shareItem`, …). Add new cloud ops to **both**.
- Cloud refresh rules (`fetchCloudData` / `keepLocalVersions`): lists changed here since the download started, with unsaved
  edits, or whose file couldn't be read (`unreadableFileIds`) keep this device's version. A failed listing throws; it must
  never look like deleted lists. Deletes wait in `samlist_pending_trash_v1` until the cloud has confirmed them (Android:
  the row stays `isDeletedLocally`).
- A list missing from a listing is only dropped once its own file is confirmed gone (Web `isStillThere`, Android `isGone`): Google's
  listings can lag behind. Web downloads only files whose checksum differs from what it has (`utils/content-hash.util.ts`).
- **Several tabs** (Web) share one `localStorage`, and each tab writes everything it knows: anything stored there must be taken over
  when another tab changes it (`followOtherTabs`), or the tabs erase each other's lists. Tests: `e2e/two-tabs.spec.ts`.
  When the browser refuses to store lists that live nowhere else, `browserStorageFull` shows a banner.
- A cloud error is either temporary (offline, 408/429/5xx, and on Drive also 403 with a rate-limit or quota reason) or a
  real refusal. Only a real refusal may make a list read-only, drop an edit or count a delete as done (Web
  `isTemporaryCloudError`, Android `DriveApiException.isTemporary` / `isPermissionDenied`). Drive "saves" into a trashed
  file without complaint, so that is checked first and the list saved as a new file.
- Deleting your own collection goes through the same queue: look up what is in the folder now, move it all out, then
  delete the folder (trashing a folder takes its files along, also ones another device just added).
- Dropbox: `Dropbox-API-Arg` must be ASCII (`apiArg()` on both platforms), new files upload with `add` + `autorename` so a
  list never replaces a same-named file, and only a 409 `not_found` means "missing". A deleted file can't be restored
  (undo uploads the list as a new file with a new id). Saves go by file id and name the `rev` they replace, so a
  version nobody here has seen is refused (409 → compare again). Renames that only change upper/lower case take two moves.
- Dropbox file names: Web `utils/cloud-file-name.util.ts` ⇄ Android `data/remote/CloudFileNames.kt` (must stay identical;
  cases in `web/scripts/cloud-file-names.parity.cases.json`). Characters a file name can't have become full-width
  lookalikes and are turned back into the title when read.
- **A list is only gone if somebody deleted it**: a tab or device that doesn't have a list proves nothing (it can be hours behind). A link
  stops, or a list leaves a shared collection, only when it was deleted, left or moved here, or when the cloud confirms the file or
  folder is gone (`isGoneFromCloud`). Tests: `e2e/stale-tabs.spec.ts`. On Web the collection base belongs to the tab (`ownBases`).
- **A new list is uploaded once**: `samlist_started_uploads_v1` (Web) ⇄ `StartedUploads` (Android) remember an upload until its answer is in; without
  one, the next try looks for the file first (`findStarted` / `takeOverStartedFiles`). On Android a started upload runs to its end
  (`NonCancellable`): typing on used to cancel it halfway. Two files with one `samlist_note_id` (versions up to 1.11.0) are one list: the
  newest counts, and deleting the list takes the other along.
- Two devices saving at the same moment: Drive can't refuse a save (and app versions up to 1.8.0 overwrite on Dropbox
  too), so `savedHereAt` remembers when this device saved. When another device saved over it within 3 s, what was changed
  here in the last 10 s is done again on that version (`restoreOverwritten`; Web `utils/recent-saves.util.ts` ⇄ Android
  `data/sync/RecentSaves.kt`, cases `recent-saves.parity.cases.json`): adding, removing and ticking alike. An item added here and removed on the
  other within those seconds stays: nothing tells whether the other had seen it.
- A file named "Untitled Note" is a list without a title (`noteFileToTitle` ⇄ `stripMarkdownExtension`), or that name would replace the title typed meanwhile.
- Android: moving a list, or a change its link brought (`isFromLink`), doesn't bring it back when its file is gone (`pushLocalEntity`); only what was written here does. A list your other phone deleted
  is often first heard of as "left the collection", which moves it.
- Web, Dropbox: a list gets another id at its first refresh. Anything that waits for the network looks the list up again (`links.noteNow`).
- **Changed on two devices at once**: a list with unsaved edits remembers the cloud version they started from (Web `cloudBase`, set in `notesSignal`;
  Android `NoteEntity.cloudBase*`, set in `NoteDao.change`). When the file has changed meanwhile, checklists and bullet lists are merged from there
  (`mergeCloudCopies` ⇄ `ShareSnapshotMerger.mergeCloudCopies`, cases `cloud-merge.parity.cases.json`). "Choose a version" is only left for running
  text, and for edits whose start isn't known.
- **Rows keep their id** when a list is read anew (Web `utils/row-ids.util.ts` ⇄ Android `data/markdown/RowIds.kt`, cases `row-ids.parity.cases.json`):
  the file has no ids, and with new ones the field being typed in lost the keyboard whenever someone else changed the list.
- Android: whatever a sync writes into an existing row goes through `DriveSyncEngine.rewrite` / `OpenListChanges`, or the open editor saves its old list over it.
- Saving never moves a file. A move waits until the cloud has it (Web `pendingCloud`, Android `NoteEntity.isMovePending`), also when the text is
  saved already or the list was moved during its first upload;
  only then does this device decide where the list is, otherwise the cloud does.
- A deleted list's cloud file goes when the undo time is over (Web 6 s, Android 15 s; `finishDelete`), or at the next
  start if the app was closed before that. Undo before then keeps the same file.
- Moves, collection renames and collection deletes made offline or with a lapsed session (Web) wait in
  `services/store/pending-cloud.feature.ts` and are carried out at the next refresh.
- Something still typed in the add field is added when you leave the list (Web: `addLeftDraft`, Android:
  `EditorViewModel.onCleared`).
- OAuth: Google via GIS/PKCE, Dropbox via PKCE (`utils/oauth-pkce.util.ts`); session in `localStorage`.
  A session that runs out (Google gives websites one hour, no refresh token) or can't be renewed is kept, not
  forgotten: lists stay on screen, edits queue in the dirty list, and `reconnectNeeded` shows a one-tap "Reconnect"
  banner for the same account (`global-banners`). Never route Google token exchange through the relay.
- `pages/workspace-page/` — the main UI: `workspace-page.component.{ts,html,css}` (sidebar feed, board, editor, ~1.2k
  lines of TS) plus child components in `components/`: `workspace-topbar`, `global-banners`, `landing`, and the
  "Connect Cloud" chooser `cloud-connect-modal` (opened via the page's `cloudModalOpen`). Wrapper-only children use
  `:host { display: contents; }` so the page layout is unchanged; component styles are scoped, so a child's CSS lives
  with the child. The editor still lives in the page: it shares ordering, toasts, undo and edit timers with the feed.
- The open list's menu (gear, `list-menu`) is one short column that never changes height by how much someone has:
  anything that chooses among collections or lists opens `components/picker-modal/` (scrolls, search above 8 rows), never
  a row of buttons. Delete stays last. Tests: `e2e/list-menu.spec.ts`.
- `components/share-modal/` — share by link (the only way to share since Dec 2026). Lists shared by email in older
  versions still list their people (owners can remove them) plus a "switch to a link" card.
- i18n: `services/i18n.service.ts` (interface) + `i18n-locales/*.ts` (all 10 languages; they may only `import type`, since the page generator reads them with plain Node). Add every new string as a key in all 10; don't use inline `i18n.lang() === 'sv' ? … : …` (only `seo.service.ts` does, on purpose). Android: `res/values*/strings.xml`, same 10 languages.
- **Service worker** (production builds only, `web/ngsw-config.json`, registered in `main.ts`): caches the app shell so
  samlist.app opens offline; never caches cloud/relay traffic (cross-origin). New deploys download in the background and
  `services/app-update.service.ts` shows a "new version, reload" banner. `public/_headers` keeps `ngsw*.js`/`ngsw.json`
  uncached. Not active under `ng serve` (dev / E2E).
- A template hands event handlers the list **as last drawn**. Anything that changes items starts from `current(note)`
  (workspace page), or two quick changes undo each other. The add fields bind `[value]`/`(input)`, not `ngModel`, which
  writes late and joins fast input together.
- **On a phone** (tests: `e2e/phone.spec.ts`): an open list has the whole screen (no topbar), a collection's controls are behind one button, and
  a row's aisle shows only while that item is edited. Long names wrap; `slGrow` does it where `field-sizing` is missing.
- An item's text is a `textarea` so long ones wrap; line breaks in it are turned into spaces (one item = one line in the file).
- Search (both platforms) looks at `withoutHeader(rawMarkdown)`, or "list" would match `type=checklist` everywhere. It
  covers archived lists too.
- **Pending-sync state**: `SamlistStoreService.unsyncedNoteIds` (dirty cloud saves + share-link pushes queued offline)
  drives the cloud icon on list cards (`note-pending-sync`) and the count in the offline badge, like Android's
  `SyncStatus.PENDING_UPLOAD` icon.
- **Pages for search engines** (`web/scripts/pages/`): `build-pages.mjs` runs after `ng build` (`postbuild`) and writes plain pages without
  the app: the start page per language (`/sv`, `/de`…; English is `/`), pages about one use in en + sv (`/packing-list`,
  `/sv/packlista`…, `TOPICS` in `copy.mjs`), `sitemap.xml` and `404.html`, plus copies of the app's page with their own head for `/privacy`,
  `/terms` and shared links (`/shared`, noindex). Texts come from the translations (`landing*`, `seo*`) and `copy.mjs`.
  After changing the English landing or SEO text run `node scripts/pages/build-pages.mjs --index` (the build stops if `src/index.html`
  is out of date; that file can't be changed after the build, the service worker keeps its checksum). Pictures:
  `render-images.mjs`, by hand. None of this exists under `ng serve`.
- A new app route needs a line in `web/public/_redirects` (as `/s/*` and `/c/*` have), or it is a 404 in production: with a `404.html`
  Cloudflare Pages no longer answers every address with the app. A new plain page must be excluded in `ngsw-config.json`
  (`navigationUrls`), or returning visitors get the app there. `index.html` needs `<base href="/">`, or assets resolve under `/s/`.
  To check the rules locally, copy the build to a folder outside the repo and run `wrangler pages dev` there.

### Android (`app/src/main/java/app/samlist/`)
- `SamlistApplication.kt` — manual DI (no Hilt): builds clients, `NoteRepository`, schedulers.
- `data/repository/NoteRepository.kt` — single source of truth over Room; every local save sets `syncStatus` (`PENDING_UPLOAD`/`LOCAL_ONLY`) and triggers background sync.
  Change an existing row with `noteDao.change(id) { … }`, never by saving a copy read before a network call: that undoes what was
  written meanwhile. Unchanged rows aren't written, and screens get the same `Note` instance back for lists that didn't change.
- Background scopes carry `logFailures`, so an unexpected error is logged instead of closing the app. The database has no
  destructive fallback: every version needs its migration, in `MIGRATIONS`. Commit the new file in `app/schemas/`; `SamlistDatabaseTest` checks
  that an old database ends up the same.
- `data/sync/DriveSyncEngine.kt` — full reconcile (`syncAll`): collections → deletes → pull/reconcile → push pending. Works for both providers through `data/remote/CloudRemoteRouter.kt` (`DriveRestClient` / `DropboxRestClient` implement `DriveRemoteClient`).
- Auth: `DriveAuthManager` (Google Play Services), `PkceOAuthManager` (Dropbox), `CloudTokenRouter`.
- **Live messages** (both platforms) only make changes show up sooner; the sync right after decides. They name the item (`text`, or `was` for an
  edit), and one that isn't here means do nothing: going by row number changed other items, for everyone. Web `utils/live-op.util.ts` ⇄
  Android `data/sync/LiveListOps.kt` (cases: `live-ops.parity.cases.json`). Missed messages are never played back; the list is fetched.
- `data/sync/LivePresenceClient.kt` — live presence/ops WebSocket (mirrors Web `live-sync.service.ts`).
- UI: Compose screens in `ui/home`, `ui/editor` (`EditorScreen.kt` ~1.4k lines: the screen itself; its pieces in
  `ListEditors.kt`, `ListEditorRows.kt`, `TextEditors.kt`, `EditorBanners.kt`, `EditorBottomSheets.kt`,
  `ShareNoteBottomSheet.kt`, all `internal` in the same package), `ui/collection`, widget in `widget/`, reminders & geofenced store alerts in `data/reminder`, `data/location`.
- Settings sheet (gear on the home screen, `HomeScreen.kt`): theme, "Tell a friend", "Rate" (only with `PLAY_BUILD`), save a copy of all lists
  (`ListsBackup`, the same text as the web's `exportAllMarkdown`), language.
- An open list that is deleted on another device closes with a message (`deletedElsewhere`), or what is typed there would go nowhere.
  Ratings are never asked for by popup.
- The editor draws a list only once it is loaded (`isLoaded`): drawing it empty first made long lists open scrolled to the end.
- A new empty list opens with the cursor in the title, and Enter goes on to the first item (both platforms). Android keeps
  the add field above the keyboard with `keepAddRowInView`. A list opened later never brings up the keyboard by itself.
- A list archived from inside it: `NoteRepository.justArchived` makes the screen you land on show "Moved to archive · Undo"
  (`ui/common/ArchivedMessage.kt`).
- Swiping back slides the screen off to the side (`predictivePop…Transition` in `SamlistNavHost.kt`); without those the library shrinks it on the spot.
- `ExtendedFloatingActionButton`'s text isn't read by screen readers: give its icon the description.
- Deep links (`MainActivity.captureIncomingIntent`): `app.samlist://oauth/...` (Dropbox OAuth), `https://samlist.app/s/...` and `app.samlist://s/...` (share links).
  `https://samlist.app/s/` is a verified App Link (`autoVerify`): `web/public/.well-known/assetlinks.json` must list the SHA-256 of every key that
  signs installed APKs (GitHub release key and Play App Signing key are both in it).

### Sync worker (`sync/src/index.ts`)
One Durable Object class `NoteRoom`, two uses:
1. **Live rooms** — `wss://sync.samlist.app/room/<hash>`: presence (`peers`), AES-GCM-encrypted ops relayed opaquely, short replay buffer (30 ops / 5 min, wiped when the room empties). Room key derives from `driveFileId`, so live collaboration only applies to cloud-backed notes.
2. **Share-link snapshots** — `https://sync.samlist.app/share/<roomId>` (DO name `s_<roomId>`):
   - `POST` create (headers `X-Owner-Token`, `X-Write-Token`), `GET` fetch ciphertext (refreshes 30-day TTL; an alarm deletes what nobody used), `PUT` update (needs `X-Write-Token`; optional body `baseVersion` → `409 {version}` if the snapshot moved on), `DELETE` revoke (owner token) → broadcasts `revoked`.
   - PUT broadcasts `snapshot_updated` to WebSocket clients on `/room/s_<roomId>`.
   - Schema changes to DO SQLite need explicit migrations (`ALTER TABLE` in `initSqlAndRestore`) — `CREATE TABLE IF NOT EXISTS` does not alter existing rooms, and **prod rooms already exist**.
- Origin allow-list (`ALLOWED_ORIGINS`, `*.samlist.pages.dev`); Android sends no Origin.

## Order and own groups

- Rows are dragged by a handle; a tap on it shows arrows instead, and it takes the arrow keys (Web) and screen reader actions (Android), so nobody
  has to drag. Web `utils/drag-sort.directive.ts` (own code), Android `ui/editor/ListOrdering.kt` (library `sh.calvin.reorderable`). The list changes
  once, when the row is let go. A group moves with everything in it, never into another one; put above items that are in no group, it takes those in.
- **Own groups** (checklists and bullet lists; grocery lists have aisles) are heading lines in the file, `## Clothes`. In memory a group is an ordinary
  item whose text starts with `## `, so merging, live messages and older app versions need no changes (those save it as `- [ ] ## Clothes`, which is
  read back as a group). So whatever counts, previews or sends items must leave the headings out: Web `withoutGroups(items)`, Android `parsedContent.things`.
  Rules: Web `utils/groups.util.ts` ⇄ Android `data/markdown/ListGroups.kt` (cases: `web/scripts/groups.parity.cases.json`).
  The same thing may be in two groups; only the group being added to counts as "already on the list". Tests: `e2e/groups.spec.ts`.

## Home, and deleting a list

- Both platforms show Pinned (collections and lists together), Collections, Lists, with headings (Web `workspace-page`, Android `HomeSection`). Pins on
  collections stay on the device.
- **Deleting a list asks only when others have it**, and says what happens to them; otherwise it just goes, with undo (Web `deleteList`, Android
  `NoteRepository.deleteQuestion` + `ui/common/DeleteListDialog.kt`, also for swipes). Tests: `e2e/everyday.spec.ts`, `SharedCollectionsTest`.
- Turning a checklist with ticked items into another type asks first: the ticks are lost.

## Grocery aisles

- Grocery mode groups items by aisle with one word list for both platforms: `web/public/grocery/aisles.json`
  (~26k words, all 10 languages). Web fetches it lazily (`services/grocery-aisles.service.ts`); Android packages the same
  file as an asset (`assets.srcDir("../web/public/grocery")` in `app/build.gradle.kts`) and parses it at startup.
- Generated by `cd web && node scripts/build-grocery-aisles.mjs` from Wikidata (CC0: no attribution or share-alike
  obligations — keep it that way, don't mix in ODbL/AGPL data such as Open Food Facts or Mealie) plus hand-written words
  in `web/scripts/grocery-aisles.overrides.json`, which win over Wikidata: fix a misfiled item there and re-run.
  The script drops every word the classifier already gets right without it, then commit the regenerated file.
- Classifier: Web `utils/grocery-aisles.util.ts` ⇄ Android `data/grocery/GroceryAisleClassifier.kt` (must stay identical);
  shared cases in `web/scripts/grocery-aisles.parity.cases.json` (run by `parity.spec.ts` and `GroceryAisleClassifierTest`).
- "Grocery list" is its own choice when creating a list: a checklist with `category=grocery` from the start.
- **Amounts** are written in the file as `Name — 2 liter (note)`, in grocery lists and ordinary checklists, but nobody has to type that: the
  amount is a button beside the name (− / +, units in the person's language), and "+ Amount" shows while an item is edited. While
  editing, the field holds only the name. Rules, units and plurals: Web `utils/amount.util.ts` + `grocery.util.ts` ⇄ Android
  `data/grocery/Amounts.kt` + `GroceryItemFormatter.kt` (cases: `web/scripts/amounts.parity.cases.json`). UI: Web
  `components/amount-modal/` and the `#itemText` template, Android `AmountSheet.kt` (also inside `GroceryItemDetailSheet`).
- Only grocery lists rearrange what is typed ("2 bottles of water" → Water, 2 bottles). In an ordinary checklist text stays as written, and
  only `— <number …>` at the end counts as an amount (`parsePlainItem` ⇄ `parsePlain`).
- A bare count ("6 eggs") gets a unit only where the language uses one: `st` (sv), `stk` (da, nb), else just the number (`countUnit`).
- Users can move an item to another aisle; the choice is per item name and wins over the word list in every grocery
  list. Android: `GroceryHistoryEntity.customAisle` (item detail sheet). Web: the aisle picker on each grouped row,
  stored in `localStorage` `samlist_grocery_custom_aisles_v1` (`GroceryAislesService`). Both key it by the same item name
  (`normalizeGroceryName` ⇄ `GroceryItemFormatter.normalizeName`, cases in `web/scripts/grocery-names.parity.cases.json`).
  The choices stay on each device for now (not synced between devices).

- **Bought before**: both platforms remember what was added and ticked in grocery lists, and offer it above the list: "Running low?" (every week, two
  weeks or month if the person said so, or bought three times and a week ago) and "Favorites". Never synced or shared. Web `utils/grocery-history.util.ts`
  (`localStorage` `samlist_grocery_history_v1`) ⇄ Android `GroceryHistoryEntity` + `data/grocery/GrocerySuggestions.kt` (cases:
  `web/scripts/grocery-suggestions.parity.cases.json`). Set in the amount dialog (Web) / `GroceryItemDetailSheet`, where the comment is too: it is
  written between ( ), so parentheses and line breaks in it are removed (`cleanNote`).

## Add many (and asking an AI)

- "Add many" beside the add field: write/paste (Android also speech and photos), or "Ask an AI", then tick what to add.
  Web `components/add-many-modal/` ⇄ Android `ui/editor/AddManyBottomSheet.kt`; tests `web/e2e/add-many.spec.ts`,
  `HomeAndEditorE2ETest`.
- Text → rows: Web `utils/add-many.util.ts` ⇄ Android `data/markdown/AddManyParser.kt` (must stay identical; cases in
  `web/scripts/add-many.parity.cases.json`). Headings and chat around a list are shown but not ticked, never dropped.
- There is no AI of our own and nothing goes through the relay: the question opens in the person's own AI app or site and
  the answer comes back by pasting or (Android) sharing to Samlist. Only what they wrote in the box is sent, never list
  content. Gemini can't be opened with a question filled in, so the question is always copied too.
- Android: text shared while a list waits for an answer goes straight to it (`AddManyInbox`, `MainActivity.handOverAnswer`:
  sharing usually opens a second Samlist window). Several lines shared to a list otherwise also open "Add many".
- Speech (Android): `SpokenGroceries` splits things said in a row ("milk egg bacon") with the grocery word list; only when it knows at least two
  of them. Descriptions, amounts and fixed names stay together. After speaking, "Say it again" replaces what was just said, "Say more" adds.
  `SpokenGroceries` also knows each language's describing words ("vino rosso") and what people say around a list ("we need …", "… tack").
  Test: `SpokenGroceriesTest` reads `app/src/test/resources/spoken-groceries.txt` (10 languages: every thing next to every other one, and whole
  sentences). When speech is split wrongly, add it there first; a thing it doesn't know goes in `grocery-aisles.overrides.json`, which gives it an aisle too.
- Photos are read on the device (`data/photo/PhotoTextReader.kt`, ML Kit with the model built in, ~14 MB of the APK). Its
  usage statistics are switched off in the manifest (`TransportBackendDiscovery` removed); keep it that way.

- A hint under the add field tells about "Add many" once, until it is closed or the button used (Web `samlist_add_many_hint_seen_v1`,
  Android prefs `samlist_app_prefs`/`add_many_hint_seen`). There is no onboarding tour, on purpose.

## Universal share links (cross-cloud feature, Dec 2026)

Goal: unify the Google Drive + Dropbox journey — a Drive user and a Dropbox user (or a guest with no cloud) can share one list.

- Link format: `https://samlist.app/s/<roomId>#<key>` — `key` = 256-bit AES key in the URL **fragment** (never sent to the server). The relay stores only ciphertext of `{title, rawMarkdown, updatedAt, updatedBy}`.
- Write token = `base64url(SHA-256("samlist-share-write:" + key))`; server stores its hash. Must match byte-for-byte on Web (`share-link.service.ts`) and Android (`ShareLinkClient.kt`); pinned by a test vector in `ShareLinkClientTest`.
- **Owner** keeps the list in their own cloud **and** mirrors every save to the snapshot. Collaborator edits pulled from the snapshot are written back to the owner's cloud file.
- **Joined** lists have id `slink_<roomId>` (`ShareLinkClient.JOINED_NOTE_ID_PREFIX`), `shareLinkRole: 'joined'`, `driveFileId: null`. They must **never** be uploaded to the joiner's own cloud (guards in Web `saveNote`/`flushAllDirtyNotes` and Android `DriveSyncEngine`).
- **Sync per list** (Web `SamlistStoreService.syncShareNote`, Android `NoteRepository.syncShareNote`; serialized per list):
  fetch snapshot → compare local vs **base** (last synced version, device-local: Web `samlist_share_sync_bases_v1`, Android prefs `sync_bases_v1`)
  → only remote changed: pull · only local changed: push · both: **3-way merge** → `PUT` with `baseVersion`; `409` → fetch + merge again.
  A base belongs to one link (`roomId`); a sync whose link was replaced or stopped while it was fetching ends without
  saving anything. No base → both sides are kept (`mergeWithoutBase`), then a base exists.
- A device can edit a list before it hears that another device of the same person made a link for it. It looks for new links after saving
  (`lookForNewLink`), and then merges from the latest cloud version the link knows (`startedFrom` on both platforms), or removed items come back.
- **3-way merge**: Web `utils/share-merge.util.ts` ⇄ Android `data/sync/ShareSnapshotMerger.kt` (must stay identical). Items/lines matched by
  normalized text (+ occurrence index); deletions win; additions from both sides kept; scalars: local wins if it changed vs base. An item edited
  on one side is paired with its original (one removed + one added between the same neighbours, and the texts look alike: "Soap" → "Eggs" is
  not an edit, or one of two new items is lost); edited on both sides → one item, local text wins, and a checkbox change on the other side carries over.
- **A new link starts with its history** (`versionsForNewLink`): what the list's last link knew and the cloud versions the list came from, which your other devices can still have. Those
  are then not told again as new (`forgetSavedToCloud`), or a list that gets back to one of them counts as old news and a removed item returns.
- Before a list's link stops or somebody leaves, what is not sent or taken in yet goes first (`takeLastChanges`, `sendBeforeLeaving`).
- **What is written until the last moment counts**: right before a link really stops, which without a connection can be much later, it is looked at once
  more (`lookBeforeStop`). When a copy goes because its link was stopped or replaced, what was not sent waits (10 min, in memory) for the same list
  to be here again, known by cloud file or `replaces`, and only that change goes into it (`putUnsentBack`). A link stopped here is never joined again (`stoppedHere`).
  The last look also covers one of two links for one list (`rescueFromLink`: what the other link or this device already had is old news); if it can't
  be done (`beforeStop` false), the link isn't stopped yet.
- **A device that has only just heard of a link** may have an older list than the cloud, also when it is marked as unsaved (an earlier link can
  have brought it): it takes the cloud's copy or merges with it, never saves over it (`withCloudCopy`), or its old version, once even an empty one without a title, replaced the newer one in the cloud.
- **The link records are taken over in one go** (Android `ShareLinkClient.replaceLinks`, `CollectionLinkStore.mergeWith`): if a link was made or stopped
  meanwhile, they are merged again. Replacing them blindly dropped a link just made, without anybody noticing.
- **What the merge starts from** moves on at every fetch, also when the push after it is refused or gets no answer (`unanswered`), or items others
  removed meanwhile come back. Whether such a push did arrive is only looked for among the versions after it: added and removed again looks like an older one. What is remembered about a list's cloud file goes by file id on Web, where a list's own id changes at its first refresh.
- **Added and removed before the link knew**: others got it live and tell the link later. `utils/gone-items.util.ts` ⇄ `data/sync/GoneItems.kt`
  (cases `gone-items.parity.cases.json`) keeps it out for a minute.
- **The link decides, the cloud's copy doesn't**: a linked list also reaches the owner's devices through their cloud, where the file
  can be older than the link or saved by a device that hasn't told the link yet. Taking it over brought removed items back for
  everyone. So each snapshot carries `versions` (numbered ids of the contents that led up to it; Web `utils/share-versions.util.ts` ⇄
  Android `data/sync/ShareVersions.kt`, cases `share-versions.parity.cases.json`; missing from versions up to 1.10.0). For an own
  linked list `withCloudCopy` (both platforms) ignores a cloud copy the link knows, waits up to 20 s for one it doesn't, and then only
  *adds* from it. No "choose a version" question for these lists. A file put back to an old version by hand is therefore overwritten.
  What a device has saved in the cloud is told to the link with its next push (`savedToCloud`); states nobody else can have seen are not, since a
  list that is empty again looks the same for everyone.
- **Who has it open**: everyone in the room `s_<roomId>` gets `peers` from the relay, guests too (Web `store.live.watchers`, Android `everyoneWatching`).
  People without an account show as "Someone". Tests: `e2e/watching.spec.ts`.
- **Who ticked it off**: `checkedBy` in the encrypted snapshot, never in the file. The device that tells the link about a tick adds its name (Web
  `utils/check-marks.util.ts` ⇄ Android `data/sync/CheckMarks.kt`, cases `check-marks.parity.cases.json`). Kept in memory only, it comes with every
  sync; versions up to 1.11.0 leave it out. Tests: `e2e/checked-by.spec.ts`.
- **Personal flags**: `pinned` / `archived` (in the `.md` header) never travel through a share link — stripped from
  everything compared, merged or pushed, and each device's own values re-applied to incoming content
  (`withoutPersonalFlags` / `withPersonalFlagsFrom` on both platforms; cases in `web/scripts/share-personal-flags.parity.cases.json`).
  Type, color and category are shared. A person's own devices share pins through the cloud's copy: that decides, unless changed here and not saved yet
  (`withOwnFlags`, cases `own-flags.parity.cases.json`), or a device that is behind unpins the list for the others.
- **Deleted lists**: an owned link whose list was deleted (see "only gone if somebody deleted it") is revoked, after the undo window, so
  guests get "owner stopped sharing" rather than an ownerless live list. Before creating a link, both platforms re-read
  the records file, so a second device reuses an existing link instead of making a parallel room.
- Android editor safety: when sync rewrites a list under an open editor, the repository records what changed (`OpenListChanges`, old → new) and 3-way merges the
  editor's next save against it (`fromEditor`; `shownInEditor` says what it has read), so a stale editor state can't clobber collaborators. The editor reloads via
  `shareContentChanged` once the user pauses.
- **Live updates**: Web `ShareLinkService.watchShareRoom`; Android `ShareRoomWatcher` (opened by `EditorViewModel` while a share-linked list is
  open, 15 s poll fallback while the socket is down); both reuse the PUT `clientId` so the relay doesn't echo our own saves.
  Lists that are not open: Web re-syncs all share links every 30 s while the tab is visible and on tab focus (and the cloud every 60 s); Android every
  30 s while the app is on screen (`MainActivity`; the cloud every other round, `ForegroundSync`, quietly: no "Syncing…"), and via WorkManager (15 min) in the background.
- **Link records across the user's devices**: `/Samlist/.samlist-share-links.json` in the connected cloud (Drive: tagged `samlist_sidecar`, never
  `samlist_app`; Dropbox: not `.md`, so never listed as a note). Keyed by roomId; owned lists are matched to local notes by `driveFileId`
  (local note ids differ per platform). Deletions travel as tombstones (`removed`, pruned after 180 days). Format/merge: Web
  `utils/share-link-records.util.ts` ⇄ Android `data/remote/ShareLinkRecords.kt`. Synced on every cloud refresh and ~1.5 s after a local link change.
  Guests without a cloud keep records only on that device. Local stores: Web `samlist_owned_share_links_v1`, `samlist_joined_share_links_v1`,
  `samlist_share_link_tombstones_v1`; Android prefs `samlist_share_links`.
- Android `DriveSyncWorker` (background) also runs share-record + share-link sync after a successful cloud sync.
- Share sync is serialized **per list** on both platforms (Web: promise chain per note; Android: one `Mutex` per note,
  `syncAllShareLinks` runs up to 4 lists at a time).

## Collection links (Dec 2026)

Why: with the `drive.file` scope a user never sees files another person's app created, even inside a folder they own
(a partner's new list in a Drive-shared collection stays invisible). Collection links route a whole collection through
the relay instead, for any mix of Drive, Dropbox and no-cloud people.

- Link `https://samlist.app/c/<roomId>#<key>`: same relay rooms as list links, no worker change. The room's snapshot
  `rawMarkdown` is the collection's **index**: `<!-- samlist:collection-link v1 -->` + JSON `{v, color, folderId, ownerName,
  lists:[{roomId, key, fileId, addedAt}], removed:{roomId: ts}}`. Every list in it has its own list link; opening the
  collection link joins them all (quietly, into the collection) and lists added later by anyone.
- Format/merge: Web `utils/collection-links.util.ts` ⇄ Android `data/remote/CollectionLinks.kt` (must stay identical; cases
  in `web/scripts/collection-links.parity.cases.json`, run by `parity.spec.ts` and `CollectionLinksTest`). Sync logic:
  Web `services/store/collection-links.feature.ts` ⇄ Android `data/repository/CollectionLinkManager.kt`.
- Sync per collection: this device's entries (its joined lists + its own lists, which get a list link quietly and are
  remembered in `createdLists`) are merged with the relay's; a list that was in the collection at the last sync (base,
  device-local) and no longer is here becomes a tombstone in `removed` = taken out for everyone. Removing a joined list
  inside a linked collection therefore removes it for everyone; your own list taken out by someone else moves out of
  the collection (and its link stops if the collection created it).
- Each member keeps an ordinary local collection: the owner's own; a guest's `clink_<roomId>` (a folder in their own
  cloud when connected), or the collection they already have by email share (matched by `manifest.folderId`). Lists the
  member already has as a cloud file (shared by email) are skipped by `fileId`. Collections are matched to link records
  by cloud folder first, then id (ids differ per device; on Web, Dropbox collection ids change once uploaded).
- Records: `/Samlist/.samlist-collection-links.json` (separate from the list-link records so older app versions never
  treat a collection room as a list). Owned `{roomId, key, ownerToken, folderId, collectionId, createdLists, changedAt}`,
  joined adds `revoked`. Web `samlist_*_collection_link*` localStorage keys, Android prefs `samlist_collection_links`.
- Stop sharing (owner) revokes the room and every list link the collection created; members see "X stopped sharing" with
  read-only copies and a Remove button, and stop their own lists' links too. Leave (member) first takes the member's own
  lists out of the index (so nobody keeps a stale copy), then drops others' lists; their own lists stay, no longer shared.
  Opening the link again after leaving rejoins fully (clears this device's "left" tombstones for its lists).
  Members can copy the link (anyone with it can edit anyway) but not stop it.
- **Moving lists in and out** (Web `services/store/move-lists.feature.ts` + `components/move-lists-modal`, Android
  `NoteRepository.moveQuestion` / `moveNotes` + `ui/common/MoveLists.kt`): UI code always goes through these, never
  `moveNoteToCollection` directly. If nobody's access changes it just moves (with undo); else it asks first. Rules in
  Web `utils/move-plan.util.ts` ⇄ Android `data/repository/MovePlan.kt` (cases: `web/scripts/move-plan.parity.cases.json`):
  a list's own link is kept unless the person stops it; a link that only exists because of the collection
  (`createdLists`) stops by default when the list leaves, and never follows it into another shared collection.
- **Someone who has a list both on its own and through a collection** has it once. Joined records carry `direct`
  (opened through the list's own link; absent = not known): when the list leaves the collection, a `direct` one stays with
  the person outside it, others go. A list new in a collection is pulled into it from wherever the person keeps it, unless
  another shared collection of theirs still holds it (taking it from there would remove it for everyone in that one).
- Taking a list out of a shared collection always asks. The link choice (keep / stop) is only shown for a link the person
  made or passed on themselves: owned records carry `direct` once the link was copied or sent (`linkPassedOn`), and such
  a link is never stopped automatically.
- **Your own lists: the cloud says where they are, not the index.** The index is often a few seconds behind your other device. It only moves your own
  list in when somebody else put it there (entry without `fileId`), and only out when nobody's own device did it (link not among the tombstones).
  A link stopped by your other device isn't replaced for 2 minutes (`isLeaving`, `stoppedRoom`), and a list you took out here is cleared from
  the index also under the link another device of yours made for it (`takenOutAt`; `putInAt` for one you put back). Link records are written before the index is told.
- On your second device a new list can come in as a shared one (`slink_`) before your cloud has been read. What was written in it and not sent goes
  along when the real list takes its place (`takeOverUnsent`), and the copy stays until then (`notHereYet`).
- Two devices of one person: a device that sees its own list in the index with a link it doesn't know yet waits for the
  other device's record instead of making a second link (`linkOnItsWay`); `dropDuplicateOwned` clears doubles, and
  `stopLeftBehind` stops collection-made links of lists that have just left.
- A list can leave the collection while its sync is under way (a refresh, another device), and a collection can get
  another id: `applyManifest` looks the id up each time, and what was here when the sync started (`present`) stays in
  the base until it is out for everyone. Two devices that gave one list two links settle it at once (`settleDoubleLink`).
- One list, one link: after waiting 2 minutes for the other device's record, the link in the index is adopted (`adoptLink`, without an owner token
  until the record comes). A new list goes into the index once its file is in the cloud and its link in the records file, in that order.
- **Two folders for one collection**: two devices of a guest can each make a folder for a collection they joined. On Drive both carry its id, so they
  count as one (Web `joinFolders` / `extraFolderIds`, Android `extras` in `syncCollectionsInternal`) and are deleted together; when only one was known,
  lists in the other could drop out of the collection for everyone.
- Leaving (or removing a stopped one) also deletes the folder in the person's own cloud, or it is back at the next refresh; never somebody else's
  folder (`isOthersFolder`). A sync under way asks again after every wait whether you are still a member (`isMember`), or it undoes the leave.
- Links the collection made (`createdLists`) stop with it, also ones made by a sync still under way when you leave or stop, or by your other device
  just before (`revokeCreatedLists`).
- A name or color chosen on this device wins over the link's; one that only came in from your cloud doesn't (`looksChosenHere`).
- `CollectionStormTest`: five phones of three people add, move, write, tick, remove, delete, undo, rename and leave at random, partly offline, and must
  end up the same; then the owner stops sharing. A few in 10,000 still fail: a removed item comes back when its list moves meanwhile, or is
  emptied at the same moment on two phones (nothing is lost). 12 storms run every time;
  after touching anything here run more: `./gradlew testDebugUnitTest --tests '*CollectionStorm*' -Dstorms=400 -DfirstStorm=1000`.
- Android tests: `SharedCollectionsTest` runs several phones, each with its own storage, against a pretend relay and clouds (`Phones.kt`, `Fakes.kt`; give every
  account its own id prefix). Add shared-collection scenarios there as well as in `web/e2e/collection-links.spec.ts`.
- Races like these mostly show on slow machines (CI): to reproduce, run E2E shards pinned to one core each (`taskset -c`).
- Deleting a collection you share asks first and says the sharing ends, also when swiped on Android (undo can't bring
  the sharing back); swiping a joined one offers to leave it.
- `web/e2e/move-lists.spec.ts` runs every scenario on both fake clouds.
- Someone else's list you only have through its collection can't be moved, only removed for everyone (`canMoveList` ⇄
  `MovePlan.canMove`).
- When a list's link is replaced as it moves into a shared collection, the index entry carries `replaces: <old roomId>`:
  members who still have the old link drop that copy and follow to the new one. Before showing "owner stopped sharing",
  both platforms sync the collections (`explainsRevoke`), since a stopped link is often just a move. A list that is open
  while it leaves is followed to its new place, or the person is told it was taken out (`takenOut`).
- Putting a list back into a collection it was taken out of: its entry's `addedAt` is newer than the `removed` time, which
  then goes away. `addedAt` is only "now" for a list this device newly put in (not in its base), so a device that hasn't
  caught up can't bring a removed list back.
- Stopping a link that can't reach the relay is remembered and retried at every share sync (Web
  `samlist_pending_link_revokes_v1`, Android prefs `pending_revokes_v1`), so a link never quietly stays alive.
- A list deleted during its undo window still counts as present, and stays in the base, so it is taken out for everyone
  once the window is over (`applyManifest` keeps it in the base on both platforms).
- **Links only**: email sharing and the Drive import picker were removed (Dec 2026). With `drive.file`, email shares
  broke as soon as a folder held someone else's file. Old `sharedWith` data is still read and shown.

## Conventions / gotchas
- Android libraries move together: newer AndroidX needs a newer `compileSdk` and Android Gradle plugin (`checkDebugAarMetadata` says which),
  so a Dependabot pull request without them can't pass. `compileSdk` follows the libraries; raising `targetSdk` (now 37) changes behaviour: read Google's list and try the app on that version.
- Release builds are shrunk (R8) and can break where debug builds work, as photo reading did after the move to Android Gradle plugin 9
  (`proguard-rules.pro`). After updating build tools or libraries, sign `assembleRelease`'s APK with the debug key and try photos, sharing and saving.
- Gradle runs on the Java in `gradle/gradle-daemon-jvm.properties` and downloads it itself; the workflows and `web/.nvmrc` must name the same Java and Node.
  TypeScript in `web/` can't go past what Angular accepts.
- Android 17 emulator: AVD `samlist_test_37` (image `google_atd`; the `google_apis` ones crash with software graphics). Screenshots don't work
  there, `uiautomator dump` does. Reminders are approximate alarms and may come minutes late.
- `quietly { }` (`util/Quietly.kt`) for calls whose failure doesn't matter; `runCatching` only when the result is used.
- Swiping a card (`rememberSwipeActions` in `HomeScreen.kt`) acts once the swipe has settled, never in `confirmValueChange`: Compose calls that
  several times per swipe, so pinning undid itself. Check swipes on a phone or emulator after a Compose update; no test covers them.
- The text fields stay on the older `BasicTextField` (value in, change out) on purpose: moving them means redoing typing, Enter and live edits.
- Keep Web and Android behaviour in parity; features usually land in both in one commit.
- Never put plaintext list content or OAuth tokens through the worker.
- The relay goes live with a release or `publish.yml`, before the website — keep worker changes backward-compatible with clients already in the wild (old Web tabs, released APKs).
- Big files: use targeted reads (`grep -n`, `sed -n`) on the store, workspace page, EditorScreen, HomeScreen.
- Commit style: imperative summary.
