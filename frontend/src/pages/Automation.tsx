import { Link } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { day, moment, money, num } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, useSub } from '../ui';

interface Trigger { key: string; event: boolean; name: string; desc: string; daysLabel: string | null; amountLabel: string | null; link: string; sample: string }
interface Action { key: string; name: string; desc: string }
interface Sample { name: string; trigger: string; days: number; minAmount: number | null; action: string; target: string | null; repeatDays: number; subject: string | null; message: string | null }
interface Named { id: number; name: string }
interface Options { triggers: Trigger[]; actions: Action[]; samples: Sample[]; roles: Named[]; users: Named[]; mailReady: boolean }
interface Rule { id: number; name: string; triggerKey: string; days: number; minAmount: number | null; action: string; target: string | null; targetId: number | null; email: string | null; subject: string | null;
  message: string; repeatDays: number; active: boolean; lastRun: string | null; lastCount: number | null; url: string | null; secret: string | null }
interface Hit { id: number; doc: string | null; customer: string | null; amount: number | null; day: string | null }
interface Preview { total: number; fresh: number; rows: Hit[] }
interface LogRow { id: number; entityId: number; title: string | null; result: string; ok: boolean; createdAt: string }

const TARGETS: [string, string][] = [['OWNER', 'Kaydın sorumlusu (yoksa yöneticiler)'], ['ADMINS', 'Yöneticiler'], ['ROLE', 'Bir roldeki herkes'], ['USER', 'Belirli bir kişi']];
const HINT = 'Yazının içinde şunlar kendiliğinden dolar: {musteri}, {belge}, {tutar}, {miktar}, {tarih}, {gun}, {firma}, {yorum} (Google yorum bağlantınız)';

/** Kuralın tek cümlelik özeti: ne olunca, ne yapılır. */
function summary(r: Rule, o: Options) {
  const t = o.triggers.find((x) => x.key === r.triggerKey);
  const who = r.action === 'NOTIFY' ? (r.target === 'ROLE' ? o.roles.find((x) => x.id === r.targetId)?.name : r.target === 'USER' ? o.users.find((x) => x.id === r.targetId)?.name : TARGETS.find(([k]) => k === r.target)?.[1].replace(/ \(.*/, '')) : r.action === 'EMAIL' ? r.email : 'müşteri';
  return `${t?.name ?? 'Uygulaması kapalı'}${t?.daysLabel ? `, ${r.days} gün` : ''}${r.minAmount ? `, en az ${money(r.minAmount)}` : ''} → ${r.action === 'FETCH_INCOMING' ? 'gelen faturaları al' : r.action === 'FETCH_ORDERS' ? 'siparişleri al' : r.action === 'FETCH_REVIEWS' ? 'Google yorumlarını al' : r.action === 'ORDER' ? 'sipariş taslağı' : r.action === 'WEBHOOK' ? 'adrese haber' : `${r.action === 'NOTIFY' ? 'bildirim' : 'e-posta'}: ${who ?? ''}`}`;
}

/** Ayarlar > Otomasyon: "şu olunca şunu yap" kuralları. Yalnız yönetici görür. */
export function AutomationSettings() {
  const o = useGet<Options>('/automation/options');
  const rules = useGet<Rule[]>('/automation/rules');
  const [sub, open] = useSub();
  const send = useSend<Rule>('Kural kaydedildi');
  if (!o.data || !rules.data) return <Page title="Otomasyon" back="/ayarlar" narrow><Loaded q={o}>{() => null}</Loaded></Page>;
  const d = o.data;
  const [kind, arg] = (sub ?? '').split(':');
  const rule = rules.data.find((r) => String(r.id) === arg);
  if (kind === 'yeni' && !arg) return <Pick o={d} onPick={(x) => open(x)} onClose={() => open(null)} />;
  if (kind === 'yeni' || kind === 'ornek' || (kind === 'duzenle' && rule)) {
    const sample = kind === 'ornek' ? d.samples[Number(arg)] : undefined;
    const t = d.triggers.find((x) => x.key === (rule?.triggerKey ?? sample?.trigger ?? arg));
    if (!t) return <Page title="Otomasyon" onBack={() => open(null)} narrow><p className="muted">Bu kuralın uygulaması açık değil.</p></Page>;
    return <RuleForm o={d} t={t} rule={rule} sample={sample} busy={send.isPending} onClose={() => open(rule ? `kural:${rule.id}` : null)}
      onSubmit={(body) => send.mutate({ path: rule ? `/automation/rules/${rule.id}` : '/automation/rules', method: rule ? 'PUT' : 'POST', body }, { onSuccess: (r) => open(`kural:${r.id}`) })} />;
  }
  if (kind === 'kural' && rule) return <RulePage rule={rule} o={d} onOpen={open} />;
  return (
    <Page title="Otomasyon" back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni kural</button>}>
      <Card title="Kurallar" sub="Program sizin yerinize izler: bir şey olduğunda ya da zamanı geldiğinde haber verir, müşteriye yazar.">
        {rules.data.map((r) => <Row key={r.id} onClick={() => open(`kural:${r.id}`)} faded={!r.active} title={r.name} sub={summary(r, d)} right={<span className={`badge ${r.active ? 'green' : 'gray'}`}>{r.active ? 'Açık' : 'Kapalı'}</span>} />)}
        {!rules.data.length && <p className="muted">Henüz kural yok. Aşağıdaki hazır kurallardan biriyle başlayabilirsiniz.</p>}
      </Card>
      <Card title="Hazır kurallar" sub="Seçtiğiniz kural formu doldurur; kaydetmeden önce değiştirebilirsiniz.">
        {d.samples.map((s, i) => <Row key={s.name} onClick={() => open(`ornek:${i}`)} title={s.name} sub={d.triggers.find((t) => t.key === s.trigger)?.event ? 'Olduğu anda çalışır' : 'Her sabah bakılır'} right="›" />)}
      </Card>
      {!d.mailReady && <p className="muted">Müşteriye e-posta gönderen kurallar için önce <Link to="/ayarlar/eposta"><u>e-posta hesabını</u></Link> girin.</p>}
    </Page>
  );
}

/** Yeni kuralın ilk adımı: ne olunca çalışacak. */
function Pick({ o, onPick, onClose }: { o: Options; onPick: (sub: string) => void; onClose: () => void }) {
  const list = (event: boolean) => o.triggers.filter((t) => t.event === event).map((t) => <Row key={t.key} onClick={() => onPick(`yeni:${t.key}`)} title={t.name} sub={t.desc} right="›" />);
  return (
    <Page title="Yeni kural" sub="Ne olunca çalışsın?" onBack={onClose} narrow>
      <Card title="Zamanı gelince" sub="Her sabah bakılır; koşulu tutan her kayıt için bir kez çalışır">{list(false)}</Card>
      <Card title="Olduğu anda" sub="İşlem yapıldığı anda çalışır">{list(true)}</Card>
    </Page>
  );
}

function RuleForm({ o, t, rule, sample, busy, onClose, onSubmit }: { o: Options; t: Trigger; rule?: Rule; sample?: Sample; busy: boolean; onClose: () => void; onSubmit: (body: unknown) => void }) {
  const noCustomer = t.key === 'stok.azaldi' || t.key === 'parti.sonkullanma' || t.key === 'gelen.fatura' || t.key === 'yorum.geldi';
  const daily = t.key === 'zaman.hersabah';
  // Soruyla sor kutusu formu adresteki değerlerle dolu açar (gün, tutar, eylem); kuralı kullanıcı gözden geçirip kaydeder
  const url = new URLSearchParams(window.location.search);
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Kuralın adı', required: true },
    ...(t.daysLabel ? [{ name: 'days', label: t.daysLabel, type: 'int' as const, required: true, half: true }] : []),
    ...(t.amountLabel ? [{ name: 'minAmount', label: t.amountLabel, type: 'number' as const, half: true }] : []),
    { name: 'action', label: 'Ne yapılsın?', type: 'select', required: true, options: o.actions.filter((a) => (a.key === 'FETCH_INCOMING' || a.key === 'FETCH_ORDERS' || a.key === 'FETCH_REVIEWS') === daily && (!noCustomer || a.key !== 'EMAIL_CUSTOMER') && (t.key === 'stok.azaldi' || a.key !== 'ORDER')).map((a) => ({ value: a.key, label: a.name })) },
    { name: 'target', label: 'Kime bildirilsin?', type: 'select', half: true, options: TARGETS.map(([value, label]) => ({ value, label })), show: (v) => v.action === 'NOTIFY' },
    { name: 'roleId', label: 'Rol', type: 'select', half: true, options: o.roles.map((r) => ({ value: String(r.id), label: r.name })), show: (v) => v.action === 'NOTIFY' && v.target === 'ROLE' },
    { name: 'userId', label: 'Kişi', type: 'select', half: true, options: o.users.map((u) => ({ value: String(u.id), label: u.name })), show: (v) => v.action === 'NOTIFY' && v.target === 'USER' },
    { name: 'email', label: 'E-posta adresi', type: 'email', show: (v) => v.action === 'EMAIL' },
    { name: 'url', label: 'Haber verilecek adres', show: (v) => v.action === 'WEBHOOK', hint: 'https:// ile başlamalı. Kaydın bilgisi bu adrese gönderilir; gönderimi doğrulamak için gizli anahtar kuralın sayfasında yazar.' },
    { name: 'subject', label: 'E-postanın konusu', show: (v) => v.action === 'EMAIL' || v.action === 'EMAIL_CUSTOMER', hint: 'Boş bırakırsanız kuralın adı yazılır.' },
    { name: 'message', label: 'Yazı', type: 'area', required: true, hint: HINT, show: (v) => v.action !== 'ORDER' && v.action !== 'FETCH_INCOMING' && v.action !== 'FETCH_ORDERS' && v.action !== 'FETCH_REVIEWS' },
    ...(t.event || daily ? [] : [{ name: 'repeatDays', label: 'Aynı kayıt için kaç günde bir yinelensin?', type: 'int' as const, hint: '0 yazarsanız her kayıt için yalnızca bir kez çalışır.' }]),
    { name: 'active', label: 'Kural açık', type: 'check', hint: 'Kapalı kural çalışmaz, silinmez.' },
  ];
  const initial = rule ? { ...rule, roleId: rule.target === 'ROLE' ? String(rule.targetId) : '', userId: rule.target === 'USER' ? String(rule.targetId) : '', target: rule.target ?? 'ADMINS' }
    : { name: sample?.name ?? t.name, days: sample?.days ?? (url.get('gun') ? Number(url.get('gun')) : t.daysLabel ? 7 : 0), minAmount: sample?.minAmount ?? (url.get('tutar') ? Number(url.get('tutar')) : undefined),
      action: sample?.action ?? (o.actions.some((a) => a.key === url.get('eylem')) ? url.get('eylem')! : daily ? (o.actions.find((x) => x.key.startsWith('FETCH_'))?.key ?? 'NOTIFY') : 'NOTIFY'), target: sample?.target ?? 'ADMINS', subject: sample?.subject, message: sample?.message ?? t.sample,
      repeatDays: sample?.repeatDays ?? 0, active: true };
  return <FormPage title={rule ? rule.name : 'Yeni kural'} sub={`${t.event ? 'Olduğu anda' : 'Her sabah'}: ${t.name}`} busy={busy} onClose={onClose} fields={fields} initial={initial}
    extra={!o.mailReady && <p className="muted">E-posta hesabı girilmemiş; e-posta gönderen kural çalışmaz. <Link to="/ayarlar/eposta"><u>E-posta ayarı</u></Link></p>}
    onSubmit={(v) => onSubmit({ name: v.name, triggerKey: t.key, days: v.days ?? 0, minAmount: v.minAmount ?? null, action: v.action, target: v.action === 'NOTIFY' ? v.target : null,
      targetId: v.action === 'NOTIFY' ? (v.target === 'ROLE' ? Number(v.roleId) || null : v.target === 'USER' ? Number(v.userId) || null : null) : null, email: v.email ?? null, url: v.url ?? null, subject: v.subject ?? null, message: v.message ?? t.sample,
      repeatDays: v.repeatDays ?? 0, active: v.active })} />;
}

function RulePage({ rule: r, o, onOpen }: { rule: Rule; o: Options; onOpen: (sub: string | null) => void }) {
  const t = o.triggers.find((x) => x.key === r.triggerKey);
  const timed = !!t && !t.event;
  const preview = useGet<Preview>(`/automation/rules/${r.id}/preview`, timed);
  const log = useGet<LogRow[]>(`/automation/rules/${r.id}/log`);
  const send = useSend<{ done: number; failed: number }>();
  const run = () => send.mutate({ path: `/automation/rules/${r.id}/run` });
  return (
    <Page title={r.name} sub={t ? `${t.event ? 'Olduğu anda' : 'Her sabah'}: ${t.name}` : 'Uygulaması kapalı'} onBack={() => onOpen(null)} narrow action={<>
      <span className={`badge ${r.active ? 'green' : 'gray'}`}>{r.active ? 'Açık' : 'Kapalı'}</span>
      {t && <button className="btn small" onClick={() => onOpen(`duzenle:${r.id}`)}>Düzenle</button>}
      {timed && <ConfirmButton className="btn small primary" label="Şimdi çalıştır" confirm="Çalıştır" disabled={send.isPending || !preview.data?.fresh}
        question={`${preview.data?.fresh ?? 0} kayıt için ${r.action === 'FETCH_INCOMING' ? 'gelen faturalar entegratörden alınacak' : r.action === 'FETCH_ORDERS' ? 'satış kanallarındaki siparişler alınacak' : r.action === 'FETCH_REVIEWS' ? 'Google yorumları alınacak' : r.action === 'ORDER' ? 'sipariş taslağı hazırlanacak' : r.action === 'NOTIFY' ? 'bildirim gönderilecek' : r.action === 'WEBHOOK' ? 'adrese haber verilecek' : 'e-posta gönderilecek'}. Bir çalışmada en çok 200 kayıt işlenir.`} onConfirm={run} />}</>}>
      <Card title="Kural">
        <Facts items={[['Ne olunca', t?.name], ['Koşul', [t?.daysLabel && `${r.days} gün`, r.minAmount != null && `en az ${money(r.minAmount)}`].filter(Boolean).join(', ') || null], ['Ne yapılır', o.actions.find((a) => a.key === r.action)?.name],
          ['Kime', r.action !== 'ORDER' && r.action !== 'WEBHOOK' && r.action !== 'FETCH_INCOMING' && r.action !== 'FETCH_ORDERS' && r.action !== 'FETCH_REVIEWS' && summary(r, o).split(': ').pop()], ['Adres', r.action === 'WEBHOOK' && r.url], ['İmza anahtarı', r.action === 'WEBHOOK' && r.secret && <code>{r.secret}</code>], ['Konu', r.subject], ['Yazı', r.action !== 'ORDER' && <span className="pre">{r.message}</span>], ['Yineleme', timed ? (r.repeatDays ? `${r.repeatDays} günde bir` : 'Her kayıt için bir kez') : null],
          ['Son çalışma', r.lastRun && `${moment(r.lastRun)}, ${num(r.lastCount ?? 0)} kayıt`]]} />
      </Card>
      {timed && <Card title="Şu an bekleyen kayıtlar" sub="Kural çalıştığında işleyeceği kayıtlar; daha önce işledikleri sayılmaz">
        <Loaded q={preview}>{(p) => <>
          {p.rows.map((h) => <Row key={h.id} to={`${t!.link}${h.id}`} title={h.doc ?? ''} sub={[h.customer !== h.doc && h.customer, h.day && day(h.day)].filter(Boolean).join(', ')} right={h.amount != null ? (t!.key === 'stok.azaldi' ? num(h.amount) : money(h.amount)) : undefined} />)}
          {!p.rows.length && <p className="muted">Şu an koşulu tutan yeni kayıt yok.</p>}
          {p.fresh > p.rows.length && <p className="muted">{num(p.fresh)} kayıttan ilk {p.rows.length} tanesi gösteriliyor.</p>}</>}</Loaded>
      </Card>}
      <Card title="Yaptıkları" sub="Son 100 işlem">
        {(log.data ?? []).map((l) => <Row key={l.id} to={t ? `${t.link}${l.entityId}` : undefined} title={l.title || 'Kayıt'} sub={l.result} right={<small className={l.ok ? undefined : 'neg'}>{moment(l.createdAt)}</small>} />)}
        {log.data && !log.data.length && <p className="muted">Bu kural henüz çalışmadı.</p>}
      </Card>
      <div className="actions"><ConfirmButton className="btn danger" label="Kuralı sil" confirm="Sil" question={`"${r.name}" silinecek; yaptıklarının kaydı da silinir. Geçici olarak durdurmak için kuralı kapatabilirsiniz.`}
        onConfirm={() => send.mutate({ path: `/automation/rules/${r.id}`, method: 'DELETE' }, { onSuccess: () => onOpen(null) })} /></div>
    </Page>
  );
}
