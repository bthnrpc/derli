const moneyFmt = new Intl.NumberFormat('tr-TR', { style: 'currency', currency: 'TRY' });
const numFmt = new Intl.NumberFormat('tr-TR', { maximumFractionDigits: 4 });
const dateFmt = new Intl.DateTimeFormat('tr-TR', { day: 'numeric', month: 'short', year: 'numeric' });
const timeFmt = new Intl.DateTimeFormat('tr-TR', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });

export const money = (v: number) => moneyFmt.format(v);
export const num = (v: number) => numFmt.format(v);
/** "2026-12-17" saat dilimine kaymadan yerel gün olarak okunur. */
export const day = (iso: string | null) => (iso ? dateFmt.format(new Date(iso + 'T00:00')) : '—');
export const moment = (iso: string) => timeFmt.format(new Date(iso));
/** Zaman damgasının yerel günü. Damgayı ilk on harfinden kesmek gece yarısından sonraki ilk saatlerde bir önceki günü gösterir (damga UTC'dir). */
export const dayOf = (iso: string) => dateFmt.format(new Date(iso));
export const duration = (min: number) => {
  const h = Math.floor(min / 60);
  const m = min % 60;
  return [h && `${h} sa`, (m || !h) && `${m} dk`].filter(Boolean).join(' ');
};
export const today = () => {
  const d = new Date();
  return new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 10);
};
export const addYear = (iso: string) => `${Number(iso.slice(0, 4)) + 1}${iso.slice(4) === '-02-29' ? '-02-28' : iso.slice(4)}`;

/** Türkçe sayı girişi: "1.500" bin beş yüz, "1,5" bir buçuk, "1.5" de bir buçuk. Geçersizse null. */
export function parseNumber(text: string): number | null {
  let t = text.trim().replace(/\s/g, '');
  if (t.includes(',')) t = t.replace(/\./g, '').replace(',', '.');
  else if (/^\d{1,3}(\.\d{3})+$/.test(t)) t = t.replace(/\./g, '');
  return /^\d+(\.\d+)?$/.test(t) ? Number(t) : null;
}
export const editNumber = (v: number | null | undefined) => (v == null ? '' : String(v).replace('.', ','));

/** Türkçe karakter duyarsız arama anahtarı. */
export const fold = (s: string) =>
  s.toLocaleLowerCase('tr').replace(/[ışğüöç]/g, (c) => ({ ı: 'i', ş: 's', ğ: 'g', ü: 'u', ö: 'o', ç: 'c' })[c]!);

export type Tone = 'blue' | 'amber' | 'green' | 'red' | 'gray';
export const L = {
  ticketStatus: {
    OPEN: ['Açık', 'blue'], IN_PROGRESS: ['İşlemde', 'amber'], WAITING_PART: ['Parça bekliyor', 'red'],
    COMPLETED: ['Tamamlandı', 'green'], CANCELLED: ['İptal', 'gray'],
  },
  invoiceStatus: { DRAFT: ['Taslak', 'amber'], ISSUED: ['Kesildi', 'green'], CANCELLED: ['İptal', 'gray'] },
  chequeStatus: {
    PORTFOLIO: ['Portföyde', 'blue'], DEPOSITED: ['Bankada', 'amber'], ENDORSED: ['Ciro edildi', 'gray'],
    COLLECTED: ['Tahsil edildi', 'green'], BOUNCED: ['Karşılıksız', 'red'], RETURNED: ['İade edildi', 'gray'],
  },
} as Record<string, Record<string, [string, Tone]>>;
export const T: Record<string, string> = {
  NONE: 'Ücretli', WARRANTY: 'Garanti', CONTRACT: 'Sözleşme', SALE: 'Satış', SERVICE: 'Servis',
  FREE: 'Ücretsiz', PAYMENT: 'Tahsilat',
  PURCHASE: 'Alış', RETURN: 'İade', COUNT: 'Sayım', TRANSFER: 'Şube transferi', RENTAL: 'Kiraya verildi',
  INVOICE: 'Fatura', INVOICE_CANCEL: 'Fatura iptali', SALE_CANCEL: 'Cari satış geri alındı',
  SERVICE_CANCEL: 'Cari servis geri alındı', PAYMENT_CANCEL: 'Tahsilat iptali', REFUND: 'Para iadesi', CARRY: 'Devir', INVOICE_RETURN: 'İade faturası', INVOICE_RETURN_CANCEL: 'İade faturası iptali',
  CHEQUE: 'Çek', NOTE: 'Senet', CHEQUE_RETURN: 'Çek/senet iadesi',
  ADMIN: 'Yönetici', OFFICE: 'Ofis', TECHNICIAN: 'Teknisyen', MEMBER: 'Çalışan',
};
