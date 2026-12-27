import { useState } from 'react';
import { Link } from 'react-router-dom';
import { type Option, useGet, useSend } from '../api';
import { day, fold, money } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Loaded, Page, Picker, Tabs } from '../ui';

interface Account { id: number; name: string; kind: string; active: boolean }
interface Suggestion { kind: 'CUSTOMER' | 'SUPPLIER'; id: number; label: string; invoiceId: number | null; invoiceNo: string | null }
interface Line { id: number; accountId: number; day: string; amount: number; description: string; status: string; matchKind: string | null; matchLabel: string | null; matchLink: string | null; suggestion: Suggestion | null }
interface Board { lines: Line[]; fresh: number; matched: number; ignored: number; suppliers: boolean }
interface Parsed { day: string; amount: number; description: string }

const dateOf = (v: string) => { const m = v.trim().match(/^(\d{1,2})[./-](\d{1,2})[./-](\d{4})/); return m ? `${m[3]}-${m[2].padStart(2, '0')}-${m[1].padStart(2, '0')}` : /^\d{4}-\d{2}-\d{2}/.test(v.trim()) ? v.trim().slice(0, 10) : null; };
/** Ekstredeki tutar: "1.234,56", "-1.234,56", "1.234,56-", "(1.234,56)", "1,234.56" ve sonundaki TL ya da ₺ kabul edilir. Sayı değilse null. */
function amountOf(raw: string): number | null {
  let t = raw.trim().replace(/\s?(TL|TRY|₺)$/i, '').replace(/^₺\s?/, '').replace(/\s/g, '');
  if (!t || !/\d/.test(t)) return null;
  const negative = /^-|-$|^\(.*\)$/.test(t);
  t = t.replace(/^[-+(]|[-)]$/g, '');
  if (!/^[\d.,]+$/.test(t)) return null;
  // Son ayraç ondalık ayracıdır (ardında bir ya da iki rakam varsa); diğerleri binlik ayracıdır
  const m = t.match(/^(.*)[.,](\d{1,2})$/);
  const n = Number(m ? `${m[1].replace(/[.,]/g, '')}.${m[2]}` : t.replace(/[.,]/g, ''));
  return Number.isFinite(n) ? (negative ? -n : n) : null;
}

/**
 * Yapıştırılan ekstreyi satırlara çevirir. Başlık satırı varsa sütunlar adından bulunur (tarih, açıklama, tutar ya da borç ve alacak);
 * yoksa ilk tarih, en uzun yazı ve son sayı kullanılır. Okunamayan satır atlanır ve sayısı gösterilir.
 */
function parse(text: string): { rows: Parsed[]; bad: number } {
  const table = text.split(/\r?\n/).filter((l) => l.trim()).map((l) => l.split(/\t|;/).map((c) => c.trim()));
  if (!table.length) return { rows: [], bad: 0 };
  const head = table[0].map(fold);
  const find = (...keys: string[]) => head.findIndex((h) => keys.some((k) => h.startsWith(k)));
  const hasHead = table[0].every((c) => !dateOf(c));
  const iDate = hasHead ? find('tarih', 'islem tarihi', 'valor') : -1, iText = hasHead ? find('aciklama', 'islem', 'detay') : -1, iAmount = hasHead ? find('tutar', 'islem tutari', 'miktar') : -1;
  const iOut = hasHead ? find('borc', 'cikan', 'giden') : -1, iIn = hasHead ? find('alacak', 'giren', 'gelen') : -1;
  const rows: Parsed[] = [];
  let bad = 0;
  for (const r of hasHead ? table.slice(1) : table) {
    const d = iDate >= 0 ? dateOf(r[iDate] ?? '') : r.map(dateOf).find(Boolean) ?? null;
    const nums = r.map((c) => (dateOf(c) ? null : amountOf(c)));
    let amount: number | null = iAmount >= 0 ? nums[iAmount] : null;
    if (amount == null && (iOut >= 0 || iIn >= 0)) amount = (iIn >= 0 ? nums[iIn] ?? 0 : 0) - Math.abs(iOut >= 0 ? nums[iOut] ?? 0 : 0);
    if (amount == null && !hasHead) amount = [...nums].reverse().find((n) => n != null) ?? null;
    const description = iText >= 0 ? r[iText] ?? '' : [...r].filter((c) => !dateOf(c) && amountOf(c) == null).sort((a, b) => b.length - a.length)[0] ?? '';
    if (!d || !amount || !description) { bad++; continue; }
    rows.push({ day: d, amount, description: description.slice(0, 500) });
  }
  return { rows, bad };
}

/** Banka hareketleri: ekstre yapıştırılarak içe alınır, her satır tahsilat, tedarikçi ödemesi ya da hesap hareketi olarak eşleştirilir. */
export function BankLines() {
  const accounts = useGet<Account[]>('/finance/accounts');
  const [accountId, setAccount] = useState<number | null>(null);
  const [tab, setTab] = useState<'yeni' | 'eslesen' | 'yoksayilan'>('yeni');
  const [text, setText] = useState('');
  const [pasting, setPasting] = useState(false);
  const [openId, setOpenId] = useState<number | null>(null);
  const banks = (accounts.data ?? []).filter((a) => a.active && a.kind === 'BANK');
  const account = accountId ?? banks[0]?.id ?? null;
  const q = useGet<Board>(`/finance/bank?accountId=${account}&f=${tab}`, !!account);
  const send = useSend<{ added: number; skipped: number }>();
  const [info, setInfo] = useState('');
  const parsed = parse(text);
  if (accounts.data && !banks.length) return <Page title="Banka hareketleri" back="/finans" narrow><Card><p className="pad">Önce Finans bölümünden bir banka hesabı ekleyin.</p><div className="actions"><Link className="btn primary" to="/finans">Finans'a git</Link></div></Card></Page>;
  return (
    <Page title="Banka hareketleri" sub="Ekstreyi içe alın, hareketleri eşleştirin" back="/finans" action={<button className="btn primary small" onClick={() => setPasting(!pasting)}>Ekstre içe al</button>}>
      {banks.length > 1 && <div className="field" style={{ maxWidth: 360 }}><label htmlFor="bh-hesap">Hesap</label><Dropdown id="bh-hesap" label="Hesap" value={account} onChange={(v) => setAccount(Number(v))} options={banks.map((a) => ({ id: a.id, label: a.name }))} /></div>}
      {pasting && <Card title="Ekstre içe al" sub="İnternet bankacılığından indirdiğiniz Excel'de hareket satırlarını (başlık satırıyla birlikte) seçip kopyalayın, buraya yapıştırın. Tarih, açıklama ve tutar sütunları kendiliğinden bulunur.">
        <div className="pad stack">
          <textarea rows={7} value={text} placeholder={'Tarih\tAçıklama\tTutar\n24.12.2026\tGelen havale ÇINAR HUKUK BÜROSU\t1.059,00\n24.12.2026\tGiden EFT ABC TONER\t-2.400,00'} onChange={(e) => setText(e.target.value)} />
          {text.trim() && <p className="muted">{parsed.rows.length} hareket okundu{parsed.bad ? `, ${parsed.bad} satır okunamadı (tarihi, tutarı ya da açıklaması yok)` : ''}. Gelen para artı, giden para eksi tutardır. Daha önce içe alınmış satırlar yinelenmez.</p>}
          <div className="actions"><button className="btn" onClick={() => { setPasting(false); setText(''); }}>Vazgeç</button><button className="btn primary" disabled={!parsed.rows.length || send.isPending || !account}
            onClick={() => send.mutate({ path: '/finance/bank/import', body: { accountId: account, rows: parsed.rows.slice(0, 2000) } }, { onSuccess: (r) => { setInfo(`${r.added} hareket içe alındı${r.skipped ? `, ${r.skipped} satır zaten vardı` : ''}.`); setPasting(false); setText(''); setTab('yeni'); } })}>
            {send.isPending ? 'İçe alınıyor…' : `${parsed.rows.length} hareketi içe al`}</button></div>
        </div>
      </Card>}
      {info && <p className="muted">{info}</p>}
      <Tabs value={tab} onChange={setTab} options={[['yeni', 'Eşleştirilecek', q.data?.fresh], ['eslesen', 'Eşleşen', q.data?.matched], ['yoksayilan', 'Yok sayılan', q.data?.ignored]]} />
      <Loaded q={q}>{(b) => <Card>
        {b.lines.map((l) => <BankRow key={l.id} l={l} suppliers={b.suppliers} open={openId === l.id} onOpen={() => setOpenId(openId === l.id ? null : l.id)} />)}
        {!b.lines.length && <p className="muted">{tab === 'yeni' ? 'Eşleştirilecek hareket yok. Ekstre içe alarak başlayın.' : 'Bu listede hareket yok.'}</p>}
      </Card>}</Loaded>
    </Page>
  );
}

function BankRow({ l, suppliers, open, onOpen }: { l: Line; suppliers: boolean; open: boolean; onOpen: () => void }) {
  const incoming = l.amount > 0;
  const s = l.suggestion;
  const [kind, setKind] = useState<'CUSTOMER' | 'SUPPLIER' | 'OTHER'>(s?.kind ?? (incoming ? 'CUSTOMER' : suppliers ? 'SUPPLIER' : 'OTHER'));
  const [partyId, setParty] = useState<number | null>(s?.id ?? null);
  const [invoiceId, setInvoice] = useState<number | null>(s?.invoiceId ?? null);
  const [title, setTitle] = useState(l.description);
  const customers = useGet<Option[]>('/lookup/customers', open && kind === 'CUSTOMER').data ?? [];
  const supplierList = useGet<{ id: number; title: string; active: boolean }[]>('/suppliers', open && kind === 'SUPPLIER').data ?? [];
  const invoices = useGet<{ id: number; no: string; openAmount: number; status: string }[]>(`/invoices?customerId=${partyId}`, open && kind === 'CUSTOMER' && !!partyId).data ?? [];
  const send = useSend('Hareket işlendi');
  const run = (path: string, body: unknown = {}) => send.mutate({ path: `/finance/bank/${l.id}/${path}`, body });
  const quick = () => run('match', { kind: s!.kind, customerId: s!.kind === 'CUSTOMER' ? s!.id : null, supplierId: s!.kind === 'SUPPLIER' ? s!.id : null, invoiceId: s!.invoiceId });
  return (
    <div className="bank-row">
      <div className="bank-main">
        <div><b>{l.description}</b><small>{day(l.day)}</small></div>
        <strong className={incoming ? 'pos' : 'neg'}>{incoming ? '+' : ''}{money(l.amount)}</strong>
      </div>
      {l.status === 'MATCHED' && <p className="muted">{l.matchLink ? <Link className="link-plain" to={l.matchLink}>{l.matchLabel}</Link> : l.matchLabel}</p>}
      {l.status === 'IGNORED' && <div className="actions"><button className="btn small" disabled={send.isPending} onClick={() => run('restore')}>Geri al</button></div>}
      {l.status === 'NEW' && !open && <div className="actions">
        {s && <ConfirmButton className="btn small primary" label={`${s.kind === 'CUSTOMER' ? 'Tahsilat' : 'Ödeme'}: ${s.label}${s.invoiceNo ? `, ${s.invoiceNo}` : ''}`} confirm="İşle" disabled={send.isPending}
          question={`${money(Math.abs(l.amount))} ${s.label} için ${s.kind === 'CUSTOMER' ? `tahsilat olarak${s.invoiceNo ? ` ${s.invoiceNo} numaralı faturaya` : ''}` : 'tedarikçi ödemesi olarak'} işlenecek.`} onConfirm={quick} />}
        <button className="btn small" onClick={onOpen}>{s ? 'Başka şekilde işle' : 'Eşleştir'}</button>
        <ConfirmButton className="btn small quiet" label="Yok say" confirm="Yok say" disabled={send.isPending} question="Bu hareket için kayıt açılmayacak. Programda zaten kaydı olan hareketleri (elle girilmiş tahsilat gibi) yok sayın." onConfirm={() => run('ignore')} />
      </div>}
      {l.status === 'NEW' && open && <div className="stack bank-form">
        <div className="field"><label htmlFor={`bk${l.id}`}>Bu hareket nedir?</label><Dropdown id={`bk${l.id}`} label="Hareketin türü" value={kind} onChange={(v) => { setKind(v as typeof kind); setParty(null); setInvoice(null); }}
          options={[...(incoming ? [{ id: 'CUSTOMER', label: 'Müşteriden tahsilat' }] : suppliers ? [{ id: 'SUPPLIER', label: 'Tedarikçiye ödeme' }] : []), { id: 'OTHER', label: incoming ? 'Başka bir giriş' : 'Başka bir çıkış (masraf, vergi, maaş...)' }]} /></div>
        {kind === 'CUSTOMER' && <Picker label="Müşteri" required options={customers.map((c) => ({ id: c.id, label: c.label }))} value={partyId} onChange={(v) => { setParty(v); setInvoice(null); }} />}
        {kind === 'CUSTOMER' && partyId && invoices.some((i) => i.openAmount > 0) && <div className="field"><label htmlFor={`bi${l.id}`}>Hangi fatura için?</label><Dropdown id={`bi${l.id}`} label="Fatura" value={invoiceId ?? ''} onChange={(v) => setInvoice(v === '' ? null : Number(v))}
          options={[{ id: '', label: 'Belirtme (en eski borçtan düşer)' }, ...invoices.filter((i) => i.openAmount > 0).map((i) => ({ id: i.id, label: `${i.no}, kalan ${money(i.openAmount)}` }))]} /></div>}
        {kind === 'SUPPLIER' && <Picker label="Tedarikçi" required options={supplierList.filter((x) => x.active).map((x) => ({ id: x.id, label: x.title }))} value={partyId} onChange={setParty} />}
        {kind === 'OTHER' && <div className="field"><label htmlFor={`bt${l.id}`}>Açıklama</label><input id={`bt${l.id}`} value={title} maxLength={300} onChange={(e) => setTitle(e.target.value)} /></div>}
        <div className="actions"><button className="btn" onClick={onOpen}>Vazgeç</button><button className="btn primary" disabled={send.isPending || (kind !== 'OTHER' && !partyId) || (kind === 'OTHER' && !title.trim())}
          onClick={() => run('match', { kind, customerId: kind === 'CUSTOMER' ? partyId : null, supplierId: kind === 'SUPPLIER' ? partyId : null, invoiceId: kind === 'CUSTOMER' ? invoiceId : null, title: kind === 'OTHER' ? title : null })}>İşle</button></div>
      </div>}
    </div>
  );
}
