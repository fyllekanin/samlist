import { Injectable, computed, effect, signal } from '@angular/core';
import { GroceryAisle, NoteCategory, NoteColor, NoteType } from '../models/samlist.models';

export type Lang = 'sv' | 'en';

export interface Translations {
  appName: string;
  tabShared: string;
  tabPersonal: string;
  tabAll: string;
  searchPlaceholder: string;
  connectDrive: string;
  syncNow: string;
  disconnect: string;
  newBtn: string;
  newList: string;
  newCollection: string;
  checklist: string;
  bullet: string;
  text: string;
  titlePlaceholder: string;
  textPlaceholder: string;
  addItemPlaceholder: string;
  addGroceryPlaceholder: string;
  add: string;
  checkedHeader: string;
  clearChecked: string;
  groupByAisle: string;
  rawMd: string;
  share: string;
  shareNoteTitle: string;
  shareCollectionTitle: string;
  shareCollectionHint: string;
  emailPlaceholder: string;
  onlyYou: string;
  delete: string;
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
  colors: Record<NoteColor, string>;
  categories: Record<NoteCategory, string>;
  aisles: Record<GroceryAisle, string>;
  types: Record<NoteType, string>;
}

const DICTIONARY: Record<Lang, Translations> = {
  en: {
    appName: 'Samlist',
    tabShared: 'Shared',
    tabPersonal: 'Personal',
    tabAll: 'All',
    searchPlaceholder: 'Search lists, items, people…',
    connectDrive: 'Connect Drive',
    syncNow: 'Sync',
    disconnect: 'Disconnect',
    newBtn: 'New',
    newList: 'New list',
    newCollection: 'Collection',
    checklist: 'Checklist',
    bullet: 'Bullet list',
    text: 'Plain text',
    titlePlaceholder: 'Title',
    textPlaceholder: 'Start writing…',
    addItemPlaceholder: 'Add item…',
    addGroceryPlaceholder: 'Add item (e.g. 2 liter milk, beef 800g)…',
    add: 'Add',
    checkedHeader: 'Checked',
    clearChecked: 'Clear checked',
    groupByAisle: 'Group by aisle',
    rawMd: 'Raw .md',
    share: 'Share',
    shareNoteTitle: 'Share this note',
    shareCollectionTitle: 'Share entire collection',
    shareCollectionHint: 'Every list inside this collection is automatically shared with everyone here.',
    emailPlaceholder: 'person@gmail.com',
    onlyYou: 'Only you have access.',
    delete: 'Delete',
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
    tabPersonal: 'Personliga',
    tabAll: 'Alla',
    searchPlaceholder: 'Sök listor, varor, personer…',
    connectDrive: 'Anslut Drive',
    syncNow: 'Synka',
    disconnect: 'Koppla från',
    newBtn: 'Ny',
    newList: 'Ny lista',
    newCollection: 'Samling',
    checklist: 'Checklista',
    bullet: 'Punktlista',
    text: 'Ren text',
    titlePlaceholder: 'Rubrik',
    textPlaceholder: 'Börja skriva…',
    addItemPlaceholder: 'Lägg till rad…',
    addGroceryPlaceholder: 'Lägg till vara (t.ex. 2 liter mjölk, nötfärs 800g)…',
    add: 'Lägg till',
    checkedHeader: 'Avbockade',
    clearChecked: 'Rensa avbockade',
    groupByAisle: 'Gruppera avdelning',
    rawMd: 'Rå .md',
    share: 'Dela',
    shareNoteTitle: 'Dela anteckningen',
    shareCollectionTitle: 'Dela hela samlingen',
    shareCollectionHint: 'Alla listor i den här samlingen delas automatiskt med alla nedan.',
    emailPlaceholder: 'person@gmail.com',
    onlyYou: 'Bara du har åtkomst.',
    delete: 'Ta bort',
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

@Injectable({ providedIn: 'root' })
export class I18nService {
  readonly lang = signal<Lang>(this.detectInitialLang());
  readonly t = computed(() => DICTIONARY[this.lang()]);

  constructor() {
    effect(() => {
      localStorage.setItem('samlist_lang', this.lang());
    });
  }

  toggleLang(): void {
    this.lang.update((l) => (l === 'sv' ? 'en' : 'sv'));
  }

  private detectInitialLang(): Lang {
    const saved = localStorage.getItem('samlist_lang');
    if (saved === 'sv' || saved === 'en') return saved;
    return navigator.language.toLowerCase().startsWith('sv') ? 'sv' : 'en';
  }
}
