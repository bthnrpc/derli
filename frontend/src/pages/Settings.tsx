import { SecuritySettings } from './Security';
import { Link, useParams } from 'react-router-dom';
import { type Definition, type DefinitionKind, type Me, type Org, type Settings, useDefs, useGet, type User, useSend, useVatRates } from '../api';
import { money, num } from '../format';
import { type Entity, FieldForm, FieldList } from './Extra';
import { WorkRules } from './staff/WorkRules';
import { Card, ConfirmButton, type FieldSpec, FormPage, Loaded, Page, Row, useSub } from '../ui';
import { type RoleDef, Roles } from './Roles';
import { OrgSettings } from './Org';
import { MailSettings } from './MailSettings';
import { ImportPage } from './Import';
import { TicketWorkflow } from './ticketStates';
import { ApprovalRules } from './Requests';
import { HelpSettings } from './Help';
import { SubscriptionSettings } from './Subscriptions';
import { AutomationSettings } from './Automation';
import { ApiSettings } from './ApiSettings';
import { EInvoiceSettings } from './Incoming';
import { ChannelSettings } from './Channels';
import { GoogleSettings } from './Google';
import { RecruitNotice } from './Recruit';

const SECTIONS: { key: string; name: string; desc: string; needs?: string; admin?: boolean; lists: DefinitionKind[]; fields: (keyof Settings)[] }[] = [
  { key: 'genel', name: 'Genel', desc: 'Firma bilgileri ve adres', lists: [], fields: ['companyName', 'taxNo', 'taxOffice', 'address', 'district', 'city', 'phone', 'email'] },
  { key: 'musteri', name: 'Müşteriler', desc: 'Varsayılan vade, müşteri türleri, edinme şekilleri, özel alanlar', lists: ['CUSTOMER_GROUP', 'CUSTOMER_SOURCE'], fields: ['paymentDays', 'agingMonths'] },
  { key: 'servis', name: 'Teknik servis', desc: 'Saat ücreti, türler, atölye, özel alanlar', needs: 'servis', lists: ['TICKET_TYPE', 'FAULT_GROUP', 'WORKSHOP_STAGE', 'CONTRACT_TYPE'], fields: ['hourlyRate', 'laborVatRate', 'maintenanceNoticeDays', 'uncollectedDays', 'workshopTerms'] },
  { key: 'stok', name: 'Stok', desc: 'Uyarı sınırı, ürün türleri, birimler', needs: 'stok', lists: ['PRODUCT_TYPE', 'UNIT'], fields: ['lowStockDefault'] },
  { key: 'satis', name: 'Satış ve finans', desc: 'KDV oranları, tevkifat kodları, ödeme yöntemleri, gider türleri, e-Fatura', needs: 'satis', lists: ['PAYMENT_METHOD', 'EXPENSE_TYPE'], fields: ['vatRates', 'chequeNoticeDays', 'einvoicePrefix', 'serviceAccountingCode'] },
  { key: 'proje', name: 'Projeler', desc: 'Şablonlar, durumlar, iş türleri, özel alanlar', needs: 'proje', lists: ['TASK_TYPE'], fields: [] },
  { key: 'bilgi', name: 'Bilgi defteri', desc: 'Yazı türleri ve her türün alanları', lists: ['KB_TOPIC'], fields: [] },
  { key: 'personel', name: 'İnsan kaynakları', desc: 'Çalışma saatleri, mesai, izin ve belge türleri', needs: 'personel', lists: ['LEAVE_TYPE', 'DOCUMENT_TYPE', 'EMPLOYMENT_TYPE', 'WORK_PLACE', 'PAY_ITEM'], fields: ['documentNoticeDays'] },
  { key: 'isealim', name: 'İşe alım', desc: 'Adayın geçtiği aşamalar, başvuru formundaki bilgilendirme', needs: 'isealim', lists: ['RECRUIT_STAGE'], fields: [] },
  { key: 'performans', name: 'Performans', desc: 'Değerlendirmede puan verilen ölçütler', needs: 'performans', lists: ['PERF_CRITERION'], fields: [] },
  { key: 'talep', name: 'Talep ve onay', desc: 'Talep türleri ve kimin onaylayacağı', needs: 'talep', lists: ['REQUEST_TYPE'], fields: [] },
  { key: 'firsat', name: 'Fırsat takibi', desc: 'Fırsatın aşamaları ve kaybetme nedenleri', needs: 'firsat', lists: ['LEAD_STAGE', 'LEAD_LOST_REASON'], fields: [] },
  { key: 'abonelik', name: 'Abonelik', desc: 'Vadesi gelenlerin kendiliğinden faturalanması', needs: 'abonelik', lists: [], fields: [] },
  { key: 'destek', name: 'Yardım masası', desc: 'Konu türleri, cevap süresi hedefi, herkese açık form', needs: 'destek', lists: ['HELP_TYPE'], fields: [] },
  { key: 'guvenlik', name: 'Güvenlik ve veriler', desc: 'İki adımlı giriş, denetim kaydı, bütün verinizi indirme', admin: true, lists: [], fields: [] },
  { key: 'kullanici', name: 'Kullanıcılar', desc: 'Kim girebilir, hangi rolde', admin: true, lists: [], fields: [] },
  { key: 'otomasyon', name: 'Otomasyon', desc: 'Şu olunca şunu yap: hatırlatma, bildirim, müşteriye e-posta', admin: true, lists: [], fields: [] },
  { key: 'efatura', name: 'e-Fatura bağlantısı', desc: 'Entegratör hesabınız: fatura gönderme ve gelen faturaları alma', admin: true, lists: [], fields: [] },
  { key: 'kanal', name: 'Satış kanalları', desc: 'Pazaryeri ve e-ticaret sitenizden sipariş alma', admin: true, lists: [], fields: [] },
  { key: 'google', name: 'Google İşletme Profili', desc: 'Yorumlar, gönderiler, istatistik ve müşteriden yorum isteme', admin: true, lists: [], fields: [] },
  { key: 'api', name: 'API ve yapay zekâ', desc: 'Soruyla sor kutusu; başka programlar ve yapay zekâ araçları için bağlantı anahtarları', admin: true, lists: [], fields: [] },
  { key: 'eposta', name: 'E-posta', desc: 'Fatura ve teklifin müşteriye gideceği hesap', admin: true, lists: [], fields: [] },
  { key: 'aktar', name: "Excel'den aktarım", desc: 'Müşteri, ürün ve cihaz listesini toplu ekleyin', admin: true, lists: [], fields: [] },
  { key: 'sirket', name: 'Şirket ve şubeler', desc: 'Birden fazla şirketiniz ya da şubeniz varsa burada tanımlayın', admin: true, lists: [], fields: [] },
  { key: 'rol', name: 'Roller ve yetkiler', desc: 'Hangi rol hangi bölümü görür, hangisini değiştirir', admin: true, lists: [], fields: [] },
];
const LIST: Record<DefinitionKind, [string, string]> = {
  REQUEST_TYPE: ['Talep türleri', 'Örn. Satınalma talebi, Masraf talebi, Eğitim talebi'],
  LEAD_STAGE: ['Fırsat aşamaları', 'Açık fırsatın geçtiği adımlar, sırasıyla. Örn. Yeni, Görüşülüyor, Teklif verildi'], LEAD_LOST_REASON: ['Kaybetme nedenleri', 'Örn. Fiyat yüksek bulundu, Rakip tercih edildi'],
  HELP_TYPE: ['Destek konu türleri', 'Örn. Soru, Şikayet, İstek'],
  WORK_PLACE: ['Çalışma yerleri', 'Çalışma planında seçilen yerler, sırasıyla. Örn. Ofis, Uzaktan, Sahada, Müşteride'], PAY_ITEM: ['Ek ödeme ve kesinti türleri', 'Bordro verilerinde ay için yazılanlar. Örn. Prim, Yemek yardımı, Avans'],
  RECRUIT_STAGE: ['İşe alım aşamaları', 'Adayın geçtiği adımlar, sırasıyla. Örn. Başvuru, Mülakat, Teklif'], PERF_CRITERION: ['Değerlendirme ölçütleri', 'Her çalışana 1-5 puan verilen başlıklar. Örn. İş kalitesi, Ekip çalışması'],
  PRODUCT_TYPE: ['Ürün türleri', 'Örn. Toner, Drum, Yazıcı'], UNIT: ['Birimler', 'Örn. Adet, Kutu, Litre'], TICKET_TYPE: ['Servis türleri', 'Örn. Arıza, Keşif, Eğitim'],
  PAYMENT_METHOD: ['Ödeme yöntemleri', 'Örn. Nakit, Kapıda ödeme'], CUSTOMER_GROUP: ['Müşteri türleri', 'Örn. Kamu, Okul, Bayi'], CUSTOMER_SOURCE: ['Müşteri edinme şekilleri', 'Müşteriyi nasıl kazandınız? Örn. Referans, Saha satışı, İnternet'],
  TASK_TYPE: ['İş türleri', 'Örn. Görev, Hata, İyileştirme'], EXPENSE_TYPE: ['Gider türleri', 'Örn. Kira, Yakıt, Maaş'], LEAVE_TYPE: ['İzin türleri', 'Örn. Yıllık izin, Rapor, Babalık izni'],
  DOCUMENT_TYPE: ['Belge türleri', 'Örn. Sürücü belgesi, İSG eğitimi, Diploma'], EMPLOYMENT_TYPE: ['Çalışma şekilleri', 'Örn. Tam zamanlı, Stajyer'], CONTRACT_TYPE: ['Sözleşme türleri', 'Örn. Bakım, Kopya başı, Kiralama'], WORKSHOP_STAGE: ['Atölye aşamaları', 'Örn. Sırada, Arıza tespiti, Onarımda, Test'], KB_TOPIC: ['Yazı türleri', 'Örn. Kurulum, Nasıl yapılır, Arıza çözümü'], FAULT_GROUP: ['Arıza grupları', 'Örn. Kağıt sıkışması, Baskı kalitesi, Ağ ve bağlantı'],
};
const FIELD: Record<keyof Settings, FieldSpec & { show?: never; read: (s: Settings) => string }> = {
  companyName: { name: 'companyName', label: 'Firma adı', hint: 'e-Fatura için ticaret sicilindeki tam unvan', read: (s) => s.companyName || 'Girilmedi' },
  taxNo: { name: 'taxNo', label: 'Vergi veya TC no', half: true, read: (s) => s.taxNo || 'Girilmedi' },
  taxOffice: { name: 'taxOffice', label: 'Vergi dairesi', half: true, read: (s) => s.taxOffice || 'Girilmedi' },
  district: { name: 'district', label: 'İlçe', half: true, read: (s) => s.district || 'Girilmedi' },
  city: { name: 'city', label: 'Şehir', half: true, read: (s) => s.city || 'Girilmedi' },
  phone: { name: 'phone', label: 'Telefon', half: true, read: (s) => s.phone || 'Girilmedi' },
  email: { name: 'email', label: 'E-posta', half: true, read: (s) => s.email || 'Girilmedi' },
  address: { name: 'address', label: 'Adres', type: 'area', read: (s) => s.address || 'Girilmedi' },
  einvoicePrefix: { name: 'einvoicePrefix', label: 'e-Fatura seri kodu', required: true, hint: '3 büyük harf veya rakam. Entegratörünüzde aynı seri tanımlı olmalı.', read: (s) => s.einvoicePrefix },
  uncollectedDays: { name: 'uncollectedDays', label: 'Teslim alınmayan cihaz kaç gün sonra uyarsın?', type: 'int', required: true, read: (s) => `${s.uncollectedDays} gün` },
  workshopTerms: { name: 'workshopTerms', label: 'Kabul fişinin altındaki şartlar', type: 'area', hint: 'Örn. 90 gün içinde alınmayan cihazdan sorumlu değiliz. Metni hukuk danışmanınıza onaylatın.', read: (s) => (s.workshopTerms ? 'Girildi' : 'Girilmedi') },
  documentNoticeDays: { name: 'documentNoticeDays', label: 'Belge bitişi kaç gün önceden hatırlatılsın?', type: 'int', required: true, read: (s) => `${s.documentNoticeDays} gün` },
  serviceAccountingCode: { name: 'serviceAccountingCode', label: 'İşçilik için muhasebe hizmet kodu', hint: 'Logo aktarımında işçilik satırına yazılır.', read: (s) => s.serviceAccountingCode || 'Girilmedi' },
  paymentDays: { name: 'paymentDays', label: 'Yeni müşterinin vadesi (gün)', type: 'int', required: true, read: (s) => `${s.paymentDays} gün` },
  hourlyRate: { name: 'hourlyRate', label: 'Servis saat ücreti (₺, KDV hariç)', type: 'number', required: true, hint: 'Yeni servis kayıtlarına yazılır, kayıt içinden değiştirilebilir.', read: (s) => money(s.hourlyRate) },
  laborVatRate: { name: 'laborVatRate', label: 'İşçilik KDV %', type: 'int', required: true, read: (s) => `%${s.laborVatRate}` },
  maintenanceNoticeDays: { name: 'maintenanceNoticeDays', label: 'Bakım kaç gün önceden hatırlatılsın?', type: 'int', required: true, read: (s) => `${s.maintenanceNoticeDays} gün` },
  lowStockDefault: { name: 'lowStockDefault', label: 'Stok kaç kalınca uyarılsın?', type: 'number', required: true, hint: 'Kendi sınırı girilmemiş bütün ürünlerde geçerlidir. 0 yazarsanız uyarılmaz.', read: (s) => num(s.lowStockDefault) },
  agingMonths: { name: 'agingMonths', label: 'Borcun yaşı dilimleri (ay)', required: true, hint: 'Virgülle ayırarak yazın, örn. 3, 12, 36. Müşteri listesindeki hazır "Borcun yaşı" seçenekleri ve Finans\'taki alacak özeti bu sınırlardan oluşur.', read: (s) => s.agingMonths.split(',').join(', ') + ' ay' },
  vatRates: { name: 'vatRates', label: 'Geçerli KDV oranları', required: true, hint: 'Virgülle ayırarak yazın, örn. 0, 1, 10, 20. Ürün ve satış formlarında oran bu listeden seçilir; mevzuat değişince buradan güncellersiniz.', read: (s) => s.vatRates.split(',').map((x) => `%${x.trim()}`).join(', ') },
  chequeNoticeDays: { name: 'chequeNoticeDays', label: 'Çek vadesi kaç gün önceden hatırlatılsın?', type: 'int', required: true, read: (s) => `${s.chequeNoticeDays} gün` },
};

const FIELDS: Record<string, [Entity, string][]> = { proje: [['TASK', 'İşe eklenen alanlar'], ['PROJECT', 'Projeye eklenen alanlar']], servis: [['TICKET', 'Servis kaydına eklenen alanlar'], ['DEVICE', 'Cihaza eklenen alanlar'], ['CONTRACT', 'Sözleşmeye eklenen alanlar']], musteri: [['CUSTOMER', 'Müşteriye eklenen alanlar']], bilgi: [['ARTICLE', 'Yazıya eklenen alanlar']], personel: [['PERSON', 'Çalışana eklenen alanlar']] };

export function SettingsPage({ me }: { me: Me }) {
  const { section } = useParams();
  const admin = me.role === 'ADMIN';
  const visible = SECTIONS.filter((s) => (!s.needs || me.modules.includes(s.needs)) && (!s.admin || admin));
  const s = visible.find((x) => x.key === section);
  if (!s) return <Page title="Ayarlar" narrow><Card>{visible.map((x) => <Row key={x.key} to={`/ayarlar/${x.key}`} title={x.name} sub={x.desc} right="›" />)}</Card>{!admin && <p className="muted">Ayarları yalnızca yönetici değiştirebilir.</p>}</Page>;
  if (s.key === 'kullanici') return <Users />;
  if (s.key === 'guvenlik') return <SecuritySettings />;
  if (s.key === 'rol') return <Roles />;
  if (s.key === 'eposta') return <MailSettings />;
  if (s.key === 'otomasyon') return <AutomationSettings />;
  if (s.key === 'api') return <ApiSettings />;
  if (s.key === 'efatura') return <EInvoiceSettings />;
  if (s.key === 'kanal') return <ChannelSettings />;
  if (s.key === 'google') return <GoogleSettings />;
  if (s.key === 'aktar') return <ImportPage />;
  if (s.key === 'sirket') return <OrgSettings />;
  return <Section key={s.key} s={s} admin={admin} />;
}

function Section({ s, admin }: { s: (typeof SECTIONS)[number]; admin: boolean }) {
  const q = useGet<Settings>('/settings');
  const [sub, open] = useSub();
  const send = useSend('Ayarlar kaydedildi');
  // İşçilik KDV'si de geçerli oran listesinden seçilir
  const rates = useVatRates(q.data?.laborVatRate);
  if (sub === 'duzenle' && q.data) return <FormPage title={`${s.name} ayarları`} busy={send.isPending} onClose={() => open(null)} initial={q.data} fields={s.fields.map((f) => (f === 'laborVatRate' ? { ...FIELD[f], type: 'select' as const, options: rates, hint: 'Oran listesi Ayarlar, Satış ve finans bölümündedir.' } : FIELD[f]))}
    onSubmit={(v) => send.mutate({ path: '/settings', method: 'PUT', body: { ...q.data, ...Object.fromEntries(Object.entries(v).map(([k, x]) => [k, k === 'laborVatRate' ? Number(x) : x ?? ''])) } }, { onSuccess: () => open(null) })} />;
  const [kind, id, part] = (sub ?? '').split(':');
  if (kind === 'alan') return <FieldForm entity={id as Entity} id={part} onClose={() => open(null)} />;
  if (s.key === 'servis' && kind === 'durum') return <TicketWorkflow admin={admin} sub={sub} onOpen={open} />;
  if (s.key === 'satis' && kind === 'tevkifat') return <WithholdingForm code={id} onClose={() => open(null)} />;
  if (s.key === 'talep' && kind === 'zincir') return <ApprovalRules admin={admin} sub={sub} onOpen={open} />;
  if (s.key === 'personel' && (kind === 'duzen' || kind === 'kapali')) return <WorkRules admin={admin} sub={kind} onOpen={open} />;
  if (s.lists.includes(kind as DefinitionKind)) return <DefinitionForm kind={kind as DefinitionKind} id={id} onClose={() => open(null)} />;
  return (
    <Page title={`${s.name} ayarları`} back="/ayarlar" narrow>
      {s.key === 'personel' && <WorkRules admin={admin} sub={null} onOpen={open} />}
      {s.fields.length > 0 && <Card title="Değerler" action={admin && <button className="btn small" onClick={() => open('duzenle')}>Değiştir</button>}><Loaded q={q}>{(d) => s.fields.map((f) => <Row key={f} title={FIELD[f].label.replace(/ \(.*\)$/, '')} sub={FIELD[f].hint} right={FIELD[f].read(d)} />)}</Loaded></Card>}
      {s.lists.map((k) => <DefinitionList key={k} kind={k} admin={admin} onOpen={(x) => open(`${k}:${x}`)} />)}
      {s.key === 'proje' && <Card title="Proje şablonları" sub="Durum akışı, iş türleri ve hazır işler"><Row to="/sablonlar" title="Şablonları aç" sub="Yeni projenin durumlarını varsayılan şablon belirler" right="›" /></Card>}
      {s.key === 'servis' && <TicketWorkflow admin={admin} sub={null} onOpen={open} />}
      {s.key === 'talep' && <ApprovalRules admin={admin} sub={null} onOpen={open} />}
      {s.key === 'destek' && <HelpSettings admin={admin} />}
      {s.key === 'isealim' && <RecruitNotice />}
      {s.key === 'abonelik' && <SubscriptionSettings admin={admin} />}
      {s.key === 'satis' && <WithholdingCodes admin={admin} onOpen={(code) => open(`tevkifat:${code}`)} />}
      {(FIELDS[s.key] ?? []).map(([e, title]) => <FieldList key={e} entity={e} title={title} admin={admin} />)}
      {s.key === 'proje' && <Card title="Yeni planların başlangıç hali"><p>Aşamalar, ekip, çalışma günleri ve varsayımlar plandan plana kopyalanır. Beğendiğiniz bir <Link to="/planlar"><u>planı açıp</u></Link> Varsayımlar sekmesinden "Yeni planlar böyle başlasın" deyin.</p></Card>}
    </Page>
  );
}

function DefinitionList({ kind, admin, onOpen }: { kind: DefinitionKind; admin: boolean; onOpen: (id: string) => void }) {
  const { all } = useDefs(kind);
  return (
    <Card title={LIST[kind][0]} sub={LIST[kind][1]} action={admin && <button className="btn small" onClick={() => onOpen('yeni')}>Ekle</button>}>
      {all.map((d) => <Row key={d.id} onClick={admin ? () => onOpen(String(d.id)) : undefined} faded={!d.active} title={d.name} sub={[!d.active && 'Pasif', d.behavior === 'REPAIR' && 'Arıza olarak sayılır', d.behavior === 'MAINTENANCE' && 'Sonraki bakım tarihini ilerletir', d.behavior === 'ANNUAL' && 'Yıllık haktan düşer', d.behavior === 'UNPAID' && 'Ücretsiz, SGK gününden düşer', d.behavior === 'COMP' && 'Kazanılan mesai izninden düşer', d.behavior === 'REFERRAL' && 'Referans eden sorulur', d.behavior === 'STAFF' && 'Kazandıran personel sorulur'].filter(Boolean).join(', ')} right={admin && '›'} />)}
      {!all.length && <p className="muted">Liste boş.</p>}
    </Card>
  );
}

function DefinitionForm({ kind, id, onClose }: { kind: DefinitionKind; id: string; onClose: () => void }) {
  const { all, ready } = useDefs(kind);
  const send = useSend<Definition>('Kaydedildi');
  const d = all.find((x) => String(x.id) === id);
  if (!ready) return null;
  return <FormPage title={d ? d.name : 'Yeni ekle'} sub={LIST[kind][0]} busy={send.isPending} onClose={onClose} initial={d ?? { active: true, sort: (all[all.length - 1]?.sort ?? 0) + 1, behavior: kind === 'LEAVE_TYPE' ? 'PAID' : kind === 'CUSTOMER_SOURCE' ? 'NONE' : kind === 'PAY_ITEM' ? 'EARN' : 'OTHER' }}
    fields={[{ name: 'name', label: 'Ad', required: true }, ...(kind === 'TICKET_TYPE' ? [{ name: 'behavior', label: 'Program bunu nasıl değerlendirsin?', type: 'select' as const, options: [{ value: 'REPAIR', label: 'Arıza: cihazın arıza sıklığına sayılır' }, { value: 'MAINTENANCE', label: 'Bakım: kapanınca sonraki bakım tarihi ilerler' }, { value: 'OTHER', label: 'Diğer' }] }] : []),
      ...(kind === 'LEAVE_TYPE' ? [{ name: 'behavior', label: 'Nasıl hesaplansın?', type: 'select' as const, options: [{ value: 'ANNUAL', label: 'Yıllık izin hakkından düşer' }, { value: 'PAID', label: 'Ücretli, haktan düşmez' }, { value: 'UNPAID', label: 'Ücretsiz, SGK gününden düşer' }, { value: 'COMP', label: 'Kazanılan mesai izninden düşer' }] }] : []),
      ...(kind === 'REQUEST_TYPE' ? [{ name: 'behavior', label: 'Onaylanınca ne olsun?', type: 'select' as const, options: [{ value: 'PURCHASE', label: 'Satınalma: tutar, bütçe ve nereye gideceği sorulur; onaylanınca alış girilir' }, { value: 'OTHER', label: 'Yalnızca onay alınır' }, { value: 'EXPENSE', label: 'Masraf: çalışanın cebinden yaptığı harcama; onaylanınca kendisine ödenir' }, { value: 'LEAVE', label: 'İzin: Mesaim ekranından istenen izin bu zincirden geçer, onaylanınca kesinleşir' }] }] : []),
      ...(kind === 'PAY_ITEM' ? [{ name: 'behavior', label: 'Çalışana ödenir mi, ücretinden kesilir mi?', type: 'select' as const, options: [{ value: 'EARN', label: 'Ek ödeme (prim, yardım)' }, { value: 'CUT', label: 'Kesinti (avans, ceza)' }] }] : []),
      ...(kind === 'CUSTOMER_SOURCE' ? [{ name: 'behavior', label: 'Bu şekilde müşteri kartında ne sorulsun?', type: 'select' as const, options: [{ value: 'NONE', label: 'Ek bilgi sorulmaz' }, { value: 'REFERRAL', label: 'Referans eden (müşteri ya da ad)' }, { value: 'STAFF', label: 'Müşteriyi kazandıran personel' }] }] : []),
      { name: 'sort', label: 'Listedeki sırası', type: 'int', required: true }, { name: 'active', label: 'Aktif', type: 'check', hint: 'Pasif olan yeni kayıtlarda seçilemez, eski kayıtlarda görünür.' }]}
    extra={d && !d.used && <div className="actions"><ConfirmButton className="btn danger" label="Sil" confirm="Sil" question={`"${d.name}" silinsin mi?`} onConfirm={() => send.mutate({ path: `/definitions/${d.id}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
    onSubmit={(v) => send.mutate({ path: d ? `/definitions/${d.id}` : '/definitions', method: d ? 'PUT' : 'POST', body: { kind, ...v } }, { onSuccess: onClose })} />;
}

interface Withholding { code: string; name: string; tenths: number; active: boolean; used: boolean }

/** KDV tevkifat kodları: GİB'in kodları hazır gelir; yeni kod eklenir, oran güncellenir, kullanılmayan pasife alınır. */
function WithholdingCodes({ admin, onOpen }: { admin: boolean; onOpen: (code: string) => void }) {
  const q = useGet<Withholding[]>('/settings/withholding-codes');
  return <Card title="KDV tevkifat kodları" sub="Müşteri kartında ve faturada seçilir. Oran değişikliği yalnızca yeni faturaları etkiler." action={admin && <button className="btn small" onClick={() => onOpen('yeni')}>Ekle</button>}>
    {(q.data ?? []).map((w) => <Row key={w.code} onClick={admin ? () => onOpen(w.code) : undefined} faded={!w.active} title={`${w.code}, ${w.name}`} sub={!w.active && 'Pasif'} right={<>{w.tenths}/10{admin && ' ›'}</>} />)}
    {q.data && !q.data.length && <p className="muted">Liste boş.</p>}
  </Card>;
}

function WithholdingForm({ code, onClose }: { code: string; onClose: () => void }) {
  const q = useGet<Withholding[]>('/settings/withholding-codes');
  const send = useSend('Kaydedildi');
  if (!q.data) return null;
  const w = q.data.find((x) => x.code === code);
  return <FormPage title={w ? `Tevkifat kodu ${w.code}` : 'Yeni tevkifat kodu'} busy={send.isPending} onClose={onClose} initial={w ?? { tenths: 5, active: true }}
    fields={[...(w ? [] : [{ name: 'code', label: 'Kod', required: true, half: true, hint: 'GİB kod listesindeki 3 rakam, örn. 624' }]), { name: 'name', label: 'Açıklama', required: true },
      { name: 'tenths', label: 'Tevkifat oranı', type: 'select', required: true, options: Array.from({ length: 10 }, (_, i) => ({ value: String(i + 1), label: `${i + 1}/10` })), hint: "KDV'nin ne kadarını alıcı keser. Mevzuat değişirse buradan güncelleyin; kesilmiş faturalar değişmez." },
      { name: 'active', label: 'Aktif', type: 'check', hint: 'Pasif kod yeni müşteri ve faturada seçilemez.' }]}
    extra={w && !w.used && <div className="actions"><ConfirmButton className="btn danger" label="Kodu sil" confirm="Sil" question={`${w.code} kodu silinsin mi?`} onConfirm={() => send.mutate({ path: `/settings/withholding-codes/${w.code}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
    onSubmit={(v) => send.mutate({ path: w ? `/settings/withholding-codes/${w.code}` : '/settings/withholding-codes', method: w ? 'PUT' : 'POST', body: { ...v, code: w?.code ?? v.code, tenths: Number(v.tenths) } }, { onSuccess: onClose })} />;
}

function Users() {
  const list = useGet<User[]>('/users');
  const seats = useGet<{ used: number; limit: number | null }>('/users/seats').data;
  const roles = useGet<RoleDef[]>('/roles');
  const org = useGet<Org>('/org');
  const branches = (org.data?.companies ?? []).flatMap((c) => c.branches.filter((b) => b.active).map((b) => ({ id: b.id, label: (org.data!.companies.length > 1 ? `${c.name}, ` : '') + b.name })));
  const [sub, open] = useSub();
  const send = useSend('Kullanıcı kaydedildi');
  const reset = useSend('İki adımlı giriş sıfırlandı');
  const user = list.data?.find((u) => String(u.id) === sub);
  if (sub && list.data && roles.data) return <FormPage title={user ? user.fullName : 'Yeni kullanıcı'} busy={send.isPending} onClose={() => open(null)} initial={user ?? { active: true }}
    fields={[{ name: 'fullName', label: 'Ad soyad', required: true }, { name: 'username', label: 'Kullanıcı adı', required: true, half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true, hint: 'Şifresini unutursa yenileme bağlantısı bu adrese gider.' }, { name: 'roleId', label: 'Rol', type: 'select', half: true, required: true, options: [{ value: '', label: 'Rol seçin' }, ...roles.data.map((r) => ({ value: String(r.id), label: r.name }))], hint: 'Rol seçilmeden kullanıcı açılmaz; hazır yetki yoktur. Rolün neyi görüp neyi değiştirebildiği Ayarlar, Roller ve yetkiler bölümünde tanımlanır.' }, ...(branches.length > 1 ? [{ name: 'branchIds', label: 'Görebildiği şubeler', type: 'multi' as const, pick: branches, hint: 'Boş bırakırsanız bütün şubeleri görür.' }] : []), { name: 'password', label: 'Şifre', type: 'password', required: !user, hint: user ? 'Değiştirmeyecekseniz boş bırakın.' : 'En az 8 karakter.' }, { name: 'active', label: 'Aktif', type: 'check' }]}
    extra={user ? <p><ConfirmButton label="İki adımlı girişi sıfırla" question={`${user.fullName} telefonunu kaybettiyse ya da değiştirdiyse sıfırlayın. Kullanıcı şifresiyle girer ve iki adımlı girişi yeniden kurar.`} confirm="Sıfırla" onConfirm={() => reset.mutate({ path: `/users/${user.id}/two-factor/reset` })} /></p> : undefined}
    onSubmit={(v) => send.mutate({ path: user ? `/users/${user.id}` : '/users', method: user ? 'PUT' : 'POST', body: { ...v, roleId: v.roleId ? Number(v.roleId) : null } }, { onSuccess: () => open(null) })} />;
  return <Page title="Kullanıcılar" sub={seats?.limit != null ? `Paketinizde ${seats.limit} kullanıcı var, ${seats.used} tanesi dolu` : undefined} back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni</button>}><Loaded q={list}>{(r) => <Card>{r.map((u) => <Row key={u.id} onClick={() => open(String(u.id))} faded={!u.active} title={u.fullName} sub={u.username} right={<small>{u.roleName}</small>} />)}</Card>}</Loaded></Page>;
}
