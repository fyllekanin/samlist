import { useState } from 'react';
import { X } from 'lucide-react';
import { Lang, STRINGS } from '../i18n';

interface Props {
  title: string;
  hint?: string;
  sharedWith: string[];
  lang: Lang;
  onAddEmail: (email: string) => Promise<void>;
  onRemoveEmail: (email: string) => Promise<void>;
  onClose: () => void;
}

export function ShareModal({ title, hint, sharedWith, lang, onAddEmail, onRemoveEmail, onClose }: Props) {
  const t = STRINGS[lang];
  const [email, setEmail] = useState('');
  const [busy, setBusy] = useState(false);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    const clean = email.trim().toLowerCase();
    if (!clean.includes('@')) return;
    setBusy(true);
    try {
      await onAddEmail(clean);
      setEmail('');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal-panel card-color-default" style={{ maxWidth: 460 }} onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <strong style={{ flex: 1 }}>{title}</strong>
          <button className="btn btn-icon" onClick={onClose}>
            <X size={18} />
          </button>
        </div>
        <div className="modal-body">
          {hint && <p className="muted" style={{ margin: 0 }}>{hint}</p>}
          <form onSubmit={handleSubmit} style={{ display: 'flex', gap: 8 }}>
            <input
              type="email"
              className="input-field"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder={t.emailPlaceholder}
            />
            <button type="submit" className="btn btn-primary" disabled={busy || !email.includes('@')}>
              {t.share}
            </button>
          </form>

          {sharedWith.length === 0 ? (
            <span className="muted">{t.onlyYou}</span>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
              {sharedWith.map((addr) => (
                <div key={addr} style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                  <span>{addr}</span>
                  <button className="btn btn-icon" onClick={() => onRemoveEmail(addr)}>
                    <X size={15} />
                  </button>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
