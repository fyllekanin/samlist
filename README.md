# Samlist

**Samlist** (*Samla + Lista*) is a privacy-first, offline-first shared lists & notes app for **Android** and **Web** ([samlist.app](https://samlist.app)), backed by human-readable **Markdown (`.md`)** files in your own **Google Drive**.

No user database, no subscriptions, and zero lock-in — every list lives as a clean `.md` file in your Google Drive, paired with an optional zero-storage E2E-encrypted Cloudflare Durable Object relay (`sync.samlist.app`) for instant real-time collaboration.

- **Web App:** [samlist.app](https://samlist.app)
- **Android App:** [Download latest `.apk` from GitHub Releases](https://github.com/fyllekanin/samlist/releases/latest)

---

## Key Features

- **Clear Shared vs. Personal UX:** Dedicated **Shared**, **Personal**, and **All** tabs with unmistakable collaborator badges (`Shared by …` / `Shared with …`), **View-Only vs. Can-Edit** Drive sharing permissions, and **Archive** support (`archived=true`).
- **Real-Time E2E-Encrypted Collaboration (`sync.samlist.app`):**
  - Live presence indicators (*viewing / editing line N*), row-focus badges, live new-item draft preview, ghost-trail activity whispers, and **"At the store!"** nudges.
  - Client-side `AES-256-GCM` encryption with ephemeral in-memory reconnect replay buffer (zero plaintext or Drive tokens ever touch Cloudflare).
  - Same-row conflict guard (*Keep both / Keep mine / Use theirs*).
- **Individual Lists & Shared Collections:**
  - Create **Checklists**, **Bullet Lists**, and **Plain Text** notes.
  - Group related lists into **Collections** (e.g. *Skiing 2026*) backed by Google Drive folders — share a collection once and every list inside it is shared automatically.
- **Smart Grocery Mode & Everyday QoL:**
  - Automatic supermarket aisle grouping in all 10 app languages (word list built from [Wikidata](https://www.wikidata.org)), natural quantity/unit/brand parsing (`2 liter mjölk`, `nötfärs 800g`), Favorites, Autocomplete, and Recurring restock suggestions.
  - **Smart Multi-Line Paste** (recipe → grocery list), **Send items to another list…**, **Duplicate-Item Guard**, **Duplicate List** templates, **Share/Copy as readable text**, **Find in note**, **Sort A–Z**, **Clickable URLs**, **In-Editor Undo**, and **Light/Dark/System Theme**.
- **Native Android Conveniences:**
  - **Interactive Home Screen Widget** (tap items off right on your home screen, auto Light/Dark theme).
  - **Android "Share to Samlist"** (`ACTION_SEND`) and **Long-Press Launcher Shortcuts**.
  - **Time Reminders & Smart GPS Store Alerts** with 2-minute dwell delay, speed filtering, Active Hours, and workplace exclusions.
- **Resilient Markdown & Offline-First:**
  - Defensive `.md` parser handles manual external edits gracefully without data loss.
  - Full offline editing queue on Android (Room + WorkManager) and Web (`localStorage` dirty queue).
- **Bilingual (`sv` & `en`):** Full **Swedish** and **English** parity across Android and Web.

---

## Architecture

```mermaid
flowchart LR
    Android["Android App (Kotlin + Compose + Room)"] --> Drive["Google Drive REST API v3 (.md files + folders)"]
    Web["Web App (Angular 22)"] --> Drive
    Android <-->|E2E AES-256-GCM Live Ops| Sync["Cloudflare Durable Objects (sync.samlist.app)"]
    Web <-->|E2E AES-256-GCM Live Ops| Sync
```

Every note is stored as a standard `.md` file with an optional metadata comment:

```markdown
<!-- samlist:type=checklist color=sage category=grocery pinned=true -->
- [ ] Mjölk — 2 liter (Arla)
- [x] Ägg — 12 st
- [ ] Nötfärs — 800 g (Ekologisk)
```

---

## Project Structure

- [`app/`](app/) — Native Android app (Kotlin, Jetpack Compose, Material 3, Room, WorkManager, Play Services Auth & Location)
- [`web/`](web/) — Responsive Web App (Angular 22, TypeScript, Signals) for mobile & desktop browsers
- [`sync/`](sync/) — Ephemeral E2E-encrypted WebSocket presence & live-op relay (Cloudflare Workers + Durable Objects)
- [`docs/GOOGLE_DRIVE_SETUP.md`](docs/GOOGLE_DRIVE_SETUP.md) — Self-hosting, Google Cloud OAuth & Cloudflare setup guide

---

## Building Locally

### Android App
Requires JDK 17 and Android SDK (API 35).

```bash
# Run all unit tests
./gradlew testDebugUnitTest

# Build debug APK (app/build/outputs/apk/debug/app-debug.apk)
./gradlew assembleDebug
```

### Web App
Requires Node.js 22.22.3+ or 24.15+ (see [`web/.nvmrc`](web/.nvmrc)).

```bash
cd web
npm install
npm start        # Local Angular dev server (http://localhost:4200)
npm run build    # Production bundle in web/dist/samlist-web/browser/
```

### Real-Time Sync Worker
```bash
cd sync
npm ci
npm run typecheck
npm run dev      # Local Wrangler dev server
```

Want to run your own instance or develop with Google Drive sync? See [`docs/GOOGLE_DRIVE_SETUP.md`](docs/GOOGLE_DRIVE_SETUP.md).

---

## License

Licensed under the [MIT License](LICENSE).
