import { CloudProvider, DriveUser } from '../../models/samlist.models';

// Storage keys and types shared by SamlistStoreService and its features (store/*.feature.ts).

export const STORAGE_NOTES = 'samlist_web_notes_v1';
export const STORAGE_LOCAL_MODE = 'samlist_local_mode_v1';
export const STORAGE_COLLECTIONS = 'samlist_web_collections_v1';
export const STORAGE_DRIVE_CACHE_NOTES = 'samlist_drive_cache_notes_v1';
export const STORAGE_DRIVE_CACHE_COLLECTIONS = 'samlist_drive_cache_collections_v1';
export const STORAGE_DIRTY_NOTES = 'samlist_dirty_notes_v1';
/** Cloud files deleted here whose delete hasn't reached the cloud yet */
export const STORAGE_PENDING_TRASH = 'samlist_pending_trash_v1';
/** Moved lists, renamed or deleted collections that haven't reached the cloud yet (pending-cloud.feature.ts) */
export const STORAGE_PENDING_CLOUD_CHANGES = 'samlist_pending_cloud_changes_v1';
export const STORAGE_DRIVE_SESSION = 'samlist_drive_session_v1';
export const STORAGE_LAST_EMAIL = 'samlist_last_email_v1';
export const STORAGE_RECENT_SHARE_EMAILS = 'samlist_recent_share_emails_v1';
export const STORAGE_CLIENT_ID = 'samlist_google_client_id';
export const STORAGE_API_KEY = 'samlist_google_api_key';
export const STORAGE_OWNED_COLLECTION_LINKS = 'samlist_owned_collection_links_v1';
export const STORAGE_JOINED_COLLECTION_LINKS = 'samlist_joined_collection_links_v1';
/** Links another of your devices (or tabs) stopped: noteId -> room */
export const STORAGE_STOPPED_ELSEWHERE = 'samlist_links_stopped_elsewhere_v1';
/** Lists taken out of a shared collection on this device: noteId -> { room of the collection, when } */
export const STORAGE_TAKEN_OUT_HERE = 'samlist_taken_out_here_v1';
/** The same for lists put in one */
export const STORAGE_PUT_IN_HERE = 'samlist_put_in_here_v1';
export const STORAGE_REPLACED_LINKS = 'samlist_replaced_share_links_v1';
export const STORAGE_COLLECTION_LINK_TOMBSTONES = 'samlist_collection_link_tombstones_v1';
export const STORAGE_COLLECTION_LINK_BASES = 'samlist_collection_link_bases_v1';
export const STORAGE_DROPBOX_APP_KEY = 'samlist_dropbox_app_key';

export interface PersistedDriveSession {
  provider?: CloudProvider;
  accessToken: string;
  refreshToken?: string;
  expiresAt: number;
  user: DriveUser | null;
  clientId: string;
}

export interface LiveRowConflict {
  by: string;
  itemIndex: number | null;
  myText: string;
  remoteText: string;
  isPlainText: boolean;
}

export interface LiveWhisper {
  text: string;
  isNudge: boolean;
}

/** How often share-linked lists are refreshed while the tab is visible. */
/** How long a deleted list can be brought back */
export const UNDO_DELETE_MS = 6000;
/** Lists with a link that were deleted here (id -> when), until the link has been stopped */
export const STORAGE_DELETED_LISTS = 'samlist_deleted_linked_lists_v1';
/** New lists and collections whose upload has started, until the cloud's answer is in (id -> what was sent) */
export const STORAGE_STARTED_UPLOADS = 'samlist_started_uploads_v1';
export const SHARE_LINKS_REFRESH_MS = 30_000;
export const CLOUD_REFRESH_MS = 60_000;
