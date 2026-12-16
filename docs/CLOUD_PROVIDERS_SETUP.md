# Cloud Providers Setup (Dropbox & OneDrive)

Samlist is 100% serverless and supports **Google Drive**, **Dropbox**, and **OneDrive** (one active cloud provider at a time). All three store your lists as plain `.md` files inside a `/Samlist` folder (with Collections as subfolders), support real-time E2E-encrypted live sync via `sync.samlist.app`, and use OAuth 2.0 PKCE (no client secrets required!).

---

## 1. Dropbox Setup (~3 minutes, free)

1. Open **https://www.dropbox.com/developers/apps** → **Create app**.
2. Choose:
   - **API:** Scoped access
   - **Type of access:** **Full Dropbox** *(required so you can share files/folders with other Dropbox users)*
   - **App name:** `Samlist` (or `Samlist Notes`)
3. Under the **Permissions** tab, check:
   - `account_info.read`
   - `files.metadata.read`, `files.metadata.write`
   - `files.content.read`, `files.content.write`
   - `sharing.read`, `sharing.write`
   - Click **Submit**.
4. Under the **Settings** tab → **OAuth 2 → Redirect URIs**, add BOTH:
   - `https://samlist.app/`
   - `app.samlist://oauth/dropbox`
   *(Optional for local dev: `http://localhost:4200/`)*
5. Copy the **App key** (you do **not** need the App secret — Samlist uses PKCE!).
6. Add it to:
   - **Cloudflare Pages** → Settings → Environment variables: `DROPBOX_APP_KEY` = `<your App key>` (redeploy Pages).
   - **GitHub Repository Secrets** (for Android releases): `DROPBOX_APP_KEY` = `<your App key>`.

---

## 2. Microsoft OneDrive Setup (~4 minutes, free)

1. Open **https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade** (free Microsoft / Azure account — no credit card required for App Registrations).
2. Click **+ New registration**:
   - **Name:** `Samlist`
   - **Supported account types:** **Accounts in any organizational directory and personal Microsoft accounts** *(important so regular `@outlook.com`/`@hotmail.com`/`@live.com` users can sign in!)*
   - Click **Register**.
3. Copy the **Application (client) ID** from the Overview page.
4. Go to **Authentication → + Add a platform**:
   - **Single-page application (SPA):** add Redirect URI `https://samlist.app/` *(optional local dev: `http://localhost:4200/`)*
   - **Mobile and desktop applications:** add Custom Redirect URI `app.samlist://oauth/onedrive`
   - Click **Save**.
5. Go to **API permissions → + Add a permission → Microsoft Graph → Delegated permissions**, add:
   - `openid`, `profile`, `email`, `offline_access`
   - `User.Read`
   - `Files.ReadWrite`
6. Add the **Application (client) ID** to:
   - **Cloudflare Pages** → Settings → Environment variables: `ONEDRIVE_CLIENT_ID` = `<your Client ID>` (redeploy Pages).
   - **GitHub Repository Secrets** (for Android releases): `ONEDRIVE_CLIENT_ID` = `<your Client ID>`.

---

## Notes on Sharing
- Because Samlist has no central database server, sharing uses your connected cloud provider's native sharing permissions:
  - Google Drive users share with Google Drive users.
  - Dropbox users share with Dropbox users.
  - OneDrive users share with OneDrive users.
