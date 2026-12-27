# Samlist

**Samlist** (*Samla + Lista*) is a privacy-first, offline-first shared lists & notes app for **Android** and **Web** ([samlist.app](https://samlist.app)), backed by human-readable **Markdown (`.md`)** files in your own **Google Drive** or **Dropbox**.

No user database, no subscriptions, and zero lock-in — every list lives as a clean `.md` file in your own cloud, paired with an E2E-encrypted Cloudflare Durable Object relay (`sync.samlist.app`) for share links and real-time collaboration. The relay only ever holds ciphertext; a shared list's encrypted copy is deleted after 30 days without use.

- **Web App:** [samlist.app](https://samlist.app)
- **Android App:** [Download latest `.apk` from GitHub Releases](https://github.com/fyllekanin/samlist/releases/latest)

---

## Key Features

- **Clear Shared vs. Personal UX:** Dedicated **Shared**, **Personal**, and **All** tabs with unmistakable collaborator badges (`Shared by …`) and **Archive** support (`archived=true`).
- **Real-Time E2E-Encrypted Collaboration (`sync.samlist.app`):**
  - Live presence indicators (*viewing / editing line N*), row-focus badges, live new-item draft preview, ghost-trail activity whispers, and **"At the store!"** nudges.
  - Client-side `AES-256-GCM` encryption with ephemeral in-memory reconnect replay buffer (zero plaintext or cloud tokens ever touch Cloudflare).
  - Same-row conflict guard (*Keep both / Keep mine / Use theirs*).
- **Share by Link:** Anyone with the link can view and edit a list or a whole collection, whether they use Google Drive, Dropbox or no cloud at all. The key is in the link itself and never reaches the server.
- **Individual Lists & Shared Collections:**
  - Create **Checklists**, **Bullet Lists**, and **Plain Text** notes.
  - Group related lists into **Collections** (e.g. *Skiing 2026*) backed by folders in your cloud — share a collection once and every list inside it is shared automatically. Move existing lists in or out at any time; Samlist tells you who gains or loses access before anything changes.
- **Smart Grocery Mode & Everyday QoL:**
  - Automatic supermarket aisle grouping in all 10 app languages (word list built from [Wikidata](https://www.wikidata.org)), natural quantity/unit/brand parsing (`2 liter mjölk`, `nötfärs 800g`), Favorites, Autocomplete, and Recurring restock suggestions.
  - **Add many**: paste, write, say (Android) or photograph (Android, read on the device) a lot at once, or have ChatGPT, Gemini or Claude make the list from “tacos for 6”, then tick what to add.
  - **Smart Multi-Line Paste** (recipe → grocery list), **Send items to another list…**, **Duplicate-Item Guard**, **Duplicate List** templates, **Share/Copy as readable text**, **Find in note**, **Sort A–Z**, **Clickable URLs**, **In-Editor Undo**, and **Light/Dark/System Theme**.
- **Native Android Conveniences:**
  - **Interactive Home Screen Widget** (tap items off right on your home screen, auto Light/Dark theme).
  - **Android "Share to Samlist"** (`ACTION_SEND`) and **Long-Press Launcher Shortcuts**.
  - **Time Reminders & Smart GPS Store Alerts** with 2-minute dwell delay, speed filtering, Active Hours, and workplace exclusions.
- **Resilient Markdown & Offline-First:**
  - Defensive `.md` parser handles manual external edits gracefully without data loss.
  - Full offline editing queue on Android (Room + WorkManager) and Web (`localStorage` dirty queue).
- **10 languages** on both Android and Web: English, Swedish, Norwegian, Danish, Finnish, German, Spanish, French, Dutch and Italian.

---

## Architecture

```mermaid
flowchart LR
    Android["Android App (Kotlin + Compose + Room)"] --> Cloud["Google Drive or Dropbox (.md files + folders)"]
    Web["Web App (Angular 22)"] --> Cloud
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
Requires Android SDK (API 37) and any JDK from 17 up to start Gradle, which then downloads the Java 25 it builds with.

```bash
# Run all unit tests
./gradlew testDebugUnitTest

# Build debug APK (app/build/outputs/apk/debug/app-debug.apk)
./gradlew assembleDebug
```

### Web App
Requires Node.js 26 (see [`web/.nvmrc`](web/.nvmrc)).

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
