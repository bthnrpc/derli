import { type ReactNode, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { type Me, type TicketDetail, useDefs, useGet, useSend } from '../api';
import { FilterBox, groupBy } from '../filter';
import { day, fold, moment } from '../format';
import { Dropdown } from '../select';
import { ExtraCard } from './Extra';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Row, Table } from '../ui';

export interface Article { id: number; title: string; body: string; topicId: number | null; faultGroupId: number | null; deviceModel: string | null; tags: string; createdBy: string; updatedAt: string; uses: number }
interface Detail { article: Article; tickets: { id: number; no: string; customerTitle: string; device: string | null }[] }
interface Suggestions { articles: Article[]; tickets: { id: number; no: string; device: string | null; complaint: string; resolution: string; completedAt: string }[]; linked: number[] }

const tagsOf = (a: Article) => a.tags.split(',').map((t) => t.trim()).filter(Boolean);
const Tags = ({ a }: { a: Article }) => <span className="tags">{tagsOf(a).map((t) => <Link key={t} className="tag" to={`/bilgi?etiket=${encodeURIComponent(t)}`} onClick={(e) => e.stopPropagation()}>{t}</Link>)}</span>;

/**
 * Yazının gövdesi düz metindir; satır başındaki işaretler biçim verir: "# " başlık, "## " alt başlık, "- " madde.
 * Başlıklar sayfadaki "İçindekiler" listesine de çıkar.
 */
function parse(text: string) {
  const blocks: { kind: 'h' | 'sub' | 'p' | 'list'; text: string; items?: string[]; id?: string }[] = [];
  text.split(/\r?\n/).forEach((raw) => {
    const l = raw.trim();
    const last = blocks[blocks.length - 1];
    if (/^[-*] /.test(l)) return void (last?.kind === 'list' ? last.items!.push(l.slice(2)) : blocks.push({ kind: 'list', text: '', items: [l.slice(2)] }));
    if (!l) return;
    if (l.startsWith('## ')) blocks.push({ kind: 'sub', text: l.slice(3), id: `b-${blocks.length}` });
    else if (l.startsWith('# ')) blocks.push({ kind: 'h', text: l.slice(2), id: `b-${blocks.length}` });
    else blocks.push({ kind: 'p', text: l });
  });
  return blocks;
}

function Rich({ text }: { text: string }) {
  return <div className="rich">{parse(text).map((b, n): ReactNode => (b.kind === 'h' ? <h3 key={n} id={b.id}>{b.text}</h3> : b.kind === 'sub' ? <h4 key={n} id={b.id}>{b.text}</h4>
    : b.kind === 'list' ? <ul key={n}>{b.items!.map((x, i) => <li key={i}>{x}</li>)}</ul> : <p key={n}>{b.text}</p>))}</div>;
}

/** Bilgi defteri: firmanın yazılı bilgisi. Konu konu ve etiketli tutulur; arıza çözümleri servis kayıtlarına bağlanır. */
export function Knowledge() {
  const list = useGet<Article[]>('/kb');
  const topics = useDefs('KB_TOPIC');
  const [params, setParams] = useSearchParams();
  const tag = params.get('etiket') ?? '';
  const [q, setQ] = useState('');
  const [topic, setTopic] = useState('');
  const [by, setBy] = useState('konu');
  const all = list.data ?? [];
  const tags = [...new Set(all.flatMap(tagsOf))].sort((a, b) => a.localeCompare(b, 'tr'));
  const rows = all.filter((a) => (!topic || String(a.topicId ?? 0) === topic) && (!tag || tagsOf(a).includes(tag)) && fold(`${a.title} ${a.tags} ${a.deviceModel ?? ''} ${a.body}`).includes(fold(q)));
  const name = (a: Article) => (a.topicId ? topics.name(a.topicId) : 'Türü seçilmemiş');
  return (
    <Page title="Bilgi defteri" action={<Link className="btn primary small" to="/bilgi/yeni">Yeni yazı</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Başlık, etiket ya da yazının içinde ara" groups={[{ label: 'Tür', value: topic, onChange: setTopic, options: [['', 'Tüm türler'], ...topics.all.map((d): [string, string] => [String(d.id), d.name]), ['0', 'Türü seçilmemiş']] },
        { label: 'Etiket', value: tag, onChange: (v: string) => setParams(v ? { etiket: v } : {}, { replace: true }), options: [['', 'Tüm etiketler'], ...tags.map((t): [string, string] => [t, t])] },
        groupBy(by, setBy, [['konu', 'Türe göre'], ['yazan', 'Yazana göre']])]} />
      <Loaded q={list}>{() => <Table rows={rows} rowKey={(a) => a.id} to={(a) => `/bilgi/${a.id}`} csv="bilgi-defteri" empty="Henüz yazı yok. Kurulum adımı, sık sorulan bir soru ya da bir arızanın çözümü: aklınızda duran bilgiyi buraya yazın."
        group={!by ? undefined : (a) => (by === 'konu' ? name(a) : a.createdBy)}
        columns={[{ head: 'Başlık', cell: (a) => a.title, text: (a) => a.title, sort: (a) => a.title }, { head: 'Tür', cell: name, text: name, sort: name }, { head: 'Etiketler', cell: (a) => <Tags a={a} />, text: (a) => a.tags },
          { head: 'Yazan', cell: (a) => a.createdBy, text: (a) => a.createdBy, sort: (a) => a.createdBy }, { head: 'Güncellendi', cell: (a) => day(a.updatedAt.slice(0, 10)), text: (a) => a.updatedAt, sort: (a) => a.updatedAt }]}
        phone={(a) => ({ title: a.title, sub: [name(a), a.tags].filter(Boolean).join(', ') })} />}</Loaded>
    </Page>
  );
}

/** Yeni yazı ya da düzenleme. ?servis=numara ile açılırsa o servis kaydının şikâyeti ve yapılan işi hazır gelir, yazı o kayda bağlanır. */
export function ArticleForm() {
  const { id } = useParams();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const from = Number(params.get('servis')) || null;
  const ticket = useGet<TicketDetail>(`/tickets/${from}`, !!from);
  const existing = useGet<Detail>(`/kb/${id}`, !!id);
  const topics = useDefs('KB_TOPIC');
  const send = useSend<{ id: number }>('Yazı kaydedildi');
  if (!topics.ready || (id && !existing.data) || (from && !ticket.data)) return <Page title="Yazı" back="/bilgi" narrow><p className="hint">Yükleniyor…</p></Page>;
  const a = existing.data?.article;
  const t = ticket.data?.ticket;
  const initial = a ? { ...a, topicId: a.topicId ?? '' }
    : t ? { title: t.complaint.slice(0, 200), body: ticket.data!.resolution ?? '', topicId: topics.active.find((x) => fold(x.name).includes('ariza'))?.id ?? '' }
    : { topicId: '' };
  const num = (v: unknown) => (v ? Number(v) : null);
  return <FormPage title={a ? 'Yazıyı düzenle' : 'Yeni yazı'} sub={t ? `${t.no} numaralı servis kaydından. Kaydedince o kayda bağlanır.` : a ? undefined : 'Türün kendi alanları varsa yazıyı kaydedince açılan sayfada doldurulur.'} busy={send.isPending} onClose={() => navigate(-1)} initial={initial}
    fields={[{ name: 'title', label: 'Başlık', required: true, hint: 'Örnek: Yeni yazıcı ağa nasıl tanıtılır' }, { name: 'topicId', label: 'Tür', type: 'select', half: true, options: [{ value: '', label: 'Seçilmedi' }, ...topics.active.map((g) => ({ value: String(g.id), label: g.name }))] },
      { name: 'tags', label: 'Etiketler', half: true, hint: 'Virgülle ayırın: kurulum, ağ, canon' },
      { name: 'body', label: 'Yazı', type: 'area', required: true, hint: 'Satır başına "# " yazarsanız başlık, "## " alt başlık, "- " madde olur.' }]}
    onSubmit={(v) => send.mutate({ path: a ? `/kb/${a.id}` : '/kb', method: a ? 'PUT' : 'POST', body: { title: v.title, body: v.body, tags: v.tags, topicId: num(v.topicId), ticketId: a ? null : from } },
      { onSuccess: (r) => { client.invalidateQueries(); navigate(a ? `/bilgi/${a.id}` : from ? `/servis/${from}` : `/bilgi/${r.id}`, { replace: true }); } })} />;
}

export function ArticlePage({ me }: { me: Me }) {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Detail>(`/kb/${id}`);
  const topics = useDefs('KB_TOPIC');
  const groups = useDefs('FAULT_GROUP');
  const send = useSend('Yazı silindi');
  const d = q.data;
  if (!d) return <Page title="Yazı" back="/bilgi"><Loaded q={q}>{() => null}</Loaded></Page>;
  const a = d.article;
  const office = me.role === 'ADMIN' || me.role === 'OFFICE';
  const heads = parse(a.body).filter((b) => b.id);
  return (
    <Page title={a.title} sub={a.topicId ? topics.name(a.topicId) : undefined} back="/bilgi" action={<Link className="btn small" to={`/bilgi/${a.id}/duzenle`}>Düzenle</Link>}>
      <div className="grid main">
        <div className="stack">
          <Card><Rich text={a.body} /></Card>
          {d.tickets.length > 0 && <Card title="Kullanıldığı servis kayıtları" sub={`${d.tickets.length} işte işe yaradı`}>
            {d.tickets.map((t) => <Row key={t.id} to={`/servis/${t.id}`} title={`${t.no}, ${t.customerTitle}`} sub={t.device ?? undefined} right="›" />)}
          </Card>}
        </div>
        <div className="stack">
          {heads.length > 1 && <Card title="İçindekiler"><ul className="toc">{heads.map((h) => <li key={h.id} className={h.kind === 'sub' ? 'sub' : ''}><a href={`#${h.id}`}>{h.text}</a></li>)}</ul></Card>}
          <ExtraCard entity="ARTICLE" id={a.id} />
          <Card title="Bilgi"><Facts items={[['Tür', a.topicId ? topics.name(a.topicId) : 'Seçilmedi'], ['Etiketler', tagsOf(a).length ? <Tags key="t" a={a} /> : 'Yok'], ['Servis kaydından', [a.faultGroupId && groups.name(a.faultGroupId), a.deviceModel].filter(Boolean).join(', ') || null], ['Yazan', a.createdBy], ['Güncellendi', moment(a.updatedAt)]]} /></Card>
          {office && <div className="actions"><ConfirmButton className="btn danger" label="Yazıyı sil" confirm="Sil" question={`"${a.title}" silinsin mi? Servis kayıtlarındaki bağlantıları da kalkar.`} onConfirm={() => send.mutate({ path: `/kb/${a.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/bilgi', { replace: true }) })} /></div>}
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
