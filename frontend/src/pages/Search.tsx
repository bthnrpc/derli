import { useState } from 'react';
import { type DeviceOption, type Me, type Option, type ProductOption, type TicketRow, useGet } from '../api';
import { fold } from '../format';
import { modulesFor } from '../modules';
import { Card, Page, Row } from '../ui';

/** Tek kutudan her yerde arama. */
export function SearchPage({ me }: { me: Me }) {
  const [q, setQ] = useState('');
  const office = me.role !== 'TECHNICIAN';
  const has = (m: string) => me.modules.includes(m);
  const customers = useGet<Option[]>('/lookup/customers', office);
  const devices = useGet<DeviceOption[]>('/lookup/devices', office && has('servis'));
  const products = useGet<ProductOption[]>('/lookup/products', office && has('stok'));
  const tickets = useGet<TicketRow[]>('/tickets', has('servis'));
  const words = fold(q).split(/\s+/).filter(Boolean);
  const hit = (s: string) => words.every((w) => fold(s).includes(w));
  const groups: [string, { key: string; to: string; title: string; sub?: string }[]][] = !words.length ? [] : [
    ['Menü', modulesFor(me).flatMap((m) => m.links.map(([to, l]) => ({ key: to, to, title: l, sub: m.name }))).filter((x) => hit(`${x.title} ${x.sub}`))],
    ['Müşteriler', (customers.data ?? []).filter((c) => hit(c.label)).map((c) => ({ key: `m${c.id}`, to: `/musteriler/${c.id}`, title: c.label }))],
    ['Servis kayıtları', (tickets.data ?? []).filter((t) => hit(`${t.no} ${t.customerTitle} ${t.deviceLabel ?? ''} ${t.complaint}`)).map((t) => ({ key: `t${t.id}`, to: `/servis/${t.id}`, title: `${t.no}, ${t.customerTitle}`, sub: t.complaint }))],
    ['Cihazlar', (devices.data ?? []).filter((d) => hit(d.label)).map((d) => ({ key: `c${d.id}`, to: `/cihazlar/${d.id}`, title: d.label }))],
    ['Ürünler', (products.data ?? []).filter((p) => hit(p.label)).map((p) => ({ key: `u${p.id}`, to: `/stok/${p.id}`, title: p.label }))],
  ];
  const found = groups.filter(([, r]) => r.length);
  return (
    <Page title="Ara" narrow>
      <input type="search" autoFocus value={q} onChange={(e) => setQ(e.target.value)} placeholder="Müşteri, seri no, servis no, ürün" aria-label="Ara" />
      {found.map(([title, rows]) => <Card key={title} title={title}>{rows.slice(0, 8).map((r) => <Row key={r.key} to={r.to} title={r.title} sub={r.sub} />)}</Card>)}
      {words.length > 0 && !found.length && <p className="hint">Sonuç yok.</p>}
    </Page>
  );
}
