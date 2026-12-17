import { Link } from 'react-router-dom';
import { type Dashboard, type Me, type TicketRow, useGet } from '../api';
import { Chart, monthLabel, seriesColor } from '../charts';
import { day, money, num } from '../format';
import { ModuleIcon, modulesFor } from '../modules';
import { Card, Loaded, Page, Row } from '../ui';
import { isOpen, TicketItem } from './Tickets';

export function Home({ me }: { me: Me }) {
  const dash = useGet<Dashboard>('/dashboard');
  const servis = me.modules.includes('servis');
  const tickets = useGet<TicketRow[]>('/tickets', servis);
  // Teknisyende kendi işleri, ofiste önce aciller ve atanmamışlar
  const mine = (tickets.data ?? []).filter((t) => isOpen(t) && (me.role !== 'TECHNICIAN' || t.technicianId === me.id))
    .sort((a, b) => Number(b.priority === 'URGENT') - Number(a.priority === 'URGENT') || Number(!!a.technicianId) - Number(!!b.technicianId) || a.id - b.id).slice(0, 7);
  const jobs = servis && <Card title={me.role === 'TECHNICIAN' ? 'Üzerimdeki işler' : 'Sıradaki servisler'} action={<Link className="btn small quiet" to="/servis">Tümü</Link>}>
    {mine.length ? mine.map((t) => <TicketItem key={t.id} t={t} />) : <p className="muted">Bekleyen iş yok.</p>}
  </Card>;
  return (
    <Page title={`Merhaba ${me.fullName.split(' ')[0]}`} sub={new Date().toLocaleDateString('tr-TR', { weekday: 'long', day: 'numeric', month: 'long' })}>
      <div className="modules">
        {modulesFor(me).map((m) => {
          const s = dash.data && m.status(dash.data);
          return <Link key={m.key} to={m.path} className="module"><ModuleIcon m={m} size={56} /><div><b>{m.name}</b><p>{m.desc}</p></div>{s && <em className={s.alert ? 'alert' : ''}>{s.text}</em>}</Link>;
        })}
      </div>
      <Loaded q={dash}>
        {(d) => {
          const o = d.office;
          const maintenance = servis && d.maintenance.length > 0 && (
            <Card title="Bakımı gelen cihazlar">{d.maintenance.map((m) => <Row key={m.deviceId} to={`/servis/yeni?cihaz=${m.deviceId}&musteri=${m.customerId}&bakim=1`} title={m.customerTitle} sub={m.device} right={<>{day(m.dueOn)}<small>Kayıt aç</small></>} />)}</Card>
          );
          if (!o) return <div className="grid two">{jobs}{maintenance}</div>;
          const satis = me.modules.includes('satis');
          return (
            <div className="grid main">
              <div className="stack">
                {jobs}
                {satis && <Card title="Aylık satış" sub="Kesilen faturalar, KDV hariç">
                  <Chart kind="group" series={[{ key: 'a', name: 'Satış', color: seriesColor(0) }]} format={money} data={o.sales.map((s) => ({ label: monthLabel(s.month), title: monthLabel(s.month, true), values: { a: s.amount } }))} />
                </Card>}
              </div>
              <div className="stack">
                {satis && <Card title="Para">
                  <Row to="/musteriler" title="Toplam alacak" right={money(o.receivable)} />
                  <Row to="/musteriler?f=gecikmis" title="Vadesi geçen" right={<span className={o.overdue > 0 ? 'neg' : ''}>{money(o.overdue)}</span>} />
                  {servis && <Row to="/servis?f=TO_INVOICE" title="Fatura bekleyen servis" right={o.toInvoice} />}
                  {servis && <Row to="/sozlesmeler" title="Bu ay faturalanacak sözleşme" right={o.contractsToBill} />}
                </Card>}
                {maintenance}
                {satis && o.cheques.length > 0 && <Card title="Vadesi gelen çek ve senet">{o.cheques.map((c) => <Row key={c.id} to={`/cekler/${c.id}`} title={c.customerTitle} sub={`${c.serialNo}, ${day(c.dueOn)}`} right={money(c.amount)} />)}</Card>}
                {me.modules.includes('stok') && o.lowStock.length > 0 && <Card title="Azalan stok" action={<Link className="btn small quiet" to="/ayarlar/stok">Uyarı ayarı</Link>}>{o.lowStock.map((p) => <Row key={p.id} to={`/stok/${p.id}`} title={p.name} sub={`Uyarı sınırı ${num(p.minStock)}`} right={<>{num(p.stockQty)} kaldı{p.suggested > 0 && <small>{num(p.suggested)} sipariş önerisi</small>}</>} />)}</Card>}
              </div>
            </div>
          );
        }}
      </Loaded>
    </Page>
  );
}
