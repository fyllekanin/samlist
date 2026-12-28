export type CloudProvider = 'google_drive' | 'dropbox';
export type NoteType = 'checklist' | 'bullet' | 'text';
export type NoteColor = 'default' | 'sage' | 'sand' | 'sky' | 'blossom' | 'lavender';
export type NoteCategory = 'none' | 'grocery' | 'pharmacy' | 'hardware' | 'home' | 'errand';
export type ShareDirection = 'personal' | 'shared_by_me' | 'shared_with_me';
export type HomeTab = 'shared' | 'personal' | 'all';
export type GroceryAisle =
  | 'produce'
  | 'bakery'
  | 'dairy'
  | 'meat_fish'
  | 'pantry'
  | 'frozen'
  | 'drinks'
  | 'hygiene_home'
  | 'other';

export interface ListItem {
  id: string;
  text: string;
  isChecked: boolean;
}

export interface ParsedNoteContent {
  type: NoteType;
  color: NoteColor;
  category: NoteCategory;
  isArchived?: boolean;
  isPinned?: boolean;
  plainText: string;
  items: ListItem[];
  rawMarkdown: string;
  warnings: string[];
}

export interface Note {
  id: string;
  title: string;
  type: NoteType;
  color: NoteColor;
  category: NoteCategory;
  collectionId: string | null;
  rawMarkdown: string;
  parsed: ParsedNoteContent;
  isPinned: boolean;
  canEdit?: boolean;
  shareDirection: ShareDirection;
  ownerName: string | null;
  sharedWith: string[];
  driveFileId: string | null;
  driveMd5Checksum?: string | null;
  /** When this device last saved the cloud file (the cloud's clock), while that is still the version it knows */
  savedHereAt?: number;
  conflictRemoteMarkdown?: string | null;
  /** The cloud's version (the one with this checksum) that unsaved changes here started from, to merge with others' */
  cloudBase?: { title: string; rawMarkdown: string; checksum: string } | null;
  shareLinkRoomId?: string | null;
  shareLinkRole?: 'owner' | 'joined' | null;
  shareLinkRevoked?: boolean;
  updatedAt: number;
}

export interface NoteCollection {
  id: string;
  title: string;
  color: NoteColor;
  isPinned: boolean;
  canEdit?: boolean;
  shareDirection: ShareDirection;
  ownerName: string | null;
  sharedWith: string[];
  driveFolderId: string | null;
  /** Folders your other devices made for this same collection */
  extraFolderIds?: string[];
  /** The folder is somebody else's (shared by email in older versions), so not ours to delete */
  isOthersFolder?: boolean;
  updatedAt: number;
}

export interface DriveUser {
  displayName?: string;
  emailAddress?: string;
}

export const NOTE_COLORS: NoteColor[] = ['default', 'sage', 'sand', 'sky', 'blossom', 'lavender'];
export const NOTE_CATEGORIES: NoteCategory[] = ['none', 'grocery', 'pharmacy', 'hardware', 'home', 'errand'];
export const GROCERY_AISLES: GroceryAisle[] = [
  'produce',
  'bakery',
  'dairy',
  'meat_fish',
  'pantry',
  'frozen',
  'drinks',
  'hygiene_home',
  'other',
];
