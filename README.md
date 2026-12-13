# Samlist

**Samlist** (*Samla + Lista*) is a serverless, offline-first shared lists & notes app for **Android** and **Web** ([samlist.app](https://samlist.app)), backed by human-readable **Markdown (`.md`)** files on **Google Drive**.

No custom backend servers, no subscriptions, and your lists stay 100% yours in your own Google Drive.

- **Web App:** [samlist.app](https://samlist.app)
- **Android App:** [Download latest `.apk` from GitHub Releases](https://github.com/fyllekanin/samlist/releases/latest)

---

## Key Features

- **Clear Shared vs. Personal UX:** Dedicated **Shared**, **Personal**, and **All** tabs with unmistakable collaborator badges (`Shared by …` / `Shared with …`).
- **Individual Lists & Shared Collections:**
  - Create **Checklists**, **Bullet Lists**, and **Plain Text** notes.
  - Group related lists into **Collections** (e.g. *Skiing 2026*) backed by Google Drive folders — share a collection once and every existing & future list inside it is shared automatically.
- **Smart Grocery Mode** *(for checklists tagged `Grocery store` / `Matbutik`)*:
  - Automatic Swedish & English supermarket aisle grouping (*Produce*, *Bakery*, *Dairy*, *Meat & Fish*, *Pantry*, *Frozen*, *Drinks*, *Hygiene & Home*).
  - Natural quantity, unit & brand/comment input (e.g. `2 liter mjölk`, `nötfärs 800g`, `3 paket bacon`) stored cleanly as readable Markdown (`- [ ] Nötfärs — 800 g (Ekologisk)`).
  - Local purchase history with one-tap **Favorites**, **Autocomplete**, and **Recurring restock** suggestions.
- **Time Reminders & Smart GPS Store Alerts** *(Android)*:
  - Scheduled time reminders per note.
  - Hardware geofencing + free OpenStreetMap nearby store discovery with 2-minute dwell delay, speed filtering (ignores driving past), customizable Active Hours, and per-store exclusions (e.g. workplace shifts).
- **Resilient Markdown & Conflict Safety:**
  - Defensive `.md` parser handles manual external edits gracefully without data loss or crashes.
  - Checksum-based conflict detection with **Merge Both**, **Keep Mine**, and **Keep Drive** resolution.
- **Bilingual (`sv` & `en`):** Full **Swedish** and **English** support out of the box with an in-app language switcher.
- **Works Everywhere:** Native Kotlin + Jetpack Compose Android app (`app/`) **and** a responsive Angular 22 Web App (`web/`) for phones, tablets, and desktops.

---

## Architecture

```mermaid
flowchart LR
    Android["Android App (Kotlin + Compose + Room)"] --> Drive["Google Drive REST API v3 (.md files + folders)"]
    Web["Web App (Angular 22)"] --> Drive
```

Every note is stored as a standard `.md` file with an optional metadata comment:

```markdown
<!-- samlist:type=checklist color=sage category=grocery -->
- [ ] Mjölk — 2 liter (Arla)
- [x] Ägg — 12 st
- [ ] Nötfärs — 800 g (Ekologisk)
```

---

## Project Structure

- [`app/`](app/) — Native Android app (Kotlin, Jetpack Compose, Material 3, Room, WorkManager, Play Services Auth & Location)
- [`web/`](web/) — Responsive Web App (Angular 22, TypeScript, Signals) for mobile & desktop browsers
- [`docs/GOOGLE_DRIVE_SETUP.md`](docs/GOOGLE_DRIVE_SETUP.md) — Self-hosting & Google Cloud OAuth setup guide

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

Want to run your own instance or develop with Google Drive sync? See [`docs/GOOGLE_DRIVE_SETUP.md`](docs/GOOGLE_DRIVE_SETUP.md).

---

## License

Licensed under the [MIT License](LICENSE).
