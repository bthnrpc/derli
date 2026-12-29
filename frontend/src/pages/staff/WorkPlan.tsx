import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useGet, useSend } from '../../api';
import { day, today } from '../../format';
import { PickButton } from '../../select';
import { Card, Loaded, Page } from '../../ui';

interface Place { id: number; name: string }
interface Cell { day: string; placeId: number | null; own: boolean; off: boolean; leave: string | null; note: string | null }
interface PersonRow { personId: number; name: string; title: string | null; department: string | null; me: boolean; days: Cell[]; week: (number | null)[] }
interface Plan { from: string; days: string[]; places: Place[]; people: PersonRow[]; myPerson: number | null; manager: boolean }
interface Today { day: string; groups: { placeId: number; place: string; people: string[] }[]; onLeave: string[]; unknown: string[] }

const DAY_NAMES = ['Pzt', 'Sal', 'Çar', 'Per', 'Cum', 'Cmt', 'Paz'];
const shift = (iso: string, n: number) => { const d = new Date(iso + 'T12:00'); d.setDate(d.getDate() + n); return d.toISOString().slice(0, 10); };
const short = (iso: string) => `${Number(iso.slice(8, 10))}.${iso.slice(5, 7)}`;
/** Yerin rengi listedeki sırasından gelir; firma yer ekleyince yeni renk alır. */
const tone = (places: Place[], id: number | null) => (id == null ? '' : `wp-${places.findIndex((p) => p.id === id) % 5}`);

/**
 * Çalışma planı: haftanın her günü kim nerede. Herkes herkesi görür; çalışan kendi gününe dokunup yerini seçer, yönetici herkesinkini değiştirir.
 * "Her hafta böyle" o haftayı çalışanın düzeni yapar: sonraki haftalar kendiliğinden dolar, yalnızca değişen gün yazılır.
 */
export function WorkPlan() {
  const [from, setFrom] = useState(today());
  const q = useGet<Plan>(`/staff/places?from=${from}`);
  const send = useSend();
  const put = (personId: number, days: string[], placeId: number | null) => send.mutate({ path: '/staff/places', method: 'PUT', body: { personId, days, placeId } });
  return (
    <Page title="Çalışma planı" action={<>
      <button data-view className="btn small" onClick={() => setFrom(shift(from, -7))}>Önceki hafta</button>
      <button data-view className="btn small" onClick={() => setFrom(today())}>Bu hafta</button>
      <button data-view className="btn small" onClick={() => setFrom(shift(from, 7))}>Sonraki hafta</button></>}>
      <Loaded q={q}>{(p) => {
        const mine = p.people.find((r) => r.me);
        const options = [...p.places.map((x) => ({ id: x.id, label: x.name })), { id: 0, label: 'Belirtilmedi' }];
        const name = (id: number | null) => p.places.find((x) => x.id === id)?.name ?? '';
        const workDays = mine?.days.filter((c) => !c.off && !c.leave).map((c) => c.day) ?? [];
        return <div className="stack">
          {mine && <Card title="Benim haftam" sub={`${day(p.days[0])} - ${day(p.days[6])}. Güne dokunup yerinizi seçin.`}>
            <div className="wp-mine">
              {mine.days.map((c, i) => (
                <PickButton key={c.day} title={`${DAY_NAMES[i]} ${short(c.day)}`} className={`wp-day ${tone(p.places, c.placeId)}${c.day === today() ? ' now' : ''}`} disabled={send.isPending} value={[c.placeId ?? 0]} options={options}
                  onPick={(v) => put(mine.personId, [c.day], Number(v) || null)}>
                  <small>{DAY_NAMES[i]} {short(c.day)}</small><b>{c.placeId ? name(c.placeId) : c.leave ? c.leave : c.off ? 'Tatil' : 'Seçin'}</b>
                </PickButton>))}
            </div>
            <div className="actions">
              {p.places.map((x) => <button key={x.id} className="btn small" disabled={send.isPending || !workDays.length} onClick={() => put(mine.personId, workDays, x.id)}>Bütün hafta {x.name.toLocaleLowerCase('tr')}</button>)}
              <button className="btn small quiet" disabled={send.isPending} title="Bu haftanın düzeni sonraki haftalara da uygulanır"
                onClick={() => send.mutate({ path: '/staff/places/default', method: 'PUT', body: { personId: mine.personId, week: mine.days.map((c, i) => c.placeId ?? (c.off || c.leave ? mine.week[i] : null)) } })}>Her hafta böyle olsun</button>
            </div>
          </Card>}
          {!mine && !p.manager && <div className="card hint">Hesabınız bir çalışan kaydına bağlı değil; planı görebilir ama kendi gününüzü yazamazsınız.</div>}
          <Card title="Herkes" sub={p.manager ? 'Bir hücreye dokunup o kişinin yerini değiştirebilirsiniz' : undefined}>
            <div className="wp-wrap"><table className="wp">
              <thead><tr><th>Çalışan</th>{p.days.map((d, i) => <th key={d} className={d === today() ? 'now' : undefined}>{DAY_NAMES[i]}<small>{short(d)}</small></th>)}</tr></thead>
              <tbody>
                {p.people.map((r, n) => (
                  <tr key={r.personId} className={r.department !== p.people[n - 1]?.department ? 'first' : undefined}>
                    <th>{r.name}<small>{[r.department, r.title].filter(Boolean).join(', ')}</small></th>
                    {r.days.map((c) => {
                      const text = c.placeId ? name(c.placeId) : c.leave ?? (c.off ? '' : '?');
                      const cls = `wp-cell ${tone(p.places, c.placeId)}${c.leave && !c.placeId ? ' leave' : ''}${c.off && !c.placeId ? ' off' : ''}`;
                      return <td key={c.day} className={c.day === today() ? 'now' : undefined}>
                        {p.manager || r.me ? <PickButton title={`${r.name}, ${short(c.day)}`} className={cls} disabled={send.isPending} value={[c.placeId ?? 0]} options={options} onPick={(v) => put(r.personId, [c.day], Number(v) || null)}>{text}</PickButton>
                          : <span className={cls}>{text}</span>}
                      </td>;
                    })}
                  </tr>))}
              </tbody>
              <tfoot>{p.places.map((x) => <tr key={x.id}><th><span className={`wp-dot ${tone(p.places, x.id)}`} />{x.name}</th>{p.days.map((d, i) => <td key={d}>{p.people.filter((r) => r.days[i].placeId === x.id).length || ''}</td>)}</tr>)}</tfoot>
            </table></div>
            {!p.people.length && <p className="muted">Çalışan kaydı yok.</p>}
          </Card>
        </div>;
      }}</Loaded>
    </Page>
  );
}

/** Bugün kim nerede: ana ekrandaki kutu ve Mesaim sayfası. */
export function PlacesToday({ link }: { link?: boolean }) {
  const q = useGet<Today>('/staff/places/today');
  const d = q.data;
  if (!d) return null;
  const any = d.groups.some((g) => g.people.length) || d.onLeave.length > 0;
  return <>
    {d.groups.map((g, i) => g.people.length > 0 && <p key={g.placeId} className="wp-line"><span className={`wp-dot wp-${i % 5}`} /><b>{g.place} ({g.people.length})</b> {g.people.join(', ')}</p>)}
    {d.onLeave.length > 0 && <p className="wp-line"><span className="wp-dot" /><b>İzinli ({d.onLeave.length})</b> {d.onLeave.join(', ')}</p>}
    {d.unknown.length > 0 && <p className="wp-line muted"><span className="wp-dot" /><b>Yazmayanlar ({d.unknown.length})</b> {d.unknown.join(', ')}</p>}
    {!any && !d.unknown.length && <p className="muted">Bugün için plan yok.</p>}
    {link && <div className="actions"><Link className="btn small" to="/calisma-plani">Haftayı gör, yerimi yaz</Link></div>}
  </>;
}
