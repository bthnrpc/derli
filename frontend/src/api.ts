import { useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import { keepPreviousData, useInfiniteQuery, useMutation, useQuery } from '@tanstack/react-query';
import { toast } from './toast';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

const cookie = (name: string) =>
  document.cookie.split('; ').find((c) => c.startsWith(name + '='))?.slice(name.length + 1);

/** Seçili şubeler bu tarayıcıda saklanır; boşsa kullanıcının bütün şubeleri geçerlidir. Sunucu izinli olmayanı yok sayar. */
const BRANCHES = 'derli-sube';
const readBranches = (): number[] => { try { const v = JSON.parse(localStorage.getItem(BRANCHES) ?? '[]'); return Array.isArray(v) ? v.filter((x) => typeof x === 'number') : []; } catch { return []; } };
let branches = readBranches();
const branchListeners = new Set<() => void>();
export const pickedBranches = () => branches;
export const pickBranches = (ids: number[]) => {
  branches = ids;
  try { if (ids.length) localStorage.setItem(BRANCHES, JSON.stringify(ids)); else localStorage.removeItem(BRANCHES); } catch { /* yer yoksa seçim bu oturumda kalır */ }
  branchListeners.forEach((f) => f());
};
export const usePickedBranches = () => useSyncExternalStore((f) => { branchListeners.add(f); return () => { branchListeners.delete(f); }; }, pickedBranches);

export async function api<T = unknown>(path: string, method = 'GET', body?: unknown): Promise<T> {
  if (method !== 'GET' && !cookie('XSRF-TOKEN')) await fetch('/api/auth/csrf');
  let res: Response;
  try {
    res = await fetch('/api' + path, {
      method,
      headers: {
        ...(body === undefined || body instanceof FormData ? {} : { 'Content-Type': 'application/json' }),
        ...(pickedBranches().length ? { 'X-Derli-Sube': pickedBranches().join(',') } : {}),
        ...(method === 'GET' ? {} : { 'X-XSRF-TOKEN': decodeURIComponent(cookie('XSRF-TOKEN') ?? '') }),
      },
      body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, 'Sunucuya ulaşılamadı. Bağlantınızı kontrol edip tekrar deneyin.');
  }
  const text = await res.text();
  if (!res.ok) {
    let message = res.status === 403 ? 'Bu işlem için yetkiniz yok' : 'İşlem tamamlanamadı';
    try {
      message = JSON.parse(text).message || message;
    } catch {
      /* gövde JSON değil, genel mesaj kalır */
    }
    throw new ApiError(res.status, message);
  }
  return (text ? JSON.parse(text) : undefined) as T;
}

export const useGet = <T,>(path: string, enabled = true, every?: number) =>
  useQuery({ queryKey: [path], queryFn: () => api<T>(path), enabled, refetchInterval: every });

/** Sunucunun sayfalı liste cevabı. total süzgece uyan bütün kayıtların sayısıdır; facets süzgeç sayılarını, özetleri ve grup sayılarını taşır. */
export interface PageData<T, F = Record<string, any>> { rows: T[]; total: number; facets: F }
export type PageParams = Record<string, string | number | boolean | null | undefined>;
const queryOf = (params: PageParams) => Object.entries(params).filter(([, v]) => v != null && v !== '' && v !== false).map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`).join('&');

/**
 * Sayfalı liste. KURAL: liste ekranı bütün tabloyu indirmez; arama, süzgeç, sıralama ve gruplama parametre olarak sunucuya gider,
 * kayıtlar sayfa sayfa gelir ("Daha fazla göster" sonraki sayfayı ister). Yeni liste yazarken useGet ile bütün listeyi çekmek yerine bu kullanılır.
 * extras: sayfalardaki tanımlı alan değerleri (kayıt no → alan no → değer). all: dışa aktarma için bütün kayıtları büyük sayfalarla okur.
 */
export function usePage<T, F = Record<string, any>>(path: string, params: PageParams, { size = 50, enabled = true }: { size?: number; enabled?: boolean } = {}) {
  const qs = queryOf(params);
  const url = (page: number, n: number) => `${path}?${qs}${qs ? '&' : ''}page=${page}&size=${n}`;
  const q = useInfiniteQuery({
    queryKey: [path, qs, size], enabled, initialPageParam: 0, placeholderData: keepPreviousData,
    queryFn: ({ pageParam }) => api<PageData<T, F>>(url(pageParam, size)),
    getNextPageParam: (last, all) => (all.reduce((n, p) => n + p.rows.length, 0) < last.total ? all.length : undefined),
  });
  const pages = q.data?.pages;
  const rows = useMemo(() => (pages ?? []).flatMap((p) => p.rows), [pages]);
  const extras = useMemo(() => Object.assign({}, ...(pages ?? []).map((p) => (p.facets as { extra?: object } | undefined)?.extra ?? {})) as Record<number, Record<number, string>>, [pages]);
  return {
    q, rows, extras, total: pages?.[0]?.total ?? 0, facets: pages?.[0]?.facets, ready: q.isSuccess,
    more: q.hasNextPage ? () => { void q.fetchNextPage(); } : undefined, busy: q.isFetchingNextPage,
    all: async () => { const out: T[] = []; for (let p = 0; p < 400; p++) { const d = await api<PageData<T, F>>(url(p, 500)); out.push(...d.rows); if (!d.rows.length || out.length >= d.total) break; } return out; },
  };
}

/** Yazarken her tuşta sunucuya gitmemek için değerin yerleşmesini bekler. */
export function useDebounced<T>(value: T, ms = 300): T {
  const [v, setV] = useState(value);
  useEffect(() => { const t = setTimeout(() => setV(value), ms); return () => clearTimeout(t); }, [value, ms]);
  return v;
}

/** Yazma işlemi: hata mesajını gösterir, başarıda verileri tazeler. */
export function useSend<R = unknown>(success?: string) {
  return useMutation({
    mutationFn: ({ path, method = 'POST', body = {} }: { path: string; method?: string; body?: unknown }) =>
      api<R>(path, method, body),
    onSuccess: () => success && toast(success),
    onError: (e) => toast(e.message, true),
  });
}

// ---- Tipler
/** Yönetici her şeyi yapar; diğer herkesin yetkisi rolünden gelir (access ve perms). */
export type Role = 'ADMIN' | 'USER';
export interface Branch { id: number; companyId: number; name: string; active: boolean }
export interface Company { id: number; name: string; taxNo: string | null; taxOffice: string | null; address: string | null; active: boolean; branches: Branch[] }
/** allowed: kullanıcının seçebileceği şubeler. */
export interface Org { companies: Company[]; allowed: number[] }
export type Level = 'NONE' | 'READ' | 'WRITE' | 'FULL';
/** access: bölüm başına yetki (musteri, servis, stok, satis, satinalma, finans, proje, ik). modules: firmada açık olan ve kullanıcının görebildiği modüller (servis, stok, satis, satinalma, finans, proje, personel). */
/** Borcun yaşı dilimi: borçlu müşterinin son hareketinden bugüne geçen süre. Dilimleri sunucu Ayarlar'daki sınırlardan üretir (adı ve kaçar müşteri). */
export interface Age { key: string; label: string; count: number; amount: number }
export interface Me { id: number; username: string; fullName: string; role: Role; modules: string[]; access: Record<string, Level>; features: string[]; /** Özel izinler (musteri.tahsilat, servis.hepsi gibi). */ perms: string[]; /** Paylaşılan kayıtlarla çalışır; yalnız kendi işini ve mesaisini gören değildir. */ office: boolean; roleName: string;
  /** Deneme sürümündeki firma: kalan gün; süresi dolduysa firma yalnız okunur. Deneme değilse boş. */ trial: { daysLeft: number; expired: boolean; until: string } | null;
  /** Ortak bulutun ana adresi: firmaların yönetildiği yer. */ platform: boolean; email: string | null;
  /** İki adımlı giriş: ON açık, OFF kapalı, MUST firma zorunlu tutuyor ve bu kullanıcı henüz kurmadı. */ twoFactor: 'ON' | 'OFF' | 'MUST' }
export interface Option { id: number; label: string }
export interface DeviceOption extends Option { customerId: number }
export interface ProductOption extends Option { unit: string; stockQty: number; salePrice: number; vatRate: number; tracked: boolean; typeId: number | null }
export interface CodeOption { code: string; name: string; tenths: number }
export type Place = 'ON_SITE' | 'CARRY_IN' | 'PICKUP';
export type TicketStatus = 'OPEN' | 'IN_PROGRESS' | 'WAITING_PART' | 'COMPLETED' | 'CANCELLED';
export interface TicketRow {
  id: number; no: string; customerId: number; customerTitle: string; deviceId: number | null; deviceLabel: string | null;
  type: 'REPAIR' | 'MAINTENANCE' | 'OTHER'; typeId: number; priority: 'NORMAL' | 'URGENT'; status: TicketStatus; complaint: string;
  technicianId: number | null; technicianName: string | null; coverage: 'NONE' | 'WARRANTY' | 'CONTRACT';
  openedAt: string; completedAt: string | null; invoiced: boolean; toInvoice: boolean;
  place: Place; custody: 'CUSTOMER' | 'WORKSHOP' | 'EXTERNAL' | 'DELIVERED'; itemName: string | null; promisedOn: string | null; receivedAt: string | null;
  quoteStatus: 'NONE' | 'WAITING' | 'APPROVED' | 'REJECTED'; shelf: string | null; stageId: number | null; faultGroupId: number | null; stateId: number | null; laborFee: number | null; closedUnbilled: boolean;
}
export interface TicketDetail {
  ticket: TicketRow; customerPhone: string | null; customerAddress: string | null; deviceLocation: string | null;
  deviceColor: boolean; resolution: string | null; laborCovered: boolean; partsCovered: boolean; laborRate: number;
  invoiceId: number | null; totalMinutes: number; billableNet: number;
  accessories: string | null; conditionNote: string | null; deliveredAt: string | null; deliveredTo: string | null; loaner: string | null; loanerReturned: boolean;
  quoteAmount: number | null; quoteNote: string | null; company: { name: string; phone: string; address: string; terms: string };
  /** Cari servis olarak kapatıldıysa müşteriye yazılan KDV'siz borç. */
  unbilledAmount: number | null; siteName: string | null;
  parts: { id: number; name: string; qty: number; unit: string; unitPrice: number; net: number }[];
  work: { id: number; userId: number; userName: string; date: string; minutes: number; note: string | null }[];
  events: { at: string; by: string; message: string }[];
}
export interface Customer {
  id: number; title: string; taxNo: string | null; taxOffice: string | null; phone: string | null; email: string | null;
  city: string | null; address: string | null; note: string | null; withholdingCode: string | null; paymentDays: number;
  creditLimit: number | null; groupId: number | null; district: string | null; accountingCode: string | null; active: boolean; balance: number; overdue: number;
  /** Hesabındaki en yeni borç ya da tahsilatın tarihi; yalnızca müşteri listesinde dolar. */
  lastMove?: string | null;
  firmGroupId: number | null; firmGroupName: string | null; sourceId: number | null; referrerId: number | null; referrerName: string | null; wonById: number | null; wonByName: string | null; alias: string | null;
}
export interface FirmGroup { id: number; name: string; count: number }
/** open: şubenin belgelerinde kalan borç. */
export interface CustomerSite { id: number; customerId: number; name: string; address: string | null; district: string | null; city: string | null; payAccount: string | null; active: boolean; open: number; devices: number }
export interface CustomerContact { id: number; siteId: number | null; siteName: string | null; name: string; role: string | null; phone: string | null; email: string | null }
export interface SiteOption extends Option { customerId: number }
export interface LedgerRow {
  id: number; date: string; type: string; method: string | null; debit: number; credit: number; balance: number; reference: string | null; note: string | null;
  senderAccount: string | null; cancelled: boolean;
}
export interface Device {
  id: number; customerId: number; customerTitle: string; brand: string; model: string; serialNo: string; color: boolean;
  location: string | null; warrantyUntil: string | null; maintenanceMonths: number | null; nextMaintenanceOn: string | null; active: boolean; ownership: 'CUSTOMER' | 'RENTED' | 'RETURNED'; productId: number | null;
  siteId: number | null; siteName: string | null; origin: 'SOLD' | 'OTHER' | null; boughtFrom: string | null; saleId: number | null; saleNo: string | null;
}
export interface Reading { id: number; readOn: string; bw: number; color: number; createdBy: string }
export interface Product {
  id: number; sku: string; name: string; typeId: number; unit: string; salePrice: number; vatRate: number; stockQty: number;
  avgCost: number; minStock: number | null; maxStock: number; active: boolean; warnAt: number; low: boolean; accountingCode: string | null;
  /** Stoğu tutulur mu; hizmet türü kalemde kapalıdır. */
  tracked: boolean;
  /** Şube seçiliyken seçili şubelerdeki miktar. */
  hereQty?: number | null;
}
export interface StockMove {
  id: number; type: string; qty: number; unitCost: number; balanceAfter: number; reference: string | null; note: string | null;
  createdAt: string; createdBy: string;
}
export interface Contract {
  id: number; deviceId: number; deviceLabel: string; customerId: number; customerTitle: string; startOn: string; endOn: string;
  monthlyFee: number; includedBw: number; includedColor: number; bwPrice: number; colorPrice: number; vatRate: number;
  coversLabor: boolean; coversParts: boolean; active: boolean; lastPeriod: string | null; typeId: number | null;
}
export interface BillingPreview {
  period: string; readOn: string; fromBw: number; toBw: number; fromColor: number; toColor: number; net: number;
  bw: { used: number; billable: number }; color: { used: number; billable: number };
}
export interface Invoice {
  id: number; no: string | null; customerId: number; customerTitle: string; customerTaxNo: string | null; customerTaxOffice: string | null;
  customerAddress: string | null; status: 'DRAFT' | 'ISSUED' | 'CANCELLED'; source: string; sourceRef: string | null;
  issueDate: string | null; dueDate: string | null; withholdingCode: string | null; withholdingTenths: number; net: number;
  vat: number; withheld: number; payable: number; openAmount: number; siteName?: string | null;
  lines: { description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }[];
}
export interface Cheque {
  id: number; customerId: number; customerTitle: string; kind: 'CHEQUE' | 'NOTE'; serialNo: string; bank: string | null;
  drawer: string | null; amount: number; receivedOn: string; dueOn: string; status: string; endorsedTo: string | null;
  note: string | null; next: string[];
}
export interface User { id: number; username: string; fullName: string; role: Role; active: boolean; roleId: number; roleName: string; branchIds: number[]; email: string | null }
export interface Dashboard {
  myTasks: number; myLateTasks: number; inWorkshop: number; toDeliver: number; open: number; unassigned: number; urgent: number; waitingPart: number;
  maintenance: { deviceId: number; customerId: number; customerTitle: string; device: string; dueOn: string }[];
  office: null | {
    toInvoice: number; draftInvoices: number; contractsToBill: number; receivable: number; overdue: number;
    payable: number; cash: number; expiringDocuments: number; leaveRequests: number; people: number; projects: number;
    lowStock: { id: number; name: string; stockQty: number; minStock: number; suggested: number }[];
    lowStockCount: number; sales: { month: string; amount: number }[]; customers: number; products: number; plans: number;
    cheques: { id: number; customerTitle: string; serialNo: string; amount: number; dueOn: string }[];
  };
}
export interface Given {
  date: string; source: 'SALE' | 'SERVICE' | 'CONTRACT' | 'FREE'; document: string; invoiceId: number | null; ticketId: number | null; saleId: number | null;
  name: string; qty: number; unit: string; amount: number;
}
export type DefinitionKind = 'PRODUCT_TYPE' | 'UNIT' | 'TICKET_TYPE' | 'PAYMENT_METHOD' | 'CUSTOMER_GROUP' | 'TASK_TYPE' | 'EXPENSE_TYPE' | 'LEAVE_TYPE' | 'DOCUMENT_TYPE' | 'EMPLOYMENT_TYPE' | 'CONTRACT_TYPE' | 'WORKSHOP_STAGE' | 'FAULT_GROUP' | 'KB_TOPIC' | 'CUSTOMER_SOURCE' | 'REQUEST_TYPE' | 'LEAD_STAGE' | 'LEAD_LOST_REASON' | 'HELP_TYPE' | 'WORK_PLACE' | 'PAY_ITEM' | 'RECRUIT_STAGE' | 'PERF_CRITERION';
/** cash: ödeme yöntemi bir kasaya (nakit) bağlı. */
export interface Definition { id: number; kind: DefinitionKind; name: string; behavior: string | null; sort: number; active: boolean; used: boolean; cash: boolean | null }
export interface Settings {
  companyName: string; hourlyRate: number; laborVatRate: number; lowStockDefault: number; maintenanceNoticeDays: number; chequeNoticeDays: number; paymentDays: number;
  taxNo: string; taxOffice: string; address: string; district: string; city: string; phone: string; email: string; einvoicePrefix: string; serviceAccountingCode: string;
  documentNoticeDays: number; uncollectedDays: number; workshopTerms: string; vatRates: string; agingMonths: string;
}
/** Ayarlar'daki geçerli KDV oranları; kayıttaki eski oran listede yoksa o da seçenek olarak kalır. */
export function useVatRates(keep?: number | null) {
  const raw = useGet<Settings>('/settings').data?.vatRates ?? '0,1,10,20';
  const rates = raw.split(',').map((x) => Number(x.trim())).filter((x) => !Number.isNaN(x));
  if (keep != null && !rates.includes(keep)) rates.push(keep);
  return rates.sort((a, b) => a - b).map((r) => ({ value: String(r), label: `%${r}` }));
}
export interface FileRow { id: number; userId: number; userName: string; name: string; contentType: string; size: number; createdAt: string }
export interface CommentRow { id: number; userId: number; userName: string; body: string; createdAt: string }
export const isOffice = (me: Me) => me.office;
/** Özel izin: uygulamanın içindeki tek bir iş (tahsilat girer, fatura keser, bütün kayıtları görür). */
export const may = (me: Me | undefined, perm: string) => !!me?.perms.includes(perm);
/** Oturumdaki kullanıcının özel izni; düğme ve sekme gizlemek için. Asıl denetim sunucudadır. */
export const useMay = (perm: string) => may(useGet<Me>('/auth/me').data, perm);
export const can = (me: Me, area: string) => me.access[area] !== 'NONE';
export const canWrite = (me: Me, area: string) => me.access[area] === 'WRITE' || me.access[area] === 'FULL';

/** Müşterinin tanımladığı liste. options: formda seçilebilecekler, name: eski kayıtlarda pasif olanın da adı. */
export function useDefs(kind: DefinitionKind) {
  const q = useGet<Definition[]>('/lookup/definitions');
  const all = (q.data ?? []).filter((d) => d.kind === kind);
  return {
    ready: q.isSuccess, all, active: all.filter((d) => d.active),
    options: all.filter((d) => d.active).map((d) => ({ value: String(d.id), label: d.name })),
    name: (id: number | null) => all.find((d) => d.id === id)?.name ?? '',
    get: (id: number | null | string) => all.find((d) => String(d.id) === String(id)),
  };
}

/** Birden fazla şube varsa şube adlarını döner; tek şubede null, böylece şube hiçbir yerde görünmez. */
export function useBranchNames(): Record<number, string> | null {
  const org = useGet<Org>('/org').data;
  if (!org) return null;
  const all = org.companies.flatMap((c) => c.branches.map((b): [number, string] => [b.id, (org.companies.length > 1 ? `${c.name}, ` : '') + b.name]));
  return all.length > 1 ? Object.fromEntries(all) : null;
}
