import { useState } from 'react';
import { useGet } from '../../api';
import { day, num } from '../../format';
import { Card, Facts, FormPage, Row } from '../../ui';
import type { Ctx } from './Editor';
import type { CalendarSpec, DayOff } from './types';

const DAYS = ['Pazartesi', 'Salı', 'Çarşamba', 'Perşembe', 'Cuma', 'Cumartesi', 'Pazar'];
type Base = { start: string; calendar: CalendarSpec };

export function CalendarTab<D extends Base, R>({ c }: { c: Ctx<D, R> }) {
  const { data, change, open } = c;
  const k = data.calendar;
  const [year, setYear] = useState(Number(data.start.slice(0, 4)));
  const holidays = useGet<DayOff[]>(`/plans/holidays?year=${year}`);
  const set = (p: Partial<CalendarSpec>) => change({ ...data, calendar: { ...k, ...p } });
  const worked = new Set(k.workedHolidays);
  return (
    <div className="grid two">
      <div className="stack">
        <Card title="Haftalık düzen" action={<button className="btn small" onClick={() => open('hafta')}>Değiştir</button>}>
          <Facts items={[...DAYS.map((d, i): [string, string] => [d, k.week[i] ? `${num(k.week[i])} saat` : 'Çalışılmıyor']), ['Haftalık toplam', `${num(k.week.reduce((a, b) => a + b, 0))} saat`], ['1 adam-gün', `${num(k.hoursPerManDay)} saat`], ['Fazla mesai', `haftada ${num(k.weeklyLimitHours)} saatten sonrası, yılda en çok ${num(k.yearlyOvertimeLimit)} saat`]]} />
        </Card>
        <Card title="Fazla mesai dönemleri" action={<button className="btn small" onClick={() => open('mesai')}>Ekle</button>}>
          {k.overtime.length === 0 && <p className="muted">Belirli tarihlerde cumartesi veya akşam çalışılacaksa ekleyin.</p>}
          {k.overtime.map((o, i) => <Row key={i} title={`${day(o.from)} – ${day(o.to)}`} sub={[o.weekdayExtra && `hafta içi +${num(o.weekdayExtra)} saat`, o.saturday && `cumartesi ${num(o.saturday)} saat`, o.sunday && `pazar ${num(o.sunday)} saat`].filter(Boolean).join(', ')} right={<button className="btn small quiet" onClick={() => set({ overtime: k.overtime.filter((_, j) => j !== i) })}>Sil</button>} />)}
        </Card>
        <Card title="Ek tatil günleri" action={<button className="btn small" onClick={() => open('tatil')}>Ekle</button>}>
          {k.extraDaysOff.length === 0 && <p className="muted">Köprü günü, şirket tatili gibi günleri ekleyin.</p>}
          {k.extraDaysOff.map((o, i) => <Row key={i} title={day(o.date)} sub={`${o.name ?? 'Tatil'}${o.part < 1 ? ', yarım gün' : ''}`} right={<button className="btn small quiet" onClick={() => set({ extraDaysOff: k.extraDaysOff.filter((_, j) => j !== i) })}>Sil</button>} />)}
        </Card>
      </div>
      <Card title={`Resmî tatiller, ${year}`} action={<><button className="btn small" onClick={() => setYear(year - 1)}>{year - 1}</button><button className="btn small" onClick={() => setYear(year + 1)}>{year + 1}</button></>}>
        <p><label className="check"><input type="checkbox" checked={k.officialHolidays} onChange={(e) => set({ officialHolidays: e.target.checked })} /><span>Resmî tatillerde çalışılmasın</span></label></p>
        {k.officialHolidays && holidays.data?.map((h) => <Row key={h.date + h.name} faded={worked.has(h.date)} title={day(h.date)} sub={`${h.name}${h.part < 1 ? ', yarım gün' : ''}`}
          right={<button className="btn small quiet" onClick={() => set({ workedHolidays: worked.has(h.date) ? k.workedHolidays.filter((x) => x !== h.date) : [...k.workedHolidays, h.date] })}>{worked.has(h.date) ? 'Tatil yap' : 'Çalışılacak'}</button>} />)}
      </Card>
    </div>
  );
}

export function calendarPage<D extends Base, R>(c: Ctx<D, R>) {
  const { data, change, sub, open } = c;
  const k = data.calendar;
  const close = () => open(null);
  const set = (p: Partial<CalendarSpec>) => { change({ ...data, calendar: { ...k, ...p } }); close(); };
  if (sub === 'hafta')
    return <FormPage title="Haftalık düzen" submit="Tamam" onClose={close} initial={{ ...Object.fromEntries(k.week.map((h, i) => [`d${i}`, h])), ...k }}
      fields={[...DAYS.map((d, i) => ({ name: `d${i}`, label: `${d} (saat)`, type: 'number' as const, half: true, required: true })), { name: 'hoursPerManDay', label: '1 adam-gün kaç saat?', type: 'number', required: true, half: true }, { name: 'weeklyLimitHours', label: 'Haftada kaç saatten sonrası fazla mesai?', type: 'number', required: true, half: true, section: 'Fazla mesai' }, { name: 'yearlyOvertimeLimit', label: 'Kişi başı yıllık sınır (saat)', type: 'number', required: true, half: true }]}
      onSubmit={(v) => set({ week: DAYS.map((_, i) => v[`d${i}`]), hoursPerManDay: v.hoursPerManDay, weeklyLimitHours: v.weeklyLimitHours, yearlyOvertimeLimit: v.yearlyOvertimeLimit })} />;
  if (sub === 'mesai')
    return <FormPage title="Fazla mesai dönemi" submit="Ekle" onClose={close} initial={{ weekdayExtra: 0, saturday: 8, sunday: 0 }}
      fields={[{ name: 'from', label: 'İlk gün', type: 'date', required: true, half: true }, { name: 'to', label: 'Son gün', type: 'date', required: true, half: true }, { name: 'weekdayExtra', label: 'Hafta içi günde kaç saat ek?', type: 'number', required: true }, { name: 'saturday', label: 'Cumartesi (saat)', type: 'number', required: true, half: true }, { name: 'sunday', label: 'Pazar (saat)', type: 'number', required: true, half: true }]}
      onSubmit={(v) => { const [from, to] = [v.from, v.to].sort(); set({ overtime: [...k.overtime, { from, to, weekdayExtra: v.weekdayExtra, saturday: v.saturday, sunday: v.sunday }] }); }} />;
  if (sub === 'tatil')
    return <FormPage title="Ek tatil günü" submit="Ekle" onClose={close} fields={[{ name: 'date', label: 'Tarih', type: 'date', required: true }, { name: 'name', label: 'Açıklama' }, { name: 'half', label: 'Yarım gün', type: 'check' }]}
      onSubmit={(v) => set({ extraDaysOff: [...k.extraDaysOff, { date: v.date, name: v.name, part: v.half ? 0.5 : 1 }] })} />;
  return null;
}
