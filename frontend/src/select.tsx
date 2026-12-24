import { type CSSProperties, type KeyboardEvent, type ReactNode, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { fold } from './format';

type Id = string | number;
export interface Opt { id: Id; label: string; hint?: string; tone?: string }

const Check = () => <svg viewBox="0 0 20 20" width="18" height="18" aria-hidden="true"><path d="M4 10.500l4 4 8-9" fill="none" stroke="currentColor" strokeWidth="2.200" strokeLinecap="round" strokeLinejoin="round" /></svg>;
const Arrow = () => <svg className="dd-arrow" viewBox="0 0 20 20" width="18" height="18" aria-hidden="true"><path d="M5 7.500l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.800" strokeLinecap="round" strokeLinejoin="round" /></svg>;

/** Açılan seçim listesi: bilgisayarda düğmenin altında, telefonda ekranın altından gelen panel. Uzun listede arama çıkar. */
export function Menu({ anchor, title, options, value, onPick, onClose, multi, create }: {
  anchor: HTMLElement; title: string; options: Opt[]; value: Id[]; onPick: (id: Id) => void; onClose: () => void; multi?: boolean;
  /** Verilirse listede olmayan ad yazılıp o anda eklenebilir ("Yeni grup: ..."); [etiket, ekleme işlevi]. */
  create?: [string, (text: string) => void];
}) {
  const [q, setQ] = useState('');
  const [at, setAt] = useState(() => Math.max(0, options.findIndex((o) => value.includes(o.id))));
  const [style, setStyle] = useState<CSSProperties>({ visibility: 'hidden' });
  const box = useRef<HTMLDivElement>(null);
  const close = useRef(onClose);
  close.current = onClose;
  const searchable = options.length > 7 || !!create;
  const fresh = create && q.trim() && !options.some((o) => fold(o.label) === fold(q.trim())) ? q.trim() : null;
  const words = fold(q).split(/\s+/).filter(Boolean);
  const all = options.filter((o) => words.every((w) => fold(`${o.label} ${o.hint ?? ''}`).includes(w)));
  const hits = all.slice(0, 80);

  useLayoutEffect(() => {
    if (window.innerWidth < 620) setStyle({});
    else {
      const r = anchor.getBoundingClientRect();
      const width = Math.min(Math.max(r.width, 230), window.innerWidth - 24);
      const below = window.innerHeight - r.bottom - 18, above = r.top - 18;
      const up = below < 260 && above > below;
      setStyle({ width, left: Math.max(12, Math.min(r.left, window.innerWidth - width - 12)), maxHeight: Math.min(380, up ? above : below), ...(up ? { bottom: window.innerHeight - r.top + 6 } : { top: r.bottom + 6 }) });
    }
  }, [anchor]);
  // Gizliyken odak alınamaz; yeri hesaplanıp göründükten sonra odaklanır
  const placed = style.visibility !== 'hidden';
  useEffect(() => { if (placed) (box.current?.querySelector('input') ?? box.current)?.focus({ preventScroll: true }); }, [placed]);
  useEffect(() => {
    const scrolled = (e: Event) => { if (window.innerWidth >= 620 && !box.current?.contains(e.target as Node)) close.current(); };
    window.addEventListener('scroll', scrolled, true);
    return () => window.removeEventListener('scroll', scrolled, true);
  }, []);
  useEffect(() => { box.current?.querySelector('[data-at]')?.scrollIntoView({ block: 'nearest' }); }, [at, style]);

  const key = (e: KeyboardEvent) => {
    const go = (i: number) => { e.preventDefault(); setAt(Math.max(0, Math.min(hits.length - 1, i))); };
    if (e.key === 'ArrowDown') go(at + 1);
    else if (e.key === 'ArrowUp') go(at - 1);
    else if (e.key === 'Home' && !searchable) go(0);
    else if (e.key === 'End' && !searchable) go(hits.length - 1);
    else if (e.key === 'Enter' || (e.key === ' ' && !searchable)) { e.preventDefault(); if (hits[at]) onPick(hits[at].id); else if (fresh) create![1](fresh); }
    else if (e.key === 'Escape' || e.key === 'Tab') { e.preventDefault(); onClose(); }
    else if (!searchable && e.key.length === 1) { const i = hits.findIndex((o) => fold(o.label).startsWith(fold(e.key))); if (i >= 0) setAt(i); }
  };
  return createPortal(
    <div className="dd-back" onPointerDown={(e) => { if (e.target === e.currentTarget) { e.preventDefault(); onClose(); } }}>
      <div ref={box} className={searchable ? 'dd-menu searchable' : 'dd-menu'} style={style} tabIndex={-1} onKeyDown={key}>
        <p className="dd-title">{title}</p>
        {searchable && <input type="search" placeholder={create ? 'Ara ya da yeni ad yazın' : 'Ara'} aria-label={`${title} içinde ara`} value={q} onChange={(e) => { setQ(e.target.value); setAt(0); }} />}
        <div className="dd-list" role="listbox" aria-label={title} aria-multiselectable={multi}>
          {hits.map((o, i) => (
            <button type="button" key={o.id} role="option" tabIndex={-1} aria-selected={value.includes(o.id)} data-at={i === at ? '' : undefined} onPointerMove={() => at !== i && setAt(i)} onClick={() => onPick(o.id)}>
              {o.tone && <i className={`dot ${o.tone}`} />}<span>{o.label}{o.hint && <small>{o.hint}</small>}</span>{value.includes(o.id) && <Check />}
            </button>
          ))}
          {fresh && <button type="button" tabIndex={-1} onClick={() => create![1](fresh)}><span>{create![0]}: <b>{fresh}</b></span></button>}
          {!hits.length && !fresh && <p className="muted">{create ? 'Liste boş. Yeni ad yazın.' : 'Sonuç yok'}</p>}
          {all.length > hits.length && <p className="muted">{all.length - hits.length} sonuç daha, aramayı daraltın</p>}
        </div>
        {multi && <button type="button" data-view className="btn primary small" onClick={onClose}>Tamam</button>}
      </div>
    </div>, document.body);
}

/** Herhangi bir görünümdeki düğmeyi seçim listesine çevirir. */
export function PickButton({ title, options, value, onPick, className, children, disabled, id, invalid, multi, create }: {
  title: string; options: Opt[]; value: Id[]; onPick: (id: Id) => void; className: string; children: ReactNode; disabled?: boolean; id?: string; invalid?: boolean; multi?: boolean;
  create?: [string, (text: string) => void];
}) {
  const ref = useRef<HTMLButtonElement>(null);
  const [open, setOpen] = useState(false);
  const close = () => { setOpen(false); ref.current?.focus({ preventScroll: true }); };
  return <>
    <button ref={ref} id={id} type="button" className={className} disabled={disabled} aria-haspopup="listbox" aria-expanded={open} aria-invalid={invalid || undefined} aria-label={id ? undefined : title}
      onClick={() => setOpen(true)} onKeyDown={(e) => { if (e.key === 'ArrowDown') { e.preventDefault(); setOpen(true); } }}>{children}</button>
    {open && ref.current && <Menu anchor={ref.current} title={title} options={options} value={value} multi={multi} onClose={close} onPick={(v) => { onPick(v); if (!multi) close(); }} create={create && [create[0], (text) => { create[1](text); close(); }]} />}
  </>;
}

/** Form ve filtrelerdeki seçim kutusu. */
export function Dropdown({ label, options, value, onChange, id, filter, placeholder = 'Seçin', invalid, disabled, create }: {
  label: string; options: Opt[]; value: Id | null; onChange: (v: Id) => void; id?: string; filter?: boolean; placeholder?: string; invalid?: boolean; disabled?: boolean;
  create?: [string, (text: string) => void];
}) {
  const chosen = options.find((o) => o.id === value);
  return (
    <PickButton title={label} id={id} options={options} value={value == null ? [] : [value]} onPick={onChange} invalid={invalid} disabled={disabled} create={create} className={filter ? (value ? 'dd filter on' : 'dd filter') : 'dd'}>
      {chosen?.tone && <i className={`dot ${chosen.tone}`} />}<span className={chosen ? '' : 'muted'}>{chosen?.label ?? placeholder}</span><Arrow />
    </PickButton>
  );
}
