# Samlist — Google Play Console Launch Kit

Ready-to-paste copy, policy declarations, and checklist for publishing **Samlist** (`app.samlist`) on Google Play Console.

---

## 1. Store Listing — English (en-US)

- **App name (max 30 chars):** `Samlist`
- **Short description (max 80 chars):**
  `Shared checklists, smart groceries & notes, kept in your own cloud.`
- **Full description (max 4000 chars):**
  ```text
  Samlist is a fast, calm, serverless app for shared lists, collections, and notes—backed directly by standard Markdown (.md) files in your own Google Drive or Dropbox.

  No proprietary servers, no subscriptions, and no vendor lock-in. Your lists live as readable files you own and can access anytime on Android and the web (samlist.app).

  SHARED LISTS MADE EFFORTLESS
  • Share a list—or an entire Collection (like "Ski Trip")—with a link. Those who open it need no account.
  • Clear "Shared" badges show which lists are shared; stop sharing whenever you like.
  • Check-offs and edits show up for everyone while you shop, end-to-end encrypted.

  ADD A WHOLE LIST AT ONCE
  • Paste a list, say it, or take a photo of a recipe or note. Photos are read on your phone and never uploaded.
  • Write "tacos for 6" and let ChatGPT, Gemini or Claude make the list. You tick what to add.
  • Send a 1-tap "At the store!" nudge so everyone viewing the list can add last-minute items.

  SMART GROCERY MODE
  • Automatically groups items by store aisle (Produce, Dairy, Meat & Fish, Bakery, Pantry, Frozen, Drinks, Hygiene & Home).
  • Type naturally like "2 liter milk (Arla)" to automatically format quantity badges and brand notes.
  • Smart deduplication prevents duplicate items and moves checked-off items back to the list when re-added.
  • Optional Favorites, recurring restock suggestions, and screen-awake mode while shopping.

  COLLECTIONS, CHECKLISTS, BULLETS & NOTES
  • Instant Quick-Capture bar right on the home screen adds items straight to your grocery or pinned list.
  • Supports Checklists, Bullet Lists, and Plain Text notes (with clickable URL detection and Find-in-Note highlighting).
  • Works fully offline—changes queue locally and sync cleanly when back online, with automatic conflict merging.
  • Home screen widget, dark/light/system themes, and 10 languages.

  OPTIONAL STORE ARRIVAL ALERTS (100% ON-DEVICE)
  • Tag a list (Grocery, Pharmacy, Hardware) and optionally get a gentle notification when you arrive at a saved store.
  • Includes speed filtering (won't fire while driving past), cooldowns, and workplace/store exclusions.
  • All geofencing runs 100% locally on your Android device—your location is never sent to any server.
  ```

---

## 2. Store Listing — Swedish (sv-SE)

- **Appnamn (max 30 tecken):** `Samlist`
- **Kort beskrivning (max 80 tecken):**
  `Delade checklistor, smarta inköp & anteckningar i ditt eget moln.`
- **Fullständig beskrivning:**
  ```text
  Samlist är en snabb, enkel och serverlös app för delade listor, samlingar och anteckningar — synkad direkt som vanliga Markdown-filer (.md) i din egen Google Drive eller Dropbox.

  Inga egna utvecklarservrar, inga abonnemang och ingen inlåsning. Dina listor finns alltid tillgängliga både i Android-appen och på webben (samlist.app).

  ENKEL DELNING I REALTID
  • Dela en lista — eller en hel samling (t.ex. "Skidresan") — med en länk. Den som öppnar den behöver inget konto.
  • Tydliga "Delad"-etiketter visar vilka listor som delas; sluta dela när du vill.
  • Avbockningar och ändringar syns för alla medan ni handlar, krypterat ände-till-ände.

  LÄGG TILL EN HEL LISTA PÅ EN GÅNG
  • Klistra in en lista, säg den eller fota ett recept eller en lapp. Bilden läses av i mobilen och skickas aldrig.
  • Skriv "tacos för 6" och låt ChatGPT, Gemini eller Claude göra listan. Du bockar i vad som ska med.
  • Skicka en snabb "Jag är i affären!"-notis så att ni inte glömmer sista minuten-varor.

  SMART INKÖPSLÄGE
  • Grupperar automatiskt varor efter butiksavdelning (Frukt & grönt, Mejeri & kyl, Kött & fisk, Bröd & bageri, Skafferi, Frys, Dryck, Hygien & hem).
  • Skriv naturligt som "2 liter mjölk (Arla)" så formateras mängd och märke automatiskt.
  • Smart dubblettskydd hindrar dubbletter och flyttar tillbaka redan avbockade varor automatiskt.
  • Favoritvaror, förslag på återkommande inköp och skärm som hålls vaken medan du handlar.

  SAMLINGAR, CHECKLISTOR & ANTECKNINGAR
  • Snabblägg direkt på startskärmen utan att ens öppna inköpslistan.
  • Stöd för checklistor, punktlistor och ren text (med klickbara länkar och sökmarkering).
  • Fungerar helt offline med smidig konflikthantering när du får täckning igen.
  • Hemskärmswidget, ljust/mörkt tema och 10 språk.

  VALFRIA BUTIKSPÅMINNELSER (100 % PÅ ENHETEN)
  • Tagga en lista (Matbutik, Apotek, Byggvaruhus) och få en påminnelse när du kommer fram till en sparad butik.
  • Smart hastighetsfilter (triggas inte när du kör förbi) samt möjlighet att undanta t.ex. din arbetsplats.
  • All geofencing sker lokalt på telefonen — din plats skickas aldrig till någon server.
  ```

---

## 3. Policy, Data Safety & Technical Checklist

- **Privacy Policy URL:** `https://samlist.app/privacy`
- **Category:** Productivity
- **Feature Graphic:** `docs/play-store-feature-graphic.png` (`1024×500`)
- **Phone screenshots:** `docs/play-store/en-US/` and `docs/play-store/sv-SE/`, in order 1–6 (`1080×1920`, made-up lists)
- **App Icon:** `web/public/icon.svg` (512×512 PNG export from `app/src/main/res/mipmap-xxxhdpi`)

### Data Safety Form Answers
- **Does your app collect or share any of the required user data types?** → **No**
  - All notes/lists are stored locally on the user's device and optionally synced directly to the user's own Google Drive using the narrow `drive.file` scope.
  - Ephemeral live presence/edits sent through `sync.samlist.app` are end-to-end encrypted (`AES-256-GCM`) with keys derived on-device and wiped immediately when the room empties.
  - Text in photos ("Add many") is read on the device with ML Kit's built-in model; pictures are never sent anywhere and ML Kit's own usage statistics are switched off (`TransportBackendDiscovery` is removed in the manifest).
  - "Ask an AI" only hands the text the user wrote to the AI app they pick, like sharing to any other app.
  - Optional store arrival alerts run 100% locally via Android Geofencing; location is never transmitted to any developer server.

### Background Location Permission Declaration (`ACCESS_BACKGROUND_LOCATION`)
- **Why does the app need background location?**
  `Samlist offers an optional Store Arrival Alert feature that notifies users when they arrive at a grocery store, pharmacy, or hardware store while they have unchecked items on a tagged checklist. Background location is required solely to register local Android Geofences so arrival alerts work when the app is closed. The permission is strictly opt-in, preceded by an in-app prominent disclosure dialog, and all geofence evaluation stays 100% on-device.`
- **Demo video tip for Google reviewers:** Record a 30-second screen recording showing: (1) opening a Grocery list → tapping the bell icon → toggling "Notify at store" → (2) the in-app **Background location for store alerts** disclosure dialog appearing before the system permission prompt → (3) saving a nearby store.

### Crucial Post-Upload Step: Play App Signing SHA-1
1. Upload `samlist-v1.4.0.aab` (from GitHub Actions artifact) to **Internal testing** or **Closed testing**.
2. In Play Console → **Test and release → Setup → App integrity → App signing**, copy the **App signing key certificate SHA-1**.
3. In **Google Cloud Console → APIs & Services → Credentials**, add a second Android OAuth 2.0 Client ID with package name `app.samlist` and that **Play App Signing SHA-1** (keep your upload keystore SHA-1 client too so local/GitHub APK installs continue working!).
4. On the same App signing page, copy the **App signing key certificate SHA-256** and add it (colon-separated, upper case) to
   `sha256_cert_fingerprints` in `web/public/.well-known/assetlinks.json`, next to the GitHub release key that is already there.
   Push to `main` so samlist.app serves it. Without this, Play installs open `samlist.app/s/…` share links in the browser
   instead of the app. Check with Play Console → **Deep links**, or on a device:
   `adb shell pm get-app-links app.samlist` (should say `samlist.app: verified`).
