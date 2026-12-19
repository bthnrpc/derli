import { useState } from 'react';
import { useGet, useSend } from '../../api';
import { day, num, today } from '../../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Row } from '../../ui';
import type { Rules } from './types';

const DAYS = ['Pazartesi', 'Salı', 'Çarşamba', 'Perşembe', 'Cuma', 'Cumartesi', 'Pazar'];
interface MonthHours { month: string; workDays: number; workHours: number; holidays: string[] }

/** Şirketin çalışma düzeni. Aylık iş günü ve saat elle girilmez, buradan hesaplanır. */
export function WorkRules({ admin, sub, onOpen }: { admin: boolean; sub: string | null; onOpen: (s: string | null) => void }) {
  const q = useGet<Rules>('/staff/rules');
  const [year, setYear] = useState(Number(today().slice(0, 4)));
  const months = useGet<MonthHours[]>(`/staff/year/${year}`);
  const send = useSend('Çalışma düzeni kaydedildi');
  const r = q.data;
  if (!r) return <Loaded q={q}>{() => null}</Loaded>;
  const c = r.calendar;
  const save = (body: Rules, done?: () => void) => send.mutate({ path: '/staff/rules', method: 'PUT', body }, { onSuccess: done });
  const close = () => onOpen(null);
  if (sub === 'duzen') {
    const fields: FieldSpec[] = [
      ...DAYS.map((d, i): FieldSpec => ({ name: `d${i}`, label: d, type: 'number', required: true, half: true, section: i === 0 ? 'Hangi gün kaç saat çalışılır? (mola hariç)' : undefined, hint: i === 5 ? 'Yarım gün çalışıyorsanız örneğin 4 yazın.' : undefined })),
      { name: 'breakMinutes', label: 'Günlük mola (dakika)', type: 'int', required: true, half: true, hint: '6 saatten uzun çalışmada giriş çıkıştan düşülür.' },
      { name: 'officialHolidays', label: 'Resmî tatillerde çalışılmaz', type: 'check', hint: 'Dinî bayramlar ve arife yarım günleri her yıl kendiliğinden hesaplanır.' },
      { name: 'weeklyLimitHours', label: 'Haftalık yasal süre (saat)', type: 'number', required: true, half: true, section: 'Fazla mesai', hint: 'Üstü fazla mesaidir. İş Kanunu: 45' },
      { name: 'yearlyOvertimeLimit', label: 'Yıllık mesai sınırı (saat)', type: 'number', required: true, half: true, hint: 'Aşılınca uyarılırsınız. İş Kanunu: 270' },
      { name: 'overtimeMode', label: 'Fazla mesainin karşılığı', type: 'select', options: [{ value: 'PAY', label: 'Ücret olarak ödenir' }, { value: 'LEAVE', label: 'İzin olarak kullandırılır' }], hint: 'Önerilen seçimdir. Her ay kapanışında kişi bazında değiştirebilirsiniz. İzin için çalışanın yazılı isteği gerekir.' },
      { name: 'overtimeRate', label: 'Fazla mesai katsayısı', type: 'number', required: true, half: true, hint: '1,5 = yüzde 50 zamlı' },
      { name: 'extraRate', label: 'Fazla süreli çalışma katsayısı', type: 'number', required: true, half: true, hint: 'Haftalık düzeninizle yasal süre arası, ör. 40-45 saat' },
      { name: 'restDayRate', label: 'Pazar çalışması katsayısı', type: 'number', required: true, half: true, hint: 'Çoğu firma daha yüksek uygular, müşavirinize sorun.' },
      { name: 'holidayRate', label: 'Resmî tatil çalışması katsayısı', type: 'number', required: true, half: true, hint: '1 = aylık maaşa ek bir yevmiye' },
    ];
    return <FormPage title="Çalışma düzeni" sub="Puantaj ve yeni planlar bunu kullanır" busy={send.isPending} onClose={close} fields={fields} initial={{ ...r, ...c, ...Object.fromEntries(c.week.map((h, i) => [`d${i}`, h])) }}
      onSubmit={(v) => save({ breakMinutes: v.breakMinutes, overtimeRate: v.overtimeRate, extraRate: v.extraRate, restDayRate: v.restDayRate, holidayRate: v.holidayRate, overtimeMode: v.overtimeMode,
        calendar: { ...c, week: DAYS.map((_, i) => v[`d${i}`] as number), officialHolidays: v.officialHolidays, weeklyLimitHours: v.weeklyLimitHours, yearlyOvertimeLimit: v.yearlyOvertimeLimit } }, close)} />;
  }
  if (sub === 'kapali')
    return <FormPage title="Kapalı gün ekle" sub="İdari izin, köprü günü gibi firmaya özel tatil" submit="Ekle" busy={send.isPending} onClose={close}
      fields={[{ name: 'date', label: 'Gün', type: 'date', required: true, half: true }, { name: 'part', label: 'Ne kadarı?', type: 'select', half: true, options: [{ value: '1', label: 'Tam gün' }, { value: '0.5', label: 'Yarım gün' }] }, { name: 'name', label: 'Açıklama' }]}
      onSubmit={(v) => save({ ...r, calendar: { ...c, extraDaysOff: [...c.extraDaysOff.filter((x) => x.date !== v.date), { date: v.date, name: v.name, part: Number(v.part) }].sort((a, b) => a.date.localeCompare(b.date)) } }, close)} />;
  const week = c.week.reduce((a, b) => a + b, 0);
  const rows = months.data ?? [];
  return (
    <>
      <Card title="Çalışma düzeni" sub="Farklı çalışan kişinin saatleri kendi kartından girilir" action={admin && <button className="btn small" onClick={() => onOpen('duzen')}>Değiştir</button>}>
        <Facts items={[...DAYS.map((d, i): [string, string] => [d, c.week[i] ? `${num(c.week[i])} saat` : 'Tatil']), ['Haftalık toplam', `${num(week)} saat`], ['Günlük mola', `${r.breakMinutes} dakika`], ['Resmî tatiller', c.officialHolidays ? 'Çalışılmaz' : 'Çalışılır'],
          ['Fazla mesai', `Haftada ${num(c.weeklyLimitHours)} saatin üstü × ${num(r.overtimeRate)}`], ['Fazla süreli çalışma', week < c.weeklyLimitHours && `${num(week)}-${num(c.weeklyLimitHours)} saat arası × ${num(r.extraRate)}`],
          ['Mesainin karşılığı', r.overtimeMode === 'PAY' ? 'Ücret' : 'İzin'], ['Pazar çalışması', `× ${num(r.restDayRate)}`], ['Resmî tatil çalışması', `× ${num(r.holidayRate)}`], ['Yıllık mesai sınırı', `${num(c.yearlyOvertimeLimit)} saat`]]} />
      </Card>
      <Card title="Ayda kaç gün, kaç saat?" sub="Yukarıdaki düzenden hesaplanır, elle girilmez" action={<><button className="btn small" aria-label="Önceki yıl" onClick={() => setYear(year - 1)}>‹</button><button className="btn small" aria-label="Sonraki yıl" onClick={() => setYear(year + 1)}>›</button></>}>
        {rows.map((m) => <Row key={m.month} title={new Date(`${m.month}-01T00:00`).toLocaleDateString('tr-TR', { month: 'long', year: 'numeric' })} sub={m.holidays.length ? `Tatil: ${m.holidays.map((h) => Number(h.slice(8))).join(', ')}` : undefined} right={<>{m.workDays} gün<small>{num(m.workHours)} saat</small></>} />)}
        {rows.length > 0 && <Row title="Yıl toplamı" right={<>{rows.reduce((s, m) => s + m.workDays, 0)} gün<small>{num(rows.reduce((s, m) => s + m.workHours, 0))} saat</small></>} />}
      </Card>
      <Card title="Firmaya özel kapalı günler" action={admin && <button className="btn small" onClick={() => onOpen('kapali')}>Ekle</button>}>
        {c.extraDaysOff.length ? c.extraDaysOff.map((d) => <Row key={d.date} title={day(d.date)} sub={[d.name, d.part < 1 && 'Yarım gün'].filter(Boolean).join(', ')} right={admin && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${day(d.date)} kapalı gün olmaktan çıkarılsın mı?`} onConfirm={() => save({ ...r, calendar: { ...c, extraDaysOff: c.extraDaysOff.filter((x) => x.date !== d.date) } })} />} />) : <p className="muted">Eklenmedi.</p>}
      </Card>
    </>
  );
}
