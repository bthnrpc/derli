import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, useGet, useSend } from '../api';
import { Bars, Chart, seriesColor } from '../charts';
import { money, num } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, DateRange, FormPage, Page, useSub } from '../ui';

interface Source { key: string; name: string; dated: boolean; dims: { key: string; name: string }[]; measures: { key: string; name: string; money: boolean }[] }
interface Result { rows: string[]; cols: string[]; cells: (number | null)[][]; rowTotals: number[]; colTotals: number[]; total: number; money: boolean; truncated: boolean; rowName: string; colName: string | null; measureName: string }
interface Saved { id: number; name: string; shared: boolean; mine: boolean; owner: string; spec: string }
interface Spec { source: string; rows: string; cols: string; measure: string; period: string; from: string; to: string; filterDim: string; filterValue: string | null }

const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const PERIODS: [string, string][] = [['', 'Bütün zamanlar'], ['bu-ay', 'Bu ay'], ['gecen-ay', 'Geçen ay'], ['bu-yil', 'Bu yıl'], ['gecen-yil', 'Geçen yıl'], ['son-12', 'Son 12 ay'], ['ozel', 'Tarih seç']];
/** Hazır dönemin bugüne göre tarih aralığı; kayıtlı rapor her açılışta güncel döneme bakar. */
function range(s: Spec): { from: string | null; to: string | null } {
  const now = new Date(), y = now.getFullYear(), m = now.getMonth();
  switch (s.period) {
    case 'bu-ay': return { from: iso(new Date(y, m, 1)), to: iso(new Date(y, m + 1, 0)) };
    case 'gecen-ay': return { from: iso(new Date(y, m - 1, 1)), to: iso(new Date(y, m, 0)) };
    case 'bu-yil': return { from: `${y}-01-01`, to: `${y}-12-31` };
    case 'gecen-yil': return { from: `${y - 1}-01-01`, to: `${y - 1}-12-31` };
    case 'son-12': return { from: iso(new Date(y, m - 11, 1)), to: iso(new Date(y, m + 1, 0)) };
    case 'ozel': return { from: s.from || null, to: s.to || null };
    default: return { from: null, to: null };
  }
}
const first = (src: Source): Spec => ({ source: src.key, rows: src.dims[0].key, cols: '', measure: src.measures[0].key, period: src.dated ? 'bu-yil' : '', from: '', to: '', filterDim: '', filterValue: null });

/**
 * Raporlar: kullanıcı kaynağı, satırı, sütunu ve ölçüyü seçer; tablo ve grafik sunucuda hesaplanan sonuçtan çizilir.
 * Rapor adıyla kaydedilir, istenirse herkesle paylaşılır. Kaynak listesi kullanıcının yetkisine ve açık uygulamalara göre gelir.
 */
export function Reports() {
  const sources = useGet<Source[]>('/pivot/sources');
  const saved = useGet<Saved[]>('/pivot/reports');
  const [spec, setSpec] = useState<Spec | null>(null);
  const [openId, setOpenId] = useState<number | null>(null);
  const [sub, open] = useSub();
  const send = useSend<Saved>('Rapor kaydedildi');
  // Adreste rapor tarifi varsa (soruyla sor kutusu böyle açar) o kurulur; anahtarlar kaynağın listesinde yoksa yok sayılır
  useEffect(() => {
    if (spec || !sources.data?.length) return;
    const p = new URLSearchParams(window.location.search);
    const src = sources.data.find((s) => s.key === p.get('kaynak'));
    if (!src) { setSpec(first(sources.data[0])); return; }
    const base = first(src), dim = (k: string | null) => (k && src.dims.some((d) => d.key === k) ? k : null), period = p.get('donem');
    setSpec({ ...base, rows: dim(p.get('satir')) ?? base.rows, cols: dim(p.get('sutun')) ?? '', measure: src.measures.find((m) => m.key === p.get('olcu'))?.key ?? base.measure,
      period: !src.dated ? '' : period === 'hepsi' ? '' : PERIODS.some(([k]) => k === period && k !== 'ozel' && k !== '') ? period! : base.period });
  }, [sources.data, spec]);
  const src = sources.data?.find((s) => s.key === spec?.source);
  const r = spec ? range(spec) : { from: null, to: null };
  const body = spec && src ? { source: spec.source, rows: spec.rows, cols: spec.cols || null, measure: spec.measure, from: src.dated ? r.from : null, to: src.dated ? r.to : null,
    filters: spec.filterDim && spec.filterValue != null ? { [spec.filterDim]: spec.filterValue } : {} } : null;
  const q = useQuery({ queryKey: ['pivot', body], queryFn: () => api<Result>('/pivot/run', 'POST', body), enabled: !!body, placeholderData: (old) => old });
  const values = useGet<string[]>(`/pivot/values?source=${spec?.source}&dim=${spec?.filterDim}`, !!spec?.filterDim);
  if (sources.data && !sources.data.length) return <Page title="Raporlar" narrow><p className="muted">Rapor kurabileceğiniz bir bölüme yetkiniz yok.</p></Page>;
  if (!spec || !src) return <Page title="Raporlar"><p className="hint">Yükleniyor…</p></Page>;
  const set = (p: Partial<Spec>) => setSpec({ ...spec, ...p });
  const current = saved.data?.find((x) => x.id === openId);
  const load = (id: number) => { const s = saved.data?.find((x) => x.id === id); if (!s) return; try { setSpec({ ...first(sources.data![0]), ...JSON.parse(s.spec) }); setOpenId(id); } catch { /* bozuk kayıt açılmaz */ } };
  if (sub === 'kaydet') return <FormPage title="Raporu kaydet" busy={send.isPending} onClose={() => open(null)} initial={{ name: current?.mine ? current.name : '', shared: current?.mine ? current.shared : false, over: !!current?.mine }}
    fields={[{ name: 'name', label: 'Raporun adı', required: true }, { name: 'shared', label: 'Herkes görsün', type: 'check', hint: 'İşaretlemezseniz yalnızca siz görürsünüz. Paylaşılan raporu herkes açar; her kullanıcı yalnızca yetkisi olan kaynağın sonucunu görür.' },
      ...(current?.mine ? [{ name: 'over', label: `"${current.name}" raporunun üstüne yaz`, type: 'check' as const }] : [])]}
    onSubmit={(v) => send.mutate({ path: v.over && current ? `/pivot/reports/${current.id}` : '/pivot/reports', method: v.over && current ? 'PUT' : 'POST', body: { name: v.name, shared: v.shared, spec: JSON.stringify(spec) } }, { onSuccess: (s) => { setOpenId(s.id); open(null); } })} />;
  const res = q.data;
  const fmt = (v: number) => (res?.money ? money(v) : num(v));
  const csv = () => {
    if (!res) return;
    const cell = (v: unknown) => `"${String(v ?? '').replace(/"/g, '""')}"`;
    const head = [res.rowName, ...(res.colName ? res.cols : [res.measureName]), ...(res.colName ? ['Toplam'] : [])];
    const lines = res.rows.map((row, i) => [row, ...res.cells[i].map((v) => String(v ?? 0).replace('.', ',')), ...(res.colName ? [String(res.rowTotals[i]).replace('.', ',')] : [])]);
    const blob = new Blob(['\ufeff' + [head, ...lines].map((l) => l.map(cell).join(';')).join('\r\n')], { type: 'text/csv;charset=utf-8' });
    const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = `rapor-${src.name}.csv`; a.click(); URL.revokeObjectURL(a.href);
  };
  const dimOpts = src.dims.map((d) => ({ id: d.key, label: d.name }));
  return (
    <Page title="Raporlar" action={<><button className="btn primary small" onClick={() => open('kaydet')}>Kaydet</button>{res && res.rows.length > 0 && <button className="btn small" data-view onClick={csv}>Excel'e aktar</button>}</>}>
      <div className="grid main report">
        <div className="stack">
          {res && res.rows.length > 0 && <Card title={`${src.name}: ${res.measureName}`} sub={[res.rowName, res.colName].filter(Boolean).join(' ve ') + ' bazında'}>
            {res.colName && res.cols.length <= 8
              ? <Chart kind="stack" format={fmt} series={res.cols.map((c, i) => ({ key: `c${i}`, name: c, color: seriesColor(i) }))} data={res.rows.slice(0, 24).map((row, i) => ({ label: row.length > 12 ? `${row.slice(0, 11)}…` : row, title: row, values: Object.fromEntries(res.cols.map((_, j) => [`c${j}`, res.cells[i][j] ?? 0])) }))} />
              : <div className="pad"><Bars format={fmt} max={Math.max(...res.rowTotals, 0)} rows={res.rows.slice(0, 20).map((row, i) => ({ key: row, label: row, value: res.rowTotals[i] }))} /></div>}
          </Card>}
          <Card>
            {!res ? <p className="hint">Hesaplanıyor…</p> : !res.rows.length ? <p className="muted">Bu seçimle kayıt yok.</p> : (
              <div className="pivot-wrap"><table className="pivot">
                <thead><tr><th>{res.rowName}</th>{res.colName ? res.cols.map((c) => <th key={c} className="num">{c}</th>) : <th className="num">{res.measureName}</th>}{res.colName && <th className="num">Toplam</th>}</tr></thead>
                <tbody>{res.rows.map((row, i) => <tr key={row}><td>{row}</td>{res.cells[i].map((v, j) => <td key={j} className="num">{v == null ? '' : fmt(v)}</td>)}{res.colName && <td className="num"><b>{fmt(res.rowTotals[i])}</b></td>}</tr>)}</tbody>
                <tfoot><tr><td>Toplam</td>{res.colName ? res.colTotals.map((v, j) => <td key={j} className="num">{fmt(v)}</td>) : null}<td className="num">{fmt(res.total)}</td></tr></tfoot>
              </table></div>)}
            {res?.truncated && <p className="muted">Çok fazla satır ya da sütun çıktı; en büyük 300 satır ve 40 sütun gösteriliyor. Süzgeçle daraltabilirsiniz.</p>}
            {q.error && <p className="form-error">{(q.error as Error).message}</p>}
          </Card>
        </div>
        <div className="stack">
          <Card title="Rapor">
            <div className="pad stack">
              {(saved.data?.length ?? 0) > 0 && <div className="field"><label htmlFor="rp-kayit">Kayıtlı rapor</label><Dropdown id="rp-kayit" label="Kayıtlı rapor" value={openId} placeholder="Seçin" onChange={(v) => load(Number(v))}
                options={saved.data!.map((s) => ({ id: s.id, label: s.name, hint: s.mine ? (s.shared ? 'Paylaşıldı' : undefined) : s.owner }))} /></div>}
              <div className="field"><label htmlFor="rp-kaynak">Neyin raporu?</label><Dropdown id="rp-kaynak" label="Kaynak" value={spec.source} onChange={(v) => { const s = sources.data!.find((x) => x.key === v)!; setSpec(first(s)); setOpenId(null); }} options={sources.data!.map((s) => ({ id: s.key, label: s.name }))} /></div>
              <div className="field"><label htmlFor="rp-satir">Satırlar</label><Dropdown id="rp-satir" label="Satırlar" value={spec.rows} onChange={(v) => set({ rows: String(v), cols: spec.cols === v ? '' : spec.cols })} options={dimOpts} /></div>
              <div className="field"><label htmlFor="rp-sutun">Sütunlar</label><Dropdown id="rp-sutun" label="Sütunlar" value={spec.cols} onChange={(v) => set({ cols: String(v) })} options={[{ id: '', label: 'Yok' }, ...dimOpts.filter((d) => d.id !== spec.rows)]} /></div>
              <div className="field"><label htmlFor="rp-olcu">Ne ölçülsün?</label><Dropdown id="rp-olcu" label="Ölçü" value={spec.measure} onChange={(v) => set({ measure: String(v) })} options={src.measures.map((m) => ({ id: m.key, label: m.name }))} /></div>
              {src.dated && <div className="field"><label htmlFor="rp-donem">Dönem</label><Dropdown id="rp-donem" label="Dönem" value={spec.period} onChange={(v) => set({ period: String(v) })} options={PERIODS.map(([id, label]) => ({ id, label }))} />
                {spec.period === 'ozel' && <DateRange from={spec.from} to={spec.to} onFrom={(v) => set({ from: v })} onTo={(v) => set({ to: v })} />}</div>}
              <div className="field"><label htmlFor="rp-suz">Süzgeç</label><Dropdown id="rp-suz" label="Süzgeç" value={spec.filterDim} onChange={(v) => set({ filterDim: String(v), filterValue: null })} options={[{ id: '', label: 'Süzgeç yok' }, ...dimOpts]} />
                {spec.filterDim && <Dropdown label="Değer" value={spec.filterValue} placeholder="Değer seçin" onChange={(v) => set({ filterValue: String(v) })} options={(values.data ?? []).map((v) => ({ id: v, label: v || '(boş)' }))} />}</div>
            </div>
          </Card>
          {current?.mine && <div className="actions"><ConfirmButton className="btn danger" label="Kayıtlı raporu sil" confirm="Sil" question={`"${current.name}" silinsin mi?`} onConfirm={() => send.mutate({ path: `/pivot/reports/${current.id}`, method: 'DELETE' }, { onSuccess: () => setOpenId(null) })} /></div>}
        </div>
      </div>
    </Page>
  );
}
