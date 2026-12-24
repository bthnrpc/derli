import { createContext, type ReactNode, useContext, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { useLocation } from 'react-router-dom';

/** Sayfa başlığının yanındaki yapışık alan; Page doldurur. */
export interface Slots { tools: HTMLElement | null; right: HTMLElement | null; shown: boolean; toggle: () => void }
export const ToolSlot = createContext<Slots>({ tools: null, right: null, shown: true, toggle: () => {} });

/**
 * base: filtre yokken geçerli değer (verilmezse ilk seçenek). null ise filtre kaldırılamaz, hep bir değeri vardır.
 * extra: seçeneklerin altında, panelin içinde duran alanlar (tarih aralığı, tutar gibi); seçenek seçilince görünür.
 * tag: seçili filtrenin kutudaki etiketi; verilmezse seçeneğin adı yazar (örn. seçilen tarih aralığını göstermek için).
 */
export interface FilterGroup { label: string; value: string; onChange: (v: any) => void; options: [string, string, number?][]; base?: string | null; kind?: 'group'; extra?: ReactNode; tag?: string }
const baseOf = (g: FilterGroup) => (g.base === undefined ? g.options[0][0] : g.base);
/** Listeyi bir alana göre gruplama seçimi; panelde kendi sütununda durur. */
export const groupBy = (value: string, onChange: (v: string) => void, options: [string, string][]): FilterGroup => ({ label: 'Grupla', kind: 'group', value, onChange, options: [['', 'Gruplama yok'], ...options] });

/** Seçeneğin altında açılan alanlar (tarih, tutar); açılınca panelin içinde görünür olacak kadar kaydırılır. */
function GroupExtra({ children }: { children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => { ref.current?.scrollIntoView({ block: 'nearest' }); }, []);
  return <div className="fgroup-extra" ref={ref}>{children}</div>;
}

/** Kayıtlı filtreler bu tarayıcıda, sayfa adresine göre saklanır. */
interface Saved { name: string; q: string; values: Record<string, string> }
const readSaved = (key: string): Saved[] => { try { return JSON.parse(localStorage.getItem(key) ?? '[]'); } catch { return []; } };
const Glyph = ({ d }: { d: string }) => <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true"><path d={d} fill="none" stroke="currentColor" strokeWidth="2.200" strokeLinecap="round" strokeLinejoin="round" /></svg>;

/**
 * Arama, filtre, gruplama ve kayıtlı filtreler tek kutuda. Seçili olanlar kutunun içinde etiket olarak durur,
 * "Filtreler" üç sütunlu paneli açar. Sayfa başlığının yanına yapışır; inline ise yazıldığı yerde kalır.
 */
export function FilterBox({ q, onQ, placeholder, groups = [], inline, children }: {
  q: string; onQ: (v: string) => void; placeholder: string; groups?: (FilterGroup | false | null | undefined)[]; inline?: boolean; children?: ReactNode;
}) {
  const slots = useContext(ToolSlot);
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [, redraw] = useState(0);
  const box = useRef<HTMLDivElement>(null);
  const key = `derli-filtre:${useLocation().pathname}`;
  const saved = readSaved(key);
  const store = (next: Saved[]) => { try { localStorage.setItem(key, JSON.stringify(next)); } catch { /* yer yoksa kaydedilmez */ } redraw((n) => n + 1); };
  const list = groups.filter(Boolean) as FilterGroup[];
  const filters = list.filter((g) => g.kind !== 'group');
  const grouping = list.filter((g) => g.kind === 'group');
  const active = list.filter((g) => g.value !== baseOf(g));
  const removable = active.filter((g) => baseOf(g) != null);

  useEffect(() => {
    if (!open) return;
    const down = (e: PointerEvent) => { if (!box.current?.contains(e.target as Node)) setOpen(false); };
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false); };
    document.addEventListener('pointerdown', down);
    document.addEventListener('keydown', esc);
    return () => { document.removeEventListener('pointerdown', down); document.removeEventListener('keydown', esc); };
  }, [open]);

  const apply = (s: Saved) => {
    onQ(s.q);
    list.forEach((g) => { const v = s.values[g.label]; g.onChange(v !== undefined && g.options.some(([o]) => o === v) ? v : (baseOf(g) ?? g.value)); });
    setOpen(false);
  };
  const save = () => {
    const n = name.trim();
    if (!n) return;
    store([...saved.filter((s) => s.name !== n), { name: n, q, values: Object.fromEntries(list.map((g) => [g.label, g.value])) }]);
    setName('');
  };
  const options = (g: FilterGroup) => g.options.map(([v, l, n]) => (
    <button type="button" key={v} aria-pressed={v === g.value} onClick={() => g.onChange(v)}><span>{l}</span>{n != null && <i>{n}</i>}</button>
  ));

  const body = (
    <div className="fbox no-print">
      <div className="fbox-main" ref={box}>
        <div className="fbox-field">
          <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /></svg>
          {active.map((g) => (
            <span key={g.label} className={baseOf(g) == null ? 'ftag fixed' : 'ftag'}>
              <small>{g.label}</small>{g.tag ?? g.options.find(([v]) => v === g.value)?.[1]}
              {baseOf(g) != null && <button type="button" aria-label={`${g.label} seçimini kaldır`} onClick={() => g.onChange(baseOf(g))}>×</button>}
            </span>
          ))}
          <input type="search" value={q} placeholder={placeholder} aria-label={placeholder} onChange={(e) => onQ(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Backspace' && !q && removable.length) { const g = removable[removable.length - 1]; g.onChange(baseOf(g)); } }} />
          {list.length > 0 && (
            <button type="button" className="fbox-btn" aria-expanded={open} aria-label="Filtre, gruplama ve kayıtlı aramalar" title="Filtre, gruplama ve kayıtlı aramalar" onClick={() => setOpen(!open)}>
              <Glyph d="M4 6h16M7 12h10M10 18h4" />{removable.length > 0 && <i>{removable.length}</i>}<svg className="fbox-caret" viewBox="0 0 20 20" width="14" height="14" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>
            </button>
          )}
        </div>
        {open && (
          <div className="fbox-panel" role="group" aria-label="Filtreler">
            <div className="fbox-cols">
              {filters.length > 0 && (
                <section>
                  <header><h3><Glyph d="M4 6h16M7 12h10M10 18h4" />Filtreler</h3>{removable.length > 0 && <button type="button" className="fbox-clear" onClick={() => removable.forEach((g) => g.onChange(baseOf(g)))}>Temizle</button>}</header>
                  {filters.map((g) => <div key={g.label} className="fgroup"><h4>{g.label}</h4>{options(g)}{g.extra && <GroupExtra>{g.extra}</GroupExtra>}</div>)}
                </section>
              )}
              {grouping.length > 0 && (
                <section>
                  <header><h3><Glyph d="M12 3l9 5-9 5-9-5zM3 13l9 5 9-5" />Grupla</h3></header>
                  {grouping.map((g) => <div key={g.label} className="fgroup">{options(g)}</div>)}
                </section>
              )}
              <section className="fbox-saved">
                <header><h3><Glyph d="M12 3.500l2.600 5.300 5.900.900-4.300 4.100 1 5.800-5.200-2.700-5.200 2.700 1-5.800L3.500 9.700l5.900-.900z" />Kayıtlı</h3></header>
                {saved.map((s) => (
                  <span key={s.name} className="fsaved"><button type="button" onClick={() => apply(s)}>{s.name}</button><button type="button" aria-label={`${s.name} kaydını sil`} onClick={() => store(saved.filter((x) => x !== s))}>×</button></span>
                ))}
                {!saved.length && <p className="muted">Şu anki filtre ve gruplamayı adıyla kaydedin, sonra tek tıkla çağırın.</p>}
                <form onSubmit={(e) => { e.preventDefault(); save(); }}>
                  <input value={name} onChange={(e) => setName(e.target.value)} placeholder="Ad verin" aria-label="Kayıtlı filtre adı" />
                  <button data-view className="btn small" disabled={!name.trim()}>Kaydet</button>
                </form>
              </section>
            </div>
            <div className="fbox-foot"><button data-view type="button" className="btn primary small" onClick={() => setOpen(false)}>Tamam</button></div>
          </div>
        )}
      </div>
      {children && <div className="fbox-extra">{children}</div>}
    </div>
  );
  if (inline) return body;
  const used = removable.length + (q ? 1 : 0);
  // Telefonda kutu gizlenip açılır; düğmesi sayfa başlığının sağında durur ve kaç filtre olduğunu gösterir
  const toggle = (
    <button type="button" className={slots.shown ? 'icon-btn fbox-toggle on' : 'icon-btn fbox-toggle'} aria-expanded={slots.shown} aria-label={used ? `Arama ve filtre, ${used} seçili` : 'Arama ve filtre'} onClick={slots.toggle}>
      <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" /></svg>{used > 0 && <i>{used}</i>}
    </button>
  );
  return <>{slots.tools && createPortal(body, slots.tools)}{slots.right && createPortal(toggle, slots.right)}</>;
}
