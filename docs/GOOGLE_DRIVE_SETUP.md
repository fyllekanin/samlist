# Setting Up Google Drive Sync for Samlist (Android & Web)

Because **Samlist** stores all user data directly in Google Drive (with only an ephemeral zero-storage E2E-encrypted WebSocket relay for live collaboration), both the Android app (`app.samlist`) and the Web App (`https://samlist.app`) talk directly to the Google Drive REST API v3 using the privacy-friendly **`drive.file`** scope (non-sensitive — no paid CASA security audit required).

---

## 1. Create a Google Cloud Project & Enable APIs
1. Go to [Google Cloud Console](https://console.cloud.google.com/).
2. Create a project (e.g., **Samlist**).
3. Go to **APIs & Services → Library** and enable **both**:
   - **Google Drive API**
   - **Google Picker API** *(used on Web to import lists/folders shared with you under `drive.file`)*

## 2. Configure Google Auth Platform (Branding, Scopes & Audience)
1. Go to **Google Auth Platform → Branding**:
   - **App name:** `Samlist`
   - **App home page:** `https://samlist.app` *(or your own domain)*
   - **Privacy policy link:** `https://samlist.app/privacy`
   - **Terms of service link:** `https://samlist.app/terms`
   - **Authorized domains:** `samlist.app`
2. Go to **Google Auth Platform → Data Access → Add or remove scopes**:
   - Add **ONLY** `https://www.googleapis.com/auth/drive.file` *(non-sensitive per-file scope)*.
3. Go to **Google Auth Platform → Audience**:
   - For personal testing, stay in **Testing** and add your Gmail addresses under **Test users**.
   - For public launch, verify your domain in [Google Search Console](https://search.google.com/search-console) and click **Publish app** (non-sensitive `drive.file` requires no CASA audit!).

---

## 3. Android OAuth 2.0 Client ID
1. Go to **Google Auth Platform → Clients → Create Client**.
2. Application type: **Android**.
3. Fill in:
   - **Package name:** `app.samlist`
   - **SHA-1 certificate fingerprints:** Create separate Android OAuth clients (all with package `app.samlist`) for each signing key you use:
     - **Debug keystore:**
       ```bash
       keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
       ```
     - **Release / GitHub Actions keystore:**
       ```bash
       keytool -list -v -keystore samlist-release.jks -alias samlist | grep SHA1
       ```
     - **Google Play App Signing** *(when publishing to Play Store)*: copy the **App signing key certificate SHA-1** from Play Console → Setup → App signing.
4. Click **Create**. No client secret needs to be embedded in the Android app.

---

## 4. Web App OAuth Client ID + Picker API Key + Cloudflare Pages
1. In the **same** Google Cloud project, create a **Web application** OAuth Client ID:
   - **Authorized JavaScript origins:**
     - `https://samlist.app` *(your production domain)*
     - `http://localhost:4200` *(for local Angular dev server)*
   - Copy the **Client ID** (ends in `.apps.googleusercontent.com`).
2. Go to **APIs & Services → Credentials → Create Credentials → API key** *(for Google Picker)*:
   - Edit the key and restrict it:
     - **Website restrictions (HTTP referrers):** `https://samlist.app/*` and `http://localhost:4200/*`
     - **API restrictions:** restrict key to **Google Picker API**
   - Copy the **API Key**.
3. Deploy `web/` on **Cloudflare Pages** (or any static host):
   - Connect your GitHub repository.
   - **Root directory:** `web`
   - **Build command:** `npm run build`
   - **Build output directory:** `dist/samlist-web/browser`
   - **Environment variables:**
     - `GOOGLE_CLIENT_ID = <your-web-client-id>`
     - `GOOGLE_API_KEY = <your-restricted-picker-api-key>`
     - `NODE_VERSION = 24.24.0` *(also specified in `web/.nvmrc`)*
   - Attach your custom domain (e.g. `samlist.app`) in Cloudflare Pages → Custom domains!

---

## 5. Ephemeral Real-Time Sync Worker (Cloudflare Workers + Durable Objects)
1. Configure your custom domain in `sync/wrangler.toml` (`sync.samlist.app`).
2. Add GitHub Actions repository secrets:
   - `CLOUDFLARE_API_TOKEN` (Workers Scripts Edit + Workers Routes Edit)
   - `CLOUDFLARE_ACCOUNT_ID`
3. Push changes under `sync/` to `main` (or run `cd sync && npx wrangler deploy`) — verify with `curl https://sync.samlist.app/health`.
