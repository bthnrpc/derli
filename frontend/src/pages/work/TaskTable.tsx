import { day, num, today } from '../../format';
import { type Column, Table } from '../../ui';
import { Avatar } from '../../inline';
import { PRIORITY, type Task, TONE } from './types';

const late = (t: Task) => t.category !== 'DONE' && !!t.dueOn && t.dueOn < today();
export const TaskFlags = ({ t }: { t: Task }) => (
  <>{t.blocked && t.category !== 'DONE' && <span className="badge amber">Bekliyor</span>}{(t.priority === 'URGENT' || t.priority === 'HIGH') && <span className={`badge ${PRIORITY[t.priority][1]}`}>{PRIORITY[t.priority][0]}</span>}</>
);

export function TaskTable({ rows, csv, showProject, empty = 'Bu listede iş yok.', group }: { rows: Task[]; csv?: string; showProject?: boolean; empty?: string; group?: (t: Task) => string }) {
  const columns: Column<Task>[] = [
    { head: 'Kod', cell: (t) => t.code, text: (t) => t.code, sort: (t) => t.sort, width: '110px' },
    { head: 'İş', cell: (t) => <>{t.title} <TaskFlags t={t} />{t.labels && <small>{t.labels.split(',').join(', ')}</small>}</>, text: (t) => t.title, sort: (t) => t.title },
    ...(showProject ? [{ head: 'Proje', cell: (t: Task) => t.projectName, text: (t: Task) => t.projectName, sort: (t: Task) => t.projectName }] : []),
    { head: 'Atanan', cell: (t) => (t.assigneeName ? <span className="who"><Avatar name={t.assigneeName} />{t.assigneeName}</span> : <span className="muted">Atanmamış</span>), text: (t) => t.assigneeName ?? '', sort: (t) => t.assigneeName ?? '' },
    { head: 'Adam-gün', num: true, cell: (t) => (t.effort ? num(t.effort) : '–'), text: (t) => t.effort ?? 0, sort: (t) => t.effort ?? 0 },
    { head: 'Son tarih', cell: (t) => (t.dueOn ? <span className={late(t) ? 'neg' : ''}>{day(t.dueOn)}</span> : '–'), text: (t) => t.dueOn ?? '', sort: (t) => t.dueOn ?? '9' },
    { head: 'Durum', cell: (t) => <span className={`badge ${TONE[t.category]}`}>{t.statusName}</span>, text: (t) => t.statusName, sort: (t) => t.category + t.statusName },
  ];
  return <Table rows={rows} columns={columns} rowKey={(t) => t.id} to={(t) => `/isler/${t.id}`} csv={csv} empty={empty} group={group}
    phone={(t) => ({ title: t.title, sub: <>{[t.code, t.assigneeName ?? 'Atanmamış', t.dueOn && day(t.dueOn)].filter(Boolean).join(', ')}{late(t) && <span className="neg"> gecikti</span>}</>, right: <><span className={`badge ${TONE[t.category]}`}>{t.statusName}</span><TaskFlags t={t} /></> })} />;
}
export { late };
/** Gruplama seçimine göre işin grup etiketi. */
export const taskGroup = (by: string) => (!by ? undefined : (t: Task) => (by === 'kisi' ? t.assigneeName ?? 'Atanmamış' : by === 'durum' ? t.statusName : by === 'proje' ? t.projectName : PRIORITY[t.priority][0]));
