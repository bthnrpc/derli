import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { api, type Option, useDefs, useGet } from '../api';
import { fold, parseNumber } from '../format';
import { Card, Page, Tabs } from '../ui';

type Target = 'musteri' | 'urun' | 'cihaz';
/** Alan: [anahtar, ad, başlıkta aranan kelimeler, zorunlu]. Başlık bu kelimelerden biriyle başlıyorsa sütun o alana bağlanır. */
const FIELDS: Record<Target, [string, string, string[], boolean?][]> = {
  musteri: [['title', 'Firma adı', ['firma', 'unvan', 'ünvan', 'musteri', 'müşteri', 'ad'], true], ['taxNo', 'Vergi no', ['vergi no', 'vkn', 'tckn', 'vergi numarasi']], ['taxOffice', 'Vergi dairesi', ['vergi dairesi', 'v.d']],
    ['phone', 'Telefon', ['telefon', 'tel', 'gsm']], ['email', 'E-posta', ['e-posta', 'eposta', 'mail', 'email']], ['city', 'İl', ['il', 'sehir', 'şehir']], ['district', 'İlçe', ['ilce', 'ilçe']], ['address', 'Adres', ['adres']],
    ['paymentDays', 'Vade (gün)', ['vade']], ['note', 'Not', ['not', 'aciklama', 'açıklama']]],
  urun: [['sku', 'Stok kodu', ['stok kodu', 'kod', 'sku'], true], ['name', 'Ürün adı', ['urun', 'ürün', 'ad', 'malzeme'], true], ['type', 'Tür', ['tur', 'tür', 'kategori']], ['unit', 'Birim', ['birim']],
    ['salePrice', 'Satış fiyatı', ['satis fiyati', 'satış fiyatı', 'fiyat', 'satis']], ['vatRate', 'KDV', ['kdv']], ['minStock', 'Uyarı sınırı', ['uyari', 'uyarı', 'min']],
    ['qty', 'Stok miktarı', ['stok miktari', 'stok', 'miktar', 'adet']], ['cost', 'Alış fiyatı', ['alis', 'alış', 'maliyet']]],
  cihaz: [['customer', 'Müşteri', ['musteri', 'müşteri', 'firma'], true], ['brand', 'Marka', ['marka'], true], ['model', 'Model', ['model'], true], ['serialNo', 'Seri no', ['seri'], true],
    ['location', 'Konum', ['konum', 'yer']], ['warrantyUntil', 'Garanti bitiş', ['garanti']]],
};
const NAMES: [Target, string][] = [['musteri', 'Müşteriler'], ['urun', 'Ürünler'], ['cihaz', 'Cihazlar']];
const dateOf = (v: string) => { const m = v.match(/^(\d{1,2})[./-](\d{1,2})[./-](\d{4})$/); return m ? `${m[3]}-${m[2].padStart(2, '0')}-${m[1].padStart(2, '0')}` : /^\d{4}-\d{2}-\d{2}/.test(v) ? v.slice(0, 10) : null; };

/**
 * Excel'den toplu aktarım: hücreler Excel'de seçilip kopyalanır, buraya yapıştırılır. İlk satır başlıktır; sütunlar başlığına göre kendiliğinden eşleşir.
 * Her satır normal kayıt ekranındaki kurallarla tek tek eklenir, hatalı satır atlanır ve nedeni gösterilir.
 */
export function ImportPage() {
  const client = useQueryClient();
  const [target, setTarget] = useState<Target>('musteri');
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState<{ ok: number; errors: [number, string][] } | null>(null);
  const [progress, setProgress] = useState(0);
  const types = useDefs('PRODUCT_TYPE');
  const customers = useGet<Option[]>('/lookup/customers');
  const fields = FIELDS[target];
  const table = text.split(/\r?\n/).filter((l) => l.trim()).map((l) => l.split('\t').map((c) => c.trim()));
  const head = table[0] ?? [];
  // Uzun anahtar kelime önce denenir: "vergi dairesi" sütunu "vergi no" alanına kaymaz
  const column = (keys: string[]) => head.findIndex((h) => [...keys].sort((a, b) => b.length - a.length).some((k) => fold(h).startsWith(fold(k))));
  const map = Object.fromEntries(fields.map(([k, , keys]) => [k, column(keys)]));
  const rows = table.slice(1);
  const missing = fields.filter(([k, , , need]) => need && map[k] < 0).map(([, n]) => n);
  const cell = (r: string[], k: string) => (map[k] >= 0 ? r[map[k]] ?? '' : '');

  const send = async (r: string[]) => {
    const num = (k: string) => parseNumber(cell(r, k));
    if (target === 'musteri') return api('/customers', 'POST', { title: cell(r, 'title'), taxNo: cell(r, 'taxNo') || null, taxOffice: cell(r, 'taxOffice') || null, phone: cell(r, 'phone') || null, email: cell(r, 'email') || null,
      city: cell(r, 'city') || null, district: cell(r, 'district') || null, address: cell(r, 'address') || null, note: cell(r, 'note') || null, withholdingCode: null, paymentDays: num('paymentDays') ?? 30, creditLimit: null, groupId: null, accountingCode: null, active: true });
    if (target === 'urun') {
      const type = types.all.find((t) => fold(t.name) === fold(cell(r, 'type'))) ?? types.all[0];
      if (!type) throw new Error('Ürün türü tanımlı değil');
      const made = await api<{ id: number }>('/products', 'POST', { sku: cell(r, 'sku'), name: cell(r, 'name'), typeId: type.id, unit: cell(r, 'unit') || 'Adet', salePrice: num('salePrice') ?? 0, vatRate: num('vatRate') ?? 20, minStock: num('minStock'), maxStock: 0, accountingCode: null, active: true });
      const qty = num('qty');
      if (qty && qty > 0) await api(`/products/${made.id}/receive`, 'POST', { qty, unitCost: num('cost') ?? 0, note: 'Excel aktarımı, açılış stoğu' });
      return made;
    }
    const customer = (customers.data ?? []).find((c) => fold(c.label) === fold(cell(r, 'customer')));
    if (!customer) throw new Error(`"${cell(r, 'customer')}" adında müşteri yok. Önce müşterileri aktarın`);
    return api('/devices', 'POST', { customerId: customer.id, brand: cell(r, 'brand'), model: cell(r, 'model'), serialNo: cell(r, 'serialNo'), color: false, location: cell(r, 'location') || null, warrantyUntil: dateOf(cell(r, 'warrantyUntil')), maintenanceMonths: null, nextMaintenanceOn: null, active: true });
  };
  const run = async () => {
    setBusy(true);
    setDone(null);
    const errors: [number, string][] = [];
    let ok = 0;
    for (let i = 0; i < rows.length; i++) {
      try { await send(rows[i]); ok++; } catch (e) { errors.push([i + 2, (e as Error).message]); }
      setProgress(i + 1);
    }
    await client.invalidateQueries();
    setDone({ ok, errors });
    setBusy(false);
    setProgress(0);
  };

  return (
    <Page title="Excel'den aktarım" sub="Excel'de başlık satırıyla birlikte hücreleri seçip kopyalayın, aşağıya yapıştırın." back="/ayarlar" narrow>
      <Tabs value={target} onChange={(t) => { setTarget(t); setDone(null); }} options={NAMES} />
      <Card title="Tanınan başlıklar" sub="Sütun sırası önemli değil. Yıldızlılar zorunlu."><p className="muted">{fields.map(([, n, , need]) => (need ? `${n} *` : n)).join(', ')}{target === 'urun' && '. Stok miktarı ve alış fiyatı verilirse açılış stoğu girilir.'}{target === 'cihaz' && '. Müşteri adı kayıtlı müşteriyle birebir aynı olmalı.'}</p></Card>
      <div className="card form"><div className="field cell"><label htmlFor="aktar">Excel'den yapıştırın</label><textarea id="aktar" rows={8} value={text} onChange={(e) => { setText(e.target.value); setDone(null); }} placeholder={fields.map(([, n]) => n).join('\t')} spellCheck={false} /></div></div>
      {rows.length > 0 && (
        <Card title={`${rows.length} satır bulundu`} sub={missing.length ? undefined : 'İlk beş satır aşağıda. Doğru görünüyorsa aktarın.'}>
          {missing.length > 0 && <p className="form-error" role="alert">Şu sütunlar bulunamadı: {missing.join(', ')}. Başlık satırını kontrol edin.</p>}
          {!missing.length && <div className="table-card"><table><thead><tr>{fields.filter(([k]) => map[k] >= 0).map(([k, n]) => <th key={k}>{n}</th>)}</tr></thead>
            <tbody>{rows.slice(0, 5).map((r, i) => <tr key={i}>{fields.filter(([k]) => map[k] >= 0).map(([k]) => <td key={k}>{cell(r, k)}</td>)}</tr>)}</tbody></table></div>}
        </Card>
      )}
      {done && (
        <Card title="Aktarım bitti" sub={`${done.ok} kayıt eklendi${done.errors.length ? `, ${done.errors.length} satır atlandı` : ''}`}>
          {done.errors.map(([n, m]) => <div key={n} className="row"><span className="row-main"><span className="row-title">Satır {n}</span><span className="row-sub neg">{m}</span></span></div>)}
        </Card>
      )}
      <div className="dock"><button className="btn primary" disabled={busy || !rows.length || missing.length > 0} onClick={run}>{busy ? `Aktarılıyor… ${progress} / ${rows.length}` : rows.length ? `${rows.length} satırı aktar` : 'Önce yapıştırın'}</button></div>
    </Page>
  );
}
