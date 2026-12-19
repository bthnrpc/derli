import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useGet, useSend } from '../../api';
import { day, fold, moment } from '../../format';
import { Card, FormPage, Loaded, Page, Row, Search, useSub } from '../../ui';
import { daysBetween, type PlanRow } from './types';

const path = (p: PlanRow) => (p.kind === 'DETAIL' ? `/planlar/detay/${p.id}` : `/planlar/${p.id}`);

export function Plans() {
  const list = useGet<PlanRow[]>('/plans');
  const [q, setQ] = useState('');
  const [sub, open] = useSub();
  const navigate = useNavigate();
  const send = useSend<{ id: number }>('Plan oluşturuldu');
  if (sub === 'kaba' || sub === 'detay') {
    const detail = sub === 'detay';
    return <FormPage title={detail ? 'Yeni detaylı plan' : 'Yeni kaba plan'} submit="Oluştur" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'name', label: 'Plan adı', required: true }]}
      onSubmit={(v) => send.mutate({ path: detail ? '/details' : '/plans', body: v }, { onSuccess: (p) => navigate(detail ? `/planlar/detay/${p.id}` : `/planlar/${p.id}`, { replace: true }) })} />;
  }
  const child = (p: PlanRow, root: PlanRow, label: string) => {
    const diff = p.finishOn && root.finishOn ? daysBetween(root.finishOn, p.finishOn) : 0;
    return <Row key={p.id} to={path(p)} title={<span className="scenario">{p.name}</span>} sub={label} right={<>{day(p.finishOn)}<small className={diff > 0 ? 'neg' : ''}>{!p.finishOn ? 'henüz hesaplanmadı' : diff === 0 ? 'aynı gün' : `${Math.abs(diff)} gün ${diff < 0 ? 'erken' : 'geç'}`}</small></>} />;
  };
  return (
    <Page title="Planlar" action={<><button className="btn small" onClick={() => open('detay')}>Yeni detaylı plan</button><button className="btn primary small" onClick={() => open('kaba')}>Yeni kaba plan</button></>}>
      <div className="grid two">
        <Card title="Kaba plan"><p>"Bu iş ne zaman biter, kaç kişi lazım?" İşleri ve ekibi büyük parçalar halinde girersiniz.</p></Card>
        <Card title="Detaylı plan"><p>İşi küçük paketlere bölersiniz, kimin hangi işi ne zaman yapacağını program dağıtır. Önce <Link to="/calisanlar"><u>çalışanları ve ekipleri</u></Link> girin.</p></Card>
      </div>
      <Search value={q} onChange={setQ} placeholder="Plan ara" />
      <Loaded q={list} empty="Henüz plan yok.">
        {(rows) => {
          const roots = rows.filter((p) => !p.parentId && !(p.sourceId && rows.some((r) => r.id === p.sourceId)) && fold(p.name).includes(fold(q)));
          return <div className="grid two">{roots.map((p) => {
            const details = rows.filter((d) => d.sourceId === p.id && !d.parentId);
            return (
              <Card key={p.id}>
                <Row to={path(p)} title={p.name} sub={`${p.kind === 'DETAIL' ? 'Detaylı plan' : 'Kaba plan'}, ${p.updatedBy}, ${moment(p.updatedAt)}`} right={<>{day(p.finishOn)}<small>bitiş</small></>} />
                {rows.filter((s) => s.parentId === p.id).map((s) => child(s, p, 'Senaryo'))}
                {details.map((d) => [child(d, p, 'Detaylı plan'), ...rows.filter((s) => s.parentId === d.id).map((s) => child(s, d, 'Detaylı planın senaryosu'))])}
              </Card>
            );
          })}</div>;
        }}
      </Loaded>
    </Page>
  );
}
