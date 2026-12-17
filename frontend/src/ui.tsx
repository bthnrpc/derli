import { type FormEvent, type ReactNode, useEffect, useId, useRef, useState, useSyncExternalStore } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import type { UseQueryResult } from '@tanstack/react-query';
import { editNumber, fold, L, parseNumber, today } from './format';
import { onToast, type ToastMessage } from './toast';

export function Toaster() {
  const [items, setItems] = useState<ToastMessage[]>([]);
  useEffect(() => {
    onToast((m) => {
      setItems([m]);
      setTimeout(() => setItems((x) => x.filter((i) => i.id !== m.id)), m.error ? 6000 : 2500);
    });
    return () => onToast(null);
  }, []);
  return <div className="toasts" role="status">{items.map((i) => <div key={i.id} className={i.error ? 'toast error' : 'toast'}>{i.text}</div>)}</div>;
}

const wide = window.matchMedia('(min-width: 900px)');
export const useWide = () => useSyncExternalStore((f) => { wide.addEventListener('change', f); return () => wide.removeEventListener('change', f); }, () => wide.matches);

/**
 * Sayfa içindeki alt sayfa (düzenle, süre ekle...). Adres çubuğuna yazılır; telefonun geri tuşu alt sayfayı kapatır,
 * alttaki sayfanın kaydedilmemiş durumu korunur.
 */
export function useSub(): [string | null, (v: string | null) => void] {
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const navigate = useNavigate();
  return [params.get('s'), (v) => {
    const next = new URLSearchParams(params);
    if (v === null) {
      if (location.state?.sub) return navigate(-1);
      next.delete('s');
      setParams(next, { replace: true });
    } else {
      next.set('s', v);
      setParams(next, { state: { sub: true } });
      window.scrollTo(0, 0);
    }
  }];
}

export function Page({ title, sub, back, onBack, action, narrow, children }: {
  title: ReactNode; sub?: ReactNode; back?: string; onBack?: () => void; action?: ReactNode; narrow?: boolean; children: ReactNode;
}) {
  const navigate = useNavigate();
  return (
    <main className={narrow ? 'page narrow' : 'page'}>
      <header className="page-head">
        {(back || onBack) && <button className="icon-btn" aria-label="Geri" onClick={onBack ?? (() => (window.history.state?.idx > 0 ? navigate(-1) : navigate(back!)))}><Chevron /></button>}
        <div><h1>{title}</h1>{sub && <p>{sub}</p>}</div>
        {action && <div className="page-actions">{action}</div>}
      </header>
      {children}
    </main>
  );
}
const Chevron = () => <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true"><path d="M15 5l-7 7 7 7" fill="none" stroke="currentColor" strokeWidth="2.200" strokeLinecap="round" strokeLinejoin="round" /></svg>;

export const Card = ({ title, sub, action, children, className = '' }: { title?: ReactNode; sub?: ReactNode; action?: ReactNode; children: ReactNode; className?: string }) => (
  <section className={`card ${className}`}>
    {(title || action) && <div className="card-head"><div><h2>{title}</h2>{sub && <p>{sub}</p>}</div>{action && <div className="card-actions">{action}</div>}</div>}
    {children}
  </section>
);

export const Stat = ({ label, value, hint, alert, to }: { label: string; value: ReactNode; hint?: ReactNode; alert?: boolean; to?: string }) => {
  const body = <><span>{label}</span><b>{value}</b>{hint && <small>{hint}</small>}</>;
  const cls = alert ? 'stat alert' : 'stat';
  return to ? <Link to={to} className={cls}>{body}</Link> : <div className={cls}>{body}</div>;
};

export function Badge({ map, value }: { map: keyof typeof L; value: string }) {
  const [text, tone] = L[map][value];
  return <span className={`badge ${tone}`}>{text}</span>;
}

export function Row({ to, onClick, title, sub, right, faded }: {
  to?: string; onClick?: () => void; title: ReactNode; sub?: ReactNode; right?: ReactNode; faded?: boolean;
}) {
  const body = (
    <>
      <span className="row-main"><span className="row-title">{title}</span>{sub && <span className="row-sub">{sub}</span>}</span>
      {right != null && right !== false && <span className="row-right">{right}</span>}
    </>
  );
  const cls = faded ? 'row faded' : 'row';
  if (to) return <Link className={cls} to={to}>{body}</Link>;
  if (onClick) return <button type="button" className={cls} onClick={onClick}>{body}</button>;
  return <div className={cls}>{body}</div>;
}

export interface Column<T> { head: string; cell: (r: T) => ReactNode; num?: boolean; text?: (r: T) => string | number; width?: string; sort?: (r: T) => string | number }

/** Masaüstünde sıralanabilir tablo, telefonda okunaklı satırlar. csv verilirse Excel'e aktarılabilir. */
export function Table<T>({ rows, columns, rowKey, to, phone, faded, csv, empty, limit = 100 }: {
  rows: T[]; columns: Column<T>[]; rowKey: (r: T) => string | number; to?: (r: T) => string;
  phone: (r: T) => { title: ReactNode; sub?: ReactNode; right?: ReactNode }; faded?: (r: T) => boolean; csv?: string; empty: ReactNode; limit?: number;
}) {
  const isWide = useWide();
  const navigate = useNavigate();
  const [order, setOrder] = useState<{ i: number; desc: boolean } | null>(null);
  const [shown, setShown] = useState(limit);
  if (!rows.length) return <div className="card hint">{empty}</div>;
  const key = order && columns[order.i].sort;
  const sorted = !key ? rows : [...rows].sort((a, b) => {
    const [x, y] = [key(a), key(b)];
    const c = typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), 'tr');
    return order.desc ? -c : c;
  });
  const visible = sorted.slice(0, shown);
  const foot = (rows.length > shown || csv) && (
    <div className="table-foot">
      <span>{rows.length} kayıt</span>
      {rows.length > shown && <button className="btn small" onClick={() => setShown(shown + 200)}>Daha fazla göster</button>}
      {csv && isWide && <button className="btn small quiet" onClick={() => download(csv, columns, sorted)}>Excel'e aktar</button>}
    </div>
  );
  if (!isWide)
    return <section className="card">{visible.map((r) => <Row key={rowKey(r)} to={to?.(r)} faded={faded?.(r)} {...phone(r)} />)}{foot}</section>;
  return (
    <section className="card table-card">
      <table>
        <thead><tr>{columns.map((c, i) => (
          <th key={c.head} className={c.num ? 'num' : ''} style={{ width: c.width }} aria-sort={order?.i === i ? (order.desc ? 'descending' : 'ascending') : undefined}>
            {c.sort ? <button onClick={() => setOrder(order?.i === i ? (order.desc ? null : { i, desc: true }) : { i, desc: false })}>{c.head}<i aria-hidden="true">{order?.i === i ? (order.desc ? '↓' : '↑') : ''}</i></button> : c.head}
          </th>
        ))}</tr></thead>
        <tbody>{visible.map((r) => (
          <tr key={rowKey(r)} className={`${to ? 'link' : ''} ${faded?.(r) ? 'faded' : ''}`} onClick={to && ((e) => { if (!(e.target as HTMLElement).closest('a,button')) navigate(to(r)); })}>
            {columns.map((c, i) => <td key={c.head} className={c.num ? 'num' : ''}>{i === 0 && to ? <Link to={to(r)}>{c.cell(r)}</Link> : c.cell(r)}</td>)}
          </tr>
        ))}</tbody>
      </table>
      {foot}
    </section>
  );
}

function download<T>(name: string, columns: Column<T>[], rows: T[]) {
  const cols = columns.filter((c) => c.text);
  const cell = (v: string | number) => {
    if (typeof v === 'number') return String(v).replace('.', ',');
    // = + - @ ile başlayan metni Excel formül sanmasın
    return `"${(/^[=+\-@\t]/.test(v) ? `'${v}` : v).replace(/"/g, '""')}"`;
  };
  const text = [cols.map((c) => cell(c.head)), ...rows.map((r) => cols.map((c) => cell(c.text!(r))))].map((l) => l.join(';')).join('\r\n');
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob(['﻿' + text], { type: 'text/csv;charset=utf-8' }));
  a.download = `${name}-${today()}.csv`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

/** Yükleniyor / hata / boş durumlarını tek yerden gösterir. */
export function Loaded<D>({ q, empty, children }: { q: UseQueryResult<D, Error>; empty?: ReactNode; children: (d: D) => ReactNode }) {
  if (q.isPending) return <p className="hint">Yükleniyor…</p>;
  if (q.isError && q.data === undefined) return <div className="hint"><p>{q.error.message}</p><button className="btn" onClick={() => q.refetch()}>Tekrar dene</button></div>;
  if (empty && Array.isArray(q.data) && q.data.length === 0) return <div className="hint">{empty}</div>;
  return <>{children(q.data as D)}</>;
}

export const Search = ({ value, onChange, placeholder }: { value: string; onChange: (v: string) => void; placeholder: string }) => (
  <input className="search" type="search" value={value} placeholder={placeholder} aria-label={placeholder} onChange={(e) => onChange(e.target.value)} />
);
export const Select = ({ label, value, onChange, options }: { label: string; value: string; onChange: (v: string) => void; options: { value: string; label: string }[] }) => (
  <select className={value ? 'filter on' : 'filter'} aria-label={label} value={value} onChange={(e) => onChange(e.target.value)}>{options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}</select>
);
export const Chips = <K extends string>({ value, onChange, options }: { value: K; onChange: (v: K) => void; options: [K, string, number?][] }) => (
  <div className="chips scroll">{options.map(([k, l, n]) => <button key={k} className={k === value ? 'chip on' : 'chip'} aria-pressed={k === value} onClick={() => onChange(k)}>{l}{n != null && <i>{n}</i>}</button>)}</div>
);

/** Tarih aralığı filtresi. Dönen fonksiyon "YYYY-AA-GG" tarihini sınar. */
export function usePeriod(initial = ''): [ReactNode, (date: string | null) => boolean] {
  const [p, setP] = useState(initial);
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const now = today();
  const back = (months: number) => {
    const d = new Date(Number(now.slice(0, 4)), Number(now.slice(5, 7)) - 1 - months, 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-01`;
  };
  const start = { '': '', month: back(0), three: back(2), year: `${now.slice(0, 4)}-01-01`, custom: from }[p] ?? '';
  const end = p === 'custom' ? to : '';
  const ui = (
    <>
      <Select label="Tarih" value={p} onChange={setP} options={[{ value: '', label: 'Tüm zamanlar' }, { value: 'month', label: 'Bu ay' }, { value: 'three', label: 'Son 3 ay' }, { value: 'year', label: 'Bu yıl' }, { value: 'custom', label: 'Tarih seç' }]} />
      {p === 'custom' && <><input className="filter" type="date" aria-label="Başlangıç" value={from} onChange={(e) => setFrom(e.target.value)} /><input className="filter" type="date" aria-label="Bitiş" value={to} onChange={(e) => setTo(e.target.value)} /></>}
    </>
  );
  return [ui, (d) => (!start && !end) || (!!d && (!start || d >= start) && (!end || d <= end))];
}

export const Facts = ({ items }: { items: [string, ReactNode][] }) => (
  <dl className="facts">{items.filter(([, v]) => v != null && v !== '' && v !== false).map(([k, v]) => <div key={k}><dt>{k}</dt><dd>{v}</dd></div>)}</dl>
);

/** Yalnızca geri dönüşü önemli işlemlerin onayı için küçük pencere. Formlar ayrı sayfada açılır. */
export function ConfirmButton({ label, question, confirm, onConfirm, className = 'btn', disabled }: {
  label: string; question: string; confirm: string; onConfirm: () => void; className?: string; disabled?: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  return (
    <>
      <button type="button" className={className} disabled={disabled} onClick={() => ref.current?.showModal()}>{label}</button>
      <dialog ref={ref} className="confirm" aria-labelledby={id}>
        <h2 id={id}>{label}</h2>
        <p>{question}</p>
        <div>
          <button type="button" className="btn" onClick={() => ref.current?.close()}>Vazgeç</button>
          <button type="button" className="btn primary" onClick={() => { ref.current?.close(); onConfirm(); }}>{confirm}</button>
        </div>
      </dialog>
    </>
  );
}

/** Aranabilir seçim; uzun müşteri/ürün listelerinde telefonda yerel select'ten hızlıdır. */
export function Picker<K extends string | number>({ label, options, value, onChange, required }: {
  label: string; options: { id: K; label: string; hint?: string }[]; value: K | null; onChange: (v: K | null) => void; required?: boolean;
}) {
  const [q, setQ] = useState('');
  const id = useId();
  const chosen = options.find((o) => o.id === value);
  const words = fold(q).split(/\s+/).filter(Boolean);
  const hits = options.filter((o) => words.every((w) => fold(o.label).includes(w))).slice(0, 40);
  return (
    <div className="field">
      <label htmlFor={id}>{label}{required && ' *'}</label>
      {chosen ? (
        <button id={id} type="button" className="picked" onClick={() => onChange(null)}><span>{chosen.label}</span><b>Değiştir</b></button>
      ) : (
        <>
          <input id={id} type="search" value={q} placeholder="Yazarak arayın" autoComplete="off" onChange={(e) => setQ(e.target.value)} />
          <div className="options">
            {hits.map((o) => (
              <button type="button" key={o.id} onClick={() => { onChange(o.id); setQ(''); }}><span>{o.label}</span>{o.hint && <small>{o.hint}</small>}</button>
            ))}
            {!hits.length && <p>Sonuç yok</p>}
          </div>
        </>
      )}
    </div>
  );
}

/** Birden çok seçim: seçilenler listelenir, altından aranarak yenisi eklenir. */
function MultiPicker({ label, options, value, onChange }: { label: string; options: { id: string | number; label: string }[]; value: (string | number)[]; onChange: (v: (string | number)[]) => void }) {
  const [adding, setAdding] = useState(false);
  const left = options.filter((o) => !value.includes(o.id));
  return (
    <div className="field">
      {!adding && <span className="label">{label}</span>}
      {value.map((id) => <button type="button" key={id} className="picked" onClick={() => onChange(value.filter((x) => x !== id))}><span>{options.find((o) => o.id === id)?.label}</span><b>Çıkar</b></button>)}
      {adding ? <Picker label={label} options={left} value={null} onChange={(v) => { if (v != null) onChange([...value, v]); setAdding(false); }} />
        : left.length > 0 && <button type="button" className="btn" onClick={() => setAdding(true)}>{value.length ? 'Bir tane daha seç' : 'Seç'}</button>}
    </div>
  );
}

export interface FieldSpec {
  name: string;
  label: string;
  type?: 'text' | 'area' | 'number' | 'int' | 'date' | 'check' | 'select' | 'pick' | 'multi' | 'tel' | 'email' | 'password';
  required?: boolean;
  options?: { value: string; label: string }[];
  pick?: { id: number | string; label: string; hint?: string }[];
  hint?: string;
  half?: boolean;
  /** Bu alandan önce bölüm başlığı koyar. */
  section?: string;
  quick?: { value: string; label: string }[];
  show?: (v: Values) => boolean;
}
export type Values = Record<string, any>;

/** Alan tanımından tam sayfa form üretir. Sayılar Türkçe yazımla girilir, boş alanlar null gönderilir. */
export function FormPage({ title, sub, fields, initial = {}, submit = 'Kaydet', busy = false, onClose, onSubmit, extra }: {
  title: string; sub?: ReactNode; fields: FieldSpec[]; initial?: Values; submit?: string; busy?: boolean;
  onClose: () => void; onSubmit: (v: Values) => void; extra?: ReactNode;
}) {
  const [values, setValues] = useState<Values>(() =>
    Object.fromEntries(fields.map((f) => {
      const v = initial[f.name];
      if (f.type === 'number' || f.type === 'int') return [f.name, editNumber(v)];
      if (f.type === 'check') return [f.name, v ?? false];
      if (f.type === 'pick') return [f.name, v ?? null];
      if (f.type === 'multi') return [f.name, v ?? []];
      if (f.type === 'select') return [f.name, String(v ?? f.options?.[0]?.value ?? '')];
      return [f.name, v ?? ''];
    })));
  const [error, setError] = useState<{ name: string; text: string } | null>(null);
  const formId = useId();
  const visible = fields.filter((f) => !f.show || f.show(values));
  const set = (name: string, v: unknown) => setValues((old) => ({ ...old, [name]: v }));
  const fail = (name: string, text: string) => {
    setError({ name, text });
    document.getElementById(`${formId}-${name}`)?.focus();
  };

  const send = (e: FormEvent) => {
    e.preventDefault();
    const out: Values = {};
    for (const f of visible) {
      const raw = values[f.name];
      if (f.type === 'check' || f.type === 'multi') { out[f.name] = raw; continue; }
      if (raw == null || String(raw).trim() === '') {
        if (f.required) return fail(f.name, `${f.label} alanı boş bırakılamaz`);
        out[f.name] = null;
      } else if (f.type === 'number' || f.type === 'int') {
        const n = parseNumber(raw);
        if (n == null || (f.type === 'int' && !Number.isInteger(n))) return fail(f.name, `${f.label} geçerli bir sayı olmalı`);
        out[f.name] = n;
      } else out[f.name] = f.type === 'pick' ? raw : String(raw).trim();
    }
    setError(null);
    onSubmit(out);
  };

  const render = (f: FieldSpec) => {
    const id = `${formId}-${f.name}`;
    const v = values[f.name];
    if (f.type === 'pick') return <Picker label={f.label} required={f.required} options={f.pick ?? []} value={v} onChange={(x) => set(f.name, x)} />;
    if (f.type === 'multi') return <MultiPicker label={f.label} options={f.pick ?? []} value={v} onChange={(x) => set(f.name, x)} />;
    if (f.type === 'check') return <label className="check"><input type="checkbox" checked={v} onChange={(e) => set(f.name, e.target.checked)} /><span>{f.label}{f.hint && <small>{f.hint}</small>}</span></label>;
    const numeric = f.type === 'number' || f.type === 'int';
    const bad = error?.name === f.name;
    return (
      <div className={bad ? 'field bad' : 'field'}>
        <label htmlFor={id}>{f.label}{f.required && ' *'}</label>
        {f.type === 'area' ? <textarea id={id} rows={3} value={v} aria-invalid={bad} onChange={(e) => set(f.name, e.target.value)} />
          : f.type === 'select' ? <select id={id} value={v} onChange={(e) => set(f.name, e.target.value)}>{f.options!.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}</select>
            : <input id={id} value={v} type={numeric ? 'text' : (f.type ?? 'text')} aria-invalid={bad} inputMode={f.type === 'int' ? 'numeric' : f.type === 'number' ? 'decimal' : undefined}
                autoComplete={f.type === 'password' ? 'new-password' : 'off'} onChange={(e) => set(f.name, e.target.value)} />}
        {f.quick && <div className="chips">{f.quick.map((x) => <button type="button" key={x.value} className={v === x.value ? 'chip on' : 'chip'} onClick={() => set(f.name, x.value)}>{x.label}</button>)}</div>}
        {f.hint && <small>{f.hint}</small>}
      </div>
    );
  };

  return (
    <Page title={title} sub={sub} onBack={onClose} narrow>
      <form id={formId} className="card form" onSubmit={send} noValidate>
        {visible.map((f) => (
          <div key={f.name} className={f.half ? 'half' : ''} style={{ display: 'contents' }}>
            {f.section && <h2 className="form-section">{f.section}</h2>}
            <div className={f.half ? 'cell half' : 'cell'}>{render(f)}</div>
          </div>
        ))}
      </form>
      {extra}
      <div className="dock">
        {error && <p className="form-error" role="alert">{error.text}</p>}
        <button type="button" className="btn" onClick={onClose}>Vazgeç</button>
        <button type="submit" form={formId} className="btn primary" disabled={busy}>{busy ? 'Kaydediliyor…' : submit}</button>
      </div>
    </Page>
  );
}
