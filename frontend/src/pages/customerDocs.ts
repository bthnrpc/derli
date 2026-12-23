import { type Invoice, type Me, type TicketRow, useGet } from '../api';
import { money } from '../format';

/**
 * Bir müşterinin tahsilata ya da çeke bağlanabilecek işleri: açık faturalar, satışlar (faturasız tamamlanan ya da henüz faturalanmamış)
 * ve henüz faturalanmamış ücretli servis kayıtları. Değer "TÜR:numara" biçimindedir (INVOICE:12 gibi).
 */
export function useCustomerDocs(customerId: number | null, enabled = true): { value: string; label: string }[] {
  const me = useGet<Me>('/auth/me').data;
  const on = enabled && !!customerId && !!me;
  const satis = on && me!.modules.includes('satis') && me!.access.satis !== 'NONE';
  const servis = on && me!.modules.includes('servis');
  const invoices = useGet<Invoice[]>(`/invoices?customerId=${customerId}`, satis).data ?? [];
  const sales = useGet<{ id: number; no: string; status: string; total: number; net: number; invoiceId: number | null; invoiceStatus: string | null }[]>(`/sales?customerId=${customerId}`, satis).data ?? [];
  const tickets = useGet<TicketRow[]>(`/tickets?customerId=${customerId}`, servis).data ?? [];
  return [{ value: '', label: 'Seçme: en eski borçtan düşülür' },
    ...invoices.filter((i) => i.status === 'ISSUED' && i.openAmount > 0).map((i) => ({ value: `INVOICE:${i.id}`, label: `Fatura ${i.no}, kalan ${money(i.openAmount)}` })),
    ...sales.filter((x) => x.status === 'DONE' || (x.status === 'CONFIRMED' && (x.invoiceId == null || x.invoiceStatus === 'CANCELLED'))).map((x) => ({ value: `SALE:${x.id}`, label: `Satış ${x.no}, ${x.status === 'DONE' ? `${money(x.net)} (cari satış)` : `${money(x.total)} (henüz faturalanmadı)`}` })),
    ...tickets.filter((t) => !t.invoiced && t.status !== 'CANCELLED' && (t.coverage === 'NONE' || t.closedUnbilled)).map((t) => ({ value: `TICKET:${t.id}`, label: `Servis ${t.no} (${t.closedUnbilled ? 'cari servis olarak kapatıldı' : 'henüz faturalanmadı'})` }))];
}

/** "INVOICE:12" değerini sunucunun beklediği iki alana çevirir. */
export const linkOf = (value: unknown) => { const [linkKind, linkId] = String(value ?? '').split(':'); return linkId ? { linkKind, linkId: Number(linkId) } : { linkKind: null, linkId: null }; };
