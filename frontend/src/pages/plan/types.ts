export interface Params { decay: number | null; risk: number | null; overlap: number | null; drag: number | null }
export interface Range { from: string; to: string }
export interface DayOff { date: string; name: string | null; part: number }
export interface Overtime { from: string; to: string; weekdayExtra: number; saturday: number; sunday: number }
export interface CalendarSpec {
  hoursPerManDay: number; week: number[]; officialHolidays: boolean; extraDaysOff: DayOff[]; workedHolidays: string[];
  overtime: Overtime[]; weeklyLimitHours: number; yearlyOvertimeLimit: number;
}
export interface Finding { level: 'ERROR' | 'WARN' | 'INFO'; item: string | null; text: string }
interface BaseResult { start: string | null; finish: string | null; totalEffort: number; workDays: number; findings: Finding[] }
interface BaseDto<D> { id: number; version: number; parentId: number | null; name: string; parentFinish: string | null; data: D }
export interface Suggestion<D> { text: string; finish: string; gainDays: number; data: D }
export interface PlanRow { id: number; parentId: number | null; sourceId: number | null; kind: 'ROUGH' | 'DETAIL'; name: string; finishOn: string | null; updatedAt: string; updatedBy: string }

// Kaba plan
export interface Stage { key: string; name: string; after: string[]; params: Params }
export interface Period { from: string | null; to: string | null; power: number; allocation: number }
export interface Member { key: string; name: string; role: string; periods: Period[]; leaves: Range[]; annualLeaveDays: number }
export interface Team { key: string; name: string; members: Member[] }
export interface Item { key: string; group: string | null; name: string; team: string | null; notBefore: string | null; after: string[]; effort: Record<string, number>; overrides: Record<string, Params> }
export interface PlanData { start: string; flow: 'TEAM' | 'ROLE'; calendar: CalendarSpec; stages: Stage[]; teams: Team[]; items: Item[] }
export type PlanDto = BaseDto<PlanData>;
export interface PlanResult extends BaseResult {
  items: { key: string; start: string; finish: string; days: number; stages: { stage: string; start: string; finish: string; days: number }[] }[];
  members: { team: string; member: string; busy: number; overtimeHours: number }[];
}

// Detaylı plan
export interface Skill { teamId: number; power: number }
export interface WorkTeam { id: number; name: string }
export interface PersonDto { id: number; name: string; annualLeaveDays: number; skills: Skill[]; leaves: Range[]; active: boolean;
  userId: number | null; userName: string | null; title: string | null; phone: string | null; email: string | null; startedOn: string | null; leftOn: string | null; note: string | null; workWeek: number[] | null;
  departmentId: number | null; departmentName: string | null; employmentTypeId: number | null; emergencyName: string | null; emergencyPhone: string | null }
export interface DStage { key: string; name: string; teamId: number | null; after: string[]; params: Params }
export interface DPeriod { from: string | null; to: string | null; factor: number; allocation: number }
export interface DPerson { key: string; personId: number | null; name: string; skills: Skill[]; periods: DPeriod[]; leaves: Range[]; annualLeaveDays: number }
export interface DGroup { key: string; name: string; after: string[] }
export interface DItem { key: string; group: string | null; name: string; notBefore: string | null; after: string[]; people: string[]; effort: Record<string, number> }
export interface DetailData { start: string; priority: 'ORDER' | 'LONGEST'; maxCrew: number; calendar: CalendarSpec; stages: DStage[]; people: DPerson[]; groups: DGroup[]; items: DItem[] }
export interface DetailDto extends BaseDto<DetailData> { source: null | { id: number; name: string; finish: string | null; effort: number; effortByItem: Record<string, number> } }
export interface DetailResult extends BaseResult {
  items: { key: string; start: string; finish: string; tasks: { stage: string; start: string; finish: string; people: string[] }[] }[];
  people: { key: string; busy: number; overtimeHours: number; tasks: number }[];
  months: { month: string; people: Record<string, number>; progress: number }[];
}

/** Sunucudaki PlanEngine.teamPower ile aynı kural; yalnızca ekranda örnek göstermek için. */
export const teamPower = (n: number, decay: number) => Array.from({ length: n }, (_, i) => decay ** i).reduce((a, b) => a + b, 0);
export const newKey = () => Math.random().toString(36).slice(2, 10);
export const daysBetween = (a: string, b: string) => Math.round((Date.parse(b) - Date.parse(a)) / 86_400_000);
export const pct = (v: number | null | undefined) => (v == null ? null : Math.round(v * 1000) / 10);
export const ratio = (v: number | null) => (v == null ? null : v / 100);
