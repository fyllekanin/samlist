import { Injectable, computed, effect, signal } from '@angular/core';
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
  apiKeyPrompt: string;
  importSharedBtn: string;
  importSharedShort: string;
  importSharedPickerTitle: string;
  importSharedHint: string;
  importSharedDone: (count: number) => string;
  importFromAndroidBannerTitle: string;
  importFromAndroidBannerBody: string;
  liveUpdatedBadge: string;
  liveUpdatedBy: (name: string) => string;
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
  landingEyebrow: string;
  landingTitle: string;
  landingSubtitle: string;
  landingDownloadAndroid: string;
  landingTryDemo: string;
  landingBackToOverview: string;
  landingFeatures: { icon: string; title: string; body: string }[];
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

const DICTIONARY: Record<'en' | 'sv', Translations> = {
  en: {
    appName: 'Samlist',
    tabShared: 'Shared',
    sharedBadge: 'Shared',
    tabPersonal: 'Personal',
    tabAll: 'All',
    searchPlaceholder: 'Search lists, items, people…',
    pickerSearch: 'Search…',
    connectDrive: 'Connect Drive',
    connectCloud: 'Connect cloud',
    viewFocus: 'Focus',
    viewBoard: 'Board',
    changeLanguage: 'Change language',
    quickAddTo: (title) => `Quick add to ${title}…`,
    sectionCollections: 'COLLECTIONS',
    showAll: 'Show all',
    sectionListsNotes: 'LISTS & NOTES',
    clearSearch: 'Clear search',
    newListOrCollection: 'New list or collection',
    allYourLists: 'All your lists',
    openInFocus: 'Open in Focus',
    boardHint: 'Click any list to focus, or tick items straight on the card.',
    pin: 'Pin',
    unpin: 'Unpin',
    leaveList: 'Leave list',
    ownerStoppedSharing: 'The owner stopped sharing this list.',
    remove: 'Remove',
    colorLabel: 'Color',
    previous: 'Previous',
    previousMatch: 'Previous match',
    next: 'Next',
    nextMatch: 'Next match',
    moveUp: 'Move up',
    moveDown: 'Move down',
    selectOrCreateList: 'Select or create a list',
    save: 'Save',
    noListsMatchedSearch: 'No lists matched your search.',
    confirmLeaveList: (title) => `Leave "${title}"? It will be removed from your device while staying intact for the owner.`,
    emptyNote: 'Empty note',
    emptyList: 'Empty list',
    open: 'Open',
    addedTo: (title) => `Added to ${title}`,
    joinedSharedList: (title) => `You joined “${title}”. Changes sync with everyone who has the link.`,
    startWithoutCloud: 'Start without an account',
    startWithoutCloudHint: 'Your lists are saved in this browser until you connect a cloud.',
    allItemsUnchecked: 'All items unchecked',
    confirmTypeChangeLosesChecks: 'Checked items will lose their checkmarks when changing list type. Continue?',
    listArchived: 'List archived',
    listRestored: 'List restored',
    cloudModalTitle: 'Cloud storage & shared links',
    connected: 'Connected',
    cloudChooserIntro: 'Choose where your lists are stored as plain Markdown (.md) files. You can share lists via link with anyone, regardless of cloud.',
    providerDriveHint: 'Best for Gmail / Android',
    providerDropboxHint: 'Saved in /Samlist',
    joinSharedLinkTitle: 'Open a shared link',
    join: 'Open',
    shareLinkTitle: 'Share with a link',
    shareLinkActive: 'Active',
    shareLinkDesc: 'Anyone with the link can view and edit — with Google Drive, Dropbox or no account at all. End-to-end encrypted.',
    linkCopied: '✓ Copied!',
    copyLink: 'Copy link',
    sendLink: 'Send…',
    resetLink: 'New link',
    stopSharing: 'Stop sharing',
    creatingLink: 'Creating link…',
    createShareLink: 'Create link',
    couldNotCopyLink: 'Could not copy link',
    confirmRemoveAccess: (email) => `Remove sharing access for ${email}?`,
    confirmResetLink: 'Create a new link? The old link stops working immediately for everyone who has it.',
    confirmStopSharingLink: 'Stop sharing this link? Everyone who opened it keeps a read-only copy but gets no more updates.',
    inviteByEmailTitle: 'Or invite by email',
    inviteByEmailProviderNote: (provider) => `Only for people who also use ${provider}. For everyone else, send the link.`,
    inviteByEmailNotConnected: 'Connect a cloud to also invite people by email.',
    guestJoinedLocalOnly: 'This list is only saved in this browser. Connect a cloud to keep it on all your devices.',
    dismiss: 'Dismiss',
    invalidShareLink: 'Invalid share link. Make sure the full link (including #…) was copied.',
    you: "You",
    untitledCollection: "Untitled collection",
    sharedCollectionGone: "This shared collection is no longer available, or the owner stopped sharing it.",
    collectionShareLinkDesc: "Anyone with the link can view and edit every list in this collection, including lists added later — with Google Drive, Dropbox or no account at all. End-to-end encrypted.",
    collectionMembersHint: "Everyone in this collection sees every list in it, including lists anyone adds later.",
    confirmStopSharingCollection: "Stop sharing this collection? Everyone keeps read-only copies of your lists, and lists others added stay with them.",
    joinedSharedCollection: (title) => `You joined “${title}”. Lists anyone adds here show up for everyone.`,
    leaveCollection: "Leave collection",
    confirmLeaveCollection: (title) => `Leave “${title}”? Lists others shared go away from here. Your own lists stay with you, no longer shared.`,
    collectionStoppedBanner: (name) => `${name} stopped sharing this collection. Lists from others are read-only copies now.`,
    removeCollection: "Remove",
    ownerFallbackName: 'The owner',
    shareMigrateNote: "Shared by email, which doesn’t reach everyone’s app. Switch to a link that works for everyone and send it to the people below.",
    shareMigrateAction: "Switch to a link and send it",
    openInAppBanner: "Using the Samlist app? Open this there.",
    openInAppAction: "Open in app",
    getTheApp: "Get the app",
    confirmRemoveFromSharedCollection: (title, collection) => `Remove “${title}” from “${collection}” for everyone? It stays with the person who made it.`,
    sharedListGone: 'This shared list is no longer available, or the owner stopped sharing it.',
    cloudReconnectBanner: (provider, email) => { const who = email ? ` as ${email}` : ''; return `Reconnect ${provider}${who} to keep syncing. Your changes are kept here until then.`; },
    cloudReconnect: 'Reconnect',
    cloudUnreachable: (provider) => `Could not reach ${provider} — check your internet connection.`,
    cloudSignInCancelled: (provider) => `${provider} sign-in was cancelled.`,
    cloudNoPermission: (provider) => `You don’t have permission to change this item in ${provider}.`,
    cloudItemNotFound: (provider) => `This item was not found in ${provider} (it may have been deleted).`,
    syncFailed: 'Sync failed.',
    syncNow: 'Sync',
    disconnect: 'Disconnect',
    newBtn: 'New',
    newList: 'New list',
    newCollection: 'Collection',
    checklist: 'Checklist',
    groceryList: 'Grocery list',
    bullet: 'Bullet list',
    text: 'Plain text',
    titlePlaceholder: 'Title',
    textPlaceholder: 'Start writing…',
    addItemPlaceholder: 'Add item…',
    addGroceryPlaceholder: 'Add item (e.g. 2 liter milk)…',
    add: 'Add',
    checkedHeader: 'Checked',
    uncheckAll: 'Uncheck all',
    clearChecked: 'Clear checked',
    groupByAisle: 'Group by aisle',
    rawMd: 'Raw .md',
    share: 'Share',
    shareNoteTitle: 'Share this note',
    shareCollectionTitle: 'Share entire collection',
    shareCollectionHint: 'Every list inside this collection is automatically shared with everyone here.',
    copyInviteLink: 'Copy import link for partner',
    inviteLinkCopied: 'Link copied!',
    emailPlaceholder: 'person@example.com',
    onlyYou: 'Only you have access.',
    delete: 'Delete',
    undo: 'Undo',
    noteDeleted: 'List deleted',
    confirmDeleteCollection: (title) => `Delete collection "${title}"? Lists inside it will become standalone.`,
    confirmDeleteCollectionShared: "It also stops being shared with the others.",
    renameCollection: 'Rename',
    collectionLabel: 'Collection',
    noCollection: "No collection",
    moveToCollection: 'Move to collection…',
    newCollectionTitle: 'New collection',
    moveOneTo: (t, c) => `Move “${t}” to “${c}”?`,
    moveManyTo: (n, c) => `Move ${n} lists to “${c}”?`,
    takeOutOne: (t, c) => `Take “${t}” out of “${c}”?`,
    moveLeaves: (c) => `It disappears from “${c}” for everyone else.`,
    moveKeepLink: "People who have its link can still open it",
    moveStopShared: (c) => `Only people in “${c}” can open it`,
    moveStopPrivate: "Only I can open it",
    takeOut: "Take out",
    removeFromAll: (c) => `Remove from “${c}” for everyone`,
    moveGains: (c) => `Everyone in “${c}” will be able to see and edit what you move.`,
    takenOut: (t, c) => `“${t}” was taken out of “${c}”`,
    moveBtn: "Move",
    movedTo: (c) => `Moved to “${c}”`,
    movedOut: "Moved out of the collection",
    addExistingLists: "Add existing lists",
    noListsToAdd: "You have no other lists to add.",
    addPicked: (n) => `Add (${n})`,
    cancel: "Cancel",
    convertType: 'Type',
    exportAllMd: 'Export backup (.md)',
    exportNoteMd: 'Download .md',
    copyAsText: 'Copy as text',
    copiedAsText: 'Copied list as text!',
    duplicateList: 'Duplicate list',
    duplicateSuffix: 'copy',
    alreadyOnList: (item) => `“${item}” is already on the list`,
    aisleLabel: 'Store aisle',
    aisleAutomatic: (aisle) => `Automatic (${aisle})`,
    aisleMoved: (item, aisle) => `“${item}” now goes in ${aisle}`,
    uncheckedReadded: (item) => `Moved “${item}” back to list`,
    itemsPasted: (count) => `Added ${count} items`,
    addMany: 'Add many',
    addManyHint: (button) => `Got a lot to add? “${button}” lets you paste a whole list or ask an AI.`,
    addManyHintOk: 'Got it',
    addManyTitle: 'Add many at once',
    addManyPlaceholder: 'One thing per line.\n\nOr write what you need, like “tacos for 6”, and ask an AI to make the list.',
    addManyPaste: 'Paste',
    addManyAskAi: 'Ask an AI',
    addManyNext: 'Next',
    addManyAskFirst: 'First write what you need, like “tacos for 6”.',
    addManyAskInfo: 'Only this is sent to the AI you choose, nothing else from your lists:',
    addManyAskCopied: 'The question is copied too. If the AI opens empty, paste it there.',
    addManyWaiting: 'When the AI has answered: copy the answer, come back here and paste it.',
    addManyPasteAnswer: 'Paste the answer',
    addManyPasteOld: 'That is still your question. Copy the AI’s answer first.',
    addManyPasteEmpty: 'There is no text to paste. Copy it first.',
    addManyPasteSelf: 'Paste in the box: press Ctrl+V, or hold your finger on it.',
    addManyChoose: 'Choose what to add',
    addManyOnList: 'Already on the list',
    addManyAll: 'Select all',
    addManyNone: 'Select none',
    addManyAdd: (n) => `Add ${n}`,
    addManyAnd: 'and',
    addManyPrompt: (q) => `Make a list from this:\n\n${q}\n\nAnswer only with the list: one thing per line, with the amount if it matters. No headings and no other text.`,
    itemRemoved: 'Item removed',
    checkedCleared: (count) => `Cleared ${count} checked items`,
    offlineLabel: 'Offline · saved locally',
    pendingSyncLabel: 'Not synced yet',
    offlinePendingLabel: (count) => (count === 1 ? `Offline · ${count} change waiting` : `Offline · ${count} changes waiting`),
    updateReadyLabel: 'A new version of Samlist is ready.',
    updateReloadLabel: 'Reload',
    themeLabel: (m) => (m === 'light' ? 'Theme: Light' : m === 'dark' ? 'Theme: Dark' : 'Theme: System'),
    liveAdded: (by, item) => `${by} added ${item}`,
    liveChecked: (by, item) => `${by} checked off ${item}`,
    liveUnchecked: (by, item) => `${by} unchecked ${item}`,
    liveDeleted: (by, item) => `${by} removed ${item}`,
    liveUpdatedList: (by) => `${by} updated the list`,
    liveAtStore: (by) => `${by} is at the store — add anything now!`,
    atStoreBtn: 'At the store!',
    atStoreSent: 'Notified everyone viewing this list!',
    atStoreCopied: 'Copied "At the store" message to paste in chat!',
    atStoreMessage: (title) => `I'm at the store! Add anything you need to "${title}" in Samlist 🛒`,
    shareRoleEditor: 'Can edit',
    shareRoleViewer: 'View only',
    shareRecentRecipients: 'Previously shared with',
    viewOnlyBanner: 'View only — you can read this list, but only editors can make changes.',
    applyRawMode: 'Apply & exit raw mode',
    sendToList: 'Send items to…',
    sentToList: (count, target) => `Sent ${count} items to ${target}`,
    archive: 'Archive',
    unarchive: 'Unarchive',
    archivedHeader: (count) => `Archived (${count})`,
    findInNote: 'Find in note',
    findPlaceholder: 'Find in this note…',
    findMatches: (count) => `${count} matches`,
    sortAZ: 'Sort A–Z',
    sortedAZ: 'Sorted alphabetically',
    allDoneTitle: 'All done! 🎉',
    allDoneSubtitle: 'Every item on this list is checked off.',
    moreOptions: 'More options',
    customizeList: 'Options',
    confirmDisconnect: 'Disconnect Google Drive from this browser?',
    archivedBanner: 'This note is archived.',
    driveConflictTitle: 'Sync conflict with Google Drive',
    driveConflictBody: 'This list was also edited on another device while offline.',
    driveConflictMerge: 'Merge both',
    driveConflictUseRemote: 'Use Drive version',
    close: 'Close',
    back: 'Back',
    category: 'Category',
    collectionPrompt: 'Collection name (e.g. Skiing 2026)',
    emptyShared: 'No shared lists or collections yet.',
    emptyPersonal: 'No personal lists yet.',
    emptyAll: 'No lists yet. Tap + New to create one!',
    emptyCollection: 'This collection is empty. Tap + New list to add one!',
    listsCountOne: '1 list',
    listsCountMany: (n) => `${n} lists`,
    doneSummary: (done, total) => `${done}/${total} done`,
    sharedBy: (name) => `Shared by ${name}`,
    sharedWith: (emails) =>
      emails.length === 1 ? `Shared with ${emails[0]}` : `Shared with ${emails[0]} +${emails.length - 1}`,
    driveBannerTitle: 'Local demo mode',
    driveBannerBody: 'Sign in with Google Drive to sync all your lists & collections between Samlist Web and Android.',
    clientIdPrompt: 'Enter your Google Web OAuth Client ID (from Google Cloud Console):',
    apiKeyPrompt: 'Enter your Google Picker API Key (from Google Cloud Console → Credentials):',
    importSharedBtn: 'Import shared from Drive',
    importSharedShort: 'Import',
    importSharedPickerTitle: 'Select shared Samlist files or folders',
    importSharedHint:
      'For privacy, Samlist only accesses lists you create or explicitly pick. Pick a list shared with you once and it stays synced on both Web and Android.',
    importSharedDone: (n) =>
      n === 1
        ? '1 shared item connected! It will now sync automatically on both Web and Android.'
        : `${n} shared items connected! They will now sync automatically on both Web and Android.`,
    importFromAndroidBannerTitle: 'Import shared lists for Web & Android',
    importFromAndroidBannerBody:
      'Connect Google Drive and pick any list or folder shared with you. Once picked, tap Sync back in the Android app and it will appear automatically!',
    liveUpdatedBadge: 'Updated from Drive',
    liveUpdatedBy: (name) => `Updated by ${name}`,
    peerViewing: (name) => `${name} is viewing`,
    peerEditing: (name) => `${name} is editing…`,
    peerEditingLine: (name, line) => `${name} is editing line ${line}`,
    liveConflictRowTitle: (name) => `${name} also edited this row`,
    liveConflictTextTitle: (name) => `${name} also edited this note`,
    liveConflictKeepMine: 'Keep mine',
    liveConflictUseTheirs: (name) => `Use ${name}'s`,
    liveConflictKeepBoth: 'Keep both',
    footerPrivacy: 'Privacy Policy',
    footerTerms: 'Terms of Service',
    footerDownloadAndroid: 'Android (.apk)',
    footerServerless: '100% serverless · Stored in your Google Drive or Dropbox',
    landingEyebrow: 'Serverless shared lists & notes',
    landingTitle: 'Shared lists, collections & smart groceries — in your Google Drive or Dropbox.',
    landingSubtitle:
      'Samlist keeps your checklists, bullet lists, and shared collections synced between Web and Android as human-readable Markdown (.md) files. No custom servers, no lock-in.',
    landingDownloadAndroid: 'Download Android (.apk)',
    landingTryDemo: 'Try local demo',
    landingBackToOverview: 'About Samlist',
    landingFeatures: [
      {
        icon: '👥',
        title: 'Crystal-clear sharing',
        body: 'All your lists together in one clean view, with unmistakable badges and highlights showing who shares each list.',
      },
      {
        icon: '📁',
        title: 'Shared Collections',
        body: 'Group related lists (e.g. Skiing 2026) into a cloud folder and share the whole trip in one tap.',
      },
      {
        icon: '🛒',
        title: 'Smart Grocery Mode',
        body: 'Automatic Swedish & English supermarket aisles plus natural quantity & brand parsing like "2 liter milk".',
      },
      {
        icon: '🔒',
        title: 'Your data stays yours',
        body: 'Zero developer servers or tracking. Every list is a plain .md file living directly inside your own Google Drive or Dropbox.',
      },
    ],
    landingDriveTitle: 'Why does Samlist connect to Google Drive or Dropbox?',
    landingDriveBody:
      'Because Samlist has no backend server, your browser and Android app talk directly to your chosen cloud storage. On Google Drive, Samlist uses the privacy-focused drive.file scope so it can only access lists you create or explicitly pick. On Dropbox, everything lives neatly inside your /Samlist folder.',
    landingPrivacyLink: 'Read our Privacy Policy',
    privacyTitle: 'Privacy Policy',
    privacyUpdated: 'Last updated: December 2026',
    privacySections: [
      {
        heading: '1. Serverless by Design (No Developer Database)',
        body: 'Samlist ("we", "the app") is a client-side application for Web (samlist.app) and Android (app.samlist). We do not operate a user database, analytics tracker, or ad network, and we never store, sell, or inspect your list contents. An optional ephemeral WebSocket relay (sync.samlist.app) relays active presence ("viewing/editing") and client-side AES-256-GCM end-to-end encrypted live edits in memory (keeping up to 30 encrypted ops for up to 5 minutes in RAM for reconnect catch-up) — zero plaintext list contents or Google tokens are ever readable or persisted on Cloudflare. Shared lists and collections are kept on the relay only as encrypted snapshots it cannot read: the key is part of the link and never reaches the server. A snapshot is deleted when sharing stops, or after 30 days without use.',
      },
      {
        heading: '2. Google Drive Data Usage & Limited Use Compliance',
        body: 'When you sign in with Google, Samlist connects directly from your device to the Google Drive API solely to create, read, update, organize, and share your Samlist Markdown (.md) notes and collection folders. Samlist’s use and transfer of information received from Google APIs adheres to the Google API Services User Data Policy, including the Limited Use requirements. OAuth access tokens remain strictly in your browser session or on your Android device and are never transmitted to any third party.',
      },
      {
        heading: '3. Local Device Storage',
        body: 'To support fast offline editing, Samlist caches your lists, recently shared recipient emails, and pending offline edits locally on your device (Room database & preferences on Android; browser localStorage on Web). Clearing app data or disconnecting your account removes local session state and cached Drive lists. In "Add many", the Android app reads text in photos on your device; the pictures are never sent anywhere. If you choose "Ask an AI", only the text you wrote is passed to the AI service you pick, under that service’s own terms.',
      },
      {
        heading: '4. Optional Location & Store Alerts (Android Only)',
        body: 'The Android app offers optional store arrival reminders using Android geofencing and optional OpenStreetMap Overpass store lookups. When you explicitly tap "Find nearby stores", only approximate coordinates (rounded to ~110 m) are sent to OpenStreetMap to list nearby supermarkets. If you grant foreground or background location permission, geofencing runs strictly on your device to notify you when you arrive at a tagged store. Your GPS location is never stored on any developer server or shared for advertising.',
      },
      {
        heading: '5. Revoking Access & Deletion',
        body: 'You can disconnect Google Drive inside Samlist at any time, delete any Samlist .md files directly in Google Drive, and revoke Samlist’s Google account permissions at https://myaccount.google.com/permissions.',
      },
      {
        heading: '6. Open Source & Contact',
        body: 'Samlist is open source under the MIT License at https://github.com/fyllekanin/samlist. For privacy questions or requests, please open an issue on the GitHub repository or contact the developer listed on the Google Play / OAuth consent screen.',
      },
    ],
    termsTitle: 'Terms of Service',
    termsUpdated: 'Last updated: December 2026',
    termsSections: [
      {
        heading: '1. Using Samlist',
        body: 'Samlist is provided free of charge under the MIT License for personal and everyday list-making across Web (samlist.app) and Android.',
      },
      {
        heading: '2. Your Data & Google Drive',
        body: 'You retain 100% ownership and control over every file and folder you create or share with Samlist. Because Samlist stores files directly in your Google Drive, your usage of Google Drive is also subject to Google’s Terms of Service.',
      },
      {
        heading: '3. Shared Lists & Collaborators',
        body: 'Lists and collections are shared with a link. Anyone who has the link can view and edit what it shares, so only send it to people you trust; you can stop sharing at any time. People you shared with by email in earlier versions keep that access until you remove them.',
      },
      {
        heading: '4. No Warranty',
        body: 'Samlist is provided "as is", without warranty of any kind. While we build offline caching and conflict-merging safeguards, we recommend keeping Google Drive’s built-in version history/trash in mind for critical data.',
      },
      {
        heading: '5. Changes',
        body: 'We may update these terms as Samlist evolves. Continued use of Samlist after updates constitutes acceptance of the revised terms.',
      },
    ],
    colors: {
      default: 'Default',
      sage: 'Sage',
      sand: 'Sand',
      sky: 'Sky',
      blossom: 'Blossom',
      lavender: 'Lavender',
    },
    categories: {
      none: 'None',
      grocery: 'Grocery store',
      pharmacy: 'Pharmacy',
      hardware: 'Hardware store',
      home: 'Home',
      errand: 'Errand',
    },
    aisles: {
      produce: 'Produce',
      bakery: 'Bakery',
      dairy: 'Dairy & Chilled',
      meat_fish: 'Meat & Fish',
      pantry: 'Pantry',
      frozen: 'Frozen',
      drinks: 'Drinks',
      hygiene_home: 'Hygiene & Home',
      other: 'Other',
    },
    types: {
      checklist: 'Checklist',
      bullet: 'Bullet list',
      text: 'Plain text',
    },
  },
  sv: {
    appName: 'Samlist',
    tabShared: 'Delade',
    sharedBadge: 'Delad',
    tabPersonal: 'Personliga',
    tabAll: 'Alla',
    searchPlaceholder: 'Sök listor, varor, personer…',
    pickerSearch: 'Sök…',
    connectDrive: 'Anslut Drive',
    connectCloud: 'Anslut moln',
    viewFocus: 'Fokusvy',
    viewBoard: 'Översikt',
    changeLanguage: 'Byt språk',
    quickAddTo: (title) => `Snabblägg i ${title}…`,
    sectionCollections: 'SAMLINGAR',
    showAll: 'Visa alla',
    sectionListsNotes: 'LISTOR & ANTECKNINGAR',
    clearSearch: 'Rensa sökning',
    newListOrCollection: 'Ny lista eller samling',
    allYourLists: 'Alla dina listor',
    openInFocus: 'Öppna i fokusvy',
    boardHint: 'Klicka på en lista för fokusläge, eller bocka av direkt på kortet.',
    pin: 'Fäst',
    unpin: 'Lossa',
    leaveList: 'Lämna lista',
    ownerStoppedSharing: 'Ägaren har slutat dela den här listan.',
    remove: 'Ta bort',
    colorLabel: 'Färg',
    previous: 'Föregående',
    previousMatch: 'Föregående träff',
    next: 'Nästa',
    nextMatch: 'Nästa träff',
    moveUp: 'Flytta upp',
    moveDown: 'Flytta ner',
    selectOrCreateList: 'Välj eller skapa en lista',
    save: 'Spara',
    noListsMatchedSearch: 'Inga listor matchade din sökning.',
    confirmLeaveList: (title) => `Lämna "${title}"? Listan tas bort från din enhet men finns kvar hos ägaren.`,
    emptyNote: 'Tom anteckning',
    emptyList: 'Tom lista',
    open: 'Öppna',
    addedTo: (title) => `Lade till i ${title}`,
    joinedSharedList: (title) => `Du gick med i ”${title}”. Ändringar synkas med alla som har länken.`,
    startWithoutCloud: 'Börja utan konto',
    startWithoutCloudHint: 'Dina listor sparas i den här webbläsaren tills du ansluter ett moln.',
    allItemsUnchecked: 'Alla rader avmarkerades',
    confirmTypeChangeLosesChecks: 'Avbockade rader tappar sin bockmarkering när du byter listtyp. Fortsätta?',
    listArchived: 'Listan arkiverades',
    listRestored: 'Listan återställdes',
    cloudModalTitle: 'Molnlagring & delade länkar',
    connected: 'Ansluten',
    cloudChooserIntro: 'Välj var dina listor ska lagras som vanliga Markdown-filer (.md). Du kan dela listor via länk med alla, oavsett molntjänst.',
    providerDriveHint: 'Bäst för Gmail / Android',
    providerDropboxHint: 'Sparas i /Samlist',
    joinSharedLinkTitle: 'Öppna en delad länk',
    join: 'Öppna',
    shareLinkTitle: 'Dela med en länk',
    shareLinkActive: 'Aktiv',
    shareLinkDesc: 'Alla med länken kan se och redigera — med Google Drive, Dropbox eller helt utan konto. Krypterad ände-till-ände.',
    linkCopied: '✓ Kopierad!',
    copyLink: 'Kopiera länk',
    sendLink: 'Skicka…',
    resetLink: 'Ny länk',
    stopSharing: 'Sluta dela',
    creatingLink: 'Skapar länk…',
    createShareLink: 'Skapa länk',
    couldNotCopyLink: 'Kunde inte kopiera länk',
    confirmRemoveAccess: (email) => `Ta bort delning för ${email}?`,
    confirmResetLink: 'Skapa en ny länk? Den gamla länken slutar fungera direkt för alla som har den.',
    confirmStopSharingLink: 'Sluta dela via länken? Alla som öppnat den behåller en skrivskyddad kopia men får inga fler uppdateringar.',
    inviteByEmailTitle: 'Eller bjud in via e-post',
    inviteByEmailProviderNote: (provider) => `Bara för personer som också använder ${provider}. Skicka länken till alla andra.`,
    inviteByEmailNotConnected: 'Anslut ett moln för att även kunna bjuda in via e-post.',
    guestJoinedLocalOnly: 'Den här listan sparas bara i den här webbläsaren. Anslut ett moln för att ha den på alla dina enheter.',
    dismiss: 'Stäng',
    invalidShareLink: 'Ogiltig delningslänk. Kontrollera att hela länken (inklusive #…) följde med.',
    you: "Du",
    untitledCollection: "Namnlös samling",
    sharedCollectionGone: "Den här delade samlingen finns inte längre, eller så har ägaren slutat dela den.",
    collectionShareLinkDesc: "Alla med länken kan se och redigera alla listor i samlingen, även listor som läggs till senare — med Google Drive, Dropbox eller helt utan konto. Krypterad ände-till-ände.",
    collectionMembersHint: "Alla i samlingen ser alla listor i den, även listor som någon lägger till senare.",
    confirmStopSharingCollection: "Sluta dela samlingen? Alla behåller skrivskyddade kopior av dina listor, och listor som andra lagt till stannar hos dem.",
    joinedSharedCollection: (title) => `Du gick med i ”${title}”. Listor som någon lägger till här syns för alla.`,
    leaveCollection: "Lämna samlingen",
    confirmLeaveCollection: (title) => `Lämna ”${title}”? Listor som andra delat försvinner härifrån. Dina egna listor stannar hos dig, men delas inte längre.`,
    collectionStoppedBanner: (name) => `${name} slutade dela samlingen. Listor från andra är nu skrivskyddade kopior.`,
    removeCollection: "Ta bort",
    ownerFallbackName: 'Ägaren',
    shareMigrateNote: "Delad via e-post, som inte når allas app. Byt till en länk som fungerar för alla och skicka den till personerna nedan.",
    shareMigrateAction: "Byt till länk och skicka",
    openInAppBanner: "Använder du Samlist-appen? Öppna det där.",
    openInAppAction: "Öppna i appen",
    getTheApp: "Hämta appen",
    confirmRemoveFromSharedCollection: (title, collection) => `Ta bort ”${title}” från ”${collection}” för alla? Den finns kvar hos den som skapade den.`,
    sharedListGone: 'Den här delade listan finns inte längre, eller så har ägaren slutat dela den.',
    cloudReconnectBanner: (provider, email) => { const who = email ? ` som ${email}` : ''; return `Anslut ${provider}${who} igen för att fortsätta synka. Dina ändringar sparas här så länge.`; },
    cloudReconnect: 'Anslut igen',
    cloudUnreachable: (provider) => `Kunde inte nå ${provider} — kontrollera internetuppkopplingen.`,
    cloudSignInCancelled: (provider) => `Inloggningen till ${provider} avbröts.`,
    cloudNoPermission: (provider) => `Du saknar behörighet att ändra det här i ${provider}.`,
    cloudItemNotFound: (provider) => `Det här hittades inte i ${provider} (kan ha tagits bort).`,
    syncFailed: 'Synkronisering misslyckades.',
    syncNow: 'Synka',
    disconnect: 'Koppla från',
    newBtn: 'Ny',
    newList: 'Ny lista',
    newCollection: 'Samling',
    checklist: 'Checklista',
    groceryList: 'Inköpslista',
    bullet: 'Punktlista',
    text: 'Ren text',
    titlePlaceholder: 'Rubrik',
    textPlaceholder: 'Börja skriva…',
    addItemPlaceholder: 'Lägg till rad…',
    addGroceryPlaceholder: 'Lägg till vara (t.ex. 2 liter mjölk)…',
    add: 'Lägg till',
    checkedHeader: 'Avbockade',
    uncheckAll: 'Avmarkera alla',
    clearChecked: 'Rensa avbockade',
    groupByAisle: 'Gruppera per avdelning',
    rawMd: 'Rå .md',
    share: 'Dela',
    shareNoteTitle: 'Dela anteckningen',
    shareCollectionTitle: 'Dela hela samlingen',
    shareCollectionHint: 'Alla listor i den här samlingen delas automatiskt med alla nedan.',
    copyInviteLink: 'Kopiera importlänk till partner',
    inviteLinkCopied: 'Länk kopierad!',
    emailPlaceholder: 'person@example.com',
    onlyYou: 'Bara du har åtkomst.',
    delete: 'Ta bort',
    undo: 'Ångra',
    noteDeleted: 'Lista borttagen',
    confirmDeleteCollection: (title) => `Ta bort samlingen "${title}"? Listor inuti blir fristående.`,
    confirmDeleteCollectionShared: "Den slutar också delas med de andra.",
    renameCollection: 'Byt namn',
    collectionLabel: 'Samling',
    noCollection: "Ingen samling",
    moveToCollection: 'Flytta till samling…',
    newCollectionTitle: 'Ny samling',
    moveOneTo: (t, c) => `Flytta ”${t}” till ”${c}”?`,
    moveManyTo: (n, c) => `Flytta ${n} listor till ”${c}”?`,
    takeOutOne: (t, c) => `Ta ut ”${t}” ur ”${c}”?`,
    moveLeaves: (c) => `Den försvinner från ”${c}” för alla andra.`,
    moveKeepLink: "De som har listans länk kan fortfarande öppna den",
    moveStopShared: (c) => `Bara de som är med i ”${c}” kan öppna den`,
    moveStopPrivate: "Bara jag kan öppna den",
    takeOut: "Ta ut",
    removeFromAll: (c) => `Ta bort från ”${c}” för alla`,
    moveGains: (c) => `Alla i ”${c}” kommer att kunna se och redigera det du flyttar.`,
    takenOut: (t, c) => `”${t}” togs bort från ”${c}”`,
    moveBtn: "Flytta",
    movedTo: (c) => `Flyttad till ”${c}”`,
    movedOut: "Flyttad ut ur samlingen",
    addExistingLists: "Lägg till befintliga listor",
    noListsToAdd: "Du har inga andra listor att lägga till.",
    addPicked: (n) => `Lägg till (${n})`,
    cancel: "Avbryt",
    convertType: 'Typ',
    exportAllMd: 'Exportera backup (.md)',
    exportNoteMd: 'Ladda ner .md',
    copyAsText: 'Kopiera som text',
    copiedAsText: 'Listan kopierad som text!',
    duplicateList: 'Duplicera lista',
    duplicateSuffix: 'kopia',
    alreadyOnList: (item) => `“${item}” finns redan på listan`,
    aisleLabel: 'Avdelning i butiken',
    aisleAutomatic: (aisle) => `Automatiskt (${aisle})`,
    aisleMoved: (item, aisle) => `”${item}” hamnar nu i ${aisle}`,
    uncheckedReadded: (item) => `Flyttade tillbaka “${item}” till listan`,
    itemsPasted: (count) => `La till ${count} rader`,
    addMany: 'Lägg till flera',
    addManyHint: (button) => `Mycket att lägga till? Med ”${button}” kan du klistra in en hel lista eller fråga en AI.`,
    addManyHintOk: 'Okej',
    addManyTitle: 'Lägg till flera på en gång',
    addManyPlaceholder: 'En sak per rad.\n\nEller skriv vad du behöver, som ”tacos för 6”, och be en AI göra listan.',
    addManyPaste: 'Klistra in',
    addManyAskAi: 'Fråga en AI',
    addManyNext: 'Nästa',
    addManyAskFirst: 'Skriv först vad du behöver, som ”tacos för 6”.',
    addManyAskInfo: 'Bara det här skickas till den AI du väljer, inget annat från dina listor:',
    addManyAskCopied: 'Frågan kopieras också. Om AI:n öppnas tom kan du klistra in den där.',
    addManyWaiting: 'När AI:n har svarat: kopiera svaret, kom tillbaka hit och klistra in det.',
    addManyPasteAnswer: 'Klistra in svaret',
    addManyPasteOld: 'Det där är fortfarande din fråga. Kopiera AI:ns svar först.',
    addManyPasteEmpty: 'Det finns ingen text att klistra in. Kopiera den först.',
    addManyPasteSelf: 'Klistra in i rutan: tryck Ctrl+V eller håll fingret på den.',
    addManyChoose: 'Välj vad som ska läggas till',
    addManyOnList: 'Finns redan på listan',
    addManyAll: 'Välj alla',
    addManyNone: 'Välj inga',
    addManyAdd: (n) => `Lägg till ${n}`,
    addManyAnd: 'och',
    addManyPrompt: (q) => `Gör en lista av det här:\n\n${q}\n\nSvara bara med listan: en sak per rad, med mängd om det spelar roll. Inga rubriker och ingen annan text.`,
    itemRemoved: 'Rad borttagen',
    checkedCleared: (count) => `Rensade ${count} avbockade`,
    offlineLabel: 'Offline · sparat lokalt',
    pendingSyncLabel: 'Inte synkad än',
    offlinePendingLabel: (count) => (count === 1 ? `Offline · ${count} ändring väntar` : `Offline · ${count} ändringar väntar`),
    updateReadyLabel: 'En ny version av Samlist finns.',
    updateReloadLabel: 'Ladda om',
    themeLabel: (m) => (m === 'light' ? 'Tema: Ljust' : m === 'dark' ? 'Tema: Mörkt' : 'Tema: System'),
    liveAdded: (by, item) => `${by} la till ${item}`,
    liveChecked: (by, item) => `${by} bockade av ${item}`,
    liveUnchecked: (by, item) => `${by} avmarkerade ${item}`,
    liveDeleted: (by, item) => `${by} tog bort ${item}`,
    liveUpdatedList: (by) => `${by} uppdaterade listan`,
    liveAtStore: (by) => `${by} är i affären — lägg till nu om något saknas!`,
    atStoreBtn: 'Jag är i affären!',
    atStoreSent: 'Meddelade alla som tittar på listan!',
    atStoreCopied: 'Kopierade meddelande att klistra in i chatten!',
    atStoreMessage: (title) => `Jag är i affären! Lägg till om du behöver något i "${title}" i Samlist 🛒`,
    shareRoleEditor: 'Kan redigera',
    shareRoleViewer: 'Endast läsa',
    shareRecentRecipients: 'Tidigare delade med',
    viewOnlyBanner: 'Endast läsa — du kan se listan, men bara redigerare kan ändra den.',
    applyRawMode: 'Använd & stäng råläge',
    sendToList: 'Skicka rader till…',
    sentToList: (count, target) => `Skickade ${count} rader till ${target}`,
    archive: 'Arkivera',
    unarchive: 'Avarkivera',
    archivedHeader: (count) => `Arkiverade (${count})`,
    findInNote: 'Sök i anteckning',
    findPlaceholder: 'Sök i anteckningen…',
    findMatches: (count) => `${count} träffar`,
    sortAZ: 'Sortera A–Ö',
    sortedAZ: 'Sorterad i bokstavsordning',
    allDoneTitle: 'Allt klart! 🎉',
    allDoneSubtitle: 'Alla punkter på listan är avbockade.',
    moreOptions: 'Fler alternativ',
    customizeList: 'Alternativ',
    confirmDisconnect: 'Koppla från Google Drive från den här webbläsaren?',
    archivedBanner: 'Den här anteckningen är arkiverad.',
    driveConflictTitle: 'Synkkonflikt med Google Drive',
    driveConflictBody: 'Listan ändrades även på en annan enhet medan du var offline.',
    driveConflictMerge: 'Slå ihop båda',
    driveConflictUseRemote: 'Använd Drive-versionen',
    close: 'Stäng',
    back: 'Tillbaka',
    category: 'Kategori',
    collectionPrompt: 'Namn på samling (t.ex. Skidresa 2026)',
    emptyShared: 'Inga delade listor eller samlingar än.',
    emptyPersonal: 'Inga personliga listor än.',
    emptyAll: 'Inga listor än. Tryck på + Ny för att skapa en!',
    emptyCollection: 'Samlingen är tom. Tryck på + Ny lista för att lägga till en!',
    listsCountOne: '1 lista',
    listsCountMany: (n) => `${n} listor`,
    doneSummary: (done, total) => `${done}/${total} klara`,
    sharedBy: (name) => `Delad av ${name}`,
    sharedWith: (emails) =>
      emails.length === 1 ? `Delad med ${emails[0]}` : `Delad med ${emails[0]} +${emails.length - 1}`,
    driveBannerTitle: 'Lokalt demoläge',
    driveBannerBody: 'Logga in med Google Drive för att synka dina listor och samlingar mellan webben och Android.',
    clientIdPrompt: 'Ange ditt Google Web OAuth Client ID (från Google Cloud Console):',
    apiKeyPrompt: 'Ange din Google Picker API-nyckel (från Google Cloud Console → Credentials):',
    importSharedBtn: 'Hämta delad från Drive',
    importSharedShort: 'Hämta',
    importSharedPickerTitle: 'Välj delade Samlist-filer eller mappar',
    importSharedHint:
      'För din integritet kommer Samlist bara åt listor du skapar eller väljer själv. Välj en lista som delats med dig en gång så synkas den automatiskt på både webben och Android.',
    importSharedDone: (n) =>
      n === 1
        ? '1 delat objekt anslutet! Det synkas nu automatiskt på både webben och Android.'
        : `${n} delade objekt anslutna! De synkas nu automatiskt på både webben och Android.`,
    importFromAndroidBannerTitle: 'Hämta delade listor för webben & Android',
    importFromAndroidBannerBody:
      'Anslut Google Drive och välj listan eller mappen som delats med dig. Tryck sedan på Synka i Android-appen så dyker den upp automatiskt!',
    liveUpdatedBadge: 'Uppdaterad från Drive',
    liveUpdatedBy: (name) => `Uppdaterad av ${name}`,
    peerViewing: (name) => `${name} tittar här`,
    peerEditing: (name) => `${name} redigerar…`,
    peerEditingLine: (name, line) => `${name} redigerar rad ${line}`,
    liveConflictRowTitle: (name) => `${name} ändrade också denna rad`,
    liveConflictTextTitle: (name) => `${name} ändrade också anteckningen`,
    liveConflictKeepMine: 'Behåll min',
    liveConflictUseTheirs: (name) =>
      /[sxz]$/i.test(name.trim()) ? `Använd ${name}` : `Använd ${name}s`,
    liveConflictKeepBoth: 'Behåll båda',
    footerPrivacy: 'Integritetspolicy',
    footerTerms: 'Användarvillkor',
    footerDownloadAndroid: 'Android (.apk)',
    footerServerless: '100 % serverlös · Lagras i din Google Drive eller Dropbox',
    landingEyebrow: 'Serverlösa delade listor & anteckningar',
    landingTitle: 'Delade listor, samlingar & smarta inköp — i din Google Drive eller Dropbox.',
    landingSubtitle:
      'Samlist synkar checklistor, punktlistor och delade samlingar mellan webben och Android som vanliga läsbara Markdown-filer (.md). Inga egna servrar, ingen inlåsning.',
    landingDownloadAndroid: 'Ladda ner Android (.apk)',
    landingTryDemo: 'Testa lokalt demoläge',
    landingBackToOverview: 'Om Samlist',
    landingFeatures: [
      {
        icon: '👥',
        title: 'Tydlig delning',
        body: 'Alla dina listor samlade i en enda översikt, med tydliga etiketter och markeringar som direkt visar vad som är delat.',
      },
      {
        icon: '📁',
        title: 'Delade samlingar',
        body: 'Samla flera listor (t.ex. Skidresa 2026) i en molnmapp och dela hela resan på en gång.',
      },
      {
        icon: '🛒',
        title: 'Smart inköpsläge',
        body: 'Automatisk sortering efter butiksavdelning samt mängd och märke direkt från text som "2 liter mjölk".',
      },
      {
        icon: '🔒',
        title: 'Din data stannar hos dig',
        body: 'Inga utvecklarservrar eller spårning. Varje lista är en vanlig .md-fil i din egen Google Drive eller Dropbox.',
      },
    ],
    landingDriveTitle: 'Varför ansluter Samlist till Google Drive eller Dropbox?',
    landingDriveBody:
      'Eftersom Samlist saknar egen server pratar webbläsaren och Android-appen direkt med din valda molntjänst. På Google Drive används det integritetsvänliga behörighetsområdet drive.file så att appen bara kommer åt listor du skapar eller väljer själv. På Dropbox sparas allt prydligt i mappen /Samlist.',
    landingPrivacyLink: 'Läs vår integritetspolicy',
    privacyTitle: 'Integritetspolicy',
    privacyUpdated: 'Senast uppdaterad: december 2026',
    privacySections: [
      {
        heading: '1. Serverlös arkitektur (ingen användardatabas)',
        body: 'Samlist är en klientapplikation för webb (samlist.app) och Android (app.samlist). Vi driver ingen databas, spårning eller annonsering och lagrar, säljer eller läser aldrig innehållet i dina listor. En valfri tillfällig WebSocket-relätjänst (sync.samlist.app) skickar närvarosignaler ("tittar/redigerar") och klientkrypterade (AES-256-GCM) live-ändringar i arbetsminnet (högst 30 krypterade ändringar i max 5 minuter i RAM för återanslutning) — ingen klartext eller Google-token kan någonsin läsas eller sparas permanent hos Cloudflare. Delade listor och samlingar sparas på reläet bara som krypterade ögonblicksbilder som det inte kan läsa: nyckeln är en del av länken och når aldrig servern. En ögonblicksbild raderas när delningen stoppas, eller efter 30 dagar utan användning.',
      },
      {
        heading: '2. Användning av Google Drive-data (Limited Use)',
        body: 'När du loggar in med Google ansluter Samlist direkt från din enhet till Google Drive API enbart för att skapa, läsa, uppdatera, organisera och dela dina Samlist Markdown-filer (.md) och samlingsmappar. Samlists användning av information från Google API:er följer Google API Services User Data Policy, inklusive kraven på Limited Use. OAuth-token stannar i din webbläsarsession eller på din Android-enhet och skickas aldrig till tredje part.',
      },
      {
        heading: '3. Lokal lagring på enheten',
        body: 'För snabb offline-redigering lagrar Samlist dina listor, tidigare delade e-postadresser och väntande offline-ändringar lokalt på enheten (Room-databas & inställningar på Android; webbläsarens localStorage på webben). Du kan rensa detta när som helst genom att koppla från kontot eller rensa appdata. I ”Lägg till flera” läser Android-appen av text i foton på din enhet; bilderna skickas aldrig någonstans. Väljer du ”Fråga en AI” skickas bara texten du skrev till den AI-tjänst du väljer, enligt den tjänstens egna villkor.',
      },
      {
        heading: '4. Valfria plats- och butikspåminnelser (endast Android)',
        body: 'Android-appen erbjuder valfria butikspåminnelser via Androids geofencing och valfri butikssökning via OpenStreetMap Overpass. När du själv trycker på "Hitta butiker nära mig" skickas enbart ungefärliga koordinater (avrundade till ~110 m) till OpenStreetMap. Om du ger platsbehörighet i förgrunden eller bakgrunden sker geofencing helt lokalt på din enhet. Din GPS-position lagras aldrig på någon server och används aldrig för annonsering.',
      },
      {
        heading: '5. Återkalla åtkomst och radera data',
        body: 'Du kan koppla från Google Drive i Samlist när som helst, ta bort .md-filer direkt i Google Drive och återkalla Samlists behörighet på https://myaccount.google.com/permissions.',
      },
      {
        heading: '6. Öppen källkod & kontakt',
        body: 'Samlist är öppen källkod under MIT-licensen på https://github.com/fyllekanin/samlist. Vid frågor kring integritet, öppna gärna ett ärende på GitHub eller kontakta utvecklaren som anges på Google Play / OAuth-skärmen.',
      },
    ],
    termsTitle: 'Användarvillkor',
    termsUpdated: 'Senast uppdaterad: december 2026',
    termsSections: [
      {
        heading: '1. Användning av Samlist',
        body: 'Samlist tillhandahålls kostnadsfritt under MIT-licensen för personliga och delade listor på webben (samlist.app) och Android.',
      },
      {
        heading: '2. Din data och Google Drive',
        body: 'Du behåller 100 % äganderätt och kontroll över alla filer och mappar du skapar eller delar med Samlist. Eftersom filer sparas direkt i din Google Drive omfattas din Drive-användning även av Googles användarvillkor.',
      },
      {
        heading: '3. Delade listor och samarbetspartners',
        body: 'Listor och samlingar delas med en länk. Alla som har länken kan se och redigera det den delar, så skicka den bara till personer du litar på; du kan sluta dela när som helst. Personer du delade med via e-post i tidigare versioner behåller den åtkomsten tills du tar bort dem.',
      },
      {
        heading: '4. Ingen garanti',
        body: 'Samlist tillhandahålls i befintligt skick utan garantier. Även om vi bygger offline-stöd och konflikthantering rekommenderar vi att tänka på Google Drives inbyggda versionshistorik för viktig data.',
      },
      {
        heading: '5. Ändringar',
        body: 'Vi kan uppdatera dessa villkor i takt med att Samlist utvecklas. Fortsatt användning efter uppdateringar innebär att du godkänner de uppdaterade villkoren.',
      },
    ],
    colors: {
      default: 'Standard',
      sage: 'Salvia',
      sand: 'Sand',
      sky: 'Himmel',
      blossom: 'Ros',
      lavender: 'Lavendel',
    },
    categories: {
      none: 'Ingen',
      grocery: 'Matbutik',
      pharmacy: 'Apotek',
      hardware: 'Byggvaruhus',
      home: 'Hemma',
      errand: 'Ärende',
    },
    aisles: {
      produce: 'Frukt & grönt',
      bakery: 'Bröd & bageri',
      dairy: 'Mejeri & kyl',
      meat_fish: 'Kött & fisk',
      pantry: 'Skafferi',
      frozen: 'Frys',
      drinks: 'Dryck',
      hygiene_home: 'Hygien & hem',
      other: 'Övrigt',
    },
    types: {
      checklist: 'Checklista',
      bullet: 'Punktlista',
      text: 'Ren text',
    },
  },
};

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
      if (!this.loaded()[currentLang]) {
        const loader = LOCALE_LOADERS[currentLang];
        if (loader) {
          void loader().then((mod) => {
            this.loaded.update((prev) => ({ ...prev, [currentLang]: mod.TRANSLATIONS }));
          });
        }
      }
    });
  }

  setLang(next: Lang): void {
    if (VALID_LANGS.has(next)) {
      this.lang.set(next);
    }
  }

  toggleLang(): void {
    this.lang.update((l) => (l === 'sv' ? 'en' : 'sv'));
  }

  private detectInitialLang(): Lang {
    try {
      const saved = localStorage.getItem('samlist_lang');
      if (saved && VALID_LANGS.has(saved)) return saved as Lang;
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
