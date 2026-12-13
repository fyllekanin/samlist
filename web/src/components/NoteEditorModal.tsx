import { useState } from 'react';
import { Code, LayoutList, Plus, Trash2, UserPlus, X } from 'lucide-react';
import { Lang, STRINGS } from '../i18n';
import {
  classifyGroceryAisle,
  formatGroceryItem,
  parseExistingGroceryItem,
  parseQuickGroceryInput,
} from '../lib/grocery';
import { parseMarkdown, serializeMarkdown } from '../lib/markdown';
import {
  GROCERY_AISLES,
  ListItem,
  NOTE_CATEGORIES,
  NOTE_COLORS,
  Note,
  NoteCategory,
  NoteColor,
} from '../lib/types';

interface Props {
  note: Note;
  lang: Lang;
  onSave: (updated: Note) => void;
  onOpenShare: () => void;
  onDelete: () => void;
  onClose: () => void;
}

export function NoteEditorModal({ note, lang, onSave, onOpenShare, onDelete, onClose }: Props) {
  const t = STRINGS[lang];
  const [title, setTitle] = useState(note.title);
  const [color, setColor] = useState<NoteColor>(note.color);
  const [category, setCategory] = useState<NoteCategory>(note.category);
  const [plainText, setPlainText] = useState(note.parsed.plainText);
  const [items, setItems] = useState<ListItem[]>(note.parsed.items);
  const [rawMode, setRawMode] = useState(false);
  const [rawDraft, setRawDraft] = useState(note.rawMarkdown);
  const [draftItem, setDraftItem] = useState('');
  const [groupByAisle, setGroupByAisle] = useState(note.category === 'grocery');

  const isGrocery = note.type === 'checklist' && category === 'grocery';

  function commit(next: {
    title?: string;
    color?: NoteColor;
    category?: NoteCategory;
    plainText?: string;
    items?: ListItem[];
    rawMarkdown?: string;
  }) {
    const nextTitle = next.title ?? title;
    const nextColor = next.color ?? color;
    const nextCat = next.category ?? category;
    const nextPlain = next.plainText ?? plainText;
    const nextItems = next.items ?? items;
    const raw =
      next.rawMarkdown ??
      serializeMarkdown(note.type, {
        plainText: nextPlain,
        items: nextItems,
        color: nextColor,
        category: nextCat,
      });
    const parsed = parseMarkdown(raw, note.type);
    onSave({
      ...note,
      title: nextTitle,
      type: parsed.type,
      color: parsed.color,
      category: parsed.category,
      rawMarkdown: raw,
      parsed,
      updatedAt: Date.now(),
    });
  }

  function handleAddItem(e: React.FormEvent) {
    e.preventDefault();
    const cleaned = draftItem.trim();
    if (!cleaned) return;
    const finalText = isGrocery
      ? (() => {
          const parsed = parseQuickGroceryInput(cleaned);
          return formatGroceryItem(parsed.name, parsed.quantity, parsed.note);
        })()
      : cleaned;
    const nextItems: ListItem[] = [
      ...items,
      { id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`, text: finalText, isChecked: false },
    ];
    setItems(nextItems);
    setDraftItem('');
    commit({ items: nextItems });
  }

  function toggleItem(id: string) {
    const next = items.map((i) => (i.id === id ? { ...i, isChecked: !i.isChecked } : i));
    setItems(next);
    commit({ items: next });
  }

  function updateItemText(id: string, text: string) {
    const next = items.map((i) => (i.id === id ? { ...i, text } : i));
    setItems(next);
    commit({ items: next });
  }

  function removeItem(id: string) {
    const next = items.filter((i) => i.id !== id);
    setItems(next);
    commit({ items: next });
  }

  function clearChecked() {
    const next = items.filter((i) => !i.isChecked);
    setItems(next);
    commit({ items: next });
  }

  function toggleRaw() {
    if (rawMode) {
      const parsed = parseMarkdown(rawDraft, note.type);
      setColor(parsed.color);
      setCategory(parsed.category);
      setPlainText(parsed.plainText);
      setItems(parsed.items);
      setRawMode(false);
      commit({ rawMarkdown: rawDraft });
    } else {
      const latest = serializeMarkdown(note.type, { plainText, items, color, category });
      setRawDraft(latest);
      setRawMode(true);
    }
  }

  const unchecked = items.filter((i) => !i.isChecked);
  const checked = items.filter((i) => i.isChecked);

  const groupedAisles =
    isGrocery && groupByAisle
      ? GROCERY_AISLES.map((aisle) => ({
          aisle,
          list: unchecked.filter((it) => classifyGroceryAisle(it.text) === aisle),
        })).filter((g) => g.list.length > 0)
      : [];

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className={`modal-panel card-color-${color}`} onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <span className="pill pill-neutral">{rawMode ? t.rawMd : t.types[note.type]}</span>
          <div style={{ marginLeft: 'auto', display: 'flex', gap: 6 }}>
            <button className="btn btn-icon" onClick={onOpenShare} title={t.share}>
              <UserPlus size={17} />
            </button>
            <button
              className={`btn btn-icon ${rawMode ? 'btn-primary' : ''}`}
              onClick={toggleRaw}
              title={t.rawMd}
            >
              <Code size={17} />
            </button>
            <button className="btn btn-icon btn-danger" onClick={onDelete} title={t.delete}>
              <Trash2 size={17} />
            </button>
            <button className="btn btn-icon" onClick={onClose} title={t.close}>
              <X size={18} />
            </button>
          </div>
        </div>

        <div className="modal-body">
          <input
            className="title-input"
            value={title}
            placeholder={t.titlePlaceholder}
            onChange={(e) => {
              setTitle(e.target.value);
              commit({ title: e.target.value });
            }}
          />

          {/* Color & Category Controls */}
          <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 10 }}>
            <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
              {NOTE_COLORS.map((c) => (
                <button
                  key={c}
                  className={`swatch card-color-${c} ${color === c ? 'selected' : ''}`}
                  title={t.colors[c]}
                  onClick={() => {
                    setColor(c);
                    commit({ color: c });
                  }}
                />
              ))}
            </div>
            <select
              className="btn"
              style={{ padding: '5px 10px', fontSize: '0.82rem' }}
              value={category}
              onChange={(e) => {
                const nextCat = e.target.value as NoteCategory;
                setCategory(nextCat);
                if (nextCat === 'grocery') setGroupByAisle(true);
                commit({ category: nextCat });
              }}
            >
              {NOTE_CATEGORIES.map((cat) => (
                <option key={cat} value={cat}>
                  {t.category}: {t.categories[cat]}
                </option>
              ))}
            </select>
            {isGrocery && (
              <button
                className={`btn ${groupByAisle ? 'btn-primary' : ''}`}
                style={{ padding: '5px 10px', fontSize: '0.82rem' }}
                onClick={() => setGroupByAisle((v) => !v)}
              >
                <LayoutList size={14} />
                {t.groupByAisle}
              </button>
            )}
          </div>

          {rawMode ? (
            <textarea
              className="mono-editor"
              value={rawDraft}
              onChange={(e) => {
                setRawDraft(e.target.value);
                commit({ rawMarkdown: e.target.value });
              }}
            />
          ) : note.type === 'text' ? (
            <textarea
              className="text-editor"
              value={plainText}
              placeholder={t.textPlaceholder}
              onChange={(e) => {
                setPlainText(e.target.value);
                commit({ plainText: e.target.value });
              }}
            />
          ) : (
            <div>
              {note.type === 'checklist' && isGrocery && groupByAisle ? (
                groupedAisles.map(({ aisle, list }) => (
                  <div key={aisle}>
                    <div className="aisle-header">
                      {t.aisles[aisle]} ({list.length})
                    </div>
                    {list.map((item) => (
                      <GroceryEditableRow
                        key={item.id}
                        item={item}
                        onToggle={() => toggleItem(item.id)}
                        onChange={(txt) => updateItemText(item.id, txt)}
                        onRemove={() => removeItem(item.id)}
                      />
                    ))}
                  </div>
                ))
              ) : (
                unchecked.map((item) =>
                  note.type === 'checklist' ? (
                    <GroceryEditableRow
                      key={item.id}
                      item={item}
                      onToggle={() => toggleItem(item.id)}
                      onChange={(txt) => updateItemText(item.id, txt)}
                      onRemove={() => removeItem(item.id)}
                    />
                  ) : (
                    <div key={item.id} className="list-row">
                      <span style={{ color: 'var(--primary)', fontWeight: 700 }}>•</span>
                      <input
                        className="list-row-input"
                        value={item.text}
                        onChange={(e) => updateItemText(item.id, e.target.value)}
                      />
                      <button className="btn btn-icon" style={{ border: 'none' }} onClick={() => removeItem(item.id)}>
                        <X size={15} />
                      </button>
                    </div>
                  )
                )
              )}

              <form onSubmit={handleAddItem} className="list-row" style={{ marginTop: 8 }}>
                <Plus size={18} color="var(--primary)" />
                <input
                  className="list-row-input"
                  value={draftItem}
                  onChange={(e) => setDraftItem(e.target.value)}
                  placeholder={isGrocery ? t.addGroceryPlaceholder : t.addItemPlaceholder}
                />
                {draftItem.trim() && (
                  <button type="submit" className="btn btn-primary" style={{ padding: '5px 10px' }}>
                    {t.add}
                  </button>
                )}
              </form>

              {note.type === 'checklist' && checked.length > 0 && (
                <div style={{ marginTop: 16 }}>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                    <span className="muted">
                      {t.checkedHeader} ({checked.length})
                    </span>
                    <button
                      className="btn"
                      style={{ padding: '4px 10px', fontSize: '0.8rem' }}
                      onClick={clearChecked}
                    >
                      {t.clearChecked}
                    </button>
                  </div>
                  {checked.map((item) => (
                    <div key={item.id} className="list-row">
                      <input type="checkbox" checked onChange={() => toggleItem(item.id)} />
                      <span className="list-row-input preview-item done">{item.text}</span>
                      <button className="btn btn-icon" style={{ border: 'none' }} onClick={() => removeItem(item.id)}>
                        <X size={15} />
                      </button>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

function GroceryEditableRow({
  item,
  onToggle,
  onChange,
  onRemove,
}: {
  item: ListItem;
  onToggle: () => void;
  onChange: (text: string) => void;
  onRemove: () => void;
}) {
  const details = parseExistingGroceryItem(item.text);
  const [editing, setEditing] = useState(false);

  return (
    <div className="list-row">
      <input type="checkbox" checked={item.isChecked} onChange={onToggle} />
      {!editing && (details.quantity || details.note) ? (
        <div
          style={{ flex: 1, display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap', cursor: 'text' }}
          onClick={() => setEditing(true)}
        >
          <span>{details.name}</span>
          {details.quantity && <span className="pill pill-primary">{details.quantity}</span>}
          {details.note && <span className="muted">({details.note})</span>}
        </div>
      ) : (
        <input
          className="list-row-input"
          value={item.text}
          autoFocus={editing}
          onBlur={() => setEditing(false)}
          onChange={(e) => onChange(e.target.value)}
        />
      )}
      <button className="btn btn-icon" style={{ border: 'none' }} onClick={onRemove}>
        <X size={15} />
      </button>
    </div>
  );
}
