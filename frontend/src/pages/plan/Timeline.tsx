import { type ReactNode, useEffect, useMemo, useRef, useState } from 'react';
import { day, today } from '../../format';
import { Chips, useWide } from '../../ui';
import { daysBetween } from './types';

export interface Bar { start: string; finish: string; color: string; text: string; tip: string }
export interface Line { key: string; name: ReactNode; sub?: ReactNode; group?: string | null; bars: Bar[]; onClick?: () => void }

const ZOOM = { sigdir: 0, ay: 7, hafta: 22 };

/** Yakınlaştırılabilir takvim. Adlar solda, aylar üstte sabit kalır; çakışan çubuklar alt alta dizilir. */
export function Timeline({ start, finish, lines, toolbar }: { start: string; finish: string; lines: Line[]; toolbar?: ReactNode }) {
  const [zoom, setZoom] = useState<keyof typeof ZOOM>('sigdir');
  const [closed, setClosed] = useState<Set<string>>(new Set());
  const [tip, setTip] = useState<{ x: number; y: number; bar: Bar } | null>(null);
  const [width, setWidth] = useState(900);
  const box = useRef<HTMLDivElement>(null);
  const isWide = useWide();
  const names = isWide ? 300 : 150;
  useEffect(() => {
    const o = new ResizeObserver(([e]) => setWidth(e.contentRect.width));
    if (box.current) o.observe(box.current);
    return () => o.disconnect();
  }, []);
  const total = daysBetween(start, finish) + 1;
  const px = Math.max(ZOOM[zoom], (width - names - 12) / total);
  const at = (d: string) => daysBetween(start, d) * px;
  const months = useMemo(() => {
    const out: { date: string; y: number; m: number }[] = [];
    for (let y = Number(start.slice(0, 4)), m = Number(start.slice(5, 7)); ; m === 12 ? (y++, m = 1) : m++) {
      const date = `${y}-${String(m).padStart(2, '0')}-01`;
      if (date > finish) return out;
      out.push({ date: date < start ? start : date, y, m });
    }
  }, [start, finish]);
  const step = [1, 2, 3, 6, 12].find((s) => s * 30 * px > 46) ?? 24;
  const ticks = months.filter((t, i) => i === 0 || (t.m - 1) % step === 0).filter((_, i, a) => i !== 0 || !a[1] || at(a[1].date) > 44);
  const groups = [...new Set(lines.map((l) => l.group ?? ''))];
  const now = today();

  const row = (l: Line) => {
    const ends: string[] = [];
    const placed = l.bars.map((b) => {
      let n = ends.findIndex((e) => e <= b.start);
      if (n < 0) n = ends.length;
      ends[n] = b.finish;
      return { b, n };
    });
    const Tag = l.onClick ? 'button' : 'div';
    return (
      <Tag key={l.key} className="cal-row" onClick={l.onClick} {...(l.onClick ? { type: 'button' as const } : {})}>
        <span className="cal-name"><b>{l.name}</b>{l.sub && <small>{l.sub}</small>}</span>
        <span className="cal-track" style={{ height: Math.max(48, ends.length * 28 + 12) }}>
          {placed.map(({ b, n }, i) => {
            const w = Math.max(3, (daysBetween(b.start, b.finish) + 1) * px - 1);
            return <i key={i} className="cal-bar" style={{ left: at(b.start), width: w, top: 8 + n * 28, background: b.color, padding: w < 34 ? 0 : undefined }}
              onPointerMove={(e) => setTip({ x: e.clientX, y: e.clientY, bar: b })} onPointerLeave={() => setTip(null)}>{w > 7.5 * b.text.length + 18 ? b.text : ''}</i>;
          })}
        </span>
      </Tag>
    );
  };
  return (
    <section className="card">
      <div className="card-head"><div className="toolbar">{toolbar}</div><div className="card-actions no-print"><Chips value={zoom} onChange={setZoom} options={[['sigdir', 'Tümü'], ['ay', 'Ay'], ['hafta', 'Hafta']]} /></div></div>
      <div className="cal" ref={box}>
        <div className="cal-inner" style={{ width: names + total * px }}>
          <div className="cal-head"><span />{ticks.map((t) => <i key={t.date} style={{ left: names + at(t.date) }}><b>{t.m === 1 || t === ticks[0] ? t.y : ''}</b>{new Date(`${t.date}T00:00`).toLocaleDateString('tr-TR', { month: 'short' })}</i>)}</div>
          <div className="cal-lines">{ticks.map((t) => <i key={t.date} style={{ left: at(t.date) }} />)}{now >= start && now <= finish && <i className="today" style={{ left: at(now) }} />}</div>
          {groups.map((g) => {
            const mine = lines.filter((l) => (l.group ?? '') === g);
            const bars = mine.flatMap((l) => l.bars);
            const shut = closed.has(g);
            return (
              <div key={g}>
                {g && <button type="button" className="cal-group" aria-expanded={!shut} onClick={() => setClosed((s) => { const n = new Set(s); if (!n.delete(g)) n.add(g); return n; })}>
                  <span aria-hidden="true">{shut ? '▸' : '▾'}</span>{g}<small>{mine.length} iş{bars.length > 0 && `, ${day(bars.map((b) => b.start).sort()[0])} – ${day(bars.map((b) => b.finish).sort().at(-1)!)}`}</small>
                </button>}
                {!shut && mine.map(row)}
              </div>
            );
          })}
        </div>
      </div>
      {tip && <div className="cal-tip" style={{ left: Math.min(tip.x + 14, window.innerWidth - 310), top: tip.y + 16 }}><b>{tip.bar.text}</b><br />{tip.bar.tip}<br />{day(tip.bar.start)} – {day(tip.bar.finish)}</div>}
    </section>
  );
}
