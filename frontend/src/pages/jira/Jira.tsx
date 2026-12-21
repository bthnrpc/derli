import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { type Me, useGet, useSend } from '../../api';
import { Donut } from '../../charts';
import { FilterBox, groupBy } from '../../filter';
import { day, fold } from '../../format';
import { Dropdown } from '../../select';
import { toast } from '../../toast';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Row, Stat, Table, useSub } from '../../ui';

interface Settings { connected: boolean; mode: 'OAUTH' | 'TOKEN' | null; oauthReady: boolean; site: string; email: string | null; rootType: string | null; completionField: string | null; completionFormat: string; startField: string | null }
interface Field { id: string; name: string }
interface Options { projectCount: number; issueTypes: string[]; numberFields: Field[]; dateFields: Field[] }
interface Root { key: string; title: string; status: string; imported: boolean }
interface Issue { key: string; title: string; type: string; status: string; category: 'TODO' | 'DOING' | 'DONE'; assignee: string | null; priority: string | null; due: string | null; updated: string | null; progress: number; parentKey: string | null }
interface Board { key: string; title: string; status: string; description: string | null; site: string; imported: boolean; issues: Issue[] }
interface Detail { issue: Issue; description: string | null; transitions: Field[]; people: Field[]; comments: { author: string; at: string; body: string | null }[]; types: string[] }
interface Imported { projectId: number; projectName: string; created: number; updated: number }

const TONE = { TODO: 'gray', DOING: 'blue', DONE: 'green' } as const;
const StatusBadge = ({ i }: { i: Issue }) => <span className={`badge ${TONE[i.category]}`}>{i.status}</span>;

/**
 * Jira modülü: Derlip'in kendi projelerinden ayrıdır, doğrudan Jira üzerinde çalışır. Burada yapılan her değişiklik Jira'ya yazılır,
 * Derlip'e kayıt düşmez. Proje ancak "Derlip'e aktar" denirse Derlip'e taşınır ve oradan sürer.
 */
export function JiraHome() {
  const settings = useGet<Settings>('/jira/settings');
  const roots = useGet<{ roots: Root[] }>('/jira/live', settings.data?.connected === true);
  const [q, setQ] = useState('');
  if (settings.data && !settings.data.connected)
    return <Page title="Jira" narrow><div className="card hint"><p>Jira hesabınız henüz bağlı değil. Bağlayınca Jira'daki projelerinizi buradan izler ve yönetirsiniz.</p><Link className="btn primary" to="/jira/ayarlar">Jira'yı bağla</Link></div></Page>;
  const rows = (roots.data?.roots ?? []).filter((r) => fold(`${r.key} ${r.title} ${r.status}`).includes(fold(q)));
  return (
    <Page title="Jira projeleri" action={settings.data?.site ? <a className="btn small" href={settings.data.site.startsWith('http') ? settings.data.site : `https://${settings.data.site}`} target="_blank" rel="noreferrer">Jira'yı aç</a> : undefined}>
      <FilterBox q={q} onQ={setQ} placeholder="Proje adı ya da anahtar ara" />
      <Loaded q={roots}>{() => <Table rows={rows} rowKey={(r) => r.key} to={(r) => `/jira/p/${r.key}`} empty="Proje bulunamadı. Bağlantı ekranından proje sayılan iş tipini kontrol edin."
        columns={[{ head: 'Anahtar', cell: (r) => r.key, text: (r) => r.key, sort: (r) => r.key }, { head: 'Proje', cell: (r) => r.title, text: (r) => r.title, sort: (r) => r.title }, { head: 'Durum', cell: (r) => r.status, text: (r) => r.status, sort: (r) => r.status },
          { head: 'Derlip', cell: (r) => (r.imported ? <span className="badge green">Aktarıldı</span> : ''), text: (r) => (r.imported ? 'Aktarıldı' : '') }]}
        phone={(r) => ({ title: r.title, sub: `${r.key}, ${r.status}`, right: r.imported ? <span className="badge green">Aktarıldı</span> : undefined })} />}</Loaded>
    </Page>
  );
}

export function JiraBoard() {
  const { key = '' } = useParams();
  const client = useQueryClient();
  const q0 = useGet<Board>(`/jira/live/${key}`);
  const [params, setParams] = useSearchParams();
  const view = params.get('g') === 'ozet' ? 'ozet' : 'liste';
  const [sub, open] = useSub();
  const [q, setQ] = useState('');
  const [cat, setCat] = useState('');
  const [type, setType] = useState('');
  const [who, setWho] = useState('');
  const [by, setBy] = useState('');
  const move = useSend<Imported>();
  const add = useSend('İş Jira\'da açıldı');
  const b = q0.data;
  if (!b) return <Page title="Jira projesi" back="/jira"><Loaded q={q0}>{() => null}</Loaded></Page>;
  if (sub === 'yeni') return <NewIssue parent={b.key} onClose={() => open(null)} send={add} />;
  if (sub) return <IssuePage issueKey={sub} board={b} onClose={() => open(null)} />;
  const all = b.issues;
  const uniq = (f: (i: Issue) => string | null) => [...new Set(all.map(f).filter(Boolean) as string[])].sort((x, y) => x.localeCompare(y, 'tr'));
  const rows = all.filter((i) => (!cat || i.category === cat) && (!type || i.type === type) && (!who || (who === '-' ? !i.assignee : i.assignee === who)) && fold(`${i.key} ${i.title} ${i.assignee ?? ''} ${i.status}`).includes(fold(q)));
  const count = (c: string) => all.filter((i) => i.category === c).length;
  const rate = all.length ? Math.round(all.reduce((s, i) => s + i.progress, 0) / all.length) : 0;
  const tally = (f: (i: Issue) => string) => Object.entries(all.reduce<Record<string, number>>((m, i) => ({ ...m, [f(i)]: (m[f(i)] ?? 0) + 1 }), {})).sort((x, y) => y[1] - x[1]).map(([name, value]) => ({ key: name, name, value }));
  const toDerli = () => move.mutate({ path: `/jira/live/${b.key}/import` }, { onSuccess: (r) => { toast(`${r.projectName}: ${r.created} iş eklendi, ${r.updated} iş güncellendi`); client.invalidateQueries(); } });
  return (
    <Page title={b.title} sub={`${b.key}, ${b.status}`} back="/jira" views={{ value: view, onChange: (v: string) => setParams({ g: v }, { replace: true }), options: [['liste', 'İşler'], ['ozet', 'Özet']] }}
      action={<>
        <a className="btn small quiet" href={`${b.site}/browse/${b.key}`} target="_blank" rel="noreferrer">Jira'da aç</a>
        <ConfirmButton className="btn small" label={b.imported ? 'Derlip\'te güncelle' : 'Derlip\'e aktar'} confirm="Aktar" question={`"${b.title}" projesi işleri, yorumları ve ekleriyle Derlip'e ${b.imported ? 'yeniden aktarılıp güncellensin' : 'aktarılsın'} mi? Jira'daki kayıtlar değişmez.`} onConfirm={toDerli} disabled={move.isPending} />
        {b.key.includes('-') && <button className="btn small primary" onClick={() => open('yeni')}>Yeni iş</button>}
      </>}>
      {view === 'liste' && <FilterBox q={q} onQ={setQ} placeholder="İş, anahtar, kişi ara" groups={[
        { label: 'Durum', value: cat, onChange: setCat, options: [['', 'Tümü'], ['TODO', 'Yapılacak', count('TODO')], ['DOING', 'Devam eden', count('DOING')], ['DONE', 'Biten', count('DONE')]] },
        { label: 'Tür', value: type, onChange: setType, options: [['', 'Tüm türler'], ...uniq((i) => i.type).map((t): [string, string] => [t, t])] },
        { label: 'Atanan', value: who, onChange: setWho, options: [['', 'Herkes'], ...uniq((i) => i.assignee).map((t): [string, string] => [t, t]), ['-', 'Atanmamış']] },
        groupBy(by, setBy, [['tur', 'Türe göre'], ['kisi', 'Atanana göre'], ['durum', 'Duruma göre']])]} />}
      <div className="stats"><Stat label="Tamamlanma" value={`%${rate}`} hint={`${all.length} iş`} /><Stat label="Yapılacak" value={count('TODO')} /><Stat label="Devam eden" value={count('DOING')} /><Stat label="Biten" value={count('DONE')} /></div>
      {view === 'liste' && <Table rows={rows} rowKey={(i) => i.key} to={(i) => `?s=${i.key}`} csv={`jira-${b.key}`} empty="Bu seçimle iş yok."
        group={!by ? undefined : (i) => (by === 'tur' ? i.type : by === 'kisi' ? i.assignee ?? 'Atanmamış' : i.status)}
        columns={[{ head: 'Anahtar', cell: (i) => i.key, text: (i) => i.key, sort: (i) => i.key }, { head: 'İş', cell: (i) => i.title, text: (i) => i.title, sort: (i) => i.title }, { head: 'Tür', cell: (i) => i.type, text: (i) => i.type, sort: (i) => i.type },
          { head: 'Durum', cell: (i) => <StatusBadge i={i} />, text: (i) => i.status, sort: (i) => i.status }, { head: 'Atanan', cell: (i) => i.assignee ?? '', text: (i) => i.assignee ?? '', sort: (i) => i.assignee ?? '' },
          { head: 'Bitiş', cell: (i) => (i.due ? day(i.due) : ''), text: (i) => i.due ?? '', sort: (i) => i.due ?? '' }, { head: 'İlerleme', num: true, cell: (i) => `%${i.progress}`, text: (i) => i.progress, sort: (i) => i.progress }]}
        phone={(i) => ({ title: i.title, sub: [i.key, i.type, i.assignee].filter(Boolean).join(', '), right: <><StatusBadge i={i} /><small>%{i.progress}</small></> })} />}
      {view === 'ozet' && (
        <div className="grid three">
          <Card title="Duruma göre"><Donut rows={tally((i) => i.status)} unit="iş" /></Card>
          <Card title="Türe göre"><Donut rows={tally((i) => i.type)} unit="iş" /></Card>
          <Card title="Kişiye göre"><Donut rows={tally((i) => i.assignee ?? 'Atanmamış')} unit="iş" /></Card>
        </div>
      )}
      {view === 'ozet' && b.description && <Card title="Açıklama"><p className="pre">{b.description}</p></Card>}
    </Page>
  );
}

function NewIssue({ parent, onClose, send }: { parent: string; onClose: () => void; send: ReturnType<typeof useSend> }) {
  const detail = useGet<Detail>(`/jira/issue/${parent}`);
  const client = useQueryClient();
  if (!detail.data) return <Page title="Yeni iş" onBack={onClose} narrow><Loaded q={detail}>{() => null}</Loaded></Page>;
  return <FormPage title="Yeni iş" sub={`${parent} altında Jira'da açılır`} busy={send.isPending} onClose={onClose} submit="Jira'da aç"
    fields={[{ name: 'title', label: 'İş', required: true }, { name: 'type', label: 'Tür', type: 'select', options: detail.data.types.map((t) => ({ value: t, label: t })) }]}
    onSubmit={(v) => send.mutate({ path: `/jira/issue/${parent}/children`, body: v }, { onSuccess: () => { client.invalidateQueries(); onClose(); } })} />;
}

function IssuePage({ issueKey, board, onClose }: { issueKey: string; board: Board; onClose: () => void }) {
  const q = useGet<Detail>(`/jira/issue/${issueKey}`);
  const client = useQueryClient();
  const send = useSend('Jira\'ya yazıldı');
  const [text, setText] = useState('');
  const d = q.data;
  if (!d) return <Page title={issueKey} onBack={onClose}><Loaded q={q}>{() => null}</Loaded></Page>;
  const i = d.issue;
  const done = { onSuccess: () => client.invalidateQueries() };
  return (
    <Page title={i.title} sub={`${i.key}, ${i.type}`} onBack={onClose} action={<a className="btn small quiet" href={`${board.site}/browse/${i.key}`} target="_blank" rel="noreferrer">Jira'da aç</a>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Açıklama"><p className="pre">{d.description ?? 'Açıklama yok.'}</p></Card>
          <Card title="Yorumlar" sub="Yazdığınız yorum Jira'ya eklenir">
            {d.comments.map((c, n) => <Row key={n} title={c.author} sub={<span className="pre">{c.body}</span>} right={<small>{c.at ? day(c.at.slice(0, 10)) : ''}</small>} />)}
            {!d.comments.length && <p className="muted">Yorum yok.</p>}
            <div className="pad stack"><textarea rows={3} value={text} onChange={(e) => setText(e.target.value)} placeholder="Yorum yazın" aria-label="Yorum" />
              <div className="inline"><button className="btn primary small" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/jira/issue/${i.key}/comment`, body: { body: text } }, { onSuccess: () => { setText(''); client.invalidateQueries(); } })}>Yorumu gönder</button></div></div>
          </Card>
        </div>
        <div className="stack">
          <Card title="Durum ve atama" sub="Değişiklik doğrudan Jira'ya yazılır">
            <div className="pad stack">
              <div className="field"><span className="label">Durum: {i.status}</span><Dropdown label="Durumu değiştir" placeholder={d.transitions.length ? 'Durumu değiştir' : 'Geçiş yok'} disabled={!d.transitions.length || send.isPending} value={null} onChange={(v) => send.mutate({ path: `/jira/issue/${i.key}/transition`, body: { id: String(v) } }, done)} options={d.transitions.map((t) => ({ id: t.id, label: t.name }))} /></div>
              <div className="field"><span className="label">Atanan: {i.assignee ?? 'yok'}</span><Dropdown label="Atananı değiştir" placeholder="Atananı değiştir" disabled={send.isPending} value={null} onChange={(v) => send.mutate({ path: `/jira/issue/${i.key}/assignee`, method: 'PUT', body: { accountId: String(v) } }, done)} options={[{ id: '', label: 'Kimse' }, ...d.people.map((p) => ({ id: p.id, label: p.name }))]} /></div>
            </div>
          </Card>
          <Card title="Bilgi"><Facts items={[['Öncelik', i.priority ?? ''], ['Bitiş', i.due ? day(i.due) : ''], ['İlerleme', `%${i.progress}`], ['Son güncelleme', i.updated ? day(i.updated) : ''], ['Üst iş', i.parentKey ?? '']]} /></Card>
        </div>
      </div>
    </Page>
  );
}

/** Bağlantı ve eşleme. Standart yol OAuth 2.0: kullanıcı Atlassian'da onay verir, şifre ya da anahtar buraya yazılmaz. */
export function JiraSettings({ me }: { me: Me }) {
  const client = useQueryClient();
  const [params] = useSearchParams();
  const q = useGet<Settings>('/jira/settings');
  const options = useGet<Options>('/jira/options', q.data?.connected === true);
  const send = useSend('Kaydedildi');
  const [token, setToken] = useState({ site: '', email: '', token: '' });
  const [map, setMap] = useState<Partial<Settings>>({});
  const [manual, setManual] = useState(false);
  const s = q.data;
  if (!s) return <Page title="Jira bağlantısı" narrow><Loaded q={q}>{() => null}</Loaded></Page>;
  const admin = me.role === 'ADMIN';
  const v = { rootType: s.rootType ?? '', completionField: s.completionField ?? '', completionFormat: s.completionFormat, startField: s.startField ?? '', ...map } as { rootType: string; completionField: string; completionFormat: string; startField: string };
  const result = params.get('oauth');
  const save = (body: object) => send.mutate({ path: '/jira/settings', method: 'PUT', body }, { onSuccess: () => { setMap({}); client.invalidateQueries(); } });
  return (
    <Page title="Jira bağlantısı" sub="Jira uygulaması Derlip'in kendi projelerinden ayrıdır; buradaki işler Jira'da durur. İsterseniz bir projeyi sonradan Derlip'e aktarırsınız." narrow>
      {result === 'tamam' && <p className="notice">Jira bağlandı.</p>}
      {result && result !== 'tamam' && <p className="form-error" role="alert">{result === 'site' ? 'Atlassian bu hesap için erişilebilir bir Jira sitesi döndürmedi.' : 'Jira onayı tamamlanamadı. Yeniden deneyin.'}</p>}
      <Card title="Bağlantı" sub={s.connected ? `${s.site} adresine ${s.mode === 'OAUTH' ? 'Atlassian onayıyla (OAuth 2.0)' : `API anahtarıyla (${s.email})`} bağlı` : 'Bağlı değil'}>
        <div className="pad stack">
          {!admin && <p className="muted">Bağlantıyı yalnızca yönetici kurabilir.</p>}
          {admin && s.oauthReady && <div className="actions"><a className="btn primary" href="/api/jira/oauth/start">{s.connected ? 'Yeniden bağlan' : 'Jira ile bağlan'}</a></div>}
          {admin && s.oauthReady && <p className="muted">Atlassian'ın sayfasına gider, hesabınızla onay verirsiniz. Şifreniz bu programa yazılmaz.</p>}
          {admin && !s.oauthReady && <p className="muted">Bu kurulumda Atlassian OAuth uygulaması tanımlı değil. Kurulumu yapan kişi DERLI_JIRA_CLIENT_ID ve DERLI_JIRA_CLIENT_SECRET değerlerini verince "Jira ile bağlan" düğmesi çıkar. O zamana kadar API anahtarıyla bağlanabilirsiniz.</p>}
          {admin && <button className="link-btn" onClick={() => setManual(!manual)}>{manual ? 'API anahtarıyla bağlanmayı gizle' : 'API anahtarıyla bağlan'}</button>}
        </div>
        {admin && manual && (
          <div className="form">
            <div className="field cell"><label htmlFor="js">Jira adresi</label><input id="js" value={token.site} onChange={(e) => setToken({ ...token, site: e.target.value })} placeholder="https://firmaniz.atlassian.net" autoCapitalize="none" /></div>
            <div className="field cell half"><label htmlFor="je">E-posta</label><input id="je" type="email" value={token.email} onChange={(e) => setToken({ ...token, email: e.target.value })} autoComplete="off" /></div>
            <div className="field cell half"><label htmlFor="jt">API anahtarı</label><input id="jt" type="password" value={token.token} onChange={(e) => setToken({ ...token, token: e.target.value })} autoComplete="off" /><small>Şifreli saklanır, ekranda bir daha gösterilmez.</small></div>
            <div className="cell actions"><button className="btn primary" disabled={send.isPending || !token.site || !token.email || !token.token} onClick={() => save({ ...token, ...v })}>Bağlan</button></div>
          </div>
        )}
      </Card>
      {s.connected && (
        <Card title="Eşleme" sub={options.data ? `Jira'da ${options.data.projectCount} proje ve ${options.data.issueTypes.length} iş tipi bulundu` : 'Jira okunuyor…'}>
          {options.error && <p className="form-error" role="alert">{options.error.message}</p>}
          {options.data && (
            <div className="form">
              <div className="field cell"><span className="label">Proje sayılan</span><Dropdown label="Proje sayılan" disabled={!admin} value={v.rootType} onChange={(x) => setMap({ ...map, rootType: String(x) })} options={[{ id: '', label: 'Bir Jira projesinin tamamı' }, ...options.data.issueTypes.map((t) => ({ id: t, label: `"${t}" tipindeki her iş; altındaki işler onun işleri olur` }))]} /></div>
              <div className="field cell half"><span className="label">Tamamlanma yüzdesi alanı</span><Dropdown label="Tamamlanma alanı" disabled={!admin} value={v.completionField} onChange={(x) => setMap({ ...map, completionField: String(x) })} options={[{ id: '', label: 'Yok: yalnız biten iş %100 sayılır' }, ...options.data.numberFields.map((f) => ({ id: f.id, label: f.name }))]} /></div>
              {v.completionField && <div className="field cell half"><span className="label">Bu alandaki değer</span><Dropdown label="Değer biçimi" disabled={!admin} value={v.completionFormat} onChange={(x) => setMap({ ...map, completionFormat: String(x) })} options={[{ id: 'FRACTION', label: '0 ile 1 arası (0,5 = %50)' }, { id: 'PERCENT', label: '0 ile 100 arası (50 = %50)' }]} /></div>}
              <div className="field cell half"><span className="label">Başlangıç tarihi alanı</span><Dropdown label="Başlangıç alanı" disabled={!admin} value={v.startField} onChange={(x) => setMap({ ...map, startField: String(x) })} options={[{ id: '', label: 'Yok' }, ...options.data.dateFields.map((f) => ({ id: f.id, label: f.name }))]} /></div>
              {admin && <div className="cell actions"><button className="btn primary" disabled={send.isPending || !Object.keys(map).length} onClick={() => save(v)}>Eşlemeyi kaydet</button></div>}
            </div>
          )}
        </Card>
      )}
    </Page>
  );
}
