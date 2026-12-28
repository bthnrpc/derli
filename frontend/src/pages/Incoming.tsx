import { useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, useGet, useSend } from '../api';
import { toast } from '../toast';
import { day, money, num } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Table, Tabs, useSub } from '../ui';

// ---- Ayarlar > e-Fatura bağlantısı

interface Kind { key: string; name: string; user: boolean; alias: boolean; inbox: boolean; note: string | null }
interface Config { provider: string | null; username: string | null; hasSecret: boolean; senderAlias: string | null; test: boolean; url: string | null; kinds: Kind[]; planned: string[]; installProvider: string | null }

export function EInvoiceSettings() {
  const q = useGet<Config>('/einvoice/config');
  const [sub, open] = useSub();
  const save = useSend<Config>('Bağlantı kaydedildi');
  const test = useSend<{ ok: boolean; message: string }>();
  const c = q.data;
  if (c && sub === 'duzenle') {
    const kind = (v: Record<string, unknown>) => c.kinds.find((k) => k.key === v.provider);
    const fields: FieldSpec[] = [
      { name: 'provider', label: 'Entegratör', type: 'select', required: true, options: c.kinds.map((k) => ({ value: k.key, label: k.name })),
        hint: 'e-Fatura hizmetini aldığınız firma. Kontörü oradan alırsınız; Derlip faturayı onların üzerinden gönderir.' },
      { name: 'username', label: 'Kullanıcı adı', show: (v) => !!kind(v)?.user, hint: 'Entegratörün bağlantı (web servis) kullanıcısı. Portala girdiğiniz kullanıcıdan farklı olabilir; entegratörünüzden isteyin.' },
      { name: 'secret', label: 'Şifre ya da bağlantı anahtarı', type: 'password', hint: c.hasSecret ? 'Kayıtlı. Değiştirmeyecekseniz boş bırakın.' : 'Şifreli saklanır ve bir daha gösterilmez.' },
      { name: 'senderAlias', label: 'Gönderici etiketiniz', show: (v) => !!kind(v)?.alias, hint: 'Entegratörün size verdiği gönderici birim etiketi (çoğunlukla "urn:mail:..gb@..." biçimindedir).' },
      { name: 'test', label: 'Deneme ortamı', type: 'check', hint: 'İşaretliyken faturalar entegratörün deneme ortamına gider, Gelir İdaresi\'ne ulaşmaz. Gerçek fatura kesmeye başlarken kaldırın.' },
      { name: 'url', label: 'Bağlantı adresi (boş bırakılabilir)', hint: 'Yalnızca entegratörünüz size özel bir adres verdiyse yazın.' },
    ];
    return <FormPage title="e-Fatura bağlantısı" sub="Entegratör hesabınız" busy={save.isPending} onClose={() => open(null)} fields={fields}
      initial={{ provider: c.provider ?? '', username: c.username ?? '', senderAlias: c.senderAlias ?? '', test: c.test, url: c.url ?? '' }}
      onSubmit={(v) => { if (!c.hasSecret && !v.secret) { toast('Şifreyi ya da bağlantı anahtarını girin', true); return; }
        save.mutate({ path: '/einvoice/config', method: 'PUT', body: v }, { onSuccess: () => open(null) }); }} />;
  }
  return (
    <Page title="e-Fatura bağlantısı" sub="Faturayı entegratörünüz üzerinden gönderin, gelen faturaları alın" back="/ayarlar" narrow>
      <Loaded q={q}>{(d) => {
        const k = d.kinds.find((x) => x.key === d.provider);
        return <>
          <Card title="Entegratör hesabınız" action={<button className="btn small primary" onClick={() => open('duzenle')}>{d.provider ? 'Değiştir' : 'Bağlan'}</button>}>
            {d.provider ? <>
              <Facts items={[['Entegratör', k?.name ?? d.provider], ['Kullanıcı', d.username], ['Şifre', d.hasSecret ? 'Kayıtlı' : 'Girilmemiş'], ['Ortam', d.test ? 'Deneme ortamı' : 'Gerçek ortam'],
                ['Gelen faturalar', k?.inbox ? 'Buradan çekilir' : 'Dosya yükleyerek alınır']]} />
              <div className="actions">
                <button className="btn" data-view disabled={test.isPending} onClick={() => test.mutate({ path: '/einvoice/config/test' }, { onSuccess: (r) => toast(r.message, !r.ok) })}>{test.isPending ? 'Deneniyor…' : 'Bağlantıyı dene'}</button>
                <ConfirmButton className="btn danger" label="Bağlantıyı kaldır" confirm="Kaldır" question="Entegratör bilgileri silinecek. Gönderilmiş faturalar ve kayıtlar durur." onConfirm={() => save.mutate({ path: '/einvoice/config', method: 'PUT', body: { provider: null } })} />
              </div>
            </> : <p className="muted">{d.installProvider ? `Bu kurulumda ${d.installProvider} bağlantısı hazır geliyor. Kendi hesabınızı girerseniz o kullanılır.` : 'Henüz bağlı değil. Bağlanmadan da faturanın dosyasını indirip entegratörünüzün ekranından gönderebilirsiniz.'}</p>}
          </Card>
          <Card title="Bağlanabildiğimiz entegratörler">
            {d.kinds.map((x) => <Row key={x.key} title={x.name} sub={x.inbox ? 'Fatura gönderme ve gelen faturaları çekme' : 'Fatura gönderme; gelen faturalar dosya yükleyerek alınır'} />)}
            <p className="muted">Bağlantıyı ilk kez kurarken deneme ortamında bir fatura göndererek kontrol edin.</p>
          </Card>
          <Card title="Bağlantısı hazırlananlar">
            <p>{d.planned.join(', ')}</p>
            <p className="muted">Bu entegratörlerle şimdilik şöyle çalışılır: kesilen faturanın dosyası fatura sayfasından indirilip entegratörün ekranından gönderilir; gelen faturalar entegratörün ekranından indirilip Satınalma &gt; Gelen faturalar'a yüklenir.</p>
          </Card>
          <Card title="Entegratör seçerken">
            <p className="muted">Kontör fiyatı çok düşük olan entegratörlerde destek ve kesintisiz çalışma zayıf olabiliyor. Karar vermeden önce mali müşavirinize hangisiyle rahat çalıştığını sorun.</p>
          </Card>
        </>;
      }}</Loaded>
    </Page>
  );
}

// ---- Satınalma > Gelen faturalar

export interface IncomingRow { id: number; no: string; supplierTaxNo: string | null; supplierTitle: string; docDate: string; total: number; currency: string; status: 'NEW' | 'DONE' | 'IGNORED'; purchaseId: number | null; source: string; supplierId: number | null }
export interface IncomingDetail { invoice: IncomingRow; dueDate: string | null; net: number; vat: number; supplier: { title: string; taxNo: string | null; taxOffice: string; address: string; district: string; city: string; phone: string; email: string };
  lines: { description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number; productId: number | null }[]; duplicatePurchaseId: number | null; orderId: number | null; orderNo: string | null }

export function Incoming() {
  const [status, setStatus] = useState<'NEW' | 'DONE' | 'IGNORED'>('NEW');
  const q = useGet<IncomingRow[]>(`/incoming?status=${status}`);
  const fetch = useSend<{ added: number; known: number; message: string }>();
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const upload = async (files: FileList | null) => {
    if (!files?.length) return;
    setBusy(true);
    try {
      for (const f of Array.from(files)) {
        const body = new FormData();
        body.append('file', f);
        const r = await api<{ message: string }>('/incoming/upload', 'POST', body);
        toast(r.message);
      }
      q.refetch();
    } catch (e) {
      toast((e as Error).message, true);
    } finally {
      setBusy(false);
      if (input.current) input.current.value = '';
    }
  };
  return (
    <Page title="Gelen faturalar" sub="Tedarikçilerin size kestiği e-Faturalar" action={<>
      <button className="btn small primary" disabled={fetch.isPending} onClick={() => fetch.mutate({ path: '/incoming/fetch' }, { onSuccess: (r) => { toast(r.message); q.refetch(); } })}>{fetch.isPending ? 'Alınıyor…' : 'Entegratörden al'}</button>
      <button className="btn small" disabled={busy} onClick={() => input.current?.click()}>{busy ? 'Yükleniyor…' : 'Dosya yükle'}</button>
    </>}>
      <input ref={input} type="file" accept=".xml,.zip" multiple hidden onChange={(e) => upload(e.target.files)} />
      <p className="muted pad">Faturaların her sabah kendiliğinden gelmesi için <Link to="/ayarlar/otomasyon"><u>Ayarlar &gt; Otomasyon</u></Link>'dan "Gelen e-Faturaları her sabah al" kuralını açın. Elle aldığınız fatura yeniden gelmez.</p>
      <Tabs value={status} onChange={setStatus} options={[['NEW', 'Bekleyenler'], ['DONE', 'Alışa çevrilenler'], ['IGNORED', 'Yok sayılanlar']]} />
      <Loaded q={q}>{(rows) => rows.length ? <Table rows={rows} rowKey={(r) => r.id} empty="Kayıt yok" phone={(r) => ({ title: r.supplierTitle, sub: `${r.no}, ${day(r.docDate)}`, right: money(r.total) })} to={(r) => `/alislar/gelen/${r.id}`} columns={[
        { head: 'Fatura no', cell: (r) => r.no, text: (r) => r.no },
        { head: 'Tedarikçi', cell: (r) => <>{r.supplierTitle}{!r.supplierId && <span className="badge amber" style={{ marginLeft: 8 }}>Kartı yok</span>}</>, text: (r) => r.supplierTitle },
        { head: 'Tarih', cell: (r) => day(r.docDate), text: (r) => r.docDate },
        { head: 'Toplam', cell: (r) => (r.currency === 'TRY' ? money(r.total) : `${num(r.total)} ${r.currency}`), num: true, text: (r) => String(r.total) },
      ]} /> : <p className="muted pad">{status === 'NEW' ? 'Bekleyen gelen fatura yok. "Entegratörden al" ile son 30 günün faturalarını çekin ya da entegratörünüzün ekranından indirdiğiniz fatura dosyasını (XML ya da ZIP) yükleyin.' : 'Kayıt yok.'}</p>}</Loaded>
    </Page>
  );
}

export function IncomingPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<IncomingDetail>(`/incoming/${id}`);
  const send = useSend('Kaydedildi');
  return (
    <Page title={q.data?.invoice.no ?? 'Gelen fatura'} sub={q.data?.invoice.supplierTitle} back="/alislar/gelen" narrow action={q.data && q.data.invoice.status === 'NEW' && q.data.invoice.supplierId ? <Link className="btn small primary" to={`/alislar/yeni?gelen=${id}${q.data.orderId ? `&siparis=${q.data.orderId}` : ''}`}>Alışa çevir</Link> : undefined}>
      <Loaded q={q}>{(d) => {
        const i = d.invoice;
        return <>
          {i.status === 'DONE' && <p className="notice">Bu fatura alışa çevrildi. {i.purchaseId && <Link to={`/alislar/${i.purchaseId}`}><u>Alışı aç</u></Link>}</p>}
          {i.status === 'IGNORED' && <p className="notice">Bu fatura yok sayıldı.</p>}
          {i.status === 'NEW' && d.duplicatePurchaseId && <p className="form-error">Bu tedarikçiden aynı numaralı bir alış zaten girilmiş. <Link to={`/alislar/${d.duplicatePurchaseId}`}><u>Alışı aç</u></Link>. İkinci kez girmemek için bu faturayı yok sayın.</p>}
          {i.status === 'NEW' && !i.supplierId && <Card title="Tedarikçi kartı yok">
            <p>{i.supplierTaxNo ? `${i.supplierTaxNo} vergi numaralı tedarikçi kayıtlı değil.` : 'Faturada vergi numarası okunamadı; tedarikçi kartını elle açıp vergi numarasını girin.'}</p>
            {i.supplierTaxNo && <div className="actions"><button className="btn primary" disabled={send.isPending} onClick={() => send.mutate({ path: `/incoming/${id}/supplier` }, { onSuccess: () => q.refetch() })}>Faturadaki bilgilerle tedarikçi kartı aç</button></div>}
          </Card>}
          {i.status === 'NEW' && d.orderId && <p className="notice">Bu tedarikçide açık bir siparişiniz var: <Link to={`/siparisler/${d.orderId}`}><u>{d.orderNo}</u></Link>. Alışa çevirdiğinizde gelen mal bu siparişe sayılır.</p>}
          <Card title="Fatura"><Facts items={[['Tedarikçi', i.supplierId ? <Link key="s" to={`/tedarikciler/${i.supplierId}`}>{i.supplierTitle}</Link> : i.supplierTitle], ['Vergi no', i.supplierTaxNo], ['Vergi dairesi', d.supplier.taxOffice], ['Tarih', day(i.docDate)], ['Vade', d.dueDate && day(d.dueDate)],
            ['Matrah', money(d.net)], ['KDV', money(d.vat)], ['Toplam', <b key="t">{i.currency === 'TRY' ? money(i.total) : `${num(i.total)} ${i.currency}`}</b>], ['Nereden', i.source === 'dosya' ? 'Dosya yüklendi' : 'Entegratörden alındı']]} /></Card>
          <Card title="Kalemler">
            {d.lines.map((l, n) => <Row key={n} title={l.description || 'Adsız kalem'} sub={`${num(l.qty)} ${l.unit} × ${money(l.unitPrice)}, KDV %${l.vatRate}${l.productId ? ' · ürünle eşleşti' : ''}`} right={money(l.net)} />)}
            {!d.lines.length && <p className="muted">Faturada kalem okunamadı.</p>}
          </Card>
          {i.status === 'NEW' && i.currency !== 'TRY' && <p className="notice">Fatura {i.currency} cinsinden. Alışa çevirirken tutarları Türk lirası olarak girin.</p>}
          <div className="actions">
            <a className="btn" data-view href={`/api/incoming/${id}/xml`} download>Fatura dosyasını indir</a>
            {i.status === 'NEW' ? <ConfirmButton className="btn danger" label="Yok say" confirm="Yok say" question="Fatura bekleyenlerden çıkar; alış açılmaz. İsterseniz sonra geri alırsınız." onConfirm={() => send.mutate({ path: `/incoming/${id}/ignore` }, { onSuccess: () => navigate('/alislar/gelen') })} />
              : <ConfirmButton className="btn" label="Bekleyenlere geri al" confirm="Geri al" question={i.status === 'DONE' ? 'Fatura yeniden bekleyenlere alınır. Açılmış alış silinmez; gerekiyorsa alışı ayrıca iptal edin.' : 'Fatura yeniden bekleyenlere alınır.'} onConfirm={() => send.mutate({ path: `/incoming/${id}/restore` }, { onSuccess: () => q.refetch() })} />}
          </div>
        </>;
      }}</Loaded>
    </Page>
  );
}
