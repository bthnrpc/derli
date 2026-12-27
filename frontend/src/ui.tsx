import { type FormEvent, Fragment, type ReactNode, useEffect, useId, useRef, useState, useSyncExternalStore, useMemo } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import type { UseQueryResult } from '@tanstack/react-query';
import { useBranchNames } from './api';
import { day, editNumber, L, parseNumber, today } from './format';
import { type FilterGroup, ToolSlot } from './filter';
import { Dropdown, PickButton } from './select';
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

/** Görünüm simgeleri: liste, pano, takvim, özet. */
const VIEW_ICONS: Record<string, string> = { liste: 'M4 6h16M4 12h16M4 18h16', pano: 'M4 4h6v16H4zM14 4h6v10h-6z', takvim: 'M4 6h16v14H4zM4 10h16M8 3v4M16 3v4', ozet: 'M4 20V10M10 20V4M16 20v-7M2 20h20' };
export interface Views { value: string; onChange: (v: any) => void; options: [string, string][] }

const ACT_ICONS: Record<string, string> = {
  ara: 'M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2',
  servis: 'M14.7 6.3a4 4 0 0 0-5.4 5.4L3 18l3 3 6.3-6.3a4 4 0 0 0 5.4-5.4l-2.6 2.6-2.1-.7-.7-2.1z',
  satis: 'M3 4h2l2.4 11h10.2L20 7H6.2M9 20a1 1 0 1 0 0-2 1 1 0 0 0 0 2zm8 0a1 1 0 1 0 0-2 1 1 0 0 0 0 2z',
  ekstre: 'M7 3h7l5 5v13H7zM14 3v5h5M10 13h6M10 17h6',
  duzenle: 'M4 20h4L19 9l-4-4L4 16zM14 6l4 4',
  tahsilat: 'M3 7h18v10H3zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 10v4M18 10v4',
};
Object.assign(ACT_ICONS, {
  yol: 'M12 21s7-6.2 7-11a7 7 0 0 0-14 0c0 4.800 7 11 7 11zM12 12.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z',
  yazdir: 'M7 8V3h10v5M7 17H4v-7h16v7h-3M7 14h10v7H7z',
  sil: 'M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13M10 11v6M14 11v6',
  ekle: 'M12 5v14M5 12h14',
  onay: 'M5 12.500l4.500 4.500L19 7.500',
  geri: 'M9 6L4 11l5 5M4 11h10a5 5 0 0 1 0 10h-3',
  gonder: 'M4 12l16-8-6 16-3-7z',
  degis: 'M4 8h13l-3-3M20 16H7l3 3',
  sayac: 'M5 18a8 8 0 1 1 14 0M12 13l4-4',
  ac: 'M9 5h10v10M19 5L6 18',
});
/** Düğmenin yazısından simgesini seçer; sıra önemlidir (özel söz genelinden önce). */
const ACT_WORDS: [RegExp, string][] = [
  [/yol tarifi/, 'yol'], [/geri al|yeniden aç|vazgeç/, 'geri'], [/^ara$/, 'ara'],
  [/beklemiyorum/, 'sil'], [/etiket/, 'yazdir'], [/çalıştır/, 'onay'], [/excel|aktar/, 'degis'],
  [/tahsilat|ödeme|(^| )öde|para|iade|masraf/, 'tahsilat'],
  [/(^| )sil|iptal|çıkar|reddet|kaybed|kapat|sonlandır|boşalt|durdur|bitir/, 'sil'],
  [/yazdır|pdf|form|fiş|irsaliye|ekstre|çıktı/, 'yazdir'], [/e-posta|gönder/, 'gonder'],
  [/onayla|tamamla|kesinleştir|kazanıl|kabul|başla|fatura (oluştur|kes)/, 'onay'],
  [/düzenle|değiştir|adını/, 'duzenle'], [/transfer|taşı|çevir|kopyala/, 'degis'], [/sayaç|sayım|süre|saat/, 'sayac'],
  [/servis/, 'servis'], [/satış|teklif|alış|sipariş/, 'satis'], [/fatura|sözleşme|belge|deftere/, 'ekstre'],
  [/ekle|yeni|(^| )gir|iste|(^| )ver$/, 'ekle'],
];
function actFor(text: string) {
  const t = text.trim().toLocaleLowerCase('tr');
  return ACT_WORDS.find(([re]) => re.test(t))?.[1] ?? 'ac';
}
/**
 * Kayıt sayfasının işlem düğmelerine simge koyar (telefonda düğmeler simgeli kutu olur). Düğmeler sayfalarda tek tek işaretlenmez:
 * simge yazıdan seçilir, böylece yeni yazılan sayfa da aynı görünümü kendiliğinden alır. Simgesi olan ve durum kutusu olan düğmeye dokunulmaz.
 */
function useActIcons(on: boolean) {
  const [el, setEl] = useState<HTMLElement | null>(null);
  useEffect(() => {
    if (!on || !el) return;
    const run = () => el.querySelectorAll<HTMLElement>('.btn').forEach((b) => {
      if (b.querySelector('svg') || b.classList.contains('status') || !b.textContent?.trim()) return;
      const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
      svg.setAttribute('class', 'act'); svg.setAttribute('viewBox', '0 0 24 24'); svg.setAttribute('width', '22'); svg.setAttribute('height', '22'); svg.setAttribute('aria-hidden', 'true');
      const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('d', ACT_ICONS[actFor(b.textContent)]); path.setAttribute('fill', 'none'); path.setAttribute('stroke', 'currentColor');
      path.setAttribute('stroke-width', '1.8'); path.setAttribute('stroke-linecap', 'round'); path.setAttribute('stroke-linejoin', 'round');
      svg.append(path); b.prepend(svg);
    });
    run();
    const watch = new MutationObserver(run);
    watch.observe(el, { childList: true, subtree: true, characterData: true });
    return () => watch.disconnect();
  }, [on, el]);
  return setEl;
}

/** Kayıt sayfasındaki işlem düğmesinin simgesi: telefonda düğme simgeli kutu olur, bilgisayarda simge gösterilmez. */
export function ActIcon({ k }: { k: keyof typeof ACT_ICONS }) {
  return <svg className="act" viewBox="0 0 24 24" width="22" height="22" aria-hidden="true"><path d={ACT_ICONS[k]} fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg>;
}

/** views: sayfanın görünümleri (liste, pano...), başlığın sağında simge olarak durur. */
/** Şeridin sağındaki toplam: liste süzüldükçe güncellenen kısa özet (kaç kayıt, toplam tutar). */
export type Totals = [string, ReactNode, boolean?][];

export function Page({ title, sub, back, onBack, action, narrow, views, totals, children }: {
  title: ReactNode; sub?: ReactNode; back?: string; onBack?: () => void; action?: ReactNode; narrow?: boolean; views?: Views; totals?: Totals; children: ReactNode;
}) {
  const [right, setRight] = useState<HTMLElement | null>(null);
  const [shown, setShown] = useState(false);
  const navigate = useNavigate();
  const [slot, setSlot] = useState<HTMLElement | null>(null);
  const acts = useActIcons(!!(back || onBack));
  return (
    <main className={narrow ? 'page narrow' : 'page'}>
      <div className={shown ? 'page-top tools-open' : 'page-top'}><header className={back || onBack ? 'page-head' : 'page-head root'}>
        {(back || onBack) && <button className="icon-btn" aria-label="Geri" onClick={onBack ?? (() => (window.history.state?.idx > 0 ? navigate(-1) : navigate(back!)))}><Chevron /></button>}
        <div className="page-title"><h1>{title}</h1>{sub && <p>{sub}</p>}</div>
        {action && <div className="page-actions" ref={acts}>{action}</div>}
        <Pager />
      </header><div className="page-tools" ref={setSlot} />
        <div className="page-right no-print">
          {totals && <dl className="page-totals">{totals.map(([l, v, alert]) => <div key={l}><dt>{l}</dt><dd className={alert ? 'neg' : undefined}>{v}</dd></div>)}</dl>}
          {views && <div className="views" role="group" aria-label="Görünüm">{views.options.map(([k, l]) => <button key={k} type="button" aria-pressed={k === views.value} aria-label={l} title={l} onClick={() => views.onChange(k)}><svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d={VIEW_ICONS[k] ?? VIEW_ICONS.liste} fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg></button>)}</div>}
          <span className="page-right-slot" ref={setRight} />
        </div>
      </div>
      <ToolSlot.Provider value={useMemo(() => ({ tools: slot, right, shown, toggle: () => setShown((v) => !v) }), [slot, right, shown])}>{children}</ToolSlot.Provider>
    </main>
  );
}

const LIST = 'derli-liste';
/** Açılan kaydın geldiği listeyi saklar; ayrıntı sayfasındaki önceki/sonraki okları bu sırayla gezer. */
export const rememberList = (urls: string[]) => { try { sessionStorage.setItem(LIST, JSON.stringify(urls)); } catch { /* yer yoksa oklar çıkmaz */ } };
function Pager() {
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  let urls: string[] = [];
  try { urls = JSON.parse(sessionStorage.getItem(LIST) ?? '[]'); } catch { /* bozuk kayıt yok sayılır */ }
  const i = urls.indexOf(pathname);
  if (i < 0 || urls.length < 2 || new URLSearchParams(search).has('s')) return null;
  // replace: geri tuşu yine listeye döner
  const go = (d: number) => navigate(urls[i + d], { replace: true });
  return (
    <div className="pager no-print">
      <span>{i + 1} / {urls.length}</span>
      <button className="icon-btn" aria-label="Önceki kayıt" title="Önceki kayıt" disabled={i === 0} onClick={() => go(-1)}><Chevron /></button>
      <button className="icon-btn next" aria-label="Sonraki kayıt" title="Sonraki kayıt" disabled={i === urls.length - 1} onClick={() => go(1)}><Chevron /></button>
    </div>
  );
}
const Chevron = () => <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true"><path d="M15 5l-7 7 7 7" fill="none" stroke="currentColor" strokeWidth="2.200" strokeLinecap="round" strokeLinejoin="round" /></svg>;

const Next = () => <svg className="row-next" viewBox="0 0 20 20" width="20" height="20" aria-hidden="true"><path d="M7.500 5l5 5-5 5" fill="none" stroke="currentColor" strokeWidth="1.800" strokeLinecap="round" strokeLinejoin="round" /></svg>;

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
      {right === '›' ? <Next /> : right != null && right !== false && <span className="row-right">{right}</span>}
    </>
  );
  const cls = faded ? 'row faded' : 'row';
  if (to) return <Link className={cls} to={to}>{body}</Link>;
  if (onClick) return <button type="button" className={cls} onClick={onClick}>{body}</button>;
  return <div className={cls}>{body}</div>;
}

export interface Column<T> { head: string; cell: (r: T) => ReactNode; num?: boolean; text?: (r: T) => string | number; width?: string; sort?: (r: T) => string | number;
  /** Sayfalı listede sunucunun bildiği sıralama anahtarı; verilmezse o sütuna göre sıralanamaz. */
  sortKey?: string }
/**
 * Sayfalı liste: kayıtlar sunucudan sayfa sayfa gelir, sıralama ve gruplama sunucuda yapılır. usePage'in sonucuyla doldurulur.
 * groupCount: grubun sunucudaki gerçek kayıt sayısı (ekrana henüz yüklenmemiş kayıtlar dahil).
 */
export interface Paged<T> { total: number; more?: () => void; busy?: boolean; sort: { key: string; desc: boolean } | null; onSort: (s: { key: string; desc: boolean } | null) => void; all?: () => Promise<T[]>; groupCount?: (r: T) => number | undefined }
/** Sayfalı listenin sıralama durumu; usePage parametrelerine sort ve desc olarak verilir. */
export function useSort() {
  const [sort, setSort] = useState<{ key: string; desc: boolean } | null>(null);
  return { sort, setSort, params: { sort: sort?.key, desc: sort?.desc } };
}

/** Masaüstünde sıralanabilir tablo, telefonda okunaklı satırlar. csv verilirse Excel'e aktarılabilir. */
export function Table<T>({ rows, columns: given, rowKey, to, phone, faded, csv, empty, limit = 100, group, paged }: {
  rows: T[]; columns: Column<T>[]; rowKey: (r: T) => string | number; to?: (r: T) => string;
  phone: (r: T) => { title: ReactNode; sub?: ReactNode; right?: ReactNode }; faded?: (r: T) => boolean; csv?: string; empty: ReactNode; limit?: number;
  /** Verilirse satırlar bu etikete göre gruplanır, her grubun başına adı ve sayısı yazılır. */
  group?: (r: T) => string;
  /** Verilirse liste sayfalıdır: sıralama, gruplama sırası ve toplam sunucudan gelir; satırlar geldiği sırayla gösterilir. */
  paged?: Paged<T>;
}) {
  // Kayıt şubeye bağlıysa ve birden fazla şube varsa "Şube" sütunu kendiliğinden eklenir
  const branches = useBranchNames();
  const branchOf = (r: T) => branches?.[(r as { branchId?: number }).branchId ?? -1] ?? '';
  const columns: Column<T>[] = branches && rows.some((x) => (x as { branchId?: number }).branchId != null) ? [...given, { head: 'Şube', cell: branchOf, text: branchOf, sort: branchOf }] : given;
  const isWide = useWide();
  const navigate = useNavigate();
  const [order, setOrder] = useState<{ i: number; desc: boolean } | null>(null);
  const [shown, setShown] = useState(limit);
  const [exporting, setExporting] = useState(false);
  if (!rows.length) return <div className="card hint">{empty}</div>;
  if (paged) {
    // Sunucunun sırası korunur; grup başlığı sıradaki değişimde çıkar, sayısı sunucudan gelir
    const head = (r: T, i: number) => (group && (i === 0 || group(rows[i - 1]) !== group(r)) ? group(r) : null);
    const size = (r: T) => paged.groupCount?.(r) ?? rows.filter((x) => group!(x) === group!(r)).length;
    const exportAll = async () => { setExporting(true); try { download(csv!, columns, paged.all ? await paged.all() : rows); } finally { setExporting(false); } };
    const foot = (
      <div className="table-foot">
        <span>{paged.total} kayıt{rows.length < paged.total ? `, ${rows.length} tanesi gösteriliyor` : ''}</span>
        {paged.more && <button data-view className="btn small" disabled={paged.busy} onClick={paged.more}>{paged.busy ? 'Yükleniyor…' : 'Daha fazla göster'}</button>}
        {csv && isWide && <button data-view className="btn small quiet" disabled={exporting} onClick={exportAll}>{exporting ? 'Hazırlanıyor…' : "Excel'e aktar"}</button>}
      </div>
    );
    const click = (c: Column<T>) => paged.onSort(paged.sort?.key === c.sortKey ? (paged.sort!.desc ? null : { key: c.sortKey!, desc: true }) : { key: c.sortKey!, desc: false });
    if (!isWide)
      return <section className="card" onClickCapture={to && (() => rememberList(rows.map(to)))}>{rows.map((r, i) => <Fragment key={rowKey(r)}>{head(r, i) != null && <div className="group-row">{head(r, i)}<i>{size(r)}</i></div>}<Row to={to?.(r)} faded={faded?.(r)} {...phone(r)} /></Fragment>)}{foot}</section>;
    return (
      <section className="card table-card" onClickCapture={to && (() => rememberList(rows.map(to)))}>
        <table>
          <thead><tr>{columns.map((c) => (
            <th key={c.head} className={c.num ? 'num' : ''} style={{ width: c.width }} aria-sort={c.sortKey && paged.sort?.key === c.sortKey ? (paged.sort.desc ? 'descending' : 'ascending') : undefined}>
              {c.sortKey ? <button onClick={() => click(c)}>{c.head}<i aria-hidden="true">{paged.sort?.key === c.sortKey ? (paged.sort.desc ? '↓' : '↑') : ''}</i></button> : c.head}
            </th>
          ))}</tr></thead>
          <tbody>{rows.map((r, i) => (
            <Fragment key={rowKey(r)}>
            {head(r, i) != null && <tr className="group-row"><td colSpan={columns.length}>{head(r, i)}<i>{size(r)}</i></td></tr>}
            <tr className={`${to ? 'link' : ''} ${faded?.(r) ? 'faded' : ''}`} onClick={to && ((e) => { if (!(e.target as HTMLElement).closest('a,button')) navigate(to(r)); })}>
              {columns.map((c, n) => <td key={c.head} className={c.num ? 'num' : ''}>{n === 0 && to ? <Link to={to(r)}>{c.cell(r)}</Link> : c.cell(r)}</td>)}
            </tr>
            </Fragment>
          ))}</tbody>
        </table>
        {foot}
      </section>
    );
  }
  const key = order && columns[order.i].sort;
  const inOrder = !key ? rows : [...rows].sort((a, b) => {
    const [x, y] = [key(a), key(b)];
    const c = typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), 'tr');
    return order.desc ? -c : c;
  });
  // Gruplama sıralamayı bozmaz: grup içinde seçili sıra korunur
  const sorted = !group ? inOrder : [...inOrder].sort((a, b) => group(a).localeCompare(group(b), 'tr'));
  const sizes = new Map<string, number>();
  if (group) for (const r of sorted) sizes.set(group(r), (sizes.get(group(r)) ?? 0) + 1);
  const head = (r: T, i: number) => (group && (i === 0 || group(visible[i - 1]) !== group(r)) ? group(r) : null);
  const visible = sorted.slice(0, shown);
  const foot = (rows.length > shown || csv) && (
    <div className="table-foot">
      <span>{rows.length} kayıt</span>
      {rows.length > shown && <button data-view className="btn small" onClick={() => setShown(shown + 200)}>Daha fazla göster</button>}
      {csv && isWide && <button data-view className="btn small quiet" onClick={() => download(csv, columns, sorted)}>Excel'e aktar</button>}
    </div>
  );
  if (!isWide)
    return <section className="card" onClickCapture={to && (() => rememberList(sorted.map(to)))}>{visible.map((r, i) => <Fragment key={rowKey(r)}>{head(r, i) != null && <div className="group-row">{head(r, i)}<i>{sizes.get(group!(r))}</i></div>}<Row to={to?.(r)} faded={faded?.(r)} {...phone(r)} /></Fragment>)}{foot}</section>;
  return (
    <section className="card table-card" onClickCapture={to && (() => rememberList(sorted.map(to)))}>
      <table>
        <thead><tr>{columns.map((c, i) => (
          <th key={c.head} className={c.num ? 'num' : ''} style={{ width: c.width }} aria-sort={order?.i === i ? (order.desc ? 'descending' : 'ascending') : undefined}>
            {c.sort ? <button onClick={() => setOrder(order?.i === i ? (order.desc ? null : { i, desc: true }) : { i, desc: false })}>{c.head}<i aria-hidden="true">{order?.i === i ? (order.desc ? '↓' : '↑') : ''}</i></button> : c.head}
          </th>
        ))}</tr></thead>
        <tbody>{visible.map((r, i) => (
          <Fragment key={rowKey(r)}>
          {head(r, i) != null && <tr className="group-row"><td colSpan={columns.length}>{head(r, i)}<i>{sizes.get(group!(r))}</i></td></tr>}
          <tr className={`${to ? 'link' : ''} ${faded?.(r) ? 'faded' : ''}`} onClick={to && ((e) => { if (!(e.target as HTMLElement).closest('a,button')) navigate(to(r)); })}>
            {columns.map((c, i) => <td key={c.head} className={c.num ? 'num' : ''}>{i === 0 && to ? <Link to={to(r)}>{c.cell(r)}</Link> : c.cell(r)}</td>)}
          </tr>
          </Fragment>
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
  if (q.isError && q.data === undefined) return <div className="hint"><p>{q.error.message}</p><button data-view className="btn" onClick={() => q.refetch()}>Tekrar dene</button></div>;
  if (empty && Array.isArray(q.data) && q.data.length === 0) return <div className="hint">{empty}</div>;
  return <>{children(q.data as D)}</>;
}

export const Search = ({ value, onChange, placeholder }: { value: string; onChange: (v: string) => void; placeholder: string }) => (
  <input className="search" type="search" value={value} placeholder={placeholder} aria-label={placeholder} onChange={(e) => onChange(e.target.value)} />
);
export const Select = ({ label, value, onChange, options }: { label: string; value: string; onChange: (v: string) => void; options: { value: string; label: string }[] }) => (
  <Dropdown filter label={label} value={value} onChange={(v) => onChange(String(v))} options={options.map((o) => ({ id: o.value, label: o.label }))} />
);
export const Chips = <K extends string>({ value, onChange, options }: { value: K; onChange: (v: K) => void; options: [K, string, number?][] }) => (
  <div className="chips scroll">{options.map(([k, l, n]) => <button key={k} className={k === value ? 'chip on' : 'chip'} aria-pressed={k === value} onClick={() => onChange(k)}>{l}{n != null && <i>{n}</i>}</button>)}</div>
);

/** Sayfanın görünümleri arasında geçiş; filtre için Chips kullanılır. */
export const Tabs = <K extends string>({ value, onChange, options }: { value: K; onChange: (v: K) => void; options: [K, string, number?][] }) => (
  <div className="viewtabs no-print" role="group">{options.map(([k, l, n]) => <button key={k} aria-pressed={k === value} onClick={() => onChange(k)}>{l}{n != null && <i>{n}</i>}</button>)}</div>
);

/** Tarih aralığı filtresi: FilterBox grubu, "YYYY-AA-GG" tarihini sınayan fonksiyon ve "Tarih seç" için kutunun altına konacak alanlar. */
/** Filtre panelindeki başlangıç ve bitiş tarihi. */
export const DateRange = ({ from, to, onFrom, onTo, label = '' }: { from: string; to: string; onFrom: (v: string) => void; onTo: (v: string) => void; label?: string }) => (
  <div className="frange">{label && <b>{label}</b>}<label><span>Başlangıç</span><input type="date" value={from} onChange={(e) => onFrom(e.target.value)} /></label><label><span>Bitiş</span><input type="date" value={to} onChange={(e) => onTo(e.target.value)} /></label></div>
);
/** Seçili tarih aralığının kısa yazılışı: "1 Oca 2020 - 31 Ara 2020", "1 Oca 2020 sonrası". */
export const rangeText = (from: string, to: string) => (from && to ? `${day(from)} - ${day(to)}` : from ? `${day(from)} sonrası` : to ? `${day(to)} öncesi` : 'Tarih seç');

export function usePeriod(initial = ''): [FilterGroup, (date: string | null) => boolean, ReactNode, { from?: string; to?: string }] {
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
  // Tarih aralığı filtre panelinin içinde, "Tarih seç" seçilince açılır; seçili aralık kutudaki etikette yazar
  const range = p === 'custom' && <DateRange from={from} to={to} onFrom={setFrom} onTo={setTo} />;
  const group: FilterGroup = { label: 'Tarih', value: p, onChange: setP, options: [['', 'Tüm zamanlar'], ['month', 'Bu ay'], ['three', 'Son 3 ay'], ['year', 'Bu yıl'], ['custom', 'Tarih seç']], extra: range,
    tag: p === 'custom' ? rangeText(from, to) : undefined };
  const extra = null;
  // Dördüncü değer: sayfalı listelerde sunucuya gönderilecek tarih aralığı
  return [group, (d) => (!start && !end) || (!!d && (!start || d >= start) && (!end || d <= end)), extra, { from: start || undefined, to: end || undefined }];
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

/** Aranabilir seçim: müşteri, ürün, kişi gibi uzun listeler. */
export function Picker<K extends string | number>({ label, options, value, onChange, required, create, hint }: {
  label: string; options: { id: K; label: string; hint?: string }[]; value: K | null; onChange: (v: K | null) => void; required?: boolean;
  /** Verilirse listede olmayan ad yazılıp eklenebilir; değer "new:<ad>" olur, kaydı sunucu açar. */
  create?: string; hint?: string;
}) {
  const id = useId();
  const made = isNew(value) ? [{ id: value as K, label: String(value).slice(4), hint: 'Yeni eklenecek' }] : [];
  const list = value != null && !required ? [{ id: '' as K, label: 'Seçimi kaldır' }, ...options, ...made] : [...options, ...made];
  return <div className="field"><label htmlFor={id}>{label}{required && ' *'}</label><Dropdown id={id} label={label} options={list} value={value} onChange={(v) => onChange(v === '' ? null : (v as K))}
    create={create ? [create, (text) => onChange(`new:${text}` as K)] : undefined} />{hint && <small>{hint}</small>}</div>;
}
/** Picker'da o anda yazılıp eklenen değer mi? */
export const isNew = (v: unknown): v is string => typeof v === 'string' && v.startsWith('new:');

/** Birden çok seçim: seçilenler etiket olarak durur, çarpıyla çıkar. */
function MultiPicker({ label, options, value, onChange }: { label: string; options: { id: string | number; label: string }[]; value: (string | number)[]; onChange: (v: (string | number)[]) => void }) {
  return (
    <div className="field">
      <span className="label">{label}</span>
      <div className="tags">
        {value.map((id) => <span key={id} className="tag">{options.find((o) => o.id === id)?.label}<button type="button" aria-label={`${options.find((o) => o.id === id)?.label} çıkar`} onClick={() => onChange(value.filter((x) => x !== id))}>×</button></span>)}
        <PickButton title={label} multi options={options} value={value} className="tag-add" onPick={(v) => onChange(value.includes(v) ? value.filter((x) => x !== v) : [...value, v])}>{value.length ? '+ Ekle' : '+ Seç'}</PickButton>
      </div>
    </div>
  );
}

export interface FieldSpec {
  name: string;
  label: string;
  type?: 'text' | 'area' | 'number' | 'int' | 'date' | 'check' | 'select' | 'pick' | 'multi' | 'tel' | 'email' | 'password' | 'time';
  required?: boolean;
  options?: { value: string; label: string }[];
  /** Seçenekler başka bir alana bağlıysa işlev verilir; seçili değer listede kalmazsa boş sayılır. */
  pick?: { id: number | string; label: string; hint?: string }[] | ((v: Values) => { id: number | string; label: string; hint?: string }[]);
  hint?: string;
  half?: boolean;
  /** Bu alandan önce bölüm başlığı koyar. */
  section?: string;
  quick?: { value: string; label: string }[];
  show?: (v: Values) => boolean;
  /** pick alanında listede olmayan ad yazılıp eklenebilsin; metin menüdeki etikettir ("Yeni grup"). */
  create?: string;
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
  const picks = (f: FieldSpec) => (typeof f.pick === 'function' ? f.pick(values) : f.pick ?? []);
  const picked = (f: FieldSpec) => (typeof f.pick === 'function' && !isNew(values[f.name]) && !picks(f).some((o) => o.id === values[f.name]) ? null : values[f.name]);
  const set = (name: string, v: unknown) => setValues((old) => ({ ...old, [name]: v }));
  const fail = (name: string, text: string) => {
    setError({ name, text });
    document.getElementById(`${formId}-${name}`)?.focus();
  };

  const send = (e: FormEvent) => {
    e.preventDefault();
    const out: Values = {};
    for (const f of visible) {
      const raw = f.type === 'pick' ? picked(f) : values[f.name];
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
    if (f.type === 'pick') return <Picker label={f.label} required={f.required} options={picks(f)} value={picked(f)} onChange={(x) => set(f.name, x)} create={f.create} hint={f.hint} />;
    if (f.type === 'multi') return <MultiPicker label={f.label} options={picks(f)} value={v} onChange={(x) => set(f.name, x)} />;
    if (f.type === 'check') return <label className="check"><input type="checkbox" checked={v} onChange={(e) => set(f.name, e.target.checked)} /><span>{f.label}{f.hint && <small>{f.hint}</small>}</span></label>;
    const numeric = f.type === 'number' || f.type === 'int';
    const bad = error?.name === f.name;
    return (
      <div className={bad ? 'field bad' : 'field'}>
        <label htmlFor={id}>{f.label}{f.required && ' *'}</label>
        {f.type === 'area' ? <textarea id={id} rows={3} value={v} aria-invalid={bad} onChange={(e) => set(f.name, e.target.value)} />
          : f.type === 'select' ? <Dropdown id={id} label={f.label} value={v} invalid={bad} onChange={(x) => set(f.name, String(x))} options={f.options!.map((o) => ({ id: o.value, label: o.label }))} />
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
