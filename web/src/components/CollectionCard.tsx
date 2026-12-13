import { CheckSquare, FileText, FolderKanban, List, Pin, Users } from 'lucide-react';
import { Lang, STRINGS } from '../i18n';
import { Note, NoteCollection } from '../lib/types';

interface Props {
  collection: NoteCollection;
  childNotes: Note[];
  lang: Lang;
  onOpen: () => void;
  onTogglePin: (e: React.MouseEvent) => void;
}

export function CollectionCard({ collection, childNotes, lang, onOpen, onTogglePin }: Props) {
  const t = STRINGS[lang];
  const isShared = collection.shareDirection !== 'personal' || collection.sharedWith.length > 0;

  return (
    <article className={`card card-collection card-color-${collection.color}`} onClick={onOpen}>
      <div className="card-header">
        <span className="pill pill-primary" style={{ padding: 6 }}>
          <FolderKanban size={16} />
        </span>
        <div style={{ flex: 1, minWidth: 0 }}>
          <div className="card-title">{collection.title}</div>
          <div className="muted">
            {childNotes.length === 1 ? t.listsCountOne : t.listsCountMany(childNotes.length)}
          </div>
        </div>
        <button
          className="btn btn-icon"
          style={{ border: 'none', background: 'transparent', padding: 4 }}
          onClick={onTogglePin}
          title="Pin"
        >
          <Pin size={16} color={collection.isPinned ? 'var(--primary)' : 'var(--text-muted)'} />
        </button>
      </div>

      {childNotes.length > 0 && (
        <div className="chip-row">
          {childNotes.slice(0, 4).map((child) => (
            <span key={child.id} className="pill pill-neutral">
              {child.type === 'checklist' && <CheckSquare size={11} color="var(--primary)" />}
              {child.type === 'bullet' && <List size={11} color="var(--primary)" />}
              {child.type === 'text' && <FileText size={11} color="var(--primary)" />}
              {child.title || t.types[child.type]}
            </span>
          ))}
        </div>
      )}

      {isShared && (
        <div className="card-footer">
          <span className={`pill ${collection.shareDirection === 'shared_with_me' ? 'pill-primary' : 'pill-secondary'}`}>
            <Users size={12} />
            {collection.shareDirection === 'shared_with_me'
              ? t.sharedBy(collection.ownerName || 'Collaborator')
              : collection.sharedWith.length > 0
                ? t.sharedWith(collection.sharedWith)
                : t.tabShared}
          </span>
        </div>
      )}
    </article>
  );
}
