import { Link } from 'react-router-dom';
import { useGet, useSend } from '../../api';
import { Card, ConfirmButton, FormPage, Loaded, Page, useSub } from '../../ui';
import type { PersonDto } from '../plan/types';

export interface Department { id: number; name: string; parentId: number | null; managerId: number | null; managerName: string | null }

export function Organization() {
  const deps = useGet<Department[]>('/departments');
  const people = useGet<PersonDto[]>('/people');
  const [sub, open] = useSub();
  const send = useSend('Organizasyon kaydedildi');
  const close = () => open(null);
  if (!deps.data || !people.data) return <Page title="Organizasyon"><Loaded q={deps}>{() => null}</Loaded></Page>;
  const active = people.data.filter((p) => p.active);
  if (sub?.startsWith('b:')) {
    const [, id, parent] = sub.split(':');
    const d = deps.data.find((x) => String(x.id) === id);
    return <FormPage title={d ? d.name : 'Yeni bölüm'} busy={send.isPending} onClose={close} initial={d ?? { parentId: Number(parent) || null }}
      fields={[{ name: 'name', label: 'Bölümün adı', required: true }, { name: 'managerId', label: 'Yöneticisi', type: 'pick', pick: active.map((p) => ({ id: p.id, label: p.name })) }, { name: 'parentId', label: 'Bağlı olduğu bölüm', type: 'pick', pick: deps.data.filter((x) => x.id !== d?.id).map((x) => ({ id: x.id, label: x.name })) }]}
      extra={d && <div className="actions"><ConfirmButton className="btn danger" label="Bölümü sil" confirm="Sil" question={`${d.name} silinsin mi?`} onConfirm={() => send.mutate({ path: `/departments/${d.id}`, method: 'DELETE' }, { onSuccess: close })} /></div>}
      onSubmit={(v) => send.mutate({ path: d ? `/departments/${d.id}` : '/departments', method: d ? 'PUT' : 'POST', body: v }, { onSuccess: close })} />;
  }
  const loose = active.filter((p) => !p.departmentId);
  const node = (d: Department) => {
    const kids = deps.data!.filter((x) => x.parentId === d.id);
    const own = active.filter((p) => p.departmentId === d.id && p.id !== d.managerId);
    return (
      <li key={d.id}>
        <div className="org-card"><button className="org-head" onClick={() => open(`b:${d.id}`)}><b>{d.name}</b><small>{d.managerName ?? 'Yönetici seçilmedi'}</small></button>
          {own.length > 0 && <p>{own.map((p) => <Link key={p.id} to={`/calisanlar/${p.id}`} className="org-person">{p.name}{p.title && <small>{p.title}</small>}</Link>)}</p>}
          <button className="btn small quiet" onClick={() => open(`b:yeni:${d.id}`)}>Alt bölüm ekle</button></div>
        {kids.length > 0 && <ul>{kids.map(node)}</ul>}
      </li>
    );
  };
  const roots = deps.data.filter((d) => !d.parentId);
  return (
    <Page title="Organizasyon" sub="Kim hangi bölümde, kime bağlı" action={<button className="btn small primary" onClick={() => open('b:yeni')}>Yeni bölüm</button>}>
      {roots.length ? <section className="card org"><ul>{roots.map(node)}</ul></section> : <div className="card hint"><p>Önce en üst bölümü ekleyin, örneğin Genel Müdürlük. Sonra altına Teknik servis, Satış, Muhasebe gibi bölümleri açın.</p></div>}
      {loose.length > 0 && <Card title="Bölümü seçilmemiş çalışanlar" sub="Karta girip Düzenle deyin, bölümünü seçin"><p>{loose.map((p) => <Link key={p.id} to={`/calisanlar/${p.id}?s=duzenle`} className="org-person">{p.name}{p.title && <small>{p.title}</small>}</Link>)}</p></Card>}
    </Page>
  );
}
