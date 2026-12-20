import { useState } from 'react';
import { type TicketRow, useGet, useSend } from '../api';
import { Card, ConfirmButton, FormPage, Row } from '../ui';

export type Category = 'OPEN' | 'IN_PROGRESS' | 'WAITING_PART' | 'COMPLETED' | 'CANCELLED';
export interface TicketState { id: number; name: string; category: Category; sort: number; active: boolean; used: boolean }
interface Workflow { states: TicketState[]; transitions: { fromId: number; toId: number }[] }

/** Durumun sınıfı: programın kuralları buna bakar (kapanınca fatura, iptal, yeniden açma). Ad ve renk buradan gelir. */
export const CATEGORY: Record<Category, [string, string, string]> = {
  OPEN: ['Açık', 'gray', 'Yeni açılan kayıt bu sınıftaki ilk durumla başlar'], IN_PROGRESS: ['İşlemde', 'blue', 'Üzerinde çalışılıyor'], WAITING_PART: ['Beklemede', 'amber', 'Parça, onay ya da müşteri bekleniyor'],
  COMPLETED: ['Tamamlandı', 'green', 'İş bitti; faturalanabilir, cihaz teslim edilebilir'], CANCELLED: ['İptal', 'red', 'Kayıt kapandı, yeniden açılamaz'],
};
/** Programın izin verdiği sınıf geçişleri; Ayarlar'da bunların dışı işaretlenemez. */
const possible = (from: Category, to: Category) => from === to || (from === 'COMPLETED' ? to === 'IN_PROGRESS' : from !== 'CANCELLED' && to !== 'OPEN');

/** Servis kaydının durumları ve geçişleri (Ayarlar'dan tanımlanır). */
export function useTicketStates() {
  const q = useGet<Workflow>('/tickets/states');
  const states = q.data?.states ?? [];
  const of = (t: TicketRow) => states.find((s) => s.id === t.stateId);
  return {
    ready: !!q.data, states, transitions: q.data?.transitions ?? [],
    name: (t: TicketRow) => of(t)?.name ?? CATEGORY[t.status as Category][0],
    tone: (t: TicketRow) => CATEGORY[t.status as Category][1],
    /** Bu kayıttan geçilebilecek durumlar. */
    next: (t: TicketRow) => states.filter((s) => s.active && s.id !== t.stateId && (t.stateId == null ? possible(t.status as Category, s.category) : (q.data?.transitions ?? []).some((x) => x.fromId === t.stateId && x.toId === s.id))),
  };
}

export function StateBadge({ t }: { t: TicketRow }) {
  const s = useTicketStates();
  return <span className={`badge ${s.tone(t)}`}>{s.name(t)}</span>;
}

/** Ayarlar, Teknik servis: durum listesi ve "hangi durumdan hangisine geçilir" tablosu. */
export function TicketWorkflow({ admin, sub, onOpen }: { admin: boolean; sub: string | null; onOpen: (s: string | null) => void }) {
  const q = useGet<Workflow>('/tickets/states');
  const send = useSend('Kaydedildi');
  const [draft, setDraft] = useState<Set<string> | null>(null);
  if (!q.data) return null;
  const { states, transitions } = q.data;
  if (sub?.startsWith('durum:')) {
    const s = states.find((x) => String(x.id) === sub.slice(6));
    return <FormPage title={s ? s.name : 'Yeni durum'} busy={send.isPending} onClose={() => onOpen(null)} initial={s ?? { category: 'IN_PROGRESS', sort: (states[states.length - 1]?.sort ?? 0) + 10, active: true }}
      fields={[{ name: 'name', label: 'Durumun adı', required: true, hint: 'Örn. Yerinde işlemde, Onay bekliyor, Test ediliyor' },
        { name: 'category', label: 'Sınıfı', type: 'select', options: (Object.keys(CATEGORY) as Category[]).map((c) => ({ value: c, label: `${CATEGORY[c][0]}: ${CATEGORY[c][2]}` })), hint: 'Program kuralları sınıfa bakar: yalnızca "Tamamlandı" sınıfındaki kayıt faturalanır.' },
        { name: 'sort', label: 'Sıra', type: 'int', half: true }, { name: 'active', label: 'Kullanımda', type: 'check', half: true }]}
      onSubmit={(v) => send.mutate({ path: s ? `/tickets/states/${s.id}` : '/tickets/states', method: s ? 'PUT' : 'POST', body: { ...v, active: !!v.active, sort: Number(v.sort ?? 0) } }, { onSuccess: () => onOpen(null) })}
      extra={s && !s.used ? <ConfirmButton className="btn danger" label="Durumu sil" confirm="Sil" question={`"${s.name}" silinsin mi?`} onConfirm={() => send.mutate({ path: `/tickets/states/${s.id}`, method: 'DELETE' }, { onSuccess: () => onOpen(null) })} /> : undefined} />;
  }
  const key = (a: number, b: number) => `${a}>${b}`;
  const on = draft ?? new Set(transitions.map((x) => key(x.fromId, x.toId)));
  const toggle = (k: string) => { const n = new Set(on); if (n.has(k)) n.delete(k); else n.add(k); setDraft(n); };
  const live = states.filter((s) => s.active);
  return <>
    <Card title="Servis kaydının durumları" sub="Kaydın başlığındaki durum kutusunda bu adlar görünür" action={admin && <button className="btn small" onClick={() => onOpen('durum:yeni')}>Durum ekle</button>}>
      {states.map((s) => <Row key={s.id} faded={!s.active} onClick={admin ? () => onOpen(`durum:${s.id}`) : undefined} title={s.name} sub={`Sınıfı: ${CATEGORY[s.category][0]}${s.active ? '' : ', kullanımda değil'}`} right={<span className={`badge ${CATEGORY[s.category][1]}`}>{CATEGORY[s.category][0]}</span>} />)}
    </Card>
    <Card title="Durumlar arası geçişler" sub="Satırdaki durumdan sütundaki duruma geçilebiliyorsa işaretli. Gri kutular programın izin vermediği geçişlerdir." action={admin && draft && <><button className="btn small quiet" onClick={() => setDraft(null)}>Vazgeç</button>
      <button className="btn small primary" disabled={send.isPending} onClick={() => send.mutate({ path: '/tickets/states/transitions', method: 'PUT', body: [...on].map((k) => ({ fromId: Number(k.split('>')[0]), toId: Number(k.split('>')[1]) })) }, { onSuccess: () => setDraft(null) })}>Geçişleri kaydet</button></>}>
      <div className="scroll-x"><table className="matrix"><thead><tr><th>Buradan ↓ buraya →</th>{live.map((s) => <th key={s.id}>{s.name}</th>)}</tr></thead>
        <tbody>{live.map((a) => <tr key={a.id}><th>{a.name}</th>{live.map((b) => <td key={b.id}>{a.id === b.id ? '' : <input type="checkbox" aria-label={`${a.name} durumundan ${b.name} durumuna`} disabled={!admin || !possible(a.category, b.category)} checked={on.has(key(a.id, b.id))} onChange={() => toggle(key(a.id, b.id))} />}</td>)}</tr>)}</tbody></table></div>
    </Card>
  </>;
}
