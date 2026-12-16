import { CloudProvider } from '../models/samlist.models';

export interface PkcePendingState {
  provider: Exclude<CloudProvider, 'google_drive'>;
  clientId: string;
  verifier: string;
  state: string;
  redirectUri: string;
}

export interface OAuthTokenResult {
  accessToken: string;
  refreshToken?: string;
  expiresIn: number;
}

const STORAGE_PKCE_PENDING = 'samlist_pkce_pending_v1';

function base64Url(bytes: Uint8Array): string {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

async function sha256Base64Url(input: string): Promise<string> {
  const data = new TextEncoder().encode(input);
  const hash = await crypto.subtle.digest('SHA-256', data);
  return base64Url(new Uint8Array(hash));
}

function randomToken(byteLen = 32): string {
  const buf = new Uint8Array(byteLen);
  crypto.getRandomValues(buf);
  return base64Url(buf);
}

export async function beginPkceRedirect(
  provider: Exclude<CloudProvider, 'google_drive'>,
  clientId: string
): Promise<void> {
  const verifier = randomToken(48);
  const challenge = await sha256Base64Url(verifier);
  const state = randomToken(16);
  const redirectUri = `${window.location.origin}/`;

  const pending: PkcePendingState = { provider, clientId, verifier, state, redirectUri };
  sessionStorage.setItem(STORAGE_PKCE_PENDING, JSON.stringify(pending));

  if (provider === 'dropbox') {
    const params = new URLSearchParams({
      client_id: clientId,
      response_type: 'code',
      code_challenge: challenge,
      code_challenge_method: 'S256',
      token_access_type: 'offline',
      redirect_uri: redirectUri,
      state,
    });
    window.location.assign(`https://www.dropbox.com/oauth2/authorize?${params.toString()}`);
  } else {
    const params = new URLSearchParams({
      client_id: clientId,
      response_type: 'code',
      redirect_uri: redirectUri,
      scope: 'openid profile email offline_access User.Read Files.ReadWrite',
      code_challenge: challenge,
      code_challenge_method: 'S256',
      response_mode: 'query',
      state,
    });
    window.location.assign(`https://login.microsoftonline.com/common/oauth2/v2.0/authorize?${params.toString()}`);
  }
}

export async function consumePkceRedirectCallback(): Promise<{
  provider: Exclude<CloudProvider, 'google_drive'>;
  clientId: string;
  tokens: OAuthTokenResult;
} | null> {
  if (typeof window === 'undefined') return null;
  const params = new URLSearchParams(window.location.search);
  const code = params.get('code');
  const state = params.get('state');
  const err = params.get('error');
  const rawPending = sessionStorage.getItem(STORAGE_PKCE_PENDING);
  if (!rawPending || (!code && !err)) return null;

  sessionStorage.removeItem(STORAGE_PKCE_PENDING);
  // Clean OAuth query params from the address bar immediately
  window.history.replaceState(null, '', window.location.pathname);

  if (err) {
    throw new Error(params.get('error_description') || err);
  }
  const pending = JSON.parse(rawPending) as PkcePendingState;
  if (!code || pending.state !== state) {
    throw new Error('OAuth state mismatch. Please try connecting again.');
  }

  const tokenUrl =
    pending.provider === 'dropbox'
      ? 'https://api.dropboxapi.com/oauth2/token'
      : 'https://login.microsoftonline.com/common/oauth2/v2.0/token';

  const body = new URLSearchParams({
    client_id: pending.clientId,
    grant_type: 'authorization_code',
    code,
    redirect_uri: pending.redirectUri,
    code_verifier: pending.verifier,
  });

  const res = await fetch(tokenUrl, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`OAuth token exchange failed (HTTP ${res.status}): ${text.slice(0, 160)}`);
  }
  const data = (await res.json()) as {
    access_token?: string;
    refresh_token?: string;
    expires_in?: number;
  };
  if (!data.access_token) {
    throw new Error('Provider returned no access token.');
  }
  return {
    provider: pending.provider,
    clientId: pending.clientId,
    tokens: {
      accessToken: data.access_token,
      refreshToken: data.refresh_token,
      expiresIn: data.expires_in ?? 3600,
    },
  };
}

export async function refreshPkceToken(
  provider: Exclude<CloudProvider, 'google_drive'>,
  clientId: string,
  refreshToken: string
): Promise<OAuthTokenResult> {
  const tokenUrl =
    provider === 'dropbox'
      ? 'https://api.dropboxapi.com/oauth2/token'
      : 'https://login.microsoftonline.com/common/oauth2/v2.0/token';

  const body = new URLSearchParams({
    client_id: clientId,
    grant_type: 'refresh_token',
    refresh_token: refreshToken,
  });
  if (provider === 'onedrive') {
    body.set('scope', 'openid profile email offline_access User.Read Files.ReadWrite');
  }

  const res = await fetch(tokenUrl, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });
  if (!res.ok) {
    throw new Error(`Token refresh failed (HTTP ${res.status})`);
  }
  const data = (await res.json()) as {
    access_token?: string;
    refresh_token?: string;
    expires_in?: number;
  };
  if (!data.access_token) {
    throw new Error('Refresh returned no access token.');
  }
  return {
    accessToken: data.access_token,
    refreshToken: data.refresh_token || refreshToken,
    expiresIn: data.expires_in ?? 3600,
  };
}
