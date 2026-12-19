import { type KeyboardEvent, type ReactNode, useEffect, useRef, useState } from 'react';
import { editNumber, parseNumber } from './format';
import { type Opt, PickButton } from './select';
import { toast } from './toast';

const Pencil = () => <svg className="pencil" viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M3.500 16.500l.8-3.500L13 4.300a1.700 1.700 0 0 1 2.400 0l.3.3a1.700 1.700 0 0 1 0 2.400L7 15.700z" fill="none" stroke="currentColor" strokeWidth="1.500" strokeLinejoin="round" /></svg>;

/** Adın baş harfleri; rengi addan türediği için kişi her yerde aynı renktedir. */
export function Avatar({ name, size = 28 }: { name: string | null; size?: number }) {
  if (!name) return <span className="person none" style={{ width: size, height: size }} title="Atanmamış" aria-label="Atanmamış">?</span>;
  const hue = [...name].reduce((s, c) => (s * 31 + c.charCodeAt(0)) >>> 0, 7) % 6;
  return <span className={`person p${hue}`} style={{ width: size, height: size, fontSize: size * 0.38 }} title={name} aria-hidden="true">{name.split(/\s+/).map((w) => w[0]).slice(0, 2).join('').toLocaleUpperCase('tr')}</span>;
}

/** Bulunduğu yerde açılan giriş kutusu: Enter veya dışarı tıklama kaydeder, Esc vazgeçer. */
function InlineInput({ type, value, label, onDone }: { type: 'text' | 'date' | 'number'; value: string; label: string; onDone: (v: string | null) => void }) {
  const ref = useRef<HTMLInputElement>(null);
  const ended = useRef(false);
  const end = (v: string | null) => { if (!ended.current) { ended.current = true; onDone(v); } };
  useEffect(() => { ref.current?.focus(); if (type !== 'date') ref.current?.select(); }, [type]);
  return <input ref={ref} className="inline-input" aria-label={label} type={type === 'date' ? 'date' : 'text'} inputMode={type === 'number' ? 'decimal' : undefined} defaultValue={value}
    onBlur={(e) => end(e.target.validity.valid ? e.target.value.trim() : null)} onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); e.currentTarget.blur(); } else if (e.key === 'Escape') end(null); }} />;
}

export const EditList = ({ children }: { children: ReactNode }) => <dl className="edit-list">{children}</dl>;
export const ReadRow = ({ label, children }: { label: string; children: ReactNode }) => (children ? <div><dt>{label}</dt><dd><span className="edit-static">{children}</span></dd></div> : null);

export function PickRow({ label, options, value, onPick, children, disabled }: { label: string; options: Opt[]; value: string | number | null; onPick: (v: string | number) => void; children: ReactNode; disabled?: boolean }) {
  return <div><dt>{label}</dt><dd><PickButton title={label} options={options} value={value == null ? [''] : [value]} onPick={(v) => v !== (value ?? '') && onPick(v)} className="edit-value" disabled={disabled}><span className="edit-text">{children}</span><Pencil /></PickButton></dd></div>;
}

export function InputRow({ label, type = 'text', value, onSave, children, disabled }: {
  label: string; type?: 'text' | 'date' | 'number'; value: string | number | null; onSave: (v: string | number | null) => void; children: ReactNode; disabled?: boolean;
}) {
  const [on, setOn] = useState(false);
  const start = type === 'number' ? editNumber(value as number | null) : String(value ?? '');
  const done = (v: string | null) => {
    setOn(false);
    if (v == null || v === start) return;
    if (type !== 'number') return onSave(v || null);
    const n = v ? parseNumber(v) : null;
    if (v && n == null) return toast(`${label} geçerli bir sayı olmalı`, true);
    onSave(n);
  };
  return <div><dt>{label}</dt><dd>{on ? <InlineInput type={type} value={start} label={label} onDone={done} />
    : <button type="button" className="edit-value" aria-label={`${label} değiştir`} disabled={disabled} onClick={() => setOn(true)}><span className="edit-text">{children || <span className="muted">Ekle</span>}</span><Pencil /></button>}</dd></div>;
}

export function EditTitle({ value, onSave, disabled }: { value: string; onSave: (v: string) => void; disabled?: boolean }) {
  const [on, setOn] = useState(false);
  return on ? <InlineInput type="text" value={value} label="Başlık" onDone={(v) => { setOn(false); if (v && v !== value) onSave(v); }} />
    : <button type="button" className="edit-title" aria-label={`${value}, başlığı değiştir`} disabled={disabled} onClick={() => setOn(true)}>{value}<Pencil /></button>;
}

export function EditArea({ value, onSave, empty, label, disabled }: { value: string; onSave: (v: string) => void; empty: string; label: string; disabled?: boolean }) {
  const [draft, setDraft] = useState<string | null>(null);
  const save = () => { if (draft != null && draft.trim() !== value) onSave(draft.trim()); setDraft(null); };
  const key = (e: KeyboardEvent) => { if (e.key === 'Escape') setDraft(null); else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) save(); };
  if (draft == null) return <button type="button" className="edit-area" aria-label={`${label} değiştir`} disabled={disabled} onClick={() => setDraft(value)}>{value ? <span className="pre">{value}</span> : <span className="muted">{empty}</span>}<Pencil /></button>;
  return <div className="pad stack"><textarea autoFocus aria-label={label} rows={Math.min(14, Math.max(4, draft.split('\n').length + 1))} value={draft} onChange={(e) => setDraft(e.target.value)} onKeyDown={key} />
    <div className="inline start"><button className="btn small primary" onClick={save}>Kaydet</button><button className="btn small quiet" onClick={() => setDraft(null)}>Vazgeç</button></div></div>;
}
