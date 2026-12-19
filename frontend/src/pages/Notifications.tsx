import { useGet, useSend } from '../api';
import { moment } from '../format';
import { Card, Loaded, Page, Row } from '../ui';

export interface Inbox { unseen: number; items: { id: number; message: string; link: string; seen: boolean; createdAt: string }[] }

export const SeenButton = () => {
  const q = useGet<Inbox>('/notifications');
  const send = useSend();
  return q.data?.unseen ? <button className="btn small" onClick={() => send.mutate({ path: '/notifications/seen' })}>Hepsini okundu yap</button> : null;
};
/** Bildirim satırları; hem sayfada hem sağdan açılan panelde kullanılır. */
export function NotificationList() {
  const q = useGet<Inbox>('/notifications');
  return <Loaded q={q}>{(d) => d.items.length ? <>{d.items.map((n) => <Row key={n.id} to={n.link} title={<>{!n.seen && <i className="dot-new" aria-label="Yeni" />}{n.message}</>} sub={moment(n.createdAt)} />)}</> : <p className="hint">Henüz bildirim yok.</p>}</Loaded>;
}

export function Notifications() {
  return <Page title="Bildirimler" narrow action={<SeenButton />}><Card><NotificationList /></Card></Page>;
}
