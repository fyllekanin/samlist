# Setting Up Google Drive Sync for Samlist (Android & Web)

Because **Samlist** has **no backend server**, both the Android app (`app.samlist`) and the Web App (`https://samlist.app`) talk directly to the Google Drive REST API v3 using your own free Google Cloud project.

---

## 1. Create a Google Cloud Project & Enable Drive API
1. Go to [Google Cloud Console](https://console.cloud.google.com/).
2. Create a new project (e.g., **Samlist**).
3. Go to **APIs & Services → Library**, search for **Google Drive API**, and click **Enable**.

## 2. Configure the OAuth Consent Screen
1. Go to **Google Auth Platform** (or **APIs & Services → OAuth consent screen**).
2. Choose **External** user type.
3. Fill in:
   - **App name:** `Samlist`
   - **User support email & Developer contact email:** your email address
4. Under **Data Access / Scopes**, add:
   - `https://www.googleapis.com/auth/drive`
5. Under **Audience / Test Users**, keep the publishing status in **Testing** (free for up to 100 test users, no audit required) and add the Google accounts you want to use with Samlist.

---

## 3. Android OAuth 2.0 Client ID
1. Go to **APIs & Services → Credentials → Create Credentials → OAuth client ID**.
2. Application type: **Android**.
3. Fill in:
   - **Package name:** `app.samlist`
   - **SHA-1 certificate fingerprint:** Get your debug or release keystore SHA-1 by running:
     ```bash
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
     ```
4. Click **Create**. No client secret needs to be embedded in the Android app.

---

## 4. Web App OAuth 2.0 Client ID + Cloudflare Pages
1. In the **same** Google Cloud project, go to **Credentials → Create Credentials → OAuth client ID**.
2. Application type: **Web application**.
3. Under **Authorized JavaScript origins**, add:
   - `https://samlist.app` (your production domain)
   - `http://localhost:4200` (for local Angular dev server)
4. Click **Create** and copy the **Client ID** (ends in `.apps.googleusercontent.com`).
5. Deploy `web/` on **Cloudflare Pages** (or any static host):
   - Connect your GitHub repository.
   - **Root directory:** `web`
   - **Build command:** `npm run build`
   - **Build output directory:** `dist/samlist-web/browser`
   - **Environment variables:**
     - `GOOGLE_CLIENT_ID = <your-web-client-id>`
     - `NODE_VERSION = 24.24.0` *(also specified in `web/.nvmrc`)*
   - Attach your custom domain (e.g. `samlist.app`) in Cloudflare Pages → Custom domains!
