import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { type Settings, useGet, useSend } from './api';
import type { MailInfo } from './pages/MailSettings';
import { day, money, num, dayOf } from './format';

/** Yazdırılacak belge: teklif, satış ya da fatura. */
export interface DocData {
  kind: string; no: string; date: string | null; extra?: [string, string][];
  customer: { title: string; taxNo?: string | null; taxOffice?: string | null; address?: string | null };
  /** Karşı tarafın başlığı; verilmezse "Müşteri" (satınalma siparişinde "Tedarikçi"). */
  party?: string;
  lines: { description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }[];
  net: number; vat: number; total: number; note?: string | null; totals?: [string, number][];
  /** Verilirse belge sunucuda PDF'e çevrilip e-postayla gönderilebilir. query: PDF adresine, body: gönderim isteğine eklenecekler (ekstrenin tarih aralığı). */
  ref?: { kind: 'INVOICE' | 'SALE' | 'CUSTOMER' | 'GROUP'; id: number; query?: string; body?: Record<string, unknown> }; email?: string | null;
  /** Cari satış olarak tamamlanan işte KDV olmaz: KDV sütunu ve satırı gösterilmez. */
  noVat?: boolean;
  /** Sevk irsaliyesi gibi tutarsız belge: yalnızca ne ve kaç adet yazılır, fiyat ve toplam gösterilmez. */
  noPrices?: boolean;
  /** Verilirse belge kalem tablosu yerine cari hesap ekstresi olarak basılır. */
  statement?: StatementData;
  /** Firma grubunun ekstresi: her firma ayrı bölümdür, sonda grup toplamı yazılır. */
  statements?: { title: string; statement: StatementData }[];
}
export interface StatementData {
  from: string | null; to: string | null; opening: number; debit: number; credit: number; closing: number;
  rows: { date: string; label: string; reference: string | null; note: string | null; debit: number; credit: number; balance: number }[];
  open: { kind: string; no: string; date: string | null; due: string | null; open: number }[];
}

/** Belge görünümleri. Seçim bu tarayıcıda hatırlanır. */
const THEMES: [string, string][] = [['sade', 'Sade'], ['kutulu', 'Kutulu'], ['kalin', 'Kalın'], ['cizgili', 'Çizgili'], ['serit', 'Şerit']];
const KEY = 'derli-belge-gorunum';

/**
 * Belgeyi görünüm seçerek yazdırma penceresi. Kullanıcı kararıyla (19 Aralık 2026) belge düzenleme ve yazdırma açılır pencerede yapılır;
 * kayıt formları yine ayrı sayfadır. PDF, tarayıcının yazdırma penceresindeki "PDF olarak kaydet" ile alınır.
 */
export function PrintButton({ doc, className = 'btn small', label = 'Yazdır / PDF' }: { doc: DocData; className?: string; label?: string }) {
  const [open, setOpen] = useState(false);
  return <><button type="button" data-view className={className} onClick={() => setOpen(true)}>{label}</button>{open && <PrintDialog doc={doc} onClose={() => setOpen(false)} />}</>;
}

function PrintDialog({ doc, onClose }: { doc: DocData; onClose: () => void }) {
  const company = useGet<Settings>('/settings').data;
  const [theme, setTheme] = useState(() => { try { return localStorage.getItem(KEY) ?? 'sade'; } catch { return 'sade'; } });
  const mail = useGet<MailInfo>('/mail/settings', !!doc.ref).data;
  const sent = useGet<{ to: string; sentAt: string; sentBy: string }[]>(`/mail/sent/${doc.ref?.kind}/${doc.ref?.id}`, !!doc.ref);
  const send = useSend('E-posta gönderildi');
  const [form, setForm] = useState(false);
  const [to, setTo] = useState(doc.email ?? '');
  const [message, setMessage] = useState('');
  const pick = (t: string) => { setTheme(t); try { localStorage.setItem(KEY, t); } catch { /* seçim bu oturumda kalır */ } };
  useEffect(() => {
    document.body.classList.add('has-doc');
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    document.addEventListener('keydown', esc);
    return () => { document.body.classList.remove('has-doc'); document.removeEventListener('keydown', esc); };
  }, [onClose]);
  const place = company ? [company.address, company.district, company.city].filter(Boolean).join(', ') : '';
  return createPortal(
    <div className="doc-layer" role="dialog" aria-modal="true" aria-label={`${doc.kind} yazdır`} onPointerDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div className="doc-bar">
        <span className="seg" role="group" aria-label="Görünüm">{THEMES.map(([k, l]) => <button key={k} type="button" aria-pressed={theme === k} onClick={() => pick(k)}>{l}</button>)}</span>
        <span className="doc-bar-right">{doc.ref && <><a className="btn small" href={`/api/mail/pdf/${doc.ref.kind}/${doc.ref.id}?theme=${theme}${doc.ref.query ? `&${doc.ref.query}` : ''}`}>PDF indir</a><button type="button" className="btn small" aria-expanded={form} onClick={() => setForm(!form)}>E-postayla gönder</button></>}<button type="button" data-view className="btn small" onClick={onClose}>Kapat</button><button type="button" data-view className="btn small primary" onClick={() => window.print()}>Yazdır</button></span>
      </div>
      {form && doc.ref && (
        <div className="doc-mail">
          {mail && !mail.ready && <p className="form-error">E-posta ayarı yapılmamış. Yönetici Ayarlar, E-posta bölümünden giden sunucuyu girmeli.</p>}
          <div className="field"><label htmlFor="doc-to">Kime</label><input id="doc-to" type="email" value={to} onChange={(e) => setTo(e.target.value)} placeholder="Müşterinin e-posta adresi" /></div>
          <div className="field"><label htmlFor="doc-msg">İleti</label><textarea id="doc-msg" rows={3} value={message} maxLength={4000} onChange={(e) => setMessage(e.target.value)} placeholder="Boş bırakırsanız kısa bir hazır ileti yazılır. Belge PDF olarak eklenir." /></div>
          <div className="inline"><button type="button" data-view className="btn primary small" disabled={!to.trim() || send.isPending || mail?.ready === false}
            onClick={() => send.mutate({ path: '/mail/send', body: { kind: doc.ref!.kind, id: doc.ref!.id, to: to.trim(), message: message || null, theme, ...doc.ref!.body } }, { onSuccess: () => { setForm(false); sent.refetch(); } })}>{send.isPending ? 'Gönderiliyor…' : 'Gönder'}</button></div>
          {(sent.data ?? []).length > 0 && <p className="muted">Daha önce gönderildi: {sent.data!.slice(0, 3).map((x) => `${x.to} (${dayOf(x.sentAt)})`).join(', ')}</p>}
        </div>
      )}
      <article className={`doc t-${theme}`}>
        <header className="doc-head">
          <div><b className="doc-company">{company?.companyName || 'Firma adı'}</b>
            {place && <p>{place}</p>}
            {(company?.taxOffice || company?.taxNo) && <p>{[company?.taxOffice, company?.taxNo && `VKN ${company.taxNo}`].filter(Boolean).join(', ')}</p>}
            {(company?.phone || company?.email) && <p>{[company?.phone, company?.email].filter(Boolean).join(', ')}</p>}</div>
          <div className="doc-title"><h1>{doc.kind}</h1><p>{doc.no}</p></div>
        </header>
        <section className="doc-meta">
          <div><small>{doc.party ?? 'Müşteri'}</small><b>{doc.customer.title}</b>
            {doc.customer.address && <p>{doc.customer.address}</p>}
            {(doc.customer.taxOffice || doc.customer.taxNo) && <p>{[doc.customer.taxOffice, doc.customer.taxNo && `VKN ${doc.customer.taxNo}`].filter(Boolean).join(', ')}</p>}</div>
          <dl>{([['Tarih', doc.date ? day(doc.date) : ''], ...(doc.extra ?? [])] as [string, string][]).filter(([, v]) => v).map(([k, v]) => <div key={k}><dt>{k}</dt><dd>{v}</dd></div>)}</dl>
        </section>
        {doc.statements ? <>{doc.statements.map((x) => <section key={x.title} className="doc-part"><b>{x.title}</b><StatementBody st={x.statement} /></section>)}
          <section className="doc-foot"><div className="doc-note" /><dl className="doc-totals"><div className="grand"><dt>Grup toplamı</dt><dd>{money(doc.total)}</dd></div></dl></section></>
          : doc.statement ? <StatementBody st={doc.statement} /> : <>
        <table className={doc.noVat ? 'doc-lines no-vat' : 'doc-lines'}>
          <thead><tr><th>Açıklama</th><th className="num">Miktar</th>{!doc.noPrices && <><th className="num">Birim fiyat</th>{!doc.noVat && <th className="num">KDV</th>}<th className="num">Tutar</th></>}</tr></thead>
          <tbody>{doc.lines.map((l, n) => <tr key={n}><td>{l.description}</td><td className="num">{num(l.qty)} {l.unit}</td>{!doc.noPrices && <><td className="num">{money(l.unitPrice)}</td>{!doc.noVat && <td className="num">%{l.vatRate}</td>}<td className="num">{money(l.net)}</td></>}</tr>)}</tbody>
        </table>
        <section className="doc-foot">
          <div className="doc-note">{doc.note && <><small>Not</small><p>{doc.note}</p></>}</div>
          {!doc.noPrices && <dl className="doc-totals">
            {!doc.noVat && <><div><dt>Ara toplam</dt><dd>{money(doc.net)}</dd></div><div><dt>KDV</dt><dd>{money(doc.vat)}</dd></div></>}
            {(doc.totals ?? []).map(([k, v]) => <div key={k}><dt>{k}</dt><dd>{money(v)}</dd></div>)}
            <div className="grand"><dt>Genel toplam</dt><dd>{money(doc.total)}</dd></div>
          </dl>}
        </section>
        {doc.noPrices && <section className="doc-signs"><div>Teslim eden</div><div>Teslim alan (ad, imza, tarih)</div></section>}</>}
      </article>
    </div>, document.body);
}

/** Cari hesap ekstresinin gövdesi: devreden bakiye, hareketler, toplamlar ve istenirse ödenmemiş belgeler. */
function StatementBody({ st }: { st: StatementData }) {
  return <>
    <table className="doc-lines statement">
      <thead><tr><th>Tarih</th><th>İşlem</th><th>Belge / açıklama</th><th className="num">Borç</th><th className="num">Alacak</th><th className="num">Bakiye</th></tr></thead>
      <tbody>
        {st.from && <tr><td /><td><b>Devreden bakiye</b></td><td /><td /><td /><td className="num"><b>{money(st.opening)}</b></td></tr>}
        {st.rows.map((r, n) => <tr key={n}><td>{day(r.date)}</td><td>{r.label}</td><td>{[r.reference, r.note].filter(Boolean).join(', ')}</td><td className="num">{r.debit ? money(r.debit) : ''}</td><td className="num">{r.credit ? money(r.credit) : ''}</td><td className="num">{money(r.balance)}</td></tr>)}
        {!st.rows.length && <tr><td colSpan={6}>Bu aralıkta hareket yok.</td></tr>}
      </tbody>
    </table>
    <section className="doc-foot">
      <div className="doc-note" />
      <dl className="doc-totals">
        <div><dt>Toplam borç</dt><dd>{money(st.debit)}</dd></div><div><dt>Toplam alacak</dt><dd>{money(st.credit)}</dd></div>
        <div className="grand"><dt>{st.closing < 0 ? 'Alacak bakiyesi' : 'Borç bakiyesi'}</dt><dd>{money(Math.abs(st.closing))}</dd></div>
      </dl>
    </section>
    {st.open.length > 0 && <>
      <small style={{ marginTop: 26 }}>Ödenmemiş belgeler</small>
      <table className="doc-lines statement">
        <thead><tr><th>Belge</th><th>No</th><th>Tarih</th><th>Vade</th><th className="num">Kalan</th></tr></thead>
        <tbody>{st.open.map((o, n) => <tr key={n}><td>{o.kind}</td><td>{o.no}</td><td>{o.date ? day(o.date) : ''}</td><td>{o.due ? `${day(o.due)}${o.due < new Date().toISOString().slice(0, 10) ? ' (gecikti)' : ''}` : ''}</td><td className="num">{money(o.open)}</td></tr>)}</tbody>
      </table>
    </>}
  </>;
}
