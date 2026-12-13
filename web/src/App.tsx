import { useEffect, useMemo, useState } from 'react';
import {
  ArrowLeft,
  CheckSquare,
  Cloud,
  CloudOff,
  FileText,
  FolderKanban,
  FolderOpen,
  Globe,
  List,
  Plus,
  RefreshCw,
  Search,
  Trash2,
  User,
  UserPlus,
  Users,
} from 'lucide-react';
import { CollectionCard } from './components/CollectionCard';
import { NoteCard } from './components/NoteCard';
import { NoteEditorModal } from './components/NoteEditorModal';
import { ShareModal } from './components/ShareModal';
import { detectInitialLang, Lang, STRINGS } from './i18n';
import {
  fetchAllSamlistData,
  fetchDriveUser,
  requestGoogleAccessToken,
  revokeDriveItemShare,
  saveCollectionToDrive,
  saveNoteToDrive,
  shareDriveItem,
  trashDriveItem,
} from './lib/driveClient';
import { parseMarkdown, serializeMarkdown } from './lib/markdown';
import { DriveUser, Note, NoteCollection, NoteType } from './lib/types';

type Tab = 'shared' | 'personal' | 'all';

const STORAGE_NOTES = 'samlist_web_notes_v1';
const STORAGE_COLLECTIONS = 'samlist_web_collections_v1';
const STORAGE_CLIENT_ID = 'samlist_google_client_id';

function uid(): string {
  return typeof crypto !== 'undefined' && crypto.randomUUID
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2, 9)}`;
}

function createDemoSeed(): { collections: NoteCollection[]; notes: Note[] } {
  const now = Date.now();
  const skiId = uid();
  const groceryMd = serializeMarkdown('checklist', {
    color: 'sage',
    category: 'grocery',
    items: [
      { id: uid(), text: 'Mjölk — 2 liter (Arla)', isChecked: false },
      { id: uid(), text: 'Nötfärs — 800 g (Ekologisk)', isChecked: false },
      { id: uid(), text: 'Avokado — 3 st', isChecked: false },
      { id: uid(), text: 'Ägg — 12 st', isChecked: true },
    ],
  });
  const skiGearMd = serializeMarkdown('checklist', {
    color: 'sky',
    items: [
      { id: uid(), text: 'Skidor & pjäxor', isChecked: false },
      { id: uid(), text: 'Underställ', isChecked: true },
    ],
  });
  return {
    collections: [
      {
        id: skiId,
        title: 'Skidresa 2026',
        color: 'sky',
        isPinned: false,
        shareDirection: 'personal',
        ownerName: 'You',
        sharedWith: [],
        driveFolderId: null,
        updatedAt: now - 1000 * 60 * 15,
      },
    ],
    notes: [
      {
        id: uid(),
        title: 'Inköpslista',
        type: 'checklist',
        color: 'sage',
        category: 'grocery',
        collectionId: null,
        rawMarkdown: groceryMd,
        parsed: parseMarkdown(groceryMd),
        isPinned: true,
        shareDirection: 'personal',
        ownerName: 'You',
        sharedWith: [],
        driveFileId: null,
        updatedAt: now - 1000 * 60 * 5,
      },
      {
        id: uid(),
        title: 'Gemensam packning',
        type: 'checklist',
        color: 'sky',
        category: 'none',
        collectionId: skiId,
        rawMarkdown: skiGearMd,
        parsed: parseMarkdown(skiGearMd),
        isPinned: false,
        shareDirection: 'personal',
        ownerName: 'You',
        sharedWith: [],
        driveFileId: null,
        updatedAt: now - 1000 * 60 * 10,
      },
    ],
  };
}

export default function App() {
  const [lang, setLang] = useState<Lang>(detectInitialLang);
  const t = STRINGS[lang];

  const [tab, setTab] = useState<Tab>('all');
  const [search, setSearch] = useState('');
  const [notes, setNotes] = useState<Note[]>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_NOTES);
      if (saved) return JSON.parse(saved) as Note[];
    } catch {
      /* ignore */
    }
    return createDemoSeed().notes;
  });
  const [collections, setCollections] = useState<NoteCollection[]>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_COLLECTIONS);
      if (saved) return JSON.parse(saved) as NoteCollection[];
    } catch {
      /* ignore */
    }
    return createDemoSeed().collections;
  });

  const [accessToken, setAccessToken] = useState<string | null>(null);
  const [driveUser, setDriveUser] = useState<DriveUser | null>(null);
  const [syncing, setSyncing] = useState(false);
  const [syncError, setSyncError] = useState<string | null>(null);

  const [activeCollectionId, setActiveCollectionId] = useState<string | null>(null);
  const [editingNoteId, setEditingNoteId] = useState<string | null>(null);
  const [showCreateMenu, setShowCreateMenu] = useState(false);
  const [sharingNoteId, setSharingNoteId] = useState<string | null>(null);
  const [sharingCollectionId, setSharingCollectionId] = useState<string | null>(null);

  useEffect(() => {
    localStorage.setItem('samlist_lang', lang);
  }, [lang]);

  useEffect(() => {
    if (!accessToken) {
      localStorage.setItem(STORAGE_NOTES, JSON.stringify(notes));
      localStorage.setItem(STORAGE_COLLECTIONS, JSON.stringify(collections));
    }
  }, [notes, collections, accessToken]);

  async function connectDrive() {
    setSyncError(null);
    let clientId =
      (import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined)?.trim() ||
      localStorage.getItem(STORAGE_CLIENT_ID)?.trim() ||
      '';
    if (!clientId) {
      const entered = window.prompt(t.clientIdPrompt);
      if (!entered?.trim()) return;
      clientId = entered.trim();
      localStorage.setItem(STORAGE_CLIENT_ID, clientId);
    }
    try {
      setSyncing(true);
      const token = await requestGoogleAccessToken(clientId);
      setAccessToken(token);
      const user = await fetchDriveUser(token);
      setDriveUser(user);
      const remote = await fetchAllSamlistData(token, user?.emailAddress);
      setCollections(remote.collections);
      setNotes(remote.notes);
      setTab(remote.notes.some((n) => n.shareDirection !== 'personal') ? 'shared' : 'all');
    } catch (err) {
      setSyncError(err instanceof Error ? err.message : 'Drive sign-in failed');
    } finally {
      setSyncing(false);
    }
  }

  async function refreshDrive() {
    if (!accessToken) return;
    setSyncing(true);
    setSyncError(null);
    try {
      const remote = await fetchAllSamlistData(accessToken, driveUser?.emailAddress);
      setCollections(remote.collections);
      setNotes(remote.notes);
    } catch (err) {
      setSyncError(err instanceof Error ? err.message : 'Sync failed');
    } finally {
      setSyncing(false);
    }
  }

  function disconnectDrive() {
    setAccessToken(null);
    setDriveUser(null);
    setSyncError(null);
  }

  async function createNote(type: NoteType, collectionId: string | null = activeCollectionId) {
    setShowCreateMenu(false);
    const parentCol = collections.find((c) => c.id === collectionId) ?? null;
    const raw = serializeMarkdown(type);
    const newNote: Note = {
      id: uid(),
      title: '',
      type,
      color: 'default',
      category: 'none',
      collectionId,
      rawMarkdown: raw,
      parsed: parseMarkdown(raw, type),
      isPinned: false,
      shareDirection: parentCol?.shareDirection ?? 'personal',
      ownerName: parentCol?.ownerName ?? 'You',
      sharedWith: parentCol?.sharedWith ?? [],
      driveFileId: null,
      updatedAt: Date.now(),
    };
    setNotes((prev) => [newNote, ...prev]);
    setEditingNoteId(newNote.id);

    if (accessToken) {
      try {
        const driveId = await saveNoteToDrive(accessToken, newNote, parentCol?.driveFolderId);
        setNotes((prev) => prev.map((n) => (n.id === newNote.id ? { ...n, driveFileId: driveId } : n)));
      } catch (err) {
        setSyncError(err instanceof Error ? err.message : 'Upload failed');
      }
    }
  }

  async function createCollection() {
    setShowCreateMenu(false);
    const title = window.prompt(t.collectionPrompt)?.trim();
    if (!title) return;
    const col: NoteCollection = {
      id: uid(),
      title,
      color: 'default',
      isPinned: false,
      shareDirection: 'personal',
      ownerName: 'You',
      sharedWith: [],
      driveFolderId: null,
      updatedAt: Date.now(),
    };
    setCollections((prev) => [col, ...prev]);
    setActiveCollectionId(col.id);

    if (accessToken) {
      try {
        const folderId = await saveCollectionToDrive(accessToken, col);
        setCollections((prev) => prev.map((c) => (c.id === col.id ? { ...c, driveFolderId: folderId } : c)));
      } catch (err) {
        setSyncError(err instanceof Error ? err.message : 'Folder creation failed');
      }
    }
  }

  async function handleSaveNote(updated: Note) {
    setNotes((prev) => prev.map((n) => (n.id === updated.id ? updated : n)));
    if (accessToken) {
      try {
        const parentCol = collections.find((c) => c.id === updated.collectionId);
        const driveId = await saveNoteToDrive(accessToken, updated, parentCol?.driveFolderId);
        if (!updated.driveFileId) {
          setNotes((prev) => prev.map((n) => (n.id === updated.id ? { ...n, driveFileId: driveId } : n)));
        }
      } catch (err) {
        setSyncError(err instanceof Error ? err.message : 'Save failed');
      }
    }
  }

  async function handleDeleteNote(note: Note) {
    setEditingNoteId(null);
    setNotes((prev) => prev.filter((n) => n.id !== note.id));
    if (accessToken && note.driveFileId) {
      await trashDriveItem(accessToken, note.driveFileId).catch(() => {});
    }
  }

  async function handleDeleteCollection(col: NoteCollection) {
    setActiveCollectionId(null);
    setCollections((prev) => prev.filter((c) => c.id !== col.id));
    setNotes((prev) => prev.map((n) => (n.collectionId === col.id ? { ...n, collectionId: null } : n)));
    if (accessToken && col.driveFolderId) {
      await trashDriveItem(accessToken, col.driveFolderId).catch(() => {});
    }
  }

  const activeCollection = collections.find((c) => c.id === activeCollectionId) ?? null;
  const editingNote = notes.find((n) => n.id === editingNoteId) ?? null;
  const sharingNote = notes.find((n) => n.id === sharingNoteId) ?? null;
  const sharingCollection = collections.find((c) => c.id === sharingCollectionId) ?? null;

  const { visibleCollections, visibleNotes, sharedCount } = useMemo(() => {
    const q = search.trim().toLowerCase();
    const validColIds = new Set(collections.map((c) => c.id));
    const standalone = notes.filter((n) => !n.collectionId || !validColIds.has(n.collectionId));

    const isItemShared = (dir: string, emails: string[]) => dir !== 'personal' || emails.length > 0;
    const sCount =
      collections.filter((c) => isItemShared(c.shareDirection, c.sharedWith)).length +
      standalone.filter((n) => isItemShared(n.shareDirection, n.sharedWith)).length;

    const matchTab = (dir: string, emails: string[]) => {
      const sh = isItemShared(dir, emails);
      if (tab === 'shared') return sh;
      if (tab === 'personal') return !sh;
      return true;
    };

    const matchNoteQ = (n: Note) =>
      !q ||
      n.title.toLowerCase().includes(q) ||
      n.rawMarkdown.toLowerCase().includes(q) ||
      n.sharedWith.some((e) => e.toLowerCase().includes(q));

    const vCols = collections
      .filter((c) => matchTab(c.shareDirection, c.sharedWith))
      .filter((c) => {
        if (!q) return true;
        const children = notes.filter((n) => n.collectionId === c.id);
        return c.title.toLowerCase().includes(q) || children.some(matchNoteQ);
      })
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt);

    const vNotes = standalone
      .filter((n) => matchTab(n.shareDirection, n.sharedWith))
      .filter(matchNoteQ)
      .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt);

    return { visibleCollections: vCols, visibleNotes: vNotes, sharedCount: sCount };
  }, [collections, notes, tab, search]);

  const collectionNotes = useMemo(
    () =>
      activeCollectionId
        ? notes
            .filter((n) => n.collectionId === activeCollectionId)
            .sort((a, b) => Number(b.isPinned) - Number(a.isPinned) || b.updatedAt - a.updatedAt)
        : [],
    [notes, activeCollectionId]
  );

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="topbar-inner">
          <div className="brand" onClick={() => setActiveCollectionId(null)}>
            <img src="/icon.svg" alt="Samlist" />
            <span>{t.appName}</span>
          </div>

          {!activeCollection && (
            <div className="search-wrap">
              <Search size={16} color="var(--text-muted)" />
              <input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder={t.searchPlaceholder}
              />
            </div>
          )}

          <div className="topbar-actions">
            {accessToken ? (
              <>
                <button className="btn" onClick={refreshDrive} disabled={syncing} title={driveUser?.emailAddress}>
                  <RefreshCw size={15} className={syncing ? 'spin' : ''} />
                  <Cloud size={15} color="var(--primary)" />
                  <span>{t.syncNow}</span>
                </button>
                <button className="btn" onClick={disconnectDrive}>
                  {t.disconnect}
                </button>
              </>
            ) : (
              <button className="btn btn-primary" onClick={connectDrive} disabled={syncing}>
                <CloudOff size={15} />
                <span>{t.connectDrive}</span>
              </button>
            )}

            <button
              className="btn btn-icon"
              onClick={() => setLang((l) => (l === 'sv' ? 'en' : 'sv'))}
              title="Switch language (SV / EN)"
            >
              <Globe size={16} />
              <span style={{ fontSize: '0.78rem', fontWeight: 700 }}>{lang.toUpperCase()}</span>
            </button>

            <button className="btn btn-primary" onClick={() => setShowCreateMenu(true)}>
              <Plus size={16} />
              <span>{activeCollection ? t.newList : t.newBtn}</span>
            </button>
          </div>
        </div>
      </header>

      {!activeCollection && (
        <nav className="desktop-tabs">
          <button className={`tab-pill ${tab === 'shared' ? 'active' : ''}`} onClick={() => setTab('shared')}>
            <Users size={15} />
            <span>{t.tabShared}</span>
            {sharedCount > 0 && <span className="badge-count">{sharedCount}</span>}
          </button>
          <button className={`tab-pill ${tab === 'personal' ? 'active' : ''}`} onClick={() => setTab('personal')}>
            <User size={15} />
            <span>{t.tabPersonal}</span>
          </button>
          <button className={`tab-pill ${tab === 'all' ? 'active' : ''}`} onClick={() => setTab('all')}>
            <FolderOpen size={15} />
            <span>{t.tabAll}</span>
          </button>
        </nav>
      )}

      <main className="main-content">
        {syncError && (
          <div className="info-banner" style={{ background: 'var(--danger-bg)', color: 'var(--danger)' }}>
            <span>{syncError}</span>
          </div>
        )}

        {!accessToken && !activeCollection && (
          <div className="info-banner">
            <div>
              <strong>{t.driveBannerTitle}</strong>
              <div style={{ fontSize: '0.88rem', opacity: 0.9 }}>{t.driveBannerBody}</div>
            </div>
            <button className="btn btn-primary" onClick={connectDrive}>
              {t.connectDrive}
            </button>
          </div>
        )}

        {activeCollection ? (
          <div>
            <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 16, flexWrap: 'wrap' }}>
              <button className="btn" onClick={() => setActiveCollectionId(null)}>
                <ArrowLeft size={16} />
                {t.back}
              </button>
              <h2 style={{ margin: 0, flex: 1 }}>{activeCollection.title}</h2>
              <button className="btn btn-primary" onClick={() => setSharingCollectionId(activeCollection.id)}>
                <UserPlus size={16} />
                {t.share}
              </button>
              <button className="btn btn-danger" onClick={() => handleDeleteCollection(activeCollection)}>
                <Trash2 size={16} />
              </button>
            </div>

            {collectionNotes.length === 0 ? (
              <div className="empty-box">{t.emptyCollection}</div>
            ) : (
              <div className="cards-grid">
                {collectionNotes.map((note) => (
                  <NoteCard
                    key={note.id}
                    note={note}
                    lang={lang}
                    onOpen={() => setEditingNoteId(note.id)}
                    onTogglePin={(e) => {
                      e.stopPropagation();
                      handleSaveNote({ ...note, isPinned: !note.isPinned });
                    }}
                  />
                ))}
              </div>
            )}
          </div>
        ) : visibleCollections.length === 0 && visibleNotes.length === 0 ? (
          <div className="empty-box">
            {tab === 'shared' ? t.emptyShared : tab === 'personal' ? t.emptyPersonal : t.emptyAll}
          </div>
        ) : (
          <div className="cards-grid">
            {visibleCollections.map((col) => (
              <CollectionCard
                key={col.id}
                collection={col}
                childNotes={notes.filter((n) => n.collectionId === col.id)}
                lang={lang}
                onOpen={() => setActiveCollectionId(col.id)}
                onTogglePin={(e) => {
                  e.stopPropagation();
                  setCollections((prev) =>
                    prev.map((c) => (c.id === col.id ? { ...c, isPinned: !c.isPinned } : c))
                  );
                }}
              />
            ))}
            {visibleNotes.map((note) => (
              <NoteCard
                key={note.id}
                note={note}
                lang={lang}
                onOpen={() => setEditingNoteId(note.id)}
                onTogglePin={(e) => {
                  e.stopPropagation();
                  handleSaveNote({ ...note, isPinned: !note.isPinned });
                }}
              />
            ))}
          </div>
        )}
      </main>

      {!activeCollection && (
        <nav className="mobile-bottom-nav">
          <button className={`mobile-nav-btn ${tab === 'shared' ? 'active' : ''}`} onClick={() => setTab('shared')}>
            <Users size={19} />
            <span>{t.tabShared}</span>
          </button>
          <button
            className={`mobile-nav-btn ${tab === 'personal' ? 'active' : ''}`}
            onClick={() => setTab('personal')}
          >
            <User size={19} />
            <span>{t.tabPersonal}</span>
          </button>
          <button className={`mobile-nav-btn ${tab === 'all' ? 'active' : ''}`} onClick={() => setTab('all')}>
            <FolderOpen size={19} />
            <span>{t.tabAll}</span>
          </button>
        </nav>
      )}

      {showCreateMenu && (
        <div className="modal-backdrop" onClick={() => setShowCreateMenu(false)}>
          <div className="modal-panel card-color-default" style={{ maxWidth: 380 }} onClick={(e) => e.stopPropagation()}>
            <div className="modal-header">
              <strong>{activeCollection ? t.newList : t.newBtn}</strong>
            </div>
            <div className="modal-body">
              <button className="btn" style={{ justifyContent: 'flex-start' }} onClick={() => createNote('checklist')}>
                <CheckSquare size={18} color="var(--primary)" /> {t.checklist}
              </button>
              <button className="btn" style={{ justifyContent: 'flex-start' }} onClick={() => createNote('bullet')}>
                <List size={18} color="var(--primary)" /> {t.bullet}
              </button>
              <button className="btn" style={{ justifyContent: 'flex-start' }} onClick={() => createNote('text')}>
                <FileText size={18} color="var(--primary)" /> {t.text}
              </button>
              {!activeCollection && (
                <button className="btn" style={{ justifyContent: 'flex-start' }} onClick={createCollection}>
                  <FolderKanban size={18} color="var(--primary)" /> {t.newCollection}
                </button>
              )}
            </div>
          </div>
        </div>
      )}

      {editingNote && (
        <NoteEditorModal
          note={editingNote}
          lang={lang}
          onSave={handleSaveNote}
          onOpenShare={() => setSharingNoteId(editingNote.id)}
          onDelete={() => handleDeleteNote(editingNote)}
          onClose={() => setEditingNoteId(null)}
        />
      )}

      {sharingNote && (
        <ShareModal
          title={t.shareNoteTitle}
          sharedWith={sharingNote.sharedWith}
          lang={lang}
          onAddEmail={async (email) => {
            const nextShared = Array.from(new Set([...sharingNote.sharedWith, email]));
            const updated: Note = {
              ...sharingNote,
              shareDirection: sharingNote.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me',
              sharedWith: nextShared,
            };
            setNotes((prev) => prev.map((n) => (n.id === sharingNote.id ? updated : n)));
            if (accessToken) {
              const fileId = sharingNote.driveFileId ?? (await saveNoteToDrive(accessToken, updated));
              await shareDriveItem(accessToken, fileId, email);
            }
          }}
          onRemoveEmail={async (email) => {
            const remaining = sharingNote.sharedWith.filter((e) => e !== email);
            setNotes((prev) =>
              prev.map((n) =>
                n.id === sharingNote.id
                  ? {
                      ...n,
                      sharedWith: remaining,
                      shareDirection:
                        n.shareDirection === 'shared_with_me'
                          ? 'shared_with_me'
                          : remaining.length > 0
                            ? 'shared_by_me'
                            : 'personal',
                    }
                  : n
              )
            );
            if (accessToken && sharingNote.driveFileId) {
              await revokeDriveItemShare(accessToken, sharingNote.driveFileId, email);
            }
          }}
          onClose={() => setSharingNoteId(null)}
        />
      )}

      {sharingCollection && (
        <ShareModal
          title={t.shareCollectionTitle}
          hint={t.shareCollectionHint}
          sharedWith={sharingCollection.sharedWith}
          lang={lang}
          onAddEmail={async (email) => {
            const nextShared = Array.from(new Set([...sharingCollection.sharedWith, email]));
            const updated: NoteCollection = {
              ...sharingCollection,
              shareDirection:
                sharingCollection.shareDirection === 'shared_with_me' ? 'shared_with_me' : 'shared_by_me',
              sharedWith: nextShared,
            };
            setCollections((prev) => prev.map((c) => (c.id === sharingCollection.id ? updated : c)));
            if (accessToken) {
              const folderId = sharingCollection.driveFolderId ?? (await saveCollectionToDrive(accessToken, updated));
              await shareDriveItem(accessToken, folderId, email);
            }
          }}
          onRemoveEmail={async (email) => {
            const remaining = sharingCollection.sharedWith.filter((e) => e !== email);
            setCollections((prev) =>
              prev.map((c) =>
                c.id === sharingCollection.id
                  ? {
                      ...c,
                      sharedWith: remaining,
                      shareDirection:
                        c.shareDirection === 'shared_with_me'
                          ? 'shared_with_me'
                          : remaining.length > 0
                            ? 'shared_by_me'
                            : 'personal',
                    }
                  : c
              )
            );
            if (accessToken && sharingCollection.driveFolderId) {
              await revokeDriveItemShare(accessToken, sharingCollection.driveFolderId, email);
            }
          }}
          onClose={() => setSharingCollectionId(null)}
        />
      )}
    </div>
  );
}
