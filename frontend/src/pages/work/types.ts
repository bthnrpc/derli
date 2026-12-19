export interface Task {
  id: number; version: number; projectId: number; projectName: string; code: string; parentId: number | null; title: string; typeId: number; priority: Priority; statusId: number;
  statusName: string; category: Category; assigneeId: number | null; assigneeName: string | null; reporterName: string; startOn: string | null; dueOn: string | null; effort: number | null;
  progress: number; labels: string; sort: number; plannedStart: string | null; plannedFinish: string | null; planItem: string | null; createdAt: string; doneAt: string | null; blocked: boolean;
  children: number; comments: number; files: number;
}
export type Priority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT';
export type Category = 'TODO' | 'DOING' | 'DONE';
export interface Status { id: number; name: string; category: Category; sort: number }
export interface TaskDetail {
  task: Task; description: string; parent: Task | null; children: Task[]; statuses: Status[]; watching: boolean;
  links: { id: number; kind: 'BLOCKS' | 'RELATES' | 'DUPLICATES'; outgoing: boolean; taskId: number; code: string; title: string; statusName: string; category: Category }[];
  work: { id: number; userId: number; userName: string; date: string; minutes: number; note: string | null }[];
  events: { at: string; by: string; message: string }[];
}
export interface Project {
  id: number; version: number; key: string; name: string; kind: 'PROJECT' | 'MAINTENANCE'; status: 'ACTIVE' | 'DONE'; customerId: number | null; customerTitle: string | null; description: string | null;
  startOn: string | null; dueOn: string | null; planId: number | null; planName: string | null; sourceId: number | null;
}
export interface Summary { project: Project; total: number; open: number; overdue: number; minutes: number; progress: { actual: number; planned: number | null; slipDays: number | null } }
export interface ProjectDetail { summary: Summary; statuses: Status[]; members: { id: number; name: string }[]; manager: boolean; related: { id: number; name: string }[]; typeIds: number[] }

export const PRIORITY: Record<Priority, [string, string]> = { URGENT: ['Acil', 'red'], HIGH: ['Yüksek', 'amber'], NORMAL: ['Normal', 'gray'], LOW: ['Düşük', 'gray'] };
export const PRIORITY_OPTIONS: { value: Priority; label: string }[] = (['URGENT', 'HIGH', 'NORMAL', 'LOW'] as Priority[]).map((v) => ({ value: v, label: PRIORITY[v][0] }));
export const TONE: Record<Category, string> = { TODO: 'gray', DOING: 'blue', DONE: 'green' };
