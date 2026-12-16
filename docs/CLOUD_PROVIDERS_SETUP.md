# Cloud Providers Setup (Dropbox)

Samlist is 100% serverless and supports **Google Drive** and **Dropbox** (one active cloud provider at a time). Both store your lists as plain `.md` files inside a `/Samlist` folder (with Collections as subfolders), support real-time E2E-encrypted live sync via `sync.samlist.app`, and use OAuth 2.0 PKCE (no client secrets required!).

---

## Dropbox Setup (~3 minutes, free)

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

## Notes on Sharing
- Because Samlist has no central database server, sharing uses your connected cloud provider's native sharing permissions:
  - Google Drive users share with Google Drive users.
  - Dropbox users share with Dropbox users.
