import { Injectable, computed, effect, signal } from '@angular/core';
import { TRANSLATIONS as EN } from './i18n-locales/en';
import { TRANSLATIONS as SV } from './i18n-locales/sv';
import { GroceryAisle, NoteCategory, NoteColor, NoteType } from '../models/samlist.models';

export type Lang = 'en' | 'sv' | 'nb' | 'da' | 'fi' | 'de' | 'es' | 'fr' | 'nl' | 'it';

export const SUPPORTED_LANGS: { code: Lang; label: string }[] = [
  { code: 'en', label: 'EN · English' },
  { code: 'sv', label: 'SV · Svenska' },
  { code: 'nb', label: 'NB · Norsk' },
  { code: 'da', label: 'DA · Dansk' },
  { code: 'fi', label: 'FI · Suomi' },
  { code: 'de', label: 'DE · Deutsch' },
  { code: 'es', label: 'ES · Español' },
  { code: 'fr', label: 'FR · Français' },
  { code: 'nl', label: 'NL · Nederlands' },
  { code: 'it', label: 'IT · Italiano' },
];

export interface Translations {
  appName: string;
  tabShared: string;
  sharedBadge: string;
  tabPersonal: string;
  tabAll: string;
  searchPlaceholder: string;
  pickerSearch: string;
  connectDrive: string;
  connectCloud: string;
  viewFocus: string;
  viewBoard: string;
  changeLanguage: string;
  quickAddTo: (title: string) => string;
  sectionCollections: string;
  showAll: string;
  sectionListsNotes: string;
  clearSearch: string;
  newListOrCollection: string;
  allYourLists: string;
  openInFocus: string;
  boardHint: string;
  pin: string;
  unpin: string;
  leaveList: string;
  ownerStoppedSharing: string;
  remove: string;
  colorLabel: string;
  previous: string;
  previousMatch: string;
  next: string;
  nextMatch: string;
  moveUp: string;
  moveDown: string;
  selectOrCreateList: string;
  save: string;
  noListsMatchedSearch: string;
  confirmLeaveList: (title: string) => string;
  emptyNote: string;
  emptyList: string;
  open: string;
  addedTo: (title: string) => string;
  joinedSharedList: (title: string) => string;
  startWithoutCloud: string;
  startWithoutCloudHint: string;
  allItemsUnchecked: string;
  confirmTypeChangeLosesChecks: string;
  listArchived: string;
  listRestored: string;
  cloudModalTitle: string;
  connected: string;
  cloudChooserIntro: string;
  providerDriveHint: string;
  providerDropboxHint: string;
  joinSharedLinkTitle: string;
  join: string;
  shareLinkTitle: string;
  shareLinkActive: string;
  shareLinkDesc: string;
  linkCopied: string;
  copyLink: string;
  sendLink: string;
  resetLink: string;
  stopSharing: string;
  creatingLink: string;
  createShareLink: string;
  couldNotCopyLink: string;
  confirmRemoveAccess: (email: string) => string;
  confirmResetLink: string;
  confirmStopSharingLink: string;
  inviteByEmailTitle: string;
  inviteByEmailProviderNote: (provider: string) => string;
  inviteByEmailNotConnected: string;
  guestJoinedLocalOnly: string;
  dismiss: string;
  invalidShareLink: string;
  you: string;
  untitledCollection: string;
  sharedCollectionGone: string;
  collectionShareLinkDesc: string;
  collectionMembersHint: string;
  confirmStopSharingCollection: string;
  joinedSharedCollection: (title: string) => string;
  leaveCollection: string;
  confirmLeaveCollection: (title: string) => string;
  collectionStoppedBanner: (name: string) => string;
  removeCollection: string;
  ownerFallbackName: string;
  shareMigrateNote: string;
  shareMigrateAction: string;
  openInAppBanner: string;
  openInAppAction: string;
  getTheApp: string;
  confirmRemoveFromSharedCollection: (title: string, collection: string) => string;
  sharedListGone: string;
  cloudReconnectBanner: (provider: string, email: string | null) => string;
  cloudReconnect: string;
  cloudUnreachable: (provider: string) => string;
  cloudSignInCancelled: (provider: string) => string;
  cloudNoPermission: (provider: string) => string;
  cloudItemNotFound: (provider: string) => string;
  syncFailed: string;
  browserStorageFull: string;
  syncNow: string;
  disconnect: string;
  newBtn: string;
  newList: string;
  newCollection: string;
  checklist: string;
  groceryList: string;
  bullet: string;
  text: string;
  titlePlaceholder: string;
  textPlaceholder: string;
  addItemPlaceholder: string;
  /** Read out by screen readers for an item's text field */
  itemLabel: string;
  addGroceryPlaceholder: string;
  add: string;
  checkedHeader: string;
  uncheckAll: string;
  clearChecked: string;
  groupByAisle: string;
  rawMd: string;
  share: string;
  shareNoteTitle: string;
  shareCollectionTitle: string;
  shareCollectionHint: string;
  copyInviteLink: string;
  inviteLinkCopied: string;
  emailPlaceholder: string;
  onlyYou: string;
  delete: string;
  undo: string;
  noteDeleted: string;
  confirmDeleteCollection: (title: string) => string;
  confirmDeleteCollectionShared: string;
  renameCollection: string;
  collectionLabel: string;
  noCollection: string;
  moveToCollection: string;
  newCollectionTitle: string;
  moveOneTo: (t: string, c: string) => string;
  moveManyTo: (n: number, c: string) => string;
  takeOutOne: (t: string, c: string) => string;
  moveLeaves: (c: string) => string;
  moveKeepLink: string;
  moveStopShared: (c: string) => string;
  moveStopPrivate: string;
  takeOut: string;
  removeFromAll: (c: string) => string;
  moveGains: (c: string) => string;
  takenOut: (t: string, c: string) => string;
  moveBtn: string;
  movedTo: (c: string) => string;
  movedOut: string;
  addExistingLists: string;
  noListsToAdd: string;
  addPicked: (n: number) => string;
  cancel: string;
  convertType: string;
  exportAllMd: string;
  exportNoteMd: string;
  copyAsText: string;
  copiedAsText: string;
  duplicateList: string;
  duplicateSuffix: string;
  alreadyOnList: (item: string) => string;
  amount: string;
  amountLess: string;
  amountMore: string;
  amountNone: string;
  amountRemove: string;
  sectionPinned: string;
  deleteListQuestion: (title: string) => string;
  showAsFile: string;
  checklistHint: string;
  groceryListHint: string;
  bulletHint: string;
  textHint: string;
  collectionHint: string;
  timeJustNow: string;
  timeMinutesAgo: (n: number) => string;
  timeHoursAgo: (n: number) => string;
  timeYesterday: string;
  timeDaysAgo: (n: number) => string;
  groceryDetails: string;
  groceryComment: string;
  groceryCommentPlaceholder: string;
  groceryFavorite: string;
  groceryFavoriteHint: string;
  groceryRepeat: string;
  repeatOff: string;
  repeatWeekly: string;
  repeatTwoWeeks: string;
  repeatMonthly: string;
  groceryRunningLow: string;
  groceryFavorites: string;
  aisleLabel: string;
  aisleAutomatic: (aisle: string) => string;
  aisleMoved: (item: string, aisle: string) => string;
  uncheckedReadded: (item: string) => string;
  itemsPasted: (count: number) => string;
  addMany: string;
  addManyHint: (button: string) => string;
  addManyHintOk: string;
  addManyTitle: string;
  addManyPlaceholder: string;
  addManyPaste: string;
  addManyAskAi: string;
  addManyNext: string;
  addManyAskFirst: string;
  addManyAskInfo: string;
  addManyAskCopied: string;
  addManyWaiting: string;
  addManyPasteAnswer: string;
  addManyPasteOld: string;
  addManyPasteEmpty: string;
  addManyPasteSelf: string;
  addManyChoose: string;
  addManyOnList: string;
  addManyAll: string;
  addManyNone: string;
  addManyAdd: (n: number) => string;
  addManyAnd: string;
  addManyPrompt: (q: string) => string;
  itemRemoved: string;
  checkedCleared: (count: number) => string;
  offlineLabel: string;
  pendingSyncLabel: string;
  offlinePendingLabel: (count: number) => string;
  updateReadyLabel: string;
  updateReloadLabel: string;
  themeLabel: (mode: 'system' | 'light' | 'dark') => string;
  liveAdded: (by: string, item: string) => string;
  liveChecked: (by: string, item: string) => string;
  liveUnchecked: (by: string, item: string) => string;
  liveDeleted: (by: string, item: string) => string;
  liveUpdatedList: (by: string) => string;
  liveAtStore: (by: string) => string;
  atStoreBtn: string;
  atStoreSent: string;
  atStoreCopied: string;
  atStoreMessage: (title: string) => string;
  shareRoleEditor: string;
  shareRoleViewer: string;
  shareRecentRecipients: string;
  viewOnlyBanner: string;
  applyRawMode: string;
  sendToList: string;
  sentToList: (count: number, target: string) => string;
  archive: string;
  unarchive: string;
  archivedHeader: (count: number) => string;
  findInNote: string;
  findPlaceholder: string;
  findMatches: (count: number) => string;
  sortAZ: string;
  sortedAZ: string;
  allDoneTitle: string;
  allDoneSubtitle: string;
  moreOptions: string;
  customizeList: string;
  confirmDisconnect: string;
  archivedBanner: string;
  driveConflictTitle: string;
  driveConflictBody: string;
  driveConflictMerge: string;
  driveConflictUseRemote: string;
  close: string;
  back: string;
  category: string;
  collectionPrompt: string;
  emptyShared: string;
  emptyPersonal: string;
  emptyAll: string;
  emptyCollection: string;
  listsCountOne: string;
  listsCountMany: (n: number) => string;
  doneSummary: (done: number, total: number) => string;
  sharedBy: (name: string) => string;
  sharedWith: (emails: string[]) => string;
  driveBannerTitle: string;
  driveBannerBody: string;
  clientIdPrompt: string;
  liveUpdatedBadge: string;
  liveUpdatedBy: (name: string) => string;
  someone: string;
  newGroup: string;
  groupNamePlaceholder: string;
  addToGroup: (name: string) => string;
  removeGroup: string;
  groupRemoved: string;
  dragToMove: string;
  checkedBy: (name: string) => string;
  peerViewing: (name: string) => string;
  peerEditing: (name: string) => string;
  peerEditingLine: (name: string, line: number) => string;
  liveConflictRowTitle: (name: string) => string;
  liveConflictTextTitle: (name: string) => string;
  liveConflictKeepMine: string;
  liveConflictUseTheirs: (name: string) => string;
  liveConflictKeepBoth: string;
  footerPrivacy: string;
  footerTerms: string;
  footerDownloadAndroid: string;
  footerServerless: string;
  /** Title and description in search results */
  seoTitle: string;
  seoDescription: string;
  landingEyebrow: string;
  landingTitle: string;
  landingSubtitle: string;
  landingDownloadAndroid: string;
  landingTryDemo: string;
  landingBackToOverview: string;
  landingFeatures: { icon: string; title: string; body: string }[];
  landingHow: string;
  landingSteps: string[];
  landingFaqTitle: string;
  landingFaq: { q: string; a: string }[];
  /** Pages about one use (scripts/pages/copy.mjs), in the languages they exist in */
  landingTopics: { href: string; label: string }[];
  landingDriveTitle: string;
  landingDriveBody: string;
  landingPrivacyLink: string;
  privacyTitle: string;
  privacyUpdated: string;
  privacySections: { heading: string; body: string }[];
  termsTitle: string;
  termsUpdated: string;
  termsSections: { heading: string; body: string }[];
  colors: Record<NoteColor, string>;
  categories: Record<NoteCategory, string>;
  aisles: Record<GroceryAisle, string>;
  types: Record<NoteType, string>;
}

const DICTIONARY: Record<'en' | 'sv', Translations> = { en: EN, sv: SV };

const LOCALE_LOADERS: Partial<Record<Lang, () => Promise<{ TRANSLATIONS: Translations }>>> = {
  nb: () => import('./i18n-locales/nb'),
  da: () => import('./i18n-locales/da'),
  fi: () => import('./i18n-locales/fi'),
  de: () => import('./i18n-locales/de'),
  es: () => import('./i18n-locales/es'),
  fr: () => import('./i18n-locales/fr'),
  nl: () => import('./i18n-locales/nl'),
  it: () => import('./i18n-locales/it'),
};

const VALID_LANGS = new Set<string>(SUPPORTED_LANGS.map((l) => l.code));

@Injectable({ providedIn: 'root' })
export class I18nService {
  readonly supportedLangs = SUPPORTED_LANGS;
  readonly lang = signal<Lang>(this.detectInitialLang());
  private readonly loaded = signal<Partial<Record<Lang, Translations>>>(DICTIONARY);
  readonly t = computed(() => this.loaded()[this.lang()] ?? DICTIONARY.en);

  private wanted: Lang = this.lang();

  constructor() {
    effect(() => {
      const currentLang = this.lang();
      try {
        localStorage.setItem('samlist_lang', currentLang);
      } catch {
        // ignore storage errors
      }
      if (typeof document !== 'undefined') {
        document.documentElement.lang = currentLang;
      }
    });
  }

  /** Before the app is drawn the first time, so nobody sees a flash of English first. */
  ready(): Promise<void> {
    return this.load(this.lang());
  }

  /** The texts on screen change once the new ones are there. */
  setLang(next: Lang): void {
    if (!VALID_LANGS.has(next)) return;
    this.wanted = next;
    void this.load(next).then(() => {
      if (this.wanted === next) this.lang.set(next);
    });
  }

  private async load(lang: Lang): Promise<void> {
    const loader = LOCALE_LOADERS[lang];
    if (!loader || this.loaded()[lang]) return;
    try {
      const { TRANSLATIONS } = await loader();
      this.loaded.update((prev) => ({ ...prev, [lang]: TRANSLATIONS }));
    } catch {
      // Not downloaded yet and no internet: English until next time
    }
  }

  private detectInitialLang(): Lang {
    try {
      const saved = localStorage.getItem('samlist_lang');
      if (saved && VALID_LANGS.has(saved)) return saved as Lang;
      // New here, from a language's own page (/sv, /de…): keep going in that language
      const asked = new URLSearchParams(window.location.search).get('lang');
      if (asked && VALID_LANGS.has(asked)) return asked as Lang;
    } catch {
      // ignore
    }
    const nav = (typeof navigator !== 'undefined' ? navigator.language : 'en').toLowerCase();
    if (nav.startsWith('sv')) return 'sv';
    if (nav.startsWith('nb') || nav.startsWith('no') || nav.startsWith('nn')) return 'nb';
    if (nav.startsWith('da')) return 'da';
    if (nav.startsWith('fi')) return 'fi';
    if (nav.startsWith('de')) return 'de';
    if (nav.startsWith('es')) return 'es';
    if (nav.startsWith('fr')) return 'fr';
    if (nav.startsWith('nl')) return 'nl';
    if (nav.startsWith('it')) return 'it';
    return 'en';
  }
}
