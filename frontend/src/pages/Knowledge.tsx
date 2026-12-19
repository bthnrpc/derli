import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { type Me, type TicketDetail, useDefs, useGet, useSend } from '../api';
import { FilterBox, groupBy } from '../filter';
import { day, fold, moment } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Row, Table } from '../ui';

export interface Article { id: number; title: string; body: string; faultGroupId: number | null; deviceModel: string | null; tags: string; createdBy: string; updatedAt: string; uses: number }
interface Detail { article: Article; tickets: { id: number; no: string; customerTitle: string; device: string | null }[] }
interface Suggestions { articles: Article[]; tickets: { id: number; no: string; device: string | null; complaint: string; resolution: string; completedAt: string }[]; linked: number[] }

/** Bilgi defteri: arızaların nasıl çözüldüğü. Servis kayıtlarına bağlanır, yeni kayıtta benzer çözümler önerilir. */
export function Knowledge() {
  const list = useGet<Article[]>('/kb');
  const groups = useDefs('FAULT_GROUP');
  const [q, setQ] = useState('');
  const [group, setGroup] = useState('');
  const [by, setBy] = useState('');
  const rows = (list.data ?? []).filter((a) => (!group || String(a.faultGroupId ?? 0) === group) && fold(`${a.title} ${a.tags} ${a.deviceModel ?? ''} ${a.body}`).includes(fold(q)));
  const name = (a: Article) => (a.faultGroupId ? groups.name(a.faultGroupId) : 'Grupsuz');
  return (
    <Page title="Bilgi defteri" action={<Link className="btn primary small" to="/bilgi/yeni">Yeni çözüm</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Arıza, model, etiket ya da çözüm içinde ara" groups={[{ label: 'Arıza grubu', value: group, onChange: setGroup, options: [['', 'Tüm gruplar'], ...groups.all.map((d): [string, string] => [String(d.id), d.name]), ['0', 'Grupsuz']] },
        groupBy(by, setBy, [['grup', 'Arıza grubuna göre'], ['model', 'Cihaz modeline göre']])]} />
      <Loaded q={list}>{() => <Table rows={rows} rowKey={(a) => a.id} to={(a) => `/bilgi/${a.id}`} csv="bilgi-defteri" empty="Henüz çözüm yazılmamış. Bir servis kaydını kapatırken ya da buradan ekleyin."
        group={!by ? undefined : (a) => (by === 'grup' ? name(a) : a.deviceModel ?? 'Model yazılmamış')}
        columns={[{ head: 'Çözüm', cell: (a) => a.title, text: (a) => a.title, sort: (a) => a.title }, { head: 'Arıza grubu', cell: name, text: name, sort: name }, { head: 'Cihaz modeli', cell: (a) => a.deviceModel ?? '', text: (a) => a.deviceModel ?? '', sort: (a) => a.deviceModel ?? '' },
          { head: 'Etiketler', cell: (a) => a.tags, text: (a) => a.tags }, { head: 'Kaç işte kullanıldı', num: true, cell: (a) => a.uses, text: (a) => a.uses, sort: (a) => a.uses }, { head: 'Güncellendi', cell: (a) => day(a.updatedAt.slice(0, 10)), text: (a) => a.updatedAt, sort: (a) => a.updatedAt }]}
        phone={(a) => ({ title: a.title, sub: [name(a), a.deviceModel].filter(Boolean).join(', '), right: a.uses ? <small>{a.uses} iş</small> : undefined })} />}</Loaded>
    </Page>
  );
}

/** Yeni çözüm ya da düzenleme. ?servis=numara ile açılırsa o servis kaydının şikâyeti ve yapılan işi hazır gelir, çözüm o kayda bağlanır. */
export function ArticleForm() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const from = Number(params.get('servis')) || null;
  const ticket = useGet<TicketDetail>(`/tickets/${from}`, !!from);
  const existing = useGet<Detail>(`/kb/${id}`, !!id);
  const groups = useDefs('FAULT_GROUP');
  const send = useSend<{ id: number }>('Çözüm kaydedildi');
  if (!groups.ready || (id && !existing.data) || (from && !ticket.data)) return <Page title="Çözüm" back="/bilgi" narrow><p className="hint">Yükleniyor…</p></Page>;
  const a = existing.data?.article;
  const t = ticket.data?.ticket;
  const initial = a ? { ...a, faultGroupId: a.faultGroupId ?? '' } : t ? { title: t.complaint.slice(0, 200), body: ticket.data!.resolution ?? '', faultGroupId: t.faultGroupId ?? '', deviceModel: (t.deviceLabel ?? t.itemName ?? '').replace(/\s*\(.*\)$/, '') } : { faultGroupId: '' };
  return <FormPage title={a ? 'Çözümü düzenle' : 'Yeni çözüm'} sub={t ? `${t.no} numaralı servis kaydından. Kaydedince o kayda bağlanır.` : 'Arızayı ve nasıl çözüldüğünü, bir sonraki kişinin anlayacağı gibi yazın.'} busy={send.isPending} onClose={() => navigate(-1)} initial={initial}
    fields={[{ name: 'title', label: 'Arıza, kısaca', required: true, hint: 'Örnek: Arka kapaktan kağıt sıkıştırıyor' }, { name: 'faultGroupId', label: 'Arıza grubu', type: 'select', half: true, options: [{ value: '', label: 'Seçilmedi' }, ...groups.active.map((g) => ({ value: String(g.id), label: g.name }))] },
      { name: 'deviceModel', label: 'Cihaz modeli', half: true, hint: 'Belli bir modele özelse yazın, örnek: Canon iR 2630' }, { name: 'body', label: 'Nasıl çözüldü?', type: 'area', required: true, hint: 'Belirti, neden, yapılan iş ve kullanılan parça.' },
      { name: 'tags', label: 'Etiketler', hint: 'Virgülle ayırın; aramada kullanılır.' }]}
    onSubmit={(v) => send.mutate({ path: a ? `/kb/${a.id}` : '/kb', method: a ? 'PUT' : 'POST', body: { ...v, faultGroupId: v.faultGroupId ? Number(v.faultGroupId) : null, ticketId: a ? null : from } },
      { onSuccess: (r) => { client.invalidateQueries(); navigate(a ? `/bilgi/${a.id}` : from ? `/servis/${from}` : `/bilgi/${r.id}`, { replace: true }); } })} />;
}

export function ArticlePage({ me }: { me: Me }) {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Detail>(`/kb/${id}`);
  const groups = useDefs('FAULT_GROUP');
  const send = useSend('Çözüm silindi');
  const d = q.data;
  if (!d) return <Page title="Çözüm" back="/bilgi"><Loaded q={q}>{() => null}</Loaded></Page>;
  const a = d.article;
  const office = me.role === 'ADMIN' || me.role === 'OFFICE';
  return (
    <Page title={a.title} sub={[a.faultGroupId && groups.name(a.faultGroupId), a.deviceModel].filter(Boolean).join(', ') || undefined} back="/bilgi" action={<Link className="btn small" to={`/bilgi/${a.id}/duzenle`}>Düzenle</Link>}>
      <div className="grid main">
        <Card title="Nasıl çözüldü?"><p className="pre">{a.body}</p></Card>
        <div className="stack">
          <Card title="Bilgi"><Facts items={[['Arıza grubu', a.faultGroupId ? groups.name(a.faultGroupId) : 'Seçilmedi'], ['Cihaz modeli', a.deviceModel ?? 'Her model'], ['Etiketler', a.tags || 'Yok'], ['Yazan', a.createdBy], ['Güncellendi', moment(a.updatedAt)]]} /></Card>
          <Card title="Kullanıldığı servis kayıtları" sub={d.tickets.length ? `${d.tickets.length} işte işe yaradı` : undefined}>
            {d.tickets.map((t) => <Row key={t.id} to={`/servis/${t.id}`} title={`${t.no}, ${t.customerTitle}`} sub={t.device ?? undefined} right="›" />)}
            {!d.tickets.length && <p className="muted">Henüz bir servis kaydına bağlanmadı. Servis kaydının sayfasındaki önerilerden bağlanır.</p>}
          </Card>
          {office && <div className="actions"><ConfirmButton className="btn danger" label="Çözümü sil" confirm="Sil" question={`"${a.title}" silinsin mi? Servis kayıtlarındaki bağlantıları da kalkar.`} onConfirm={() => send.mutate({ path: `/kb/${a.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/bilgi', { replace: true }) })} /></div>}
        </div>
      </div>
    </Page>
  );
}

/** Servis kaydının sayfasında: arıza grubu seçimi, bilgi defterinden öneriler ve benzer eski kayıtların çözümleri. */
export function TicketKnowledge({ ticketId, faultGroupId, closed, hasResolution }: { ticketId: number; faultGroupId: number | null; closed: boolean; hasResolution: boolean }) {
  const groups = useDefs('FAULT_GROUP');
  const s = useGet<Suggestions>(`/kb/suggest/${ticketId}`);
  const send = useSend();
  const client = useQueryClient();
  const done = { onSuccess: () => client.invalidateQueries() };
  const d = s.data;
  return (
    <Card title="Arıza ve çözüm" sub="Arıza grubunu seçin; bilgi defterindeki benzer çözümler aşağıda çıkar." action={hasResolution ? <Link className="btn small" to={`/bilgi/yeni?servis=${ticketId}`}>Çözümü deftere yaz</Link> : undefined}>
      <div className="pad"><Dropdown label="Arıza grubu" placeholder="Arıza grubu seçin" disabled={send.isPending} value={faultGroupId ?? ''} onChange={(v) => send.mutate({ path: `/tickets/${ticketId}/fault`, method: 'PUT', body: { groupId: v ? Number(v) : null } }, done)}
        options={[{ id: '', label: 'Seçilmedi' }, ...groups.active.map((g) => ({ id: g.id, label: g.name }))]} /></div>
      {(d?.articles ?? []).map((a) => {
        const linked = d!.linked.includes(a.id);
        return <div key={a.id} className="row"><span className="row-main"><Link className="row-title" to={`/bilgi/${a.id}`}>{a.title}</Link><span className="row-sub clamp">{a.body}</span></span>
          <button className={linked ? 'btn small quiet' : 'btn small'} disabled={send.isPending} onClick={() => send.mutate({ path: `/kb/${a.id}/tickets/${ticketId}`, method: linked ? 'DELETE' : 'POST' }, done)}>{linked ? 'Bağlı, kaldır' : 'İşe yaradı'}</button></div>;
      })}
      {(d?.tickets ?? []).map((t) => <div key={t.id} className="row"><span className="row-main"><span className="row-title">{t.complaint}</span><span className="row-sub">{[t.no, t.device, t.completedAt && day(t.completedAt.slice(0, 10))].filter(Boolean).join(', ')}</span><span className="row-sub pre">{t.resolution}</span></span></div>)}
      {d && !d.articles.length && !d.tickets.length && <p className="muted">{closed ? 'Bu arıza için kayıtlı bir çözüm yok.' : 'Benzer bir çözüm bulunamadı. Arıza grubunu seçmek önerileri iyileştirir.'}</p>}
    </Card>
  );
}
