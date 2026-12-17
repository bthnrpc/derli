import { type ReactNode, useEffect, useRef, useState } from 'react';
import { num } from './format';

/** Renk sırası sabittir (renk körlüğüne göre doğrulanmış dizi); seri sayısı değişse de varlığın rengi değişmez. */
export const seriesColor = (i: number) => `var(--s${(i % 8) + 1})`;

function useWidth(): [React.RefObject<HTMLDivElement | null>, number] {
  const ref = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(600);
  useEffect(() => {
    const o = new ResizeObserver(([e]) => setW(Math.max(260, Math.round(e.contentRect.width))));
    if (ref.current) o.observe(ref.current);
    return () => o.disconnect();
  }, []);
  return [ref, w];
}

const ticks = (max: number) => {
  if (max <= 0) return [0, 1];
  const raw = max / 4;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((x) => x * mag).find((x) => x >= raw)!;
  return Array.from({ length: Math.ceil(max / step - 1e-9) + 1 }, (_, i) => i * step);
};
const compact = new Intl.NumberFormat('tr-TR', { notation: 'compact', maximumFractionDigits: 1 });
const tick = (v: number) => (v >= 10_000 ? compact.format(v) : num(v));
export const monthLabel = (m: string, long = false) => new Date(`${m}-01T00:00`).toLocaleDateString('tr-TR', long ? { month: 'long', year: 'numeric' } : { month: 'short' });

export interface Serie { key: string; name: string; color: string }
interface Point { label: string; title: string; values: Record<string, number> }

export const Legend = ({ series }: { series: Serie[] }) => <div className="legend">{series.map((s) => <span key={s.key}><i style={{ background: s.color }} />{s.name}</span>)}</div>;

/** Sütun (üst üste veya yan yana) ya da alan grafiği; tek eksen, ipucu ve tablo görünümüyle. */
export function Chart({ data, series, kind = 'stack', height = 220, format = num, max }: {
  data: Point[]; series: Serie[]; kind?: 'stack' | 'group' | 'area'; height?: number; format?: (v: number) => string; max?: number;
}) {
  const [ref, width] = useWidth();
  const [hover, setHover] = useState<number | null>(null);
  const left = 46, bottom = 26, top = 10, right = 10;
  const W = width - left - right, H = height - bottom - top;
  const total = (p: Point) => series.reduce((s, x) => s + (p.values[x.key] ?? 0), 0);
  const peak = max ?? Math.max(...data.map((p) => (kind === 'stack' ? total(p) : Math.max(...series.map((s) => p.values[s.key] ?? 0)))), 0);
  const t = max ? [0, 0.25, 0.5, 0.75, 1].map((x) => x * max) : ticks(peak);
  const y = (v: number) => top + H - (v / t[t.length - 1]) * H;
  const band = W / Math.max(1, data.length);
  const x = (i: number) => left + band * (i + 0.5);
  const every = Math.ceil(data.length / Math.max(1, Math.floor(W / 48)));
  const bar = Math.min(24, (band * 0.7) / (kind === 'group' ? series.length : 1));
  const p = hover != null ? data[hover] : null;
  return (
    <div className="chart" ref={ref}>
      {series.length > 1 && <Legend series={series} />}
      <div className="chart-box" onPointerLeave={() => setHover(null)}>
        <svg width={width} height={height} role="img" aria-label={`${series.map((s) => s.name).join(', ')}. Değerler aşağıdaki tabloda.`}>
          {t.map((v) => <g key={v}><line x1={left} x2={left + W} y1={y(v)} y2={y(v)} className="grid" /><text x={left - 8} y={y(v) + 4} textAnchor="end">{max === 1 ? `%${v * 100}` : tick(v)}</text></g>)}
          {data.map((d, i) => i % every === 0 && <text key={i} x={x(i)} y={height - 8} textAnchor="middle">{d.label}</text>)}
          {kind === 'area' ? series.map((s) => {
            const pts = data.map((d, i) => `${x(i)},${y(d.values[s.key] ?? 0)}`);
            return <g key={s.key}><path d={`M${x(0)},${y(0)}L${pts.join('L')}L${x(data.length - 1)},${y(0)}Z`} fill={s.color} opacity="0.12" /><path d={`M${pts.join('L')}`} fill="none" stroke={s.color} strokeWidth="2" strokeLinejoin="round" /></g>;
          }) : data.map((d, i) => {
            let base = 0;
            const shown = series.filter((s) => (d.values[s.key] ?? 0) > 0);
            return <g key={i} opacity={hover == null || hover === i ? 1 : 0.45}>{shown.map((s, n) => {
              const v = d.values[s.key];
              const from = kind === 'stack' ? base : 0;
              base += v;
              const at = kind === 'stack' ? x(i) - bar / 2 : x(i) + (series.indexOf(s) - series.length / 2) * (bar + 2) + 1;
              const y1 = y(from + v), y0 = y(from) - (from > 0 ? 2 : 0), h = Math.max(1, y0 - y1);
              const r = kind === 'group' || n === shown.length - 1 ? Math.min(4, h, bar / 2) : 0;
              return <path key={s.key} fill={s.color} d={`M${at},${y0}V${y1 + r}Q${at},${y1} ${at + r},${y1}H${at + bar - r}Q${at + bar},${y1} ${at + bar},${y1 + r}V${y0}Z`} />;
            })}</g>;
          })}
          {kind === 'area' && hover != null && <><line x1={x(hover)} x2={x(hover)} y1={top} y2={top + H} className="cross" />{series.map((s) => <circle key={s.key} cx={x(hover)} cy={y(data[hover].values[s.key] ?? 0)} r="5" fill={s.color} className="dot" />)}</>}
          {data.map((_, i) => <rect key={i} x={left + band * i} y={top} width={band} height={H} fill="transparent" onPointerEnter={() => setHover(i)} onPointerDown={() => setHover(i)} />)}
        </svg>
        {p && (
          <div className="tip" style={{ left: Math.min(Math.max(x(hover!), 90), width - 90), top }}>
            <span>{p.title}</span>
            {series.filter((s) => series.length === 1 || p.values[s.key]).map((s) => <div key={s.key}><i style={{ background: s.color }} /><b>{format(p.values[s.key] ?? 0)}</b> {series.length > 1 && s.name}</div>)}
          </div>
        )}
      </div>
      <details className="chart-table no-print"><summary>Tablo olarak göster</summary>
        <table><thead><tr><th>Dönem</th>{series.map((s) => <th key={s.key} className="num">{s.name}</th>)}</tr></thead>
          <tbody>{data.map((d, i) => <tr key={i}><td>{d.title}</td>{series.map((s) => <td key={s.key} className="num">{format(d.values[s.key] ?? 0)}</td>)}</tr>)}</tbody></table>
      </details>
    </div>
  );
}

/** Yatay karşılaştırma çubukları; değer ucunda yazar. */
export const Bars = ({ rows, max, format }: { rows: { key: string; label: ReactNode; value: number; note?: string; low?: boolean }[]; max: number; format: (v: number) => string }) => (
  <div className="bars">{rows.map((r) => (
    <div key={r.key}>
      <span>{r.label}{r.note && <small>{r.note}</small>}</span>
      <div><i style={{ width: `${Math.max(1, (Math.min(r.value, max) / (max || 1)) * 100)}%` }} /></div>
      <b className={r.low ? 'neg' : ''}>{format(r.value)}</b>
    </div>
  ))}</div>
);
