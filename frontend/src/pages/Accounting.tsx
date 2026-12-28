import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { toast } from '../toast';
import { money, today } from '../format';
import { Card, ConfirmButton, Facts, Loaded, Page, Row } from '../ui';

interface Preview { sales: number; salesTotal: number; purchases: number; purchasesTotal: number; payments: number; missing: { kind: string; id: number | null; name: string }[] }
const LINK: Record<string, (id: number | null) => string> = { CUSTOMER: (id) => `/musteriler/${id}?s=duzenle`, SUPPLIER: (id) => `/tedarikciler/${id}?s=duzenle`, PRODUCT: (id) => `/stok/${id}?s=duzenle`, SERVICE: () => '/ayarlar/satis?s=duzenle' };
const KIND: Record<string, string> = { CUSTOMER: 'Müşteri', SUPPLIER: 'Tedarikçi', PRODUCT: 'Ürün', SERVICE: 'Ayar' };

interface MikroState { connected: boolean; items: { id: number; no: string; date: string; title: string; total: number; status: 'SENDING' | 'SENT' | 'FAILED' | null; message: string | null }[] }
function Mikro({ from, to }: { from: string; to: string }) {
  const q = useGet<MikroState>(`/accounting/mikro?from=${from}&to=${to}`);
  const send = useSend<{ sent: number; failed: number; message: string | null }>();
  if (!q.data) return null;
  const { connected, items } = q.data;
  const left = items.filter((i) => !i.status || i.status === 'FAILED');
  return (
    <Card title="Mikro'ya gönder" sub="Müşteri kartı ve satış faturaları doğrudan Mikro'ya yazılır" action={connected && <span className="badge green">Bağlı</span>}>
      {!connected ? <p className="muted">Bağlı değil. Mikro API'sinin adresi ve anahtarı kurulum sırasında girilir. O zamana kadar Excel dosyalarını kullanın.</p> : <>
        <p>{items.filter((i) => i.status === 'SENT').length} fatura gönderildi, {left.length} bekliyor. Alış ve tahsilatlar Excel ile aktarılır.</p>
        {items.filter((i) => i.status === 'FAILED' || i.status === 'SENDING').map((i) => <Row key={i.id} title={<Link to={`/faturalar/${i.id}`}>{i.no}, {i.title}</Link>} sub={i.status === 'SENDING' ? 'Yanıt gelmedi. Mikro\'da olup olmadığına bakın.' : i.message} right={i.status === 'SENDING' && <span className="inline"><button className="btn small" onClick={() => send.mutate({ path: `/accounting/mikro/${i.id}/resolve/true` })}>Mikro'da var</button><button className="btn small" onClick={() => send.mutate({ path: `/accounting/mikro/${i.id}/resolve/false` })}>Yok</button></span>} />)}
        {left.length > 0 && <div className="actions"><ConfirmButton className="btn primary" label={`${left.length} faturayı gönder`} confirm="Gönder" disabled={send.isPending} question={`${left.length} satış faturası Mikro'ya yazılacak. İlk kez deniyorsanız Mikro'nun deneme firmasında yapın.`}
          onConfirm={() => send.mutate({ path: `/accounting/mikro/send?from=${from}&to=${to}` }, { onSuccess: (r) => toast(r.message ?? `${r.sent} fatura gönderildi${r.failed ? `, ${r.failed} fatura kabul edilmedi` : ''}`, !!r.message || r.failed > 0) })} /></div>}
      </>}
    </Card>
  );
}

export function Accounting() {
  const [from, setFrom] = useState(`${today().slice(0, 7)}-01`);
  const [to, setTo] = useState(today());
  const ok = !!from && !!to && from <= to;
  const q = useGet<Preview>(`/accounting/preview?from=${from}&to=${to}`, ok);
  return (
    <Page title="Muhasebe" sub="Faturaları, alışları ve tahsilatları muhasebe programınıza veya mali müşavirinize verin" narrow>
      <div className="card form"><div className="cell half field"><label htmlFor="f">İlk gün</label><input id="f" type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></div><div className="cell half field"><label htmlFor="t">Son gün</label><input id="t" type="date" value={to} onChange={(e) => setTo(e.target.value)} /></div></div>
      {ok ? <Loaded q={q}>{(d) => <>
        <Card title="Bu aralıkta"><Facts items={[['Satış faturası', `${d.sales} adet, ${money(d.salesTotal)}`], ['Alış faturası', `${d.purchases} adet, ${money(d.purchasesTotal)}`], ['Tahsilat ve ödeme', `${d.payments} adet`]]} /></Card>
        <Card title="Mali müşavir paketi" sub="Ay sonunda müşavirinize tek dosya">
          <p>Satış ve alış faturaları (kalemleriyle), KDV özeti, kasa ve banka hareketleri ile bakiyeleri, banka ekstresi satırları, tahsilat ve ödemeler, müşteri ve tedarikçi cari bakiyeleri, çek ve senetler. Hepsi Excel ile açılır; müşaviriniz kendi programına (Zirve, Luca ve benzeri) buradan işler.</p>
          <div className="actions"><a className="btn primary" href={`/api/accounting/export?format=musavir&from=${from}&to=${to}`} download>Paketi indir</a></div>
          <p className="muted">Müşavirinizin kayıtları kendisi görmesini isterseniz ona "Mali müşavir" rolünde bir kullanıcı açın: her şeyi görür, bu paketi kendisi indirir, hiçbir kaydı değiştiremez. <Link to="/ayarlar/rol"><u>Roller ve yetkiler</u></Link></p>
        </Card>
        <Card title="Excel dosyaları" sub="Her program için"><p>Satış, alış ve tahsilatlar üç ayrı dosya olarak iner.</p><div className="actions"><a className="btn" href={`/api/accounting/export?format=excel&from=${from}&to=${to}`} download>İndir</a></div></Card>
        <Card title="Logo dosyası" sub="Logo'nun XML ile veri alma özelliği için">
          <p>Dosyayı Logo'ya ilk kez alırken deneme firmasında kontrol edin; alan adları sürüme göre değişebilir.</p>
          {d.missing.length ? <><p className="form-error">{d.missing.length} kaydın muhasebe kodu eksik:</p>{d.missing.slice(0, 15).map((m) => <Row key={m.kind + m.id} to={LINK[m.kind](m.id)} title={m.name} sub={KIND[m.kind]} right="Kod gir ›" />)}</> : <div className="actions"><a className="btn" href={`/api/accounting/export?format=logo&from=${from}&to=${to}`} download>İndir</a></div>}
        </Card>
        <Mikro from={from} to={to} />
        <p className="muted">Paraşüt, Netsis, Zirve, Luca ve diğer programlara Excel dosyalarıyla alınır. <Link to="/ayarlar/satis"><u>Aktarım ayarları</u></Link></p>
      </>}</Loaded> : <p className="form-error">Son gün, ilk günden önce olamaz.</p>}
    </Page>
  );
}
