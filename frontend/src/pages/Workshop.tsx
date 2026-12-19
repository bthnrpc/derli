import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { type FileRow, type Me, isOffice, type Place, type TicketDetail, type TicketRow, useGet } from '../api';
import { day, money, moment, today } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page } from '../ui';
import { SIGNATURE } from './Signature';

export const PLACE: [Place, string, string][] = [['ON_SITE', 'Yerinde', 'Müşterinin adresinde yapılır'], ['CARRY_IN', 'Müşteri getirdi', 'Cihaz şimdi teslim alınır'], ['PICKUP', 'Biz alacağız', 'Adresten alınıp atölyede yapılır']];
export const isClosed = (t: TicketRow) => t.status === 'COMPLETED' || t.status === 'CANCELLED';
export const waitingDays = (t: TicketRow) => (t.completedAt ? Math.floor((Date.now() - Date.parse(t.completedAt)) / 86_400_000) : 0);

/** Cihazın nerede olduğu; yerinde yapılan işte boş döner. */
export function whereIs(t: TicketRow): [string, string] | null {
  if (t.custody === 'DELIVERED') return ['Teslim edildi', 'gray'];
  if (t.custody === 'EXTERNAL') return ['Dış serviste', 'amber'];
  if (t.custody === 'WORKSHOP') return isClosed(t) ? ['Teslime hazır', 'green'] : ['Atölyede', 'blue'];
  return t.place === 'ON_SITE' || isClosed(t) ? null : [t.place === 'PICKUP' ? 'Müşteriden alınacak' : 'Müşteri getirecek', 'amber'];
}
export const WorkshopBadges = ({ t }: { t: TicketRow }) => {
  const w = whereIs(t);
  return <>{w && <span className={`badge ${w[1]}`}>{w[0]}</span>}{t.quoteStatus === 'WAITING' && !isClosed(t) && <span className="badge amber">Teklif onayı bekliyor</span>}</>;
};

export const INTAKE: FieldSpec[] = [
  { name: 'itemName', label: 'Cihaz kayıtlı değilse adı', hint: 'Örn. HP LaserJet 1020, seri no' }, { name: 'accessories', label: 'Yanında ne geldi?', hint: 'Güç kablosu, kaset, çanta gibi' },
  { name: 'conditionNote', label: 'Dış durumu', type: 'area', hint: 'Çizik, kırık, eksik parça. Sonradan anlaşmazlık çıkmasın diye fotoğraf da ekleyin.' },
  { name: 'shelf', label: 'Nereye kondu?', half: true, hint: 'Raf veya oda' }, { name: 'promisedOn', label: 'Söz verilen gün', type: 'date', half: true },
];

/** Atölye alt sayfaları; ilgili alt sayfa açık değilse null döner. */
export function workshopPage(sub: string | null, d: TicketDetail, me: Me, run: (path: string, method: string, body: unknown, close?: boolean) => void, form: { busy: boolean; onClose: () => void; sub: string }) {
  const t = d.ticket;
  if (sub === 'atolye') return <FormPage {...form} title="Cihaz bilgileri" initial={{ ...d, itemName: t.itemName, shelf: t.shelf, promisedOn: t.promisedOn, place: t.place }}
    fields={[...(t.custody === 'CUSTOMER' ? [{ name: 'place', label: 'Nerede yapılacak?', type: 'select' as const, options: PLACE.map(([value, label]) => ({ value, label: value === 'CARRY_IN' ? 'Müşteri getirecek' : label })) }] : []), ...INTAKE, { name: 'loaner', label: 'Müşteriye verilen yedek cihaz', section: 'Yedek cihaz', hint: 'Onarım bitene kadar verildiyse adını ve seri nosunu yazın.' }, { name: 'loanerReturned', label: 'Yedek cihaz geri alındı', type: 'check', show: (v) => !!v.loaner }]}
    onSubmit={(v) => run('/workshop', 'PUT', { ...v, loanerReturned: !!v.loanerReturned }, true)} />;
  if (sub === 'teslimal') return <FormPage {...form} title="Cihazı teslim al" submit="Teslim aldım" fields={[{ name: 'note', label: 'Kim teslim etti?' }]} onSubmit={(v) => run('/custody', 'POST', { to: 'WORKSHOP', note: v.note }, true)} />;
  if (sub === 'disservis') return <FormPage {...form} title="Dış servise gönder" submit="Gönderildi" fields={[{ name: 'note', label: 'Nereye?', required: true, hint: 'Örn. yetkili servis adı, kargo no' }]} onSubmit={(v) => run('/custody', 'POST', { to: 'EXTERNAL', note: v.note }, true)} />;
  if (sub === 'teslim') return <FormPage {...form} title="Cihazı teslim et" submit="Teslim ettim" initial={{ note: t.customerTitle }} fields={[{ name: 'note', label: 'Kim teslim aldı?', required: true }]} onSubmit={(v) => run('/custody', 'POST', { to: 'DELIVERED', note: v.note }, true)} />;
  if (sub === 'teklif' && isOffice(me)) return <FormPage {...form} title="Teklif" initial={{ amount: d.quoteAmount ?? (d.billableNet || null), note: d.quoteNote, status: t.quoteStatus === 'NONE' ? 'WAITING' : t.quoteStatus }}
    fields={[{ name: 'amount', label: 'Tahmini tutar (₺, KDV hariç)', type: 'number', required: true }, { name: 'status', label: 'Müşteri ne dedi?', type: 'select', options: [{ value: 'WAITING', label: 'Cevap bekleniyor' }, { value: 'APPROVED', label: 'Onayladı' }, { value: 'REJECTED', label: 'Kabul etmedi' }] }, { name: 'note', label: 'Teklifin içeriği', type: 'area' }]}
    onSubmit={(v) => run('/quote', 'PUT', v, true)} />;
  return null;
}

export function WorkshopCard({ d, me, open, run, notice }: { d: TicketDetail; me: Me; open: (s: string) => void; run: (path: string, method: string, body: unknown) => void; notice: number }) {
  const t = d.ticket;
  const office = isOffice(me);
  if (t.place === 'ON_SITE' && t.quoteStatus === 'NONE') return <Card title="Yerinde servis"><p className="muted">Cihazın getirilmesi gerekirse atölyeye alabilirsiniz.</p>{!isClosed(t) && <div className="actions">{t.deviceId ? <button className="btn small" onClick={() => open('teslimal')}>Atölyeye al</button> : <button className="btn small" onClick={() => open('atolye')}>Atölyeye al</button>}{office && <button className="btn small" onClick={() => open('teklif')}>Teklif ver</button>}</div>}</Card>;
  const late = t.promisedOn && !isClosed(t) && t.promisedOn < today();
  const waits = t.custody === 'WORKSHOP' && isClosed(t) ? waitingDays(t) : 0;
  return (
    <Card title="Atölye" action={<span className="inline"><WorkshopBadges t={t} /></span>}>
      {waits >= notice && notice > 0 && <p className="form-error">{waits} gündür teslim alınmadı, müşteriyi arayın.</p>}
      {t.quoteStatus === 'APPROVED' && d.billableNet > (d.quoteAmount ?? 0) && <p className="form-error">Yansıyacak tutar onaylanan teklifi {money(d.billableNet - (d.quoteAmount ?? 0))} aştı. Müşteriye haber verin.</p>}
      {t.quoteStatus === 'REJECTED' && !isClosed(t) && <p className="form-error">Müşteri teklifi kabul etmedi. Kaydı iptal edip cihazı geri verin.</p>}
      <Facts items={[['Cihaz', t.deviceLabel ?? t.itemName], ['Yanında gelenler', d.accessories], ['Dış durumu', d.conditionNote], ['Yeri', t.shelf], ['Teslim alındı', t.receivedAt && moment(t.receivedAt)], ['Söz verilen gün', t.promisedOn && <span key="p" className={late ? 'neg' : ''}>{day(t.promisedOn)}</span>],
        ['Yedek cihaz', d.loaner && `${d.loaner}${d.loanerReturned ? ' (geri alındı)' : ' (müşteride)'}`], ['Teklif', d.quoteAmount != null && `${money(d.quoteAmount)}, ${{ WAITING: 'cevap bekleniyor', APPROVED: 'onaylandı', REJECTED: 'kabul edilmedi', NONE: '' }[t.quoteStatus]}`], ['Teslim edildi', d.deliveredAt && `${d.deliveredTo}, ${moment(d.deliveredAt)}`]]} />
      <div className="actions">
        {t.custody === 'CUSTOMER' && !isClosed(t) && <button className="btn primary" onClick={() => open(t.deviceId || t.itemName ? 'teslimal' : 'atolye')}>{t.deviceId || t.itemName ? 'Teslim al' : 'Cihazı yaz'}</button>}
        {t.custody === 'WORKSHOP' && isClosed(t) && <button className="btn primary" onClick={() => open('teslim')}>Teslim et</button>}
        {t.custody === 'EXTERNAL' && <button className="btn primary" onClick={() => run('/custody', 'POST', { to: 'WORKSHOP' })}>Dış servisten döndü</button>}
        {t.custody === 'WORKSHOP' && !isClosed(t) && <button className="btn" onClick={() => open('disservis')}>Dış servise gönder</button>}
        {office && !isClosed(t) && <button className="btn" onClick={() => open('teklif')}>{t.quoteStatus === 'NONE' ? 'Teklif ver' : 'Teklifi güncelle'}</button>}
        {t.custody !== 'DELIVERED' && <button className="btn" onClick={() => open('atolye')}>Bilgileri düzenle</button>}
        {t.custody !== 'CUSTOMER' && <Link className="btn" to={`/servis/${t.id}/fis`}>{t.custody === 'DELIVERED' ? 'Teslim fişi' : 'Kabul fişi'}</Link>}
        {t.custody === 'DELIVERED' && <ConfirmButton className="btn quiet" label="Teslimi geri al" confirm="Geri al" question="Cihaz yeniden atölyede görünecek." onConfirm={() => run('/custody', 'POST', { to: 'WORKSHOP' })} />}
      </div>
    </Card>
  );
}

/** Yazdırılan cihaz kabul veya teslim fişi. */
export function Receipt() {
  const { id } = useParams();
  const q = useGet<TicketDetail>(`/tickets/${id}`);
  // Telefonda alınan müşteri imzası servis kaydının eklerinde durur; en sonuncusu fişe basılır
  const files = useGet<FileRow[]>(`/files/TICKET/${id}`).data ?? [];
  const sign = [...files].reverse().find((f) => f.name.startsWith(SIGNATURE));
  const signer = sign?.name.split(' - ')[1];
  return <Page title="Fiş" back={`/servis/${id}`} narrow action={<><Link className="btn small" to={`/servis/${id}/imza`}>{sign ? 'İmzayı yenile' : 'İmza al'}</Link><button className="btn small primary" onClick={() => window.print()}>Yazdır</button></>}><Loaded q={q}>{(d) => {
    const t = d.ticket;
    const out = t.custody === 'DELIVERED';
    return <section className="card receipt">
      <header><div><h2>{d.company.name || 'Firma adı (Ayarlar, Genel)'}</h2><p>{[d.company.address, d.company.phone].filter(Boolean).join(', ')}</p></div><div><b>{t.custody === 'CUSTOMER' ? 'Servis formu' : out ? 'Cihaz teslim fişi' : 'Cihaz kabul fişi'}</b><p>{t.no}</p><p>{moment((out ? d.deliveredAt : t.receivedAt) ?? t.openedAt)}</p></div></header>
      <Facts items={[['Müşteri', t.customerTitle], ['Telefon', d.customerPhone], ['Cihaz', t.deviceLabel ?? t.itemName], ['Şikâyet', t.complaint], ['Yapılan iş', t.custody === 'CUSTOMER' && d.resolution], ['Yanında gelenler', d.accessories ?? 'Yok'], ['Dış durumu', d.conditionNote], ['Söz verilen gün', !out && t.promisedOn && day(t.promisedOn)], ['Tahmini tutar', !out && d.quoteAmount != null && `${money(d.quoteAmount)} + KDV`], ['Yedek cihaz', d.loaner], ['Yapılan işlem', out && (d.resolution ?? 'Onarım yapılmadan iade edildi')], ['Kullanılan parçalar', out && d.parts.map((p) => p.name).join(', ')]]} />
      {d.company.terms && !out && <p className="terms">{d.company.terms}</p>}
      <div className="signs"><div>{t.custody === 'CUSTOMER' ? 'Teknisyen' : 'Teslim eden'}<br /><small>{out ? d.company.name : ''}</small></div><div>{t.custody === 'CUSTOMER' ? 'Müşteri' : 'Teslim alan'}<br /><small>{t.custody === 'CUSTOMER' ? t.customerTitle : out ? d.deliveredTo : d.company.name}</small></div></div>
      {sign && <div className="sign-shot"><img src={`/api/files/${sign.id}`} alt={`${signer ?? 'Müşteri'} imzası`} /><p>Müşteri imzası{signer ? `: ${signer}` : ''}, {moment(sign.createdAt)}</p></div>}
    </section>;
  }}</Loaded></Page>;
}

/** Yeni kayıt ekranında yer seçimi ve kabul bilgileri. */
export function usePlace(initial: Place) {
  const [place, setPlace] = useState<Place>(initial);
  const [v, setV] = useState<Record<string, string>>({});
  const text = (name: string, label: string, hint?: string, type = 'text') => <div className={type === 'date' || name === 'shelf' ? 'cell half field' : 'cell field'}><label htmlFor={name}>{label}</label><input id={name} type={type} value={v[name] ?? ''} maxLength={200} onChange={(e) => setV({ ...v, [name]: e.target.value })} />{hint && <small>{hint}</small>}</div>;
  const ui = (hasDevice: boolean) => <>
    <div className="cell field"><span className="label">Nerede yapılacak?</span><div className="chips">{PLACE.map(([k, l]) => <button key={k} type="button" className={place === k ? 'chip on' : 'chip'} aria-pressed={place === k} onClick={() => setPlace(k)}>{l}</button>)}</div><small>{PLACE.find(([k]) => k === place)![2]}</small></div>
    {place !== 'ON_SITE' && !hasDevice && text('itemName', place === 'CARRY_IN' ? 'Hangi cihaz geldi? *' : 'Hangi cihaz alınacak?', 'Cihaz listesinde yoksa markasını, modelini ve seri nosunu yazın.')}
    {place === 'CARRY_IN' && <>{text('accessories', 'Yanında ne geldi?', 'Güç kablosu, kaset, çanta gibi')}{text('conditionNote', 'Dış durumu', 'Çizik, kırık, eksik parça')}{text('shelf', 'Nereye kondu?')}{text('promisedOn', 'Söz verilen gün', undefined, 'date')}</>}
  </>;
  const body = (hasDevice: boolean) => ({ place, itemName: hasDevice ? null : v.itemName || null, accessories: v.accessories || null, conditionNote: v.conditionNote || null, shelf: v.shelf || null, promisedOn: v.promisedOn || null, loaner: null, loanerReturned: false });
  return { place, ui, body, ok: (hasDevice: boolean) => place !== 'CARRY_IN' || hasDevice || !!v.itemName?.trim() };
}
