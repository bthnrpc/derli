import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { useSend } from '../../api';
import { Dropdown } from '../../select';
import { Card, Page } from '../../ui';

interface Root { key: string; title: string; status: string; imported: boolean }
interface Field { id: string; name: string }
interface Discover { projectCount: number; issueTypes: string[]; numberFields: Field[]; dateFields: Field[] }
interface Result { key: string; projectId: number; projectName: string; created: number; updated: number; comments: number; files: number; links: number; newTypes: string[]; fields: string[]; unmatchedPeople: string[] }

/**
 * Jira'dan proje aktarımı. Bağlanınca Jira'daki iş tipleri ve alanlar okunur, kullanıcı hiçbir adı elle yazmaz.
 * Proje ya Jira projesinin tamamıdır ya da seçilen iş tipindeki her iştir (örneğin Workstream). Bağlantı bilgisi sunucuda saklanmaz.
 */
export function JiraImport() {
  const client = useQueryClient();
  const [conn, setConn] = useState({ site: '', email: '', token: '' });
  const [found, setFound] = useState<Discover | null>(null);
  const [rootType, setRootType] = useState('');
  const [roots, setRoots] = useState<Root[] | null>(null);
  const [picked, setPicked] = useState<string[]>([]);
  const [completion, setCompletion] = useState('');
  const [format, setFormat] = useState('FRACTION');
  const [start, setStart] = useState('');
  const [results, setResults] = useState<Result[] | null>(null);
  const [error, setError] = useState('');
  const look = useSend<Discover>();
  const list = useSend<{ roots: Root[] }>();
  const run = useSend<Result[]>();
  const set = (k: keyof typeof conn) => (e: { target: { value: string } }) => setConn({ ...conn, [k]: e.target.value });
  const fail = (e: Error) => setError(e.message);

  const load = (type: string) => {
    setRootType(type);
    setRoots(null);
    setPicked([]);
    list.mutate({ path: '/jira/preview', body: { ...conn, rootType: type || null } }, { onSuccess: (p) => setRoots(p.roots), onError: fail });
  };
  const connect = () => {
    if (!conn.site.trim() || !conn.email.trim() || !conn.token.trim()) return setError('Jira adresi, e-posta ve API anahtarı gerekli');
    setError('');
    setResults(null);
    look.mutate({ path: '/jira/discover', body: conn }, {
      onSuccess: (d) => {
        setFound(d);
        // Kök gibi duran bir iş tipi varsa onunla başlanır; yoksa her Jira projesi bir projedir
        load(d.issueTypes.find((t) => /^(workstream|proje|project)$/i.test(t)) ?? '');
      },
      onError: fail,
    });
  };
  const go = () => {
    setError('');
    run.mutate({ path: '/jira/import', body: { ...conn, keys: picked, completionField: completion || null, completionFormat: format, startField: start || null } },
      { onSuccess: (r) => { setResults(r); client.invalidateQueries(); }, onError: fail });
  };

  return (
    <Page title="Jira'dan aktar" sub="Jira'daki projeleri işleri, iş türleri, durumları, alanları, yorumları ve ekleriyle buraya taşır. Aynı projeyi yeniden aktarırsanız kayıtlar çoğalmaz, güncellenir." back="/projeler" narrow>
      <Card title="1. Jira bağlantısı" sub="API anahtarını Atlassian hesabınızın Güvenlik sayfasından üretirsiniz. Burada saklanmaz.">
        <div className="form">
          <div className="field cell"><label htmlFor="j-site">Jira adresi</label><input id="j-site" value={conn.site} onChange={set('site')} placeholder="https://firmaniz.atlassian.net" autoCapitalize="none" /></div>
          <div className="field cell half"><label htmlFor="j-mail">E-posta</label><input id="j-mail" type="email" value={conn.email} onChange={set('email')} autoComplete="off" /></div>
          <div className="field cell half"><label htmlFor="j-token">API anahtarı</label><input id="j-token" type="password" value={conn.token} onChange={set('token')} autoComplete="off" /></div>
          <div className="cell actions"><button className="btn primary" disabled={look.isPending} onClick={connect}>{look.isPending ? 'Bağlanıyor…' : found ? 'Yeniden bağlan' : 'Bağlan'}</button></div>
        </div>
      </Card>
      {found && !results && (
        <>
          <Card title="2. Jira'da proje nedir?" sub={`Jira'da ${found.projectCount} proje ve ${found.issueTypes.length} iş tipi bulundu.`}>
            <div className="form">
              <div className="field cell"><span className="label">Buradaki her proje</span>
                <Dropdown label="Proje sayılan" value={rootType} onChange={(v) => load(String(v))} options={[{ id: '', label: 'Bir Jira projesinin tamamı' }, ...found.issueTypes.map((t) => ({ id: t, label: `"${t}" tipindeki her iş; altındaki işler onun işleri olur` }))]} />
                <small>Jira'da her işinizi bir üst iş altında topluyorsanız o üst işin tipini seçin.</small></div>
            </div>
          </Card>
          <Card title="3. Aktarılacak projeler" sub={roots ? (roots.length ? `${roots.length} proje bulundu` : undefined) : 'Okunuyor…'}
            action={roots && roots.length > 1 ? <button className="btn small quiet" onClick={() => setPicked(picked.length === roots.length ? [] : roots.map((r) => r.key))}>{picked.length === roots.length ? 'Hiçbiri' : 'Hepsi'}</button> : undefined}>
            {(roots ?? []).map((r) => (
              <label key={r.key} className="row check-row">
                <input type="checkbox" checked={picked.includes(r.key)} onChange={() => setPicked(picked.includes(r.key) ? picked.filter((k) => k !== r.key) : [...picked, r.key])} />
                <span className="row-main"><span className="row-title">{r.title}</span><span className="row-sub">{r.key}, {r.status}{r.imported && ' · daha önce aktarıldı, güncellenecek'}</span></span>
              </label>
            ))}
            {roots && !roots.length && <p className="muted">Bu seçimle aktarılacak kayıt bulunamadı.</p>}
          </Card>
          <Card title="4. Alan eşleme" sub="İş türleri, durumlar, seçimli özel alanlar, yorumlar, ekler ve bağlantılar kendiliğinden aktarılır. Aşağıdakiler isteğe bağlıdır.">
            <div className="form">
              <div className="field cell half"><span className="label">Tamamlanma yüzdesi alanı</span><Dropdown label="Tamamlanma alanı" value={completion} onChange={(v) => setCompletion(String(v))} options={[{ id: '', label: 'Yok: yalnız biten iş %100 sayılır' }, ...found.numberFields.map((f) => ({ id: f.id, label: f.name }))]} /></div>
              {completion && <div className="field cell half"><span className="label">Bu alandaki değer</span><Dropdown label="Değer biçimi" value={format} onChange={(v) => setFormat(String(v))} options={[{ id: 'FRACTION', label: '0 ile 1 arası (0,5 = %50)' }, { id: 'PERCENT', label: '0 ile 100 arası (50 = %50)' }]} /></div>}
              <div className="field cell half"><span className="label">Başlangıç tarihi alanı</span><Dropdown label="Başlangıç alanı" value={start} onChange={(v) => setStart(String(v))} options={[{ id: '', label: 'Yok' }, ...found.dateFields.map((f) => ({ id: f.id, label: f.name }))]} /></div>
            </div>
          </Card>
        </>
      )}
      {results && (
        <Card title="Aktarım tamamlandı">
          {results.map((r) => (
            <div key={r.key} className="row">
              <span className="row-main">
                <Link className="row-title" to={`/projeler/${r.projectId}`}>{r.projectName}</Link>
                <span className="row-sub">{r.key}: {r.created} iş eklendi, {r.updated} iş güncellendi, {r.comments} yorum, {r.files} dosya, {r.links} bağlantı alındı</span>
                {r.newTypes.length > 0 && <span className="row-sub">Yeni iş türleri: {r.newTypes.join(', ')}</span>}
                {r.fields.length > 0 && <span className="row-sub">Alanlar: {r.fields.join(', ')}</span>}
                {r.unmatchedPeople.length > 0 && <span className="row-sub neg">Kullanıcısı bulunamadığı için atanmadı: {r.unmatchedPeople.join(', ')}. Bu kişileri Ayarlar, Kullanıcılar'dan aynı adla ekleyip yeniden aktarın.</span>}
              </span>
            </div>
          ))}
        </Card>
      )}
      {error && <p className="form-error" role="alert">{error}</p>}
      {found && !results && <div className="dock"><button className="btn primary" disabled={!picked.length || run.isPending} onClick={go}>{run.isPending ? 'Aktarılıyor…' : picked.length ? `${picked.length} projeyi aktar` : 'Proje seçin'}</button></div>}
      {results && <div className="dock"><button className="btn" onClick={() => setResults(null)}>Başka proje aktar</button><Link className="btn primary" to="/projeler">Projelere git</Link></div>}
    </Page>
  );
}
