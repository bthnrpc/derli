import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type ProductOption, useGet, useSend } from '../api';
import { toast } from '../toast';
import { day, moment, money, num } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Picker, Row, Table, Tabs, useSub } from '../ui';

// ---- Satış sayfasından: e-İrsaliye

interface DespatchState { provider: string | null; canSend: boolean; officialNo: string | null; status: 'READY' | 'SENDING' | 'SENT' | 'ACCEPTED' | 'FAILED' | null; message: string | null; alias: string | null; plate: string | null;
  driverName: string | null; driverSurname: string | null; driverIdNo: string | null; carrierTitle: string | null; carrierTaxNo: string | null; time: string; missing: string[] }
const DESPATCH: Record<string, [string, string]> = { READY: ['Hazır, gönderilmedi', 'gray'], SENDING: ['Gönderiliyor', 'amber'], SENT: ['Gönderildi', 'blue'], ACCEPTED: ['Kabul edildi', 'green'], FAILED: ['Gönderilemedi', 'red'] };

export function EDespatchPage() {
  const { id } = useParams();
  const sale = useSearchParams()[0].get('satis');
  const back = sale ? `/satislar/${sale}` : '/satislar';
  const q = useGet<DespatchState>(`/sales/deliveries/${id}/edespatch`);
  const [sub, open] = useSub();
  const save = useSend<DespatchState>('Kaydedildi');
  const act = useSend<DespatchState>();
  const d = q.data;
  if (d && sub === 'tasiyan') {
    const fields: FieldSpec[] = [
      { name: 'who', label: 'Malı kim taşıyor?', type: 'select', required: true, options: [{ value: 'surucu', label: 'Kendi aracımız ya da bir sürücü' }, { value: 'firma', label: 'Kargo ya da nakliye firması' }] },
      { name: 'driverName', label: 'Sürücünün adı', half: true, show: (v) => v.who === 'surucu' }, { name: 'driverSurname', label: 'Soyadı', half: true, show: (v) => v.who === 'surucu' },
      { name: 'driverIdNo', label: 'TC kimlik numarası', half: true, show: (v) => v.who === 'surucu' }, { name: 'plate', label: 'Aracın plakası', half: true, show: (v) => v.who === 'surucu' },
      { name: 'carrierTitle', label: 'Firmanın unvanı', show: (v) => v.who === 'firma' }, { name: 'carrierTaxNo', label: 'Vergi numarası', half: true, show: (v) => v.who === 'firma' },
      { name: 'time', label: 'Sevk saati', type: 'time', half: true },
      { name: 'alias', label: 'Alıcının e-İrsaliye etiketi (boş bırakılabilir)', hint: 'Boş bırakırsanız entegratörünüz alıcının etiketini kendisi bulur.' },
    ];
    return <FormPage title="Taşıyan bilgisi" sub="e-İrsaliyede zorunludur" busy={save.isPending} onClose={() => open(null)} fields={fields}
      initial={{ who: d.carrierTaxNo ? 'firma' : 'surucu', driverName: d.driverName ?? '', driverSurname: d.driverSurname ?? '', driverIdNo: d.driverIdNo ?? '', plate: d.plate ?? '', carrierTitle: d.carrierTitle ?? '', carrierTaxNo: d.carrierTaxNo ?? '', time: d.time, alias: d.alias ?? '' }}
      onSubmit={(v) => save.mutate({ path: `/sales/deliveries/${id}/edespatch`, method: 'PUT', body: v.who === 'firma' ? { carrierTitle: v.carrierTitle, carrierTaxNo: v.carrierTaxNo, time: v.time, alias: v.alias }
        : { driverName: v.driverName, driverSurname: v.driverSurname, driverIdNo: v.driverIdNo, plate: v.plate, time: v.time, alias: v.alias } }, { onSuccess: () => open(null) })} />;
  }
  const done = d?.status === 'SENT' || d?.status === 'ACCEPTED' || d?.status === 'SENDING';
  return (
    <Page title="e-İrsaliye" sub={d?.officialNo ?? 'Sevk irsaliyesini entegratörünüz üzerinden gönderin'} back={back} narrow>
      <Loaded q={q}>{(s) => <>
        {s.missing.length > 0 && <p className="form-error">Eksik bilgi: {s.missing.join(', ')}.</p>}
        <Card title="Durum" action={s.status && <span className={`badge ${DESPATCH[s.status][1]}`}>{DESPATCH[s.status][0]}</span>}>
          {!s.officialNo ? <p className="muted">Önce malı kimin taşıdığını yazın; e-İrsaliyenin numarası o zaman verilir.</p>
            : <Facts items={[['e-İrsaliye no', s.officialNo], ['Entegratör', s.provider ?? 'Bağlı değil'], ['Açıklama', s.message]]} />}
          {!s.canSend && <p className="muted">e-Fatura bağlantısı girilmemiş. Dosyayı indirip entegratörünüzün ekranından yükleyebilirsiniz. <Link to="/ayarlar/efatura"><u>Bağlantıyı gir</u></Link></p>}
        </Card>
        <Card title="Taşıyan" action={!done && <button className="btn small" onClick={() => open('tasiyan')}>{s.officialNo ? 'Değiştir' : 'Yaz'}</button>}>
          {s.officialNo ? <Facts items={[['Sürücü', s.driverIdNo && `${s.driverName} ${s.driverSurname}`], ['Plaka', s.plate], ['Taşıyıcı firma', s.carrierTitle], ['Vergi no', s.carrierTaxNo], ['Sevk saati', s.time], ['Alıcının etiketi', s.alias]]} /> : <p className="muted">Yazılmadı.</p>}
        </Card>
        {s.officialNo && <div className="actions">
          {s.canSend && !done && <ConfirmButton className="btn primary" label={s.status === 'FAILED' ? 'Yeniden gönder' : 'Gönder'} confirm="Gönder" disabled={act.isPending || s.missing.length > 0}
            question={`${s.officialNo} numaralı e-İrsaliye ${s.provider} üzerinden gönderilecek. Gönderilen belge değiştirilemez.`} onConfirm={() => act.mutate({ path: `/sales/deliveries/${id}/edespatch/send` }, { onSuccess: (r) => toast(r.status === 'FAILED' ? r.message ?? 'Gönderilemedi' : 'Gönderildi', r.status === 'FAILED') })} />}
          {(s.status === 'SENT' || s.status === 'SENDING') && <button className="btn" data-view disabled={act.isPending} onClick={() => act.mutate({ path: `/sales/deliveries/${id}/edespatch/refresh` })}>Durumu sorgula</button>}
          <a className="btn" data-view href={`/api/sales/deliveries/${id}/edespatch/xml`} download>Dosyayı indir</a>
        </div>}
      </>}</Loaded>
    </Page>
  );
}

// ---- Ayarlar > Satış kanalları

interface Kind { key: string; name: string; site: boolean; sellerLabel: string | null; keyed: boolean; keyLabel: string; secretLabel: string; tokenLabel: string | null; hint: string }
interface Channel { id: number; kind: string; kindName: string; name: string; sellerId: string | null; apiKey: string | null; hasSecret: boolean; url: string | null; customerMode: 'ONE' | 'EACH'; moveStock: boolean; active: boolean; lastSync: string | null; lastMessage: string | null }
interface Listing { channels: Channel[]; kinds: Kind[]; planned: string[] }

export function ChannelSettings() {
  const q = useGet<Listing>('/channels');
  const [sub, open] = useSub();
  const save = useSend('Kanal kaydedildi');
  const test = useSend<{ ok: boolean; message: string }>();
  const d = q.data;
  const editing = d && sub?.startsWith('kanal:') ? d.channels.find((c) => String(c.id) === sub.slice(6)) : undefined;
  if (d && (sub === 'yeni' || editing)) {
    const kind = (v: Record<string, unknown>) => d.kinds.find((k) => k.key === v.kind);
    const fields: FieldSpec[] = [
      ...(editing ? [] : [{ name: 'kind', label: 'Kanal', type: 'select' as const, required: true, options: d.kinds.map((k) => ({ value: k.key, label: k.name })) }]),
      { name: 'name', label: 'Kanalın adı', required: true, hint: 'Satışın notunda ve listelerde bu adla görünür: "Trendyol mağazamız", "İnternet sitesi" gibi.' },
      { name: 'url', label: 'Sitenizin ya da mağazanızın adresi', show: (v) => !!kind(v)?.site, hint: 'https:// ile başlayan adres, örneğin https://www.siteniz.com' },
      { name: 'sellerId', label: 'Satıcı numarası ya da pazar yeri kodu', show: (v) => !!kind(v)?.sellerLabel, hint: 'Kanalın "Bağlanabildiğimiz kanallar" listesindeki açıklamasına bakın.' },
      { name: 'apiKey', label: 'Anahtar ya da kullanıcı adı', show: (v) => kind(v)?.keyed !== false, hint: editing ? 'Değiştirmeyecekseniz olduğu gibi bırakın.' : 'Kanalın size verdiği bağlantı anahtarı.' },
      { name: 'secret', label: 'Gizli anahtar', type: 'password', hint: editing ? 'Kayıtlı. Değiştirmeyecekseniz boş bırakın.' : 'Şifreli saklanır ve bir daha gösterilmez.' },
      { name: 'token', label: 'Yenileme anahtarı', type: 'password', show: (v) => !!kind(v)?.tokenLabel, hint: editing ? 'Kayıtlı. Değiştirmeyecekseniz boş bırakın.' : 'Amazon\'da "Uygulamayı yetkilendir" ile üretilen yenileme anahtarı (refresh token). Şifreli saklanır.' },
      { name: 'customerMode', label: 'Satış hangi müşteriye yazılsın?', type: 'select', required: true, options: [{ value: 'ONE', label: 'Kanalın tek müşteri kartına (pazaryeri için önerilir)' }, { value: 'EACH', label: 'Her alıcı için ayrı müşteri kartına' }],
        hint: 'Pazaryerinde parayı size pazaryeri öder; satışları tek kartta toplamak alacağınızı doğru gösterir. Kendi sitenizde alıcı başına kart daha uygundur.' },
      { name: 'moveStock', label: 'Satış stoktan düşsün', type: 'check' },
      { name: 'active', label: 'Kanal açık', type: 'check', hint: 'Kapalı kanaldan sipariş alınmaz.' },
    ];
    return <FormPage title={editing ? editing.name : 'Yeni satış kanalı'} sub={editing?.kindName} busy={save.isPending} onClose={() => open(null)} fields={fields}
      initial={editing ? { ...editing, kind: editing.kind, apiKey: editing.apiKey ?? '', url: editing.url ?? '', sellerId: editing.sellerId ?? '' } : { customerMode: 'ONE', moveStock: true, active: true }}
      onSubmit={(v) => save.mutate({ path: editing ? `/channels/connections/${editing.id}` : '/channels/connections', method: editing ? 'PUT' : 'POST', body: { ...v, kind: editing ? editing.kind : v.kind } }, { onSuccess: () => open(null) })} />;
  }
  return (
    <Page title="Satış kanalları" sub="Pazaryeri ve e-ticaret sitenizdeki siparişler Derlip'e gelsin" back="/ayarlar" narrow action={<button className="btn small primary" onClick={() => open('yeni')}>Kanal ekle</button>}>
      <Loaded q={q}>{(l) => <>
        <Card title="Kanallarınız">
          {l.channels.map((c) => <Row key={c.id} faded={!c.active} onClick={() => open(`kanal:${c.id}`)} title={c.name} sub={[c.kindName, c.lastSync ? `son alım ${moment(c.lastSync)}: ${c.lastMessage ?? ''}` : 'henüz sipariş alınmadı', !c.active && 'kapalı'].filter(Boolean).join(' · ')}
            right={<span className="inline" onClick={(e) => e.stopPropagation()}>
              <button className="btn small" data-view disabled={test.isPending} onClick={() => test.mutate({ path: `/channels/connections/${c.id}/test` }, { onSuccess: (r) => toast(r.message, !r.ok) })}>Dene</button>
              <ConfirmButton className="btn small" label="Sil" confirm="Sil" question={`${c.name} bağlantısı ve alınmış sipariş kayıtları silinecek. Açılmış satışlar durur.`} onConfirm={() => save.mutate({ path: `/channels/connections/${c.id}`, method: 'DELETE' })} /></span>} />)}
          {!l.channels.length && <p className="muted">Henüz kanal yok. "Kanal ekle" ile başlayın.</p>}
        </Card>
        <Card title="Nasıl çalışır">
          <p className="muted">Siparişler Satış &gt; Kanal siparişleri'nden "Siparişleri al" ile ya da Ayarlar &gt; Otomasyon'daki "Pazaryeri siparişlerini her sabah al" kuralıyla gelir. Ürünün stok kodu kanaldaki ürün koduyla ya da barkoduyla aynıysa sipariş kendiliğinden satışa döner; değilse ürünü bir kez seçersiniz, sonrası hatırlanır. Kanalda sonradan iptal edilen sipariş buraya yansımaz; satışı siz iptal edersiniz.</p>
        </Card>
        <Card title="Bağlanabildiğimiz kanallar">{l.kinds.map((k) => <Row key={k.key} title={k.name} sub={k.hint} />)}</Card>
        <Card title="Bağlantısı hazırlananlar"><p>{l.planned.join(', ')}</p></Card>
      </>}</Loaded>
    </Page>
  );
}

// ---- Satış > Kanal siparişleri

interface OrderRow { id: number; channelId: number; channelName: string; orderNo: string; orderDate: string; buyer: string; total: number; status: 'NEW' | 'DONE' | 'IGNORED'; saleId: number | null; saleNo: string | null }
interface OrderDetail { order: OrderRow; email: string | null; phone: string | null; taxNo: string | null; address: string | null; lines: { code: string; name: string; qty: number; price: number; vatRate: number; productId: number | null; productName: string | null }[] }

export function ChannelOrders() {
  const [status, setStatus] = useState<'NEW' | 'DONE' | 'IGNORED'>('NEW');
  const q = useGet<OrderRow[]>(`/channels/orders?status=${status}`);
  const fetch = useSend<{ message: string }>();
  return (
    <Page title="Kanal siparişleri" sub="Pazaryeri ve e-ticaret sitenizden gelen siparişler" action={<button className="btn small primary" disabled={fetch.isPending} onClick={() => fetch.mutate({ path: '/channels/fetch' }, { onSuccess: (r) => toast(r.message) })}>{fetch.isPending ? 'Alınıyor…' : 'Siparişleri al'}</button>}>
      <Tabs value={status} onChange={setStatus} options={[['NEW', 'Bekleyenler'], ['DONE', 'Satışa dönenler'], ['IGNORED', 'Yok sayılanlar']]} />
      <Loaded q={q}>{(rows) => rows.length ? <Table rows={rows} rowKey={(r) => r.id} empty="Kayıt yok" to={(r) => `/satislar/kanal/${r.id}`} phone={(r) => ({ title: r.buyer, sub: `${r.channelName}, ${r.orderNo}, ${day(r.orderDate)}`, right: money(r.total) })} columns={[
        { head: 'Sipariş no', cell: (r) => r.orderNo, text: (r) => r.orderNo },
        { head: 'Kanal', cell: (r) => r.channelName, text: (r) => r.channelName },
        { head: 'Alıcı', cell: (r) => r.buyer, text: (r) => r.buyer },
        { head: 'Tarih', cell: (r) => day(r.orderDate), text: (r) => r.orderDate },
        ...(status === 'DONE' ? [{ head: 'Satış', cell: (r: OrderRow) => r.saleNo ?? '', text: (r: OrderRow) => r.saleNo ?? '' }] : []),
        { head: 'Toplam', cell: (r) => money(r.total), num: true, text: (r) => String(r.total) },
      ]} /> : <p className="muted pad">{status === 'NEW' ? 'Bekleyen sipariş yok. Ürünleri eşleşen siparişler kendiliğinden satışa döner; burada yalnızca ürününü seçmeniz gerekenler bekler. Kanal eklemek için Ayarlar > Satış kanalları.' : 'Kayıt yok.'}</p>}</Loaded>
    </Page>
  );
}

export function ChannelOrderPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<OrderDetail>(`/channels/orders/${id}`);
  const products = useGet<ProductOption[]>('/lookup/products', q.data?.order.status === 'NEW');
  const [picked, setPicked] = useState<Record<string, number | null>>({});
  const send = useSend<OrderDetail>();
  const d = q.data;
  const ready = !!d && d.lines.every((l) => l.productId || picked[l.code]);
  return (
    <Page title={d?.order.orderNo ?? 'Sipariş'} sub={d ? `${d.order.channelName}, ${d.order.buyer}` : undefined} back="/satislar/kanal" narrow action={d?.order.status === 'NEW' ? <button className="btn small primary" disabled={!ready || send.isPending}
      onClick={() => send.mutate({ path: `/channels/orders/${id}/sale`, body: { lines: Object.entries(picked).filter(([, p]) => p).map(([code, productId]) => ({ code, productId })) } }, { onSuccess: (r) => { toast('Satış açıldı'); if (r.order.saleId) navigate(`/satislar/${r.order.saleId}`); } })}>Satışa çevir</button> : undefined}>
      <Loaded q={q}>{(o) => <>
        {o.order.status === 'DONE' && <p className="notice">Bu sipariş satışa döndü. {o.order.saleId && <Link to={`/satislar/${o.order.saleId}`}><u>{o.order.saleNo} satışını aç</u></Link>}</p>}
        {o.order.status === 'IGNORED' && <p className="notice">Bu sipariş yok sayıldı.</p>}
        <Card title="Sipariş"><Facts items={[['Kanal', o.order.channelName], ['Alıcı', o.order.buyer], ['Tarih', day(o.order.orderDate)], ['E-posta', o.email], ['Telefon', o.phone], ['Vergi/TC no', o.taxNo], ['Adres', o.address], ['Toplam (KDV dahil)', <b key="t">{money(o.order.total)}</b>]]} /></Card>
        <Card title="Kalemler" sub={o.order.status === 'NEW' ? 'Ürünü bulunamayan kalemde ürününüzü seçin; bir kez seçmeniz yeter' : undefined}>
          {o.lines.map((l, n) => <div key={n}>
            <Row title={l.name || l.code} sub={`${num(l.qty)} adet × ${money(l.price)} (KDV dahil)${l.productName ? ` · ${l.productName}` : ''}`} right={l.productId ? <span className="badge green">Eşleşti</span> : <span className="badge amber">Ürün seçin</span>} />
            {o.order.status === 'NEW' && !l.productId && <div className="pad"><Picker label={`Kanaldaki kod: ${l.code}`} options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={picked[l.code] ?? null} onChange={(v) => setPicked((p) => ({ ...p, [l.code]: v }))} /></div>}
          </div>)}
        </Card>
        <div className="actions">
          {o.order.status === 'NEW' ? <ConfirmButton className="btn danger" label="Yok say" confirm="Yok say" question="Sipariş bekleyenlerden çıkar, satış açılmaz. İsterseniz sonra geri alırsınız." onConfirm={() => send.mutate({ path: `/channels/orders/${id}/ignore` }, { onSuccess: () => navigate('/satislar/kanal') })} />
            : <ConfirmButton className="btn" label="Bekleyenlere geri al" confirm="Geri al" question={o.order.status === 'DONE' ? 'Sipariş yeniden bekleyenlere alınır. Açılmış satış silinmez; gerekiyorsa satışı ayrıca iptal edin.' : 'Sipariş yeniden bekleyenlere alınır.'} onConfirm={() => send.mutate({ path: `/channels/orders/${id}/restore` })} />}
        </div>
      </>}</Loaded>
    </Page>
  );
}
