import { type ReactElement, useState } from 'react';
import { type Me, can, canWrite, useGet, useSend } from '../api';
import { day, dayOf, moment, money, num } from '../format';
import { Card, ConfirmButton, Facts, Loaded, Page, Row, Table } from '../ui';

interface Home { company: string | null; phone: string | null; email: string | null; customer: string; balance: number; overdue: number; invoices: boolean; quotes: boolean; tickets: boolean; help: boolean }
interface Invoice { id: number; no: string; date: string; due: string | null; payable: number; open: number }
interface Quote { id: number; no: string; date: string; validUntil: string | null; net: number; vat: number; total: number; note: string | null; status: string; answer: 'ACCEPTED' | 'REJECTED' | null; answeredAt: string | null;
  lines: { description: string; qty: number; unit: string; unitPrice: number; net: number }[] }
interface Ticket { no: string; opened: string; completed: string | null; state: string; open: boolean; device: string | null; complaint: string | null; resolution: string | null }
interface Statement { opening: number; closing: number; rows: { date: string; label: string; reference: string | null; debit: number; credit: number; balance: number }[]; open: { kind: string; no: string; date: string | null; due: string | null; open: number }[] }
interface HelpRow { no: string; subject: string; status: string; createdAt: string; token: string }
type Tab = 'ozet' | 'fatura' | 'teklif' | 'servis' | 'hesap' | 'destek';

/** Oturum istemeyen müşteri sayfası: adres /portal/<anahtar> ise çizilir. */
export function publicPortalPage(): ReactElement | null {
  const path = window.location.pathname;
  return path.startsWith('/portal/') ? <Portal token={path.slice('/portal/'.length).replace(/\/$/, '')} /> : null;
}

/** Müşterinin kendi sayfası: özet, faturalar, teklifler, servis kayıtları, hesap hareketleri, destek. Hangi bölümün görüneceğini firmanın açık uygulamaları belirler. */
function Portal({ token }: { token: string }) {
  const base = `/public/portal/${token}`;
  const home = useGet<Home>(base);
  const [tab, setTab] = useState<Tab>('ozet');
  if (home.isPending) return null;
  if (!home.data) return <main className="login"><form className="wide" onSubmit={(e) => e.preventDefault()}><p className="brand" style={{ margin: 0 }}>Sayfa bulunamadı</p><p className="muted">Bu bağlantı kapatılmış ya da yenilenmiş olabilir. Lütfen firmanızdan güncel bağlantıyı isteyin.</p></form></main>;
  const h = home.data;
  const tabs: [Tab, string, boolean][] = [['ozet', 'Özet', true], ['fatura', 'Faturalar', h.invoices], ['teklif', 'Teklifler', h.quotes], ['servis', 'Servis', h.tickets], ['hesap', 'Hesap hareketleri', true], ['destek', 'Destek', h.help]];
  return (
    <main className="portal">
      <header className="portal-head"><div><b>{h.company || 'Müşteri sayfası'}</b><span>{h.customer}</span></div>{(h.phone || h.email) && <small>{[h.phone, h.email].filter(Boolean).join(' · ')}</small>}</header>
      <nav className="portal-tabs" aria-label="Bölümler">{tabs.filter((t) => t[2]).map(([k, l]) => <button key={k} type="button" aria-pressed={tab === k} onClick={() => setTab(k)}>{l}</button>)}</nav>
      <div className="portal-body">
        {tab === 'ozet' && <Summary h={h} base={base} go={setTab} />}
        {tab === 'fatura' && <Invoices base={base} />}
        {tab === 'teklif' && <Quotes base={base} />}
        {tab === 'servis' && <Tickets base={base} />}
        {tab === 'hesap' && <Account base={base} />}
        {tab === 'destek' && <Help base={base} />}
      </div>
    </main>
  );
}

function Summary({ h, base, go }: { h: Home; base: string; go: (t: Tab) => void }) {
  const quotes = useGet<Quote[]>(`${base}/quotes`, h.quotes).data ?? [];
  const tickets = useGet<Ticket[]>(`${base}/tickets`, h.tickets).data ?? [];
  const waiting = quotes.filter((q) => q.status === 'QUOTE' && !q.answer);
  const open = tickets.filter((t) => t.open);
  return <>
    <div className="stats"><div className="stat"><small>Toplam borcunuz</small><b>{money(Math.max(0, h.balance))}</b>{h.balance < 0 && <span>{money(-h.balance)} alacaklısınız</span>}</div>
      <div className="stat"><small>Vadesi geçen</small><b className={h.overdue > 0 ? 'neg' : undefined}>{money(h.overdue)}</b></div></div>
    {waiting.length > 0 && <Card title="Cevabınızı bekleyen teklifler">{waiting.map((q) => <Row key={q.id} onClick={() => go('teklif')} title={q.no} sub={day(q.date)} right={<>{money(q.total)} ›</>} />)}</Card>}
    {open.length > 0 && <Card title="Süren servis kayıtlarınız">{open.map((t) => <Row key={t.no} onClick={() => go('servis')} title={[t.no, t.device].filter(Boolean).join(', ')} sub={t.complaint ?? undefined} right={<span className="badge blue">{t.state}</span>} />)}</Card>}
    {!waiting.length && !open.length && <p className="muted">Bekleyen bir işiniz görünmüyor. Faturalarınıza ve hesap hareketlerinize yukarıdaki bölümlerden bakabilirsiniz.</p>}
  </>;
}

function Invoices({ base }: { base: string }) {
  const q = useGet<Invoice[]>(`${base}/invoices`);
  return <Card title="Faturalar">
    {(q.data ?? []).map((i) => <div className="prow" key={i.id}><span className="row-main"><b>{i.no}</b><small>{day(i.date)}{i.due ? `, son ödeme ${day(i.due)}` : ''}</small></span>
      <span className={`badge ${i.open <= 0 ? 'green' : 'amber'}`}>{i.open <= 0 ? 'Ödendi' : `Kalan ${money(i.open)}`}</span><b className="prow-amount">{money(i.payable)}</b><a className="btn small" href={`/api${base}/invoices/${i.id}/pdf`}>PDF</a></div>)}
    {q.data && !q.data.length && <p className="muted">Kesilmiş faturanız yok.</p>}
  </Card>;
}

function Quotes({ base }: { base: string }) {
  const q = useGet<Quote[]>(`${base}/quotes`);
  const send = useSend('Cevabınız iletildi');
  const [note, setNote] = useState<Record<number, string>>({});
  const reply = (id: number, accept: boolean) => send.mutate({ path: `${base}/quotes/${id}`, body: { accept, note: note[id] || null } });
  return <>
    {(q.data ?? []).map((x) => (
      <Card key={x.id} title={x.no} sub={`${day(x.date)}${x.validUntil ? `, ${day(x.validUntil)} tarihine kadar geçerli` : ''}`}
        action={x.answer ? <span className={`badge ${x.answer === 'ACCEPTED' ? 'green' : 'gray'}`}>{x.answer === 'ACCEPTED' ? 'Onayladınız' : 'Reddettiniz'}</span> : x.status === 'QUOTE' ? <span className="badge amber">Cevabınız bekleniyor</span> : undefined}>
        <div className="pivot-wrap"><table className="pivot"><thead><tr><th>Ne</th><th className="num">Miktar</th><th className="num">Birim fiyat</th><th className="num">Tutar</th></tr></thead>
          <tbody>{x.lines.map((l, i) => <tr key={i}><td>{l.description}</td><td className="num">{num(l.qty)} {l.unit}</td><td className="num">{money(l.unitPrice)}</td><td className="num">{money(l.net)}</td></tr>)}</tbody></table></div>
        <Facts items={[['Ara toplam', money(x.net)], ['KDV', money(x.vat)], ['Toplam', <b key="t">{money(x.total)}</b>], ['Not', x.note]]} />
        {x.status === 'QUOTE' && <div className="pad stack">
          <div className="field"><label htmlFor={`tn${x.id}`}>Eklemek istediğiniz not</label><input id={`tn${x.id}`} value={note[x.id] ?? ''} maxLength={500} onChange={(e) => setNote({ ...note, [x.id]: e.target.value })} /></div>
          <div className="actions"><ConfirmButton className="btn" label="Reddet" confirm="Reddet" disabled={send.isPending} question={`${x.no} numaralı teklifi reddettiğiniz firmaya bildirilecek.`} onConfirm={() => reply(x.id, false)} />
            <ConfirmButton className="btn primary" label={x.answer === 'ACCEPTED' ? 'Yeniden onayla' : 'Teklifi onayla'} confirm="Onayla" disabled={send.isPending} question={`${money(x.total)} tutarındaki ${x.no} numaralı teklifi onayladığınız firmaya bildirilecek.`} onConfirm={() => reply(x.id, true)} /></div>
        </div>}
        {x.status !== 'QUOTE' && x.answer === 'ACCEPTED' && <p className="muted">Teklif işleme alındı.</p>}
      </Card>))}
    {q.data && !q.data.length && <p className="muted">Bekleyen teklifiniz yok.</p>}
  </>;
}

function Tickets({ base }: { base: string }) {
  const q = useGet<Ticket[]>(`${base}/tickets`);
  return <Card title="Servis kayıtları">
    {(q.data ?? []).map((t) => <Row key={t.no} faded={!t.open} title={[t.no, t.device].filter(Boolean).join(', ')} sub={[day(t.opened), t.complaint, t.resolution && `Yapılan: ${t.resolution}`].filter(Boolean).join(' · ')}
      right={<span className={`badge ${t.open ? 'blue' : 'green'}`}>{t.state || (t.open ? 'Sürüyor' : 'Tamamlandı')}</span>} />)}
    {q.data && !q.data.length && <p className="muted">Servis kaydınız yok.</p>}
  </Card>;
}

function Account({ base }: { base: string }) {
  const q = useGet<Statement>(`${base}/statement`);
  const s = q.data;
  if (!s) return null;
  return <>
    {s.open.length > 0 && <Card title="Ödenmemiş belgeler">{s.open.map((o) => <Row key={o.kind + o.no} title={o.no} sub={[o.date && day(o.date), o.due && `son ödeme ${day(o.due)}`].filter(Boolean).join(', ')} right={<b>{money(o.open)}</b>} />)}</Card>}
    <Card title="Hesap hareketleri" sub="Son on iki ay">
      <div className="pivot-wrap"><table className="pivot"><thead><tr><th>Tarih</th><th>İşlem</th><th className="num">Borç</th><th className="num">Ödeme</th><th className="num">Bakiye</th></tr></thead>
        <tbody><tr><td /><td>Devreden</td><td /><td /><td className="num">{money(s.opening)}</td></tr>
          {s.rows.map((r, i) => <tr key={i}><td>{day(r.date)}</td><td>{[r.label, r.reference].filter(Boolean).join(', ')}</td><td className="num">{r.debit ? money(r.debit) : ''}</td><td className="num">{r.credit ? money(r.credit) : ''}</td><td className="num">{money(r.balance)}</td></tr>)}</tbody>
        <tfoot><tr><td>Bugün</td><td /><td /><td /><td className="num">{money(s.closing)}</td></tr></tfoot></table></div>
    </Card>
  </>;
}

function Help({ base }: { base: string }) {
  const q = useGet<HelpRow[]>(`${base}/help`);
  const send = useSend('Talebiniz alındı');
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const STATUS: Record<string, [string, string]> = { OPEN: ['İnceleniyor', 'blue'], WAITING: ['Cevabınız bekleniyor', 'amber'], SOLVED: ['Çözüldü', 'green'] };
  return <>
    <Card title="Yeni destek talebi">
      <div className="pad stack">
        <div className="field"><label htmlFor="pd-konu">Konu</label><input id="pd-konu" value={subject} maxLength={200} onChange={(e) => setSubject(e.target.value)} /></div>
        <div className="field"><label htmlFor="pd-yazi">Sorunuz ya da isteğiniz</label><textarea id="pd-yazi" rows={4} value={body} maxLength={8000} onChange={(e) => setBody(e.target.value)} /></div>
        <div className="actions"><button type="button" className="btn primary" disabled={!subject.trim() || !body.trim() || send.isPending} onClick={() => send.mutate({ path: `${base}/help`, body: { subject, body } }, { onSuccess: () => { setSubject(''); setBody(''); } })}>Gönder</button></div>
      </div>
    </Card>
    {(q.data?.length ?? 0) > 0 && <Card title="Talepleriniz" sub="Yazışmayı görmek ve cevap yazmak için talebi açın">
      {q.data!.map((r) => <a key={r.no} className="row" href={`/destek-takip/${r.token}`}><span className="row-main"><b>{r.no} {r.subject}</b><small>{dayOf(r.createdAt)}</small></span><span className={`badge ${(STATUS[r.status] ?? STATUS.OPEN)[1]}`}>{(STATUS[r.status] ?? STATUS.OPEN)[0]}</span></a>)}
    </Card>}
  </>;
}

interface Given { customerId: number; customer: string; email: string | null; active: boolean; createdAt: string; lastSeen: string | null; createdBy: string | null }

/** Müşteri portalı uygulamasının sayfası: bağlantı verilmiş müşteriler ve en son ne zaman açtıkları. Bağlantı müşterinin kendi sayfasından verilir. */
export function PortalLinks() {
  const q = useGet<Given[]>('/portal/links');
  return (
    <Page title="Müşteri portalı" totals={[['Bağlantı', num((q.data ?? []).filter((g) => g.active).length)], ['Açan', num((q.data ?? []).filter((g) => g.active && g.lastSeen).length)]]}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(g) => g.customerId} to={(g) => `/musteriler/${g.customerId}`} faded={(g) => !g.active} csv="portal-baglantilari"
        empty="Henüz hiçbir müşteriye bağlantı verilmedi. Müşterinin sayfasındaki 'Müşteri portalı' kutusundan bağlantı verin."
        columns={[{ head: 'Müşteri', cell: (g) => g.customer, text: (g) => g.customer, sort: (g) => g.customer }, { head: 'E-posta', cell: (g) => g.email ?? '', text: (g) => g.email ?? '' },
          { head: 'Verildi', cell: (g) => dayOf(g.createdAt), text: (g) => g.createdAt, sort: (g) => g.createdAt }, { head: 'Veren', cell: (g) => g.createdBy ?? '', text: (g) => g.createdBy ?? '' },
          { head: 'Son açılış', cell: (g) => (g.lastSeen ? moment(g.lastSeen) : 'Açmadı'), text: (g) => g.lastSeen ?? '', sort: (g) => g.lastSeen ?? '' },
          { head: 'Durum', cell: (g) => <span className={`badge ${g.active ? 'green' : 'gray'}`}>{g.active ? 'Açık' : 'Kapatıldı'}</span>, text: (g) => (g.active ? 'Açık' : 'Kapatıldı') }]}
        phone={(g) => ({ title: g.customer, sub: g.lastSeen ? `Son açılış ${moment(g.lastSeen)}` : 'Henüz açmadı', right: <span className={`badge ${g.active ? 'green' : 'gray'}`}>{g.active ? 'Açık' : 'Kapatıldı'}</span> })} />}</Loaded>
      <p className="muted">Müşteri bağlantıdan faturalarını (PDF'iyle), tekliflerini, servis kayıtlarını ve hesap hareketlerini görür; teklifi onaylar, destek talebi bırakır. Şifre gerekmez; bağlantı müşteriye özeldir ve istediğiniz an kapatılır.</p>
    </Page>
  );
}

interface Link { active: boolean; url: string | null; createdAt: string | null; lastSeen: string | null; email: string | null; mailReady: boolean }

/** Müşteri sayfasındaki portal kutusu: bağlantıyı açar, kopyalar, e-postayla gönderir, yeniler, kapatır. Yalnızca "Müşteri portalı" uygulaması açıkken ve yetkisi olana görünür. */
export function PortalCard({ customerId, me }: { customerId: number; me: Me }) {
  const on = me.modules.includes('portal') && can(me, 'portal');
  const q = useGet<Link>(`/portal/customer/${customerId}`, on);
  const send = useSend('Kaydedildi');
  const [copied, setCopied] = useState(false);
  if (!on || !q.data) return null;
  const l = q.data;
  const write = canWrite(me, 'portal');
  const path = `/portal/customer/${customerId}`;
  return (
    <Card title="Müşteri portalı" sub="Müşteri bu bağlantıdan faturalarını, tekliflerini ve hesabını görür; şifre gerekmez">
      {l.active && l.url ? <>
        <div className="field pad"><label htmlFor="portal-url">Bağlantı</label><input id="portal-url" readOnly value={l.url} onFocus={(e) => e.target.select()} /></div>
        <Facts items={[['Verildi', l.createdAt && dayOf(l.createdAt)], ['Son açılış', l.lastSeen ? moment(l.lastSeen) : 'Henüz açılmadı']]} />
        <div className="actions">
          <button className="btn" data-view onClick={() => { void navigator.clipboard?.writeText(l.url!); setCopied(true); }}>{copied ? 'Kopyalandı' : 'Kopyala'}</button>
          {write && l.email && l.mailReady && <ConfirmButton className="btn" label="E-postayla gönder" confirm="Gönder" disabled={send.isPending} question={`Bağlantı ${l.email} adresine gönderilecek.`} onConfirm={() => send.mutate({ path: `${path}/mail`, body: { to: l.email } })} />}
          {write && <ConfirmButton className="btn" label="Yenile" confirm="Yenile" disabled={send.isPending} question="Yeni bir bağlantı üretilecek; müşteriye daha önce verdiğiniz bağlantı çalışmaz olacak." onConfirm={() => send.mutate({ path })} />}
          {write && <ConfirmButton className="btn danger" label="Kapat" confirm="Kapat" disabled={send.isPending} question="Müşteri bu bağlantıyla artık hiçbir şey göremeyecek." onConfirm={() => send.mutate({ path, method: 'DELETE' })} />}
        </div></>
        : write ? <div className="actions"><button className="btn" disabled={send.isPending} onClick={() => send.mutate({ path })}>Portal bağlantısı ver</button></div> : <p className="muted">Bu müşteriye bağlantı verilmedi.</p>}
    </Card>
  );
}

/** Satış sayfası: müşterinin portaldan teklife verdiği cevap. Cevap yoksa hiçbir şey çizmez. */
export function PortalAnswer({ saleId, me }: { saleId: number; me?: Me }) {
  const on = !!me?.modules.includes('portal');
  const a = useGet<{ answer: string | null; at: string | null; note: string | null }>(`/portal/sale/${saleId}`, on && can(me!, 'portal')).data;
  if (!a?.answer) return null;
  return <p className="who-note">Müşteri bu teklifi portaldan {a.answer === 'ACCEPTED' ? 'onayladı' : 'reddetti'}{a.at ? ` (${moment(a.at)})` : ''}{a.note ? `: ${a.note}` : ''}</p>;
}
