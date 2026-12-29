import { useState } from 'react';
import { useDefs, useGet, useSend } from '../../api';
import { day, money, num, today } from '../../format';
import { Card, ConfirmButton, FormPage, Loaded, Page, Row, Table, useSub } from '../../ui';

interface PayRow { personId: number; name: string; identityNo: string | null; sgkNo: string | null; iban: string | null; title: string | null; department: string | null; startedOn: string | null; leftOn: string | null;
  salary: number | null; salaryKind: 'NET' | 'GROSS' | null; payrollNote: string | null; sgkDays: number; absentDays: number; unpaidDays: number; leaveDays: Record<string, number>;
  normal: number; extra: number; overtime: number; restDay: number; holiday: number; settled: 'PAY' | 'LEAVE' | null; earn: number; cut: number; warnings: string[] }
interface Item { id: number; personId: number; personName: string; typeId: number; typeName: string; behavior: 'EARN' | 'CUT'; amount: number; note: string | null; createdBy: string | null }
interface LeaveRow { personId: number; personName: string; typeName: string; fromDay: string; toDay: string; halfDay: boolean; days: number }
interface Data { month: string; workDays: number; workHours: number; leaveTypes: string[]; rows: PayRow[]; items: Item[]; leaves: LeaveRow[]; warnings: number }
interface PayCard { personId: number; name: string; identityNo: string | null; sgkNo: string | null; iban: string | null; salary: number | null; salaryKind: string | null; payrollNote: string | null }

const hours = (v: number) => (v ? num(v) : '');
const days = (v: number) => (v ? num(v) : '');

/**
 * Bordro verileri: program bordro yapmaz; bordroyu hazırlayan mali müşavire her ay gereken bilgiyi tek dosyada verir.
 * Saatler ve günler puantajdan gelir; burada yalnızca o ayın ek ödemesi ve kesintisi ile çalışanın ücret ve kimlik bilgisi yazılır.
 */
export function Payroll() {
  const [month, setMonth] = useState(() => { const d = new Date(); d.setDate(0); return new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 7); });
  const q = useGet<Data>(`/staff/payroll/${month}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const types = useDefs('PAY_ITEM');
  const close = { onSuccess: () => open(null) };
  const d = q.data;
  if (sub === 'ek' && d) return <FormPage title="Ek ödeme ya da kesinti" sub={`${month} ayı için. Bir hesaba yazılmaz; mali müşavire giden dosyada yer alır.`} busy={send.isPending} onClose={() => open(null)}
    fields={[{ name: 'personId', label: 'Çalışan', type: 'pick', required: true, pick: d.rows.map((r) => ({ id: r.personId, label: r.name })) },
      { name: 'typeId', label: 'Tür', type: 'select', required: true, options: types.active.map((t) => ({ value: String(t.id), label: `${t.name} (${t.behavior === 'CUT' ? 'kesinti' : 'ek ödeme'})` })), hint: 'Türler Ayarlar > İnsan kaynakları bölümünden değişir.' },
      { name: 'amount', label: 'Tutar (₺)', type: 'number', required: true }, { name: 'note', label: 'Açıklama' }]}
    onSubmit={(v) => send.mutate({ path: '/staff/payroll/items', body: { ...v, month, typeId: Number(v.typeId) } }, close)} />;
  if (sub?.startsWith('kart-')) return <CardForm id={Number(sub.slice(5))} onClose={() => open(null)} />;
  return (
    <Page title="Bordro verileri" action={<>
      <input type="month" aria-label="Ay" className="small" style={{ width: 170 }} max={today().slice(0, 7)} value={month} onChange={(e) => e.target.value && setMonth(e.target.value)} />
      <a className="btn small primary" href={`/api/staff/payroll/${month}/file`} download>Dosyayı indir</a>
      <button className="btn small" onClick={() => open('ek')}>Ek ödeme ya da kesinti</button></>}
      totals={d ? [['Çalışan', num(d.rows.length)], ['İş günü', num(d.workDays)], ['Eksiği olan', num(d.warnings), d.warnings > 0]] : undefined}>
      <Loaded q={q}>{(x) => <div className="stack">
        <p className="who-note">Bu ekran bordro değildir: ücret, SGK primi ve vergi hesaplanmaz. Bordroyu hazırlayan mali müşavire gereken bilgi buradan tek dosyada iner. Günler ve saatler puantajdan gelir; düzeltme çalışanın puantajında yapılır.</p>
        <Table rows={x.rows} rowKey={(r) => r.personId} to={(r) => `?s=kart-${r.personId}`} csv={`bordro-verileri-${month}`} empty="Bu ay çalışan yok."
          columns={[{ head: 'Çalışan', cell: (r) => <>{r.name}{r.warnings.length > 0 && <small className="neg">{r.warnings.join('; ')}</small>}</>, text: (r) => r.name, sort: (r) => r.name },
            { head: 'SGK günü', num: true, cell: (r) => r.sgkDays, text: (r) => r.sgkDays, sort: (r) => r.sgkDays },
            { head: 'Gelmediği', num: true, cell: (r) => days(r.absentDays), text: (r) => r.absentDays, sort: (r) => r.absentDays },
            { head: 'Ücretsiz izin', num: true, cell: (r) => days(r.unpaidDays), text: (r) => r.unpaidDays },
            { head: 'İzin', cell: (r) => Object.entries(r.leaveDays).map(([k, v]) => `${k} ${num(v)}`).join(', '), text: (r) => Object.entries(r.leaveDays).map(([k, v]) => `${k} ${v}`).join(', ') },
            { head: 'Normal', num: true, cell: (r) => hours(r.normal), text: (r) => r.normal },
            { head: 'Fazla sürelerle', num: true, cell: (r) => hours(r.extra), text: (r) => r.extra },
            { head: 'Fazla çalışma', num: true, cell: (r) => hours(r.overtime), text: (r) => r.overtime },
            { head: 'Hafta tatili', num: true, cell: (r) => hours(r.restDay), text: (r) => r.restDay },
            { head: 'Resmî tatil', num: true, cell: (r) => hours(r.holiday), text: (r) => r.holiday },
            { head: 'Karşılığı', cell: (r) => (r.settled === 'PAY' ? 'Ücret' : r.settled === 'LEAVE' ? 'İzin' : ''), text: (r) => r.settled ?? '' },
            { head: 'Ek ödeme', num: true, cell: (r) => (r.earn ? money(r.earn) : ''), text: (r) => r.earn },
            { head: 'Kesinti', num: true, cell: (r) => (r.cut ? money(r.cut) : ''), text: (r) => r.cut },
            { head: 'Ücret', num: true, cell: (r) => (r.salary != null ? `${money(r.salary)} ${r.salaryKind === 'NET' ? 'net' : 'brüt'}` : ''), text: (r) => r.salary ?? '' }]}
          phone={(r) => ({ title: r.name, sub: [`SGK ${r.sgkDays} gün`, r.absentDays ? `${r.absentDays} gün gelmedi` : null, r.overtime + r.extra ? `${num(r.overtime + r.extra)} sa fazla` : null, ...r.warnings].filter(Boolean).join(', '),
            right: r.salary != null ? money(r.salary) : undefined })} />
        <div className="grid two">
          <Card title="Ek ödemeler ve kesintiler" sub="Prim, yardım, avans, kesinti">
            {x.items.map((i) => <Row key={i.id} title={`${i.personName}, ${i.typeName}`} sub={[i.behavior === 'CUT' ? 'Kesinti' : 'Ek ödeme', i.note].filter(Boolean).join(', ')}
              right={<>{money(i.amount)}<ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${i.personName} için ${money(i.amount)} ${i.typeName.toLocaleLowerCase('tr')} kaydı silinecek.`}
                onConfirm={() => send.mutate({ path: `/staff/payroll/items/${i.id}`, method: 'DELETE' })} /></>} />)}
            {!x.items.length && <p className="muted">Bu ay için kayıt yok.</p>}
          </Card>
          <Card title="İzinler" sub="Ayın içine düşen onaylı izinler; pazar ve resmî tatil sayılmaz">
            {x.leaves.map((l, i) => <Row key={i} title={`${l.personName}, ${l.typeName}`} sub={l.fromDay === l.toDay ? `${day(l.fromDay)}${l.halfDay ? ' (yarım gün)' : ''}` : `${day(l.fromDay)} - ${day(l.toDay)}`} right={`${num(l.days)} gün`} />)}
            {!x.leaves.length && <p className="muted">Bu ay izin yok.</p>}
          </Card>
        </div>
      </div>}</Loaded>
    </Page>
  );
}

function CardForm({ id, onClose }: { id: number; onClose: () => void }) {
  const q = useGet<PayCard>(`/staff/payroll/person/${id}`);
  const send = useSend('Kaydedildi');
  if (!q.data) return <Page title="Bordro bilgisi" onBack={onClose}><Loaded q={q}>{() => null}</Loaded></Page>;
  const c = q.data;
  return <FormPage title="Bordro bilgisi" sub={c.name} busy={send.isPending} onClose={onClose} initial={{ ...c, salaryKind: c.salaryKind ?? 'NET' }}
    fields={[{ name: 'identityNo', label: 'Kimlik numarası', half: true, hint: '11 rakam' }, { name: 'sgkNo', label: 'SGK sicil numarası', half: true },
      { name: 'salary', label: 'Ücret (₺)', type: 'number', half: true }, { name: 'salaryKind', label: 'Ücret türü', type: 'select', half: true, options: [{ value: 'NET', label: 'Net' }, { value: 'GROSS', label: 'Brüt' }] },
      { name: 'iban', label: 'IBAN', hint: 'Ücretin yatacağı hesap' }, { name: 'payrollNote', label: 'Mali müşavire not', type: 'area', hint: 'Örn. engellilik indirimi, emekli, kısmi süreli' }]}
    onSubmit={(v) => send.mutate({ path: `/staff/payroll/person/${id}`, method: 'PUT', body: { ...v, identityNo: v.identityNo ?? '' } }, { onSuccess: onClose })} />;
}
