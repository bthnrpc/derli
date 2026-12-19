export interface StaffPerson { id: number; name: string; title: string | null; startedOn: string | null; leftOn: string | null; annualLeaveDays: number; workWeek: number[] | null }
export interface SheetDay { date: string; expected: number; worked: number; holidayPart: number; leave: string | null; leavePart: number; open: boolean }
export interface Totals { expected: number; worked: number; normal: number; extra: number; overtime: number; restDay: number; holiday: number; missing: number; absentDays: number }
export interface Sheet { person: StaffPerson; days: SheetDay[]; totals: Totals; logged: number; paidEquivalent: number; yearOvertime: number; leaveUsed: number; leaveLeft: number; sgkDays: number; settled: { mode: 'PAY' | 'LEAVE'; hours: number; decidedBy: string } | null; compLeft: number }
export interface Rules { calendar: import('../plan/types').CalendarSpec; breakMinutes: number; overtimeRate: number; extraRate: number; restDayRate: number; holidayRate: number; overtimeMode: 'PAY' | 'LEAVE' }
export interface MonthSheet { month: string; workDays: number; workHours: number; rules: Rules; people: Sheet[] }
export interface Entry { id: number; personId: number; day: string; startedAt: string; endedAt: string | null; breakMinutes: number; source: string; note: string | null }
export interface Leave { id: number; personId: number; personName: string; typeId: number; typeName: string; behavior: string; fromDay: string; toDay: string; halfDay: boolean; status: 'REQUESTED' | 'APPROVED' | 'REJECTED'; note: string | null; decidedBy: string | null; days: number }
export interface Work { date: string; kind: string; code: string; title: string; link: string; minutes: number; note: string | null }

export const hours = (h: number) => {
  const m = Math.round(h * 60);
  return m % 60 ? `${Math.floor(m / 60)}:${String(m % 60).padStart(2, '0')}` : String(m / 60);
};
/** Puantaj cetvelindeki kısa kod ve anlamı. */
export function code(d: SheetDay, today: string): [string, string, string] {
  if (d.open) return ['?', 'amber', 'Çıkış yapılmamış'];
  if (d.leave) return [d.worked ? hours(d.worked) : d.leave.split(' ').map((w) => w[0]).join('').toLocaleUpperCase('tr').slice(0, 2), 'blue', d.leave];
  if (d.worked) return [hours(d.worked), d.holidayPart >= 1 || d.expected === 0 ? 'amber' : d.worked + 0.01 < d.expected ? 'red' : 'green', `${hours(d.worked)} saat çalıştı`];
  if (d.holidayPart >= 1) return ['RT', 'gray', 'Resmî tatil'];
  if (d.expected === 0) return ['–', '', 'Çalışma günü değil'];
  return d.date < today ? ['D', 'red', 'Devamsız'] : ['', '', 'Henüz gelmedi'];
}
