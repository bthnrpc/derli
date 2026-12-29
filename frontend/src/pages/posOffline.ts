import { useSyncExternalStore } from 'react';
import { api, ApiError } from '../api';

/**
 * Satış noktasının bağlantısız çalışması. Ürün, müşteri ve ödeme yöntemi listeleri her başarılı açılışta bu cihazda saklanır; bağlantı yokken
 * oradan okunur. Bağlantı yokken yapılan satış cihazda bekler ve bağlantı gelince sunucuya gönderilir. Her satışın cihazda üretilmiş bir anahtarı
 * vardır: aynı satış iki kez gönderilse de sunucu bir kez yazar. Bekleyen satış fatura kesmez (fatura numarasını sunucu verir), cari satış olur.
 */
export interface PendingLine { name: string; unit: string; qty: number; price: number }
export interface Pending { key: string; at: string; body: Record<string, unknown>; total: number; customer: string; method: string; lines: PendingLine[]; error?: string }

const QUEUE = 'derli-pos-kuyruk';
const DATA = 'derli-pos-veri-';
const listeners = new Set<() => void>();
let queue: Pending[] = read();

function read(): Pending[] {
  try { const v = JSON.parse(localStorage.getItem(QUEUE) ?? '[]'); return Array.isArray(v) ? v : []; } catch { return []; }
}
function write(next: Pending[]) {
  queue = next;
  try { localStorage.setItem(QUEUE, JSON.stringify(next)); } catch { /* yer yoksa satış bu oturumda bekler */ }
  listeners.forEach((f) => f());
}

export const usePending = () => useSyncExternalStore((f) => { listeners.add(f); return () => { listeners.delete(f); }; }, () => queue);
export const addPending = (p: Pending) => write([...queue, p]);
export const dropPending = (key: string) => write(queue.filter((p) => p.key !== key));
export const newKey = () => (typeof crypto.randomUUID === 'function' ? crypto.randomUUID() : `${Date.now()}-${Math.random().toString(36).slice(2, 12)}`);
/** Bağlantı hatası: istek sunucuya ulaşmadı ya da araya giren vekil sunucuyu bulamadı. */
export const unreachable = (e: unknown) => e instanceof ApiError && (e.status === 0 || e.status === 502 || e.status === 503 || e.status === 504);

export function keep<T>(name: string, data: T) {
  try { localStorage.setItem(DATA + name, JSON.stringify(data)); } catch { /* yer yoksa bağlantısız açılışta liste boş gelir */ }
}
export function kept<T>(name: string): T | undefined {
  try { const v = localStorage.getItem(DATA + name); return v ? (JSON.parse(v) as T) : undefined; } catch { return undefined; }
}

let busy = false;
/** Bekleyen satışları sırayla gönderir. Bağlantı yoksa durur; sunucunun reddettiği satış nedeniyle birlikte listede kalır. Gönderilen satış sayısını döner. */
export async function flush(): Promise<number> {
  if (busy) return 0;
  busy = true;
  let sent = 0;
  try {
    for (const p of [...queue]) {
      try {
        await api('/pos/sales', 'POST', { ...p.body, clientKey: p.key, soldAt: p.at });
        dropPending(p.key);
        sent++;
      } catch (e) {
        if (unreachable(e) || (e instanceof ApiError && e.status === 401)) break;
        write(queue.map((x) => (x.key === p.key ? { ...x, error: (e as Error).message } : x)));
      }
    }
  } finally {
    busy = false;
  }
  return sent;
}
