import { CheckSquare, FileText, List, Pin, ShoppingCart, Square, Users } from 'lucide-react';
import { Lang, STRINGS } from '../i18n';
import { Note } from '../lib/types';

interface Props {
  note: Note;
  lang: Lang;
  onOpen: () => void;
  onTogglePin: (e: React.MouseEvent) => void;
}

export function NoteCard({ note, lang, onOpen, onTogglePin }: Props) {
  const t = STRINGS[lang];
  const items = note.parsed.items;
  const doneCount = items.filter((i) => i.isChecked).length;
  const isShared = note.shareDirection !== 'personal' || note.sharedWith.length > 0;

  return (
    <article className={`card card-color-${note.color}`} onClick={onOpen}>
      <div className="card-header">
        {note.type === 'checklist' && <CheckSquare size={18} color="var(--primary)" />}
        {note.type === 'bullet' && <List size={18} color="var(--primary)" />}
        {note.type === 'text' && <FileText size={18} color="var(--primary)" />}
        <div className="card-title">{note.title || t.types[note.type]}</div>
        <button
          className="btn btn-icon"
          style={{ border: 'none', background: 'transparent', padding: 4 }}
          onClick={onTogglePin}
          title="Pin"
        >
          <Pin size={16} color={note.isPinned ? 'var(--primary)' : 'var(--text-muted)'} />
        </button>
      </div>

      {note.type === 'checklist' && (
        <div className="preview-list">
          {items.length === 0 ? (
            <span className="muted">—</span>
          ) : (
            <>
              {[...items]
                .sort((a, b) => Number(a.isChecked) - Number(b.isChecked))
                .slice(0, 4)
                .map((item) => (
                  <div key={item.id} className={`preview-item ${item.isChecked ? 'done' : ''}`}>
                    {item.isChecked ? (
                      <CheckSquare size={14} color="var(--text-muted)" />
                    ) : (
                      <Square size={14} color="var(--primary)" />
                    )}
                    <span>{item.text}</span>
                  </div>
                ))}
              <div className="progress-track">
                <div
                  className="progress-fill"
                  style={{ width: `${Math.round((doneCount / items.length) * 100)}%` }}
                />
              </div>
              <span className="muted">{t.doneSummary(doneCount, items.length)}</span>
            </>
          )}
        </div>
      )}

      {note.type === 'bullet' && (
        <div className="preview-list">
          {items.slice(0, 4).map((item) => (
            <div key={item.id} className="preview-item">
              <span>• {item.text}</span>
            </div>
          ))}
        </div>
      )}

      {note.type === 'text' && (
        <div className="muted" style={{ whiteSpace: 'pre-line', maxHeight: 72, overflow: 'hidden' }}>
          {note.parsed.plainText.trim() || '—'}
        </div>
      )}

      <div className="card-footer">
        <div className="chip-row">
          {isShared && (
            <span className={`pill ${note.shareDirection === 'shared_with_me' ? 'pill-primary' : 'pill-secondary'}`}>
              <Users size={12} />
              {note.shareDirection === 'shared_with_me'
                ? t.sharedBy(note.ownerName || 'Collaborator')
                : note.sharedWith.length > 0
                  ? t.sharedWith(note.sharedWith)
                  : t.tabShared}
            </span>
          )}
          {note.category !== 'none' && (
            <span className="pill pill-tertiary">
              {note.category === 'grocery' && <ShoppingCart size={12} />}
              {t.categories[note.category]}
            </span>
          )}
        </div>
      </div>
    </article>
  );
}
