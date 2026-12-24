import { useState } from 'react';
import { type DeviceOption, isOffice, type Me, type Option, type ProductOption, type TicketRow, useDebounced, useGet, usePage, may } from '../api';
import { fold } from '../format';
import type { PersonDto } from './plan/types';
import type { Summary, Task } from './work/types';
import { modulesFor } from '../modules';
import { Card, Page, Row } from '../ui';

/** Tek kutudan her yerde arama; üst çubuktan açılan panelde durur, böylece bulunulan sayfa ve menü kaybolmaz. */
export function SearchBody({ me }: { me: Me }) {
  const [q, setQ] = useState('');
  const office = isOffice(me);
  const has = (m: string) => me.modules.includes(m);
  const customers = useGet<Option[]>('/lookup/customers', me.access.musteri !== 'NONE');
  const devices = useGet<DeviceOption[]>('/lookup/devices', has('servis') && may(me, 'servis.hepsi'));
  const products = useGet<ProductOption[]>('/lookup/products', has('stok'));
  // Servis kayıtları sunucuda aranır; bütün kayıtlar indirilmez
  const tickets = usePage<TicketRow>('/tickets/page', { q: useDebounced(q) }, { size: 8, enabled: has('servis') && q.trim().length > 1 });
  const people = useGet<PersonDto[]>('/people', office && may(me, 'ik.hepsi'));
  const projects = useGet<Summary[]>('/projects', has('proje'));
  const tasks = useGet<Task[]>('/tasks', has('proje'));
  const suppliers = useGet<{ id: number; title: string }[]>('/suppliers', has('satinalma'));
  const words = fold(q).split(/\s+/).filter(Boolean);
  const hit = (s: string) => words.every((w) => fold(s).includes(w));
  const groups: [string, { key: string; to: string; title: string; sub?: string }[]][] = !words.length ? [] : [
    ['Menü', modulesFor(me).flatMap((m) => m.links.map(([to, l]) => ({ key: to, to, title: l, sub: m.name }))).filter((x) => hit(`${x.title} ${x.sub}`))],
    ['Müşteriler', (customers.data ?? []).filter((c) => hit(c.label)).map((c) => ({ key: `m${c.id}`, to: `/musteriler/${c.id}`, title: c.label }))],
    ['Servis kayıtları', (q.trim().length > 1 ? tickets.rows : []).map((t) => ({ key: `t${t.id}`, to: `/servis/${t.id}`, title: `${t.no}, ${t.customerTitle}`, sub: t.complaint }))],
    ['Projeler', (projects.data ?? []).filter((p) => hit(`${p.project.key} ${p.project.name}`)).map((p) => ({ key: `p${p.project.id}`, to: `/projeler/${p.project.id}`, title: p.project.name, sub: p.project.customerTitle ?? undefined }))],
    ['İşler', (tasks.data ?? []).filter((t) => hit(`${t.code} ${t.title} ${t.labels}`)).map((t) => ({ key: `i${t.id}`, to: `/isler/${t.id}`, title: t.title, sub: `${t.code}, ${t.projectName}` }))],
    ['Çalışanlar', (people.data ?? []).filter((p) => hit(`${p.name} ${p.title ?? ''}`)).map((p) => ({ key: `k${p.id}`, to: `/calisanlar/${p.id}`, title: p.name, sub: p.title ?? undefined }))],
    ['Tedarikçiler', (suppliers.data ?? []).filter((x) => hit(x.title)).map((x) => ({ key: `a${x.id}`, to: `/tedarikciler/${x.id}`, title: x.title }))],
    ['Cihazlar', (devices.data ?? []).filter((d) => hit(d.label)).map((d) => ({ key: `c${d.id}`, to: `/cihazlar/${d.id}`, title: d.label }))],
    ['Ürünler', (products.data ?? []).filter((p) => hit(p.label)).map((p) => ({ key: `u${p.id}`, to: `/stok/${p.id}`, title: p.label }))],
  ];
  const found = groups.filter(([, r]) => r.length);
  return (
    <div className="search-body">
      <input type="search" autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Müşteri, iş, seri no, çalışan, ürün" aria-label="Ara" />
      {found.map(([title, rows]) => <Card key={title} title={title}>{rows.slice(0, 8).map((r) => <Row key={r.key} to={r.to} title={r.title} sub={r.sub} />)}</Card>)}
      {words.length > 0 && !found.length && <p className="hint">Sonuç yok.</p>}
    </div>
  );
}

export const SearchPage = ({ me }: { me: Me }) => <Page title="Ara" narrow><SearchBody me={me} /></Page>;
