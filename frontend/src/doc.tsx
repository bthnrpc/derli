import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { type Settings, useGet, useSend } from './api';
import type { MailInfo } from './pages/MailSettings';
import { day, money, num } from './format';

/** Yazdırılacak belge: teklif, satış ya da fatura. */
export interface DocData {
  kind: string; no: string; date: string | null; extra?: [string, string][];
  customer: { title: string; taxNo?: string | null; taxOffice?: string | null; address?: string | null };
  lines: { description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }[];
  net: number; vat: number; total: number; note?: string | null; totals?: [string, number][];
  /** Verilirse belge sunucuda PDF'e çevrilip e-postayla gönderilebilir. */
  ref?: { kind: 'INVOICE' | 'SALE'; id: number }; email?: string | null;
}

/** Belge görünümleri. Seçim bu tarayıcıda hatırlanır. */
const THEMES: [string, string][] = [['sade', 'Sade'], ['kutulu', 'Kutulu'], ['kalin', 'Kalın'], ['cizgili', 'Çizgili'], ['serit', 'Şerit']];
const KEY = 'derli-belge-gorunum';

/**
 * Belgeyi görünüm seçerek yazdırma penceresi. Kullanıcı kararıyla (19 Aralık 2026) belge düzenleme ve yazdırma açılır pencerede yapılır;
 * kayıt formları yine ayrı sayfadır. PDF, tarayıcının yazdırma penceresindeki "PDF olarak kaydet" ile alınır.
 */
export function PrintButton({ doc, className = 'btn small' }: { doc: DocData; className?: string }) {
  const [open, setOpen] = useState(false);
  return <><button type="button" className={className} onClick={() => setOpen(true)}>Yazdır / PDF</button>{open && <PrintDialog doc={doc} onClose={() => setOpen(false)} />}</>;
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
        <span className="doc-bar-right">{doc.ref && <><a className="btn small" href={`/api/mail/pdf/${doc.ref.kind}/${doc.ref.id}?theme=${theme}`}>PDF indir</a><button type="button" className="btn small" aria-expanded={form} onClick={() => setForm(!form)}>E-postayla gönder</button></>}<button type="button" className="btn small" onClick={onClose}>Kapat</button><button type="button" className="btn small primary" onClick={() => window.print()}>Yazdır</button></span>
      </div>
      {form && doc.ref && (
        <div className="doc-mail">
          {mail && !mail.ready && <p className="form-error">E-posta ayarı yapılmamış. Yönetici Ayarlar, E-posta bölümünden giden sunucuyu girmeli.</p>}
          <div className="field"><label htmlFor="doc-to">Kime</label><input id="doc-to" type="email" value={to} onChange={(e) => setTo(e.target.value)} placeholder="Müşterinin e-posta adresi" /></div>
          <div className="field"><label htmlFor="doc-msg">İleti</label><textarea id="doc-msg" rows={3} value={message} maxLength={4000} onChange={(e) => setMessage(e.target.value)} placeholder="Boş bırakırsanız kısa bir hazır ileti yazılır. Belge PDF olarak eklenir." /></div>
          <div className="inline"><button type="button" className="btn primary small" disabled={!to.trim() || send.isPending || mail?.ready === false}
            onClick={() => send.mutate({ path: '/mail/send', body: { kind: doc.ref!.kind, id: doc.ref!.id, to: to.trim(), message: message || null, theme } }, { onSuccess: () => { setForm(false); sent.refetch(); } })}>{send.isPending ? 'Gönderiliyor…' : 'Gönder'}</button></div>
          {(sent.data ?? []).length > 0 && <p className="muted">Daha önce gönderildi: {sent.data!.slice(0, 3).map((x) => `${x.to} (${day(x.sentAt.slice(0, 10))})`).join(', ')}</p>}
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
          <div><small>Müşteri</small><b>{doc.customer.title}</b>
            {doc.customer.address && <p>{doc.customer.address}</p>}
            {(doc.customer.taxOffice || doc.customer.taxNo) && <p>{[doc.customer.taxOffice, doc.customer.taxNo && `VKN ${doc.customer.taxNo}`].filter(Boolean).join(', ')}</p>}</div>
          <dl>{([['Tarih', doc.date ? day(doc.date) : ''], ...(doc.extra ?? [])] as [string, string][]).filter(([, v]) => v).map(([k, v]) => <div key={k}><dt>{k}</dt><dd>{v}</dd></div>)}</dl>
        </section>
        <table className="doc-lines">
          <thead><tr><th>Açıklama</th><th className="num">Miktar</th><th className="num">Birim fiyat</th><th className="num">KDV</th><th className="num">Tutar</th></tr></thead>
          <tbody>{doc.lines.map((l, n) => <tr key={n}><td>{l.description}</td><td className="num">{num(l.qty)} {l.unit}</td><td className="num">{money(l.unitPrice)}</td><td className="num">%{l.vatRate}</td><td className="num">{money(l.net)}</td></tr>)}</tbody>
        </table>
        <section className="doc-foot">
          <div className="doc-note">{doc.note && <><small>Not</small><p>{doc.note}</p></>}</div>
          <dl className="doc-totals">
            <div><dt>Ara toplam</dt><dd>{money(doc.net)}</dd></div><div><dt>KDV</dt><dd>{money(doc.vat)}</dd></div>
            {(doc.totals ?? []).map(([k, v]) => <div key={k}><dt>{k}</dt><dd>{money(v)}</dd></div>)}
            <div className="grand"><dt>Genel toplam</dt><dd>{money(doc.total)}</dd></div>
          </dl>
        </section>
      </article>
    </div>, document.body);
}
