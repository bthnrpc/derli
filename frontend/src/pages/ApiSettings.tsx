import { type ReactElement, useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, useGet, useSend } from '../api';
import { day, moment } from '../format';
import { toast } from '../toast';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Page, Row, useSub } from '../ui';
import { GrantList } from './Connect';

interface KeyRow { id: number; name: string; prefix: string; roleId: number; roleName: string | null; canWrite: boolean; urlOk: boolean; hidePersonal: boolean; expiresOn: string | null; createdAt: string; lastUsedAt: string | null }
interface Created { key: KeyRow; token: string }
interface Named { id: number; name: string }
interface Status { enabled: boolean; ready: boolean; ownKey: boolean; platformKey: boolean; usedToday: number; dailyLimit: number; oauthEnabled: boolean; accepted: boolean; acceptedBy: string | null; acceptedAt: string | null; provider: 'claude' | 'openai'; providerHost: string; model: string | null; localAllowed: boolean; baseUrl: string | null; mode: 'yonlendir' | 'cevap'; hiddenGroups: string[]; groups: { key: string; name: string; desc: string }[]; hiddenWords: string | null }
interface Asked { id: number; user: string; question: string; tools: string | null; ok: boolean; createdAt: string }
interface Docs { endpoints: { method: string; path: string; group: string; title: string; desc: string; list: boolean; writes: boolean; body: string | null }[]; tools: { name: string; title: string; desc: string; write: boolean }[] }

const copy = (text: string) => navigator.clipboard.writeText(text).then(() => toast('Kopyalandı'), () => toast('Kopyalanamadı; elle seçip kopyalayın', true));

/** Kopyalanabilen tek satır: adres, anahtar ya da komut. */
function Copy({ label, text }: { label: string; text: string }) {
  return (
    <div className="copy-row">
      <small>{label}</small>
      <code>{text}</code>
      <button type="button" className="btn small" data-view onClick={() => copy(text)}>Kopyala</button>
    </div>
  );
}

/** Ayarlar > API ve yapay zekâ: soruyla sor kutusu ve başka programların bağlandığı anahtarlar. Yalnız yönetici görür. */
export function ApiSettings() {
  const keys = useGet<KeyRow[]>('/keys');
  const options = useGet<{ roles: Named[] }>('/keys/options');
  const status = useGet<Status>('/assistant');
  const [sub, open] = useSub();
  const [made, setMade] = useState<Created | null>(null);
  const create = useSend<Created>();
  const send = useSend('Kaydedildi');
  const origin = window.location.origin;

  if (sub === 'yeni') {
    const fields: FieldSpec[] = [
      { name: 'name', label: 'Anahtarın adı', required: true, hint: 'Nerede kullanılacağını yazın: "İnternet sitesi", "Muhasebe programı", "Yapay zekâ" gibi. Yaptığı işler geçmişte bu adla görünür.' },
      { name: 'roleId', label: 'Rol', type: 'select', required: true, options: (options.data?.roles ?? []).map((r) => ({ value: String(r.id), label: r.name })),
        hint: 'Anahtar bu rolün gördüğünü görür. Yalnızca gereken yetkiyi taşıyan bir rol seçin; gerekirse Roller ve yetkiler\'den dar bir rol açın.' },
      { name: 'canWrite', label: 'Kayıt açabilsin', type: 'check', hint: 'Kapalıyken anahtar yalnızca okur: hiçbir kaydı açamaz, değiştiremez. Yapay zekâ için açarsanız yalnızca müşteri, teklif taslağı, servis kaydı ve not açabilir.' },
      { name: 'hidePersonal', label: 'Kişisel bilgileri gizle', type: 'check', hint: 'İşaretliyken telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve notlar bu bağlantıya verilmez. Yalnızca bağlanan programın bu bilgilere gerçekten ihtiyacı varsa kaldırın.' },
      { name: 'days', label: 'Geçerlilik', type: 'select', options: [{ value: '', label: 'Süresiz' }, { value: '30', label: '30 gün' }, { value: '90', label: '90 gün' }, { value: '365', label: '1 yıl' }] },
      { name: 'urlOk', label: 'Anahtar adresin içinde gönderilebilsin', type: 'check', show: (v) => !v.canWrite,
        hint: 'Yalnızca anahtarı başlıkta gönderemeyen yapay zekâ araçları için. Adres, anahtarın kendisi olur: kimseyle paylaşmayın.' },
    ];
    return <FormPage title="Yeni anahtar" sub="Anahtar yalnızca bir kez gösterilir" busy={create.isPending} onClose={() => open(null)} fields={fields} initial={{ canWrite: false, urlOk: false, hidePersonal: true, days: '' }} submit="Anahtarı oluştur"
      extra={!options.data?.roles.length && <p className="muted">Önce Ayarlar, Roller ve yetkiler'den bir rol açın.</p>}
      onSubmit={(v) => create.mutate({ path: '/keys', body: { name: v.name, roleId: Number(v.roleId), canWrite: !!v.canWrite, urlOk: !v.canWrite && !!v.urlOk, hidePersonal: !!v.hidePersonal, days: v.days ? Number(v.days) : null } },
        { onSuccess: (c) => { setMade(c); open(null); } })} />;
  }
  if (sub === 'sorular') return <AskedList onBack={() => open(null)} />;
  if ((sub === 'ac:kutu' || sub === 'ac:arac') && status.data) return <AcceptForm what={sub === 'ac:kutu' ? 'kutu' : 'arac'} onClose={() => open(null)} />;
  if (sub === 'anahtar' && status.data) return <KeyForm status={status.data} onClose={() => open(null)} />;
  if (sub === 'gizli' && status.data) return <HiddenForm status={status.data} onClose={() => open(null)} />;
  if (sub === 'kip' && status.data) return <ModeForm status={status.data} onClose={() => open(null)} />;
  if (sub === 'saglayici' && status.data) return <ProviderForm status={status.data} onClose={() => open(null)} />;

  const s = status.data;
  return (
    <Page title="API ve yapay zekâ" back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => { setMade(null); open('yeni'); }}>Yeni anahtar</button>}>
      {made && (
        <Card title={`Anahtar hazır: ${made.key.name}`} sub="Bu anahtar bir daha gösterilmez. Şimdi kopyalayıp kullanacağınız yere yazın; kaybederseniz silip yenisini açın.">
          <Copy label="Anahtar" text={made.token} />
          <Copy label="API adresi" text={`${origin}/api/v1`} />
          <Copy label="Yapay zekâ bağlantı adresi (MCP)" text={`${origin}/api/mcp`} />
          {made.key.urlOk && <Copy label="Başlık gönderemeyen araçlar için adres" text={`${origin}/api/mcp/k/${made.token}`} />}
          <Copy label="Claude Code'a eklemek için" text={`claude mcp add --transport http derlip ${origin}/api/mcp --header "Authorization: Bearer ${made.token}"`} />
          <p className="muted">Her istekte şu başlık gönderilir: <code>Authorization: Bearer {made.token.slice(0, 8)}…</code>. Adresler ve örnekler <a href="/gelistirici" target="_blank" rel="noreferrer"><u>belge sayfasında</u></a>.</p>
          <div className="actions"><button className="btn small" onClick={() => setMade(null)}>Kopyaladım, kapat</button></div>
        </Card>
      )}

      <Card title="Soruyla sor" sub="Üst çubuktaki kutuya düz Türkçe yazılır: “gecikmiş alacaklarımı göster”, “bu yıl aylara göre satışım”, “yeni teklif hazırla”. Kutu ilgili ekranı açar; soran kişi yalnızca yetkisi olan veriyi görür, kutu hiçbir kaydı değiştirmez.">
        {s && <>
          <Facts items={[['Durum', s.enabled ? (s.ready ? 'Açık' : 'Açık, ama yapay zekâ anahtarı girilmemiş') : 'Kapalı'],
            ['Çalışma şekli', s.mode === 'cevap' ? 'Cevabı yazar (tutarlar gider, adlar takma adla gider)' : 'Yalnızca ilgili ekranı açar (kayıtlar yapay zekâya gitmez)'],
            ['Verilmeyen bilgiler', s.groups.filter((g) => s.hiddenGroups.includes(g.key)).map((g) => g.name).join(', ') || 'Seçilmemiş'],
            ['Yapay zekâ hizmeti', s.provider === 'openai' ? `${s.providerHost}${s.model ? `, model ${s.model}` : ''}` : 'Anthropic (Claude)'],
            ['Yapay zekâ anahtarı', s.provider === 'openai' ? (s.ownKey ? 'Firmanın kendi hizmeti' : 'Yok') : s.ownKey ? 'Firmanın kendi anahtarı kayıtlı' : s.platformKey ? 'Kurulumun anahtarı kullanılıyor' : 'Yok'],
            ['Bugün sorulan', s.dailyLimit ? `${s.usedToday} / ${s.dailyLimit}` : String(s.usedToday)]]} />
          <p className="who-note">{s.mode === 'cevap'
            ? `Açıkken, sorulan soru ve cevap için gereken tutar ve tarihler ${s.provider === 'openai' ? `firmanızın seçtiği yapay zekâ hizmetine (${s.providerHost})` : 'yurt dışındaki bir yapay zekâ hizmetine (Anthropic, Claude)'} gönderilir; müşteri ve kişi adları takma adla gider, telefon, e-posta, adres ve kimlik numarası hiç gönderilmez.`
            : `Açıkken yapay zekâ hizmetine (${s.provider === 'openai' ? s.providerHost : 'Anthropic, Claude'}) yalnızca kullanıcının yazdığı cümle gider; kayıtlarınız gitmez. Kaydı Derlip bulur ve ekranı açar.`} Kapalıyken hiçbir veri gönderilmez.
            {' '}<a href="/yapay-zeka-bilgilendirme" target="_blank" rel="noreferrer"><u>Ayrıntılı bilgi</u></a>{s.accepted && s.acceptedAt && <> · Bilgilendirmeyi {s.acceptedBy ?? 'yönetici'} {moment(s.acceptedAt)} tarihinde kabul etti.</>}</p>
          <div className="actions">
            <button className={`btn small ${s.enabled ? '' : 'primary'}`} disabled={send.isPending}
              onClick={() => (!s.enabled && !s.accepted ? open('ac:kutu') : send.mutate({ path: '/assistant/config', method: 'PUT', body: { enabled: !s.enabled } }))}>{s.enabled ? 'Kapat' : 'Aç'}</button>
            <button className="btn small" onClick={() => open('anahtar')}>{s.ownKey && s.provider === 'claude' ? 'Anahtarı değiştir' : s.provider === 'openai' ? 'Anahtarı gir' : 'Kendi anahtarımı gir'}</button>
            <button className="btn small" onClick={() => open('saglayici')}>Yapay zekâ hizmetini değiştir</button>
            <button className="btn small" onClick={() => open('kip')}>Çalışma şeklini değiştir</button>
            <button className="btn small" onClick={() => open('gizli')}>Verilmeyen bilgileri seç</button>
            {s.ownKey && s.provider === 'claude' && <ConfirmButton className="btn small" label="Anahtarı sil" confirm="Sil" question="Firmanın yapay zekâ anahtarı silinecek." onConfirm={() => send.mutate({ path: '/assistant/config', method: 'PUT', body: { enabled: s.enabled, apiKey: '' } })} />}
            <button className="btn small" data-view onClick={() => open('sorular')}>Sorulanlar</button>
          </div>
        </>}
      </Card>

      <Card title="Bağlantı anahtarları" sub="Başka bir program (internet siteniz, e-ticaret, muhasebe) ya da bir yapay zekâ aracı (Claude, ChatGPT) Derlip'e anahtarla bağlanır. Her bağlantıya ayrı anahtar açın; biri sızarsa yalnızca onu silersiniz.">
        {(keys.data ?? []).map((k) => (
          <Row key={k.id} title={k.name} sub={[k.roleName ?? 'Rolü silinmiş', k.canWrite ? 'kayıt açabilir' : 'yalnızca okur', k.hidePersonal ? 'kişisel bilgiler gizli' : 'kişisel bilgileri görür', k.urlOk && 'adreste gönderilebilir', k.expiresOn && `${day(k.expiresOn)} tarihine kadar`,
            k.lastUsedAt ? `son kullanım ${moment(k.lastUsedAt)}` : 'hiç kullanılmadı'].filter(Boolean).join(', ')}
            right={<ConfirmButton className="btn small danger" label="Sil" confirm="Sil" question={`"${k.name}" anahtarı silinecek; bu anahtarı kullanan bağlantı o anda kesilir.`}
              onConfirm={() => send.mutate({ path: `/keys/${k.id}`, method: 'DELETE' })} />} />
        ))}
        {keys.data && !keys.data.length && <p className="muted">Henüz anahtar yok.</p>}
      </Card>

      <Card title="Kullanıcıların kendi yapay zekâ araçları" sub="Açıkken kullanıcılar Claude, ChatGPT gibi bir aracı kendi Derlip hesaplarına bağlayabilir: araç onay ekranından geçer, bağlayan kişinin yetkisiyle çalışır, anahtar kopyalanmaz. Kapatınca bütün bağlantılar kesilir.">
        {s && <>
          <Facts items={[['Durum', s.oauthEnabled ? 'Açık' : 'Kapalı'], ['Araca yazılacak adres', s.oauthEnabled ? `${origin}/api/mcp` : null]]} />
          <div className="actions">
            {s.oauthEnabled
              ? <ConfirmButton className="btn small" label="Kapat" confirm="Kapat" question="Kullanıcıların bağladığı bütün yapay zekâ araçlarının bağlantısı kesilecek." onConfirm={() => send.mutate({ path: '/assistant/config', method: 'PUT', body: { oauthEnabled: false } })} />
              : <button className="btn small primary" disabled={send.isPending} onClick={() => (s.accepted ? send.mutate({ path: '/assistant/config', method: 'PUT', body: { oauthEnabled: true } }) : open('ac:arac'))}>Aç</button>}
          </div>
          {s.oauthEnabled && <GrantList all />}
        </>}
      </Card>

      <Card title="Nasıl bağlanılır?">
        <Copy label="API adresi" text={`${origin}/api/v1`} />
        <Copy label="Yapay zekâ bağlantı adresi (MCP)" text={`${origin}/api/mcp`} />
        <p className="muted">Adreslerin listesi, örnek istekler ve yapay zekânın kullanabildiği araçlar <a href="/gelistirici" target="_blank" rel="noreferrer"><u>belge sayfasındadır</u></a>; yazılımcınıza bu sayfayı ve anahtarı verin.
          Bir şey olduğunda başka bir programa haber vermek için Ayarlar, Otomasyon'da “Bir adrese haber ver” eylemini kullanın.</p>
      </Card>
    </Page>
  );
}

/** Yapay zekâ özelliği ilk kez açılırken yöneticinin okuyup kabul ettiği bilgilendirme. Kabul eden ve zamanı saklanır. */
function AcceptForm({ what, onClose }: { what: 'kutu' | 'arac'; onClose: () => void }) {
  const send = useSend('Açıldı');
  return <FormPage title="Yapay zekâ özelliğini aç" sub="Açmadan önce okuyun" busy={send.isPending} onClose={onClose} submit="Kabul ediyorum, aç"
    fields={[
      { name: 'a', label: what === 'kutu' ? 'Yazılan soruların yurt dışındaki bir yapay zekâ hizmetine gönderileceğini biliyorum' : 'Kayıtların yurt dışındaki bir yapay zekâ hizmetine gönderileceğini biliyorum', type: 'check', required: true,
        hint: what === 'kutu' ? 'Kutu ilk açıldığında yalnızca ilgili ekranı açar: yapay zekâ hizmetine (Anthropic, Claude; ABD) yalnızca kullanıcının yazdığı cümle gider, kayıtlar gitmez. Cevabı yapay zekânın yazmasını sonradan ayrıca açarsanız, cevap için gereken kayıtlar da gider.' : 'Kullanıcının bağladığı aracın istediği kayıtlar o aracın sağlayıcısına gönderilir ve orada işlenir.' },
      { name: 'b', label: 'Firmamızın aydınlatma metnini ve yurt dışına aktarım yükümlülüklerini gözden geçireceğiz', type: 'check', required: true,
        hint: 'Kayıtların veri sorumlusu firmanızdır. Müşterilerinize ve çalışanlarınıza bilgi vermek ve yurt dışına aktarımın hukuki yolunu tamamlamak firmanızın sorumluluğundadır; hukukçunuza danışın.' },
    ]}
    extra={<p className="muted">Ne gittiği, kime gittiği ve ne kadar saklandığı <a href="/yapay-zeka-bilgilendirme" target="_blank" rel="noreferrer"><u>bilgilendirme sayfasında</u></a> yazar. Kabulünüz adınız ve tarihle kaydedilir. Özelliği istediğiniz an kapatabilirsiniz.</p>}
    onSubmit={(v) => { if (!v.a || !v.b) { toast('Açmak için iki kutuyu da işaretleyin', true); return; }
      send.mutate({ path: '/assistant/config', method: 'PUT', body: what === 'kutu' ? { enabled: true, accept: true } : { oauthEnabled: true, accept: true } }, { onSuccess: onClose }); }} />;
}

/** Yapay zekâya ve "kişisel bilgileri gizle" ile açılan bağlantılara verilmeyecek bilgi grupları. */
function HiddenForm({ status, onClose }: { status: Status; onClose: () => void }) {
  const send = useSend('Kaydedildi');
  const fields: FieldSpec[] = [...status.groups.map((g) => ({ name: g.key, label: g.name, type: 'check' as const, hint: g.desc })),
    { name: 'words', label: 'Her zaman gizlenecek sözler', type: 'area', section: 'Kendi listeniz', hint: 'Her satıra bir söz: bir kişinin adı, bir firma, bir proje adı gibi. Bu sözler soruda ya da kayıtlarda geçtiği her yerde yapay zekâya gizli gider; cevap size gösterilirken geri konur. Liste yalnızca Derlip\'in içindeki Sor kutusunda geçerlidir; dışarıdan bağladığınız yapay zekâ aracında uygulanmaz.' }];
  return <FormPage title="Verilmeyen bilgiler" sub="İşaretli bilgiler yapay zekâya ve kişisel bilgileri gizli açılan bağlantılara verilmez" busy={send.isPending} onClose={onClose} fields={fields}
    initial={{ ...Object.fromEntries(status.groups.map((g) => [g.key, status.hiddenGroups.includes(g.key)])), words: status.hiddenWords ?? '' }}
    extra={<p className="muted">Bir bilgiyi gizlerseniz yapay zekâ o bilgiyle ilgili soruya cevap veremez (örneğin şehri gizlerseniz “şehre göre” sorusu cevapsız kalır). Soran kişi ayrıca kendi yazdığı cümlede istediği sözü gizleyebilir.</p>}
    onSubmit={(v) => send.mutate({ path: '/assistant/config', method: 'PUT', body: { hiddenGroups: status.groups.filter((g) => v[g.key]).map((g) => g.key), hiddenWords: v.words ?? '' } }, { onSuccess: onClose })} />;
}

/** Kutunun çalışma şekli: yalnızca ekran açar (kayıt dışarı çıkmaz) ya da cevabı yazar (cevap için gereken kayıtlar yapay zekâya gider). */
function ModeForm({ status, onClose }: { status: Status; onClose: () => void }) {
  const send = useSend('Çalışma şekli kaydedildi');
  const fields: FieldSpec[] = [
    { name: 'mode', label: 'Soruyla sor kutusu ne yapsın?', type: 'select', required: true,
      options: [{ value: 'yonlendir', label: 'Yalnızca ilgili ekranı açsın (kayıtlar yapay zekâya gitmez)' }, { value: 'cevap', label: 'Cevabı kendisi yazsın (tutarlar gider, adlar takma adla gider)' }],
      hint: 'İlkinde yapay zekâ yalnızca yazılan cümleyi görür ve hangi ekranın açılacağını söyler; rakamları programın kendi ekranı gösterir. İkincisinde yapay zekâ kayıtlara bakıp cevabı cümleyle yazar; bunun için gereken tutar ve tarihler ona gönderilir, müşteri ve kişi adları ise takma adla gider ve cevap size gösterilirken geri konur.' },
    { name: 'accept', label: 'Cevap için gereken kayıtların yapay zekâ hizmetine gönderileceğini biliyorum', type: 'check', show: (v) => v.mode === 'cevap',
      hint: `Tutar, tarih, ürün adı gibi bilgiler ${status.provider === 'openai' ? status.providerHost : 'Anthropic\'in Claude hizmetine (ABD)'} gönderilir. Müşteri ve kişi adları takma adla gider; telefon, e-posta, adres ve kimlik numarası hiç gönderilmez. Kabulünüz adınız ve tarihle kaydedilir.` },
  ];
  return <FormPage title="Çalışma şekli" sub="Soruyla sor kutusu" busy={send.isPending} onClose={onClose} fields={fields} initial={{ mode: status.mode }}
    onSubmit={(v) => { if (v.mode === 'cevap' && !v.accept) { toast('Bu şekle geçmek için kutuyu işaretleyin', true); return; }
      send.mutate({ path: '/assistant/config', method: 'PUT', body: { mode: v.mode, accept: v.mode === 'cevap' ? true : undefined } }, { onSuccess: onClose }); }} />;
}

/** Soruyla sor kutusunun hangi yapay zekâ hizmetiyle çalışacağı: Claude ya da OpenAI biçimini konuşan bir adres (başka sağlayıcı, firmanın kendi modeli). */
function ProviderForm({ status, onClose }: { status: Status; onClose: () => void }) {
  const send = useSend('Yapay zekâ hizmeti kaydedildi');
  const fields: FieldSpec[] = [
    { name: 'provider', label: 'Yapay zekâ hizmeti', type: 'select', required: true, options: [{ value: 'claude', label: 'Claude (Anthropic)' }, { value: 'openai', label: 'Başka bir hizmet ya da kendi modelim' }],
      hint: 'İkinci seçenek, OpenAI\'nin biçimini kabul eden her hizmetle çalışır: OpenAI, aynı biçimi konuşan başka sağlayıcılar ve kendi bilgisayarınızda çalışan modeller.' },
    { name: 'baseUrl', label: 'Hizmetin adresi', show: (v) => v.provider === 'openai',
      hint: status.localAllowed ? 'Örnek: https://api.openai.com/v1. Kendi sunucunuzdaki model için onun adresi, örneğin http://localhost:11434/v1; bu durumda kayıtlar şirketinizin dışına çıkmaz.'
        : 'Örnek: https://api.openai.com/v1. Adres https ile başlamalı ve internetten erişilebilir olmalıdır; şirket içindeki bir bilgisayarın adresi buradan kullanılamaz.' },
    { name: 'model', label: 'Model adı', show: (v) => v.provider === 'openai', hint: 'Hizmetin model listesindeki ad. Araç kullanabilen bir model seçin; küçük modeller yanlış cevap verebilir.' },
    { name: 'apiKey', label: 'Anahtar', type: 'password', hint: 'Hizmetin verdiği anahtar; şifreli saklanır. Anahtar istemeyen kendi modelinizde boş bırakın. Claude\'da boş bırakırsanız kurulumun anahtarı kullanılır.' },
    { name: 'accept', label: 'Kayıtların bu hizmete gönderileceğini biliyorum', type: 'check', required: true,
      hint: 'Soru ve cevap için gereken kayıtlar seçtiğiniz hizmete gönderilir ve orada o hizmetin koşullarına göre işlenir. Telefon, e-posta, adres ve kimlik numarası gönderilmez. Kabulünüz adınız ve tarihle kaydedilir.' },
  ];
  return <FormPage title="Yapay zekâ hizmeti" sub="Soruyla sor kutusu bu hizmetle çalışır" busy={send.isPending} onClose={onClose} fields={fields}
    initial={{ provider: status.provider, baseUrl: status.baseUrl ?? '', model: status.model ?? '' }}
    onSubmit={(v) => { if (!v.accept) { toast('Kaydetmek için kutuyu işaretleyin', true); return; }
      send.mutate({ path: '/assistant/config', method: 'PUT', body: { provider: v.provider, baseUrl: v.provider === 'openai' ? v.baseUrl : null, model: v.provider === 'openai' ? v.model : null, accept: true, ...(v.apiKey ? { apiKey: v.apiKey } : {}) } }, { onSuccess: onClose }); }} />;
}

function KeyForm({ status, onClose }: { status: Status; onClose: () => void }) {
  const send = useSend('Anahtar kaydedildi');
  return <FormPage title="Yapay zekâ anahtarı" sub="Şifreli saklanır ve bir daha gösterilmez" busy={send.isPending} onClose={onClose}
    fields={[{ name: 'apiKey', label: 'Anahtar', type: 'password', required: true, hint: status.provider === 'openai' ? 'Seçtiğiniz yapay zekâ hizmetinin verdiği anahtar. Kullanım ücreti doğrudan sizin hesabınıza yansır.' : 'Anthropic Console\'dan alınır (sk-ant- ile başlar). Kendi anahtarınızla günlük soru sınırı uygulanmaz; kullanım ücreti doğrudan sizin hesabınıza yansır.' }]}
    onSubmit={(v) => send.mutate({ path: '/assistant/config', method: 'PUT', body: { enabled: status.enabled, apiKey: v.apiKey } }, { onSuccess: onClose })} />;
}

function AskedList({ onBack }: { onBack: () => void }) {
  const log = useGet<Asked[]>('/assistant/log');
  return (
    <Page title="Sorulanlar" sub="Son 100 soru" onBack={onBack} narrow>
      <Card>
        {(log.data ?? []).map((l) => <Row key={l.id} title={l.question} sub={[l.user, l.tools ? `bakılan: ${l.tools}` : null, !l.ok && 'cevap verilemedi'].filter(Boolean).join(', ')} right={<small>{moment(l.createdAt)}</small>} />)}
        {log.data && !log.data.length && <p className="muted">Henüz soru sorulmadı.</p>}
      </Card>
    </Page>
  );
}

// ---- Soruyla sor paneli

interface Turn { q: string; a?: string; steps?: string[]; failed?: boolean; choices?: { label: string; url: string }[]; warn?: string | null }
/** Konuşma panel kapanınca kaybolmasın diye bileşenin dışında durur; sayfa yenilenince sıfırlanır, hiçbir yere kaydedilmez. */
let talk: Turn[] = [];

const SAMPLES = ['Gecikmiş alacağım ne kadar, en çok kimde?', 'Bu yıl aylara göre satışım nasıl?', 'Stoğu azalan ürünler hangileri?'];
const GUIDE_SAMPLES = ['Gecikmiş alacaklarımı göster', 'Bu yıl aylara göre satışım', 'Yeni teklif hazırla'];

export function useAssistant() {
  return useGet<Status>('/assistant').data;
}

/** Cevabın düz metni: "- " ile başlayan satırlar madde olur. */
function AnswerText({ text }: { text: string }) {
  const lines = text.split('\n');
  const out: ReactElement[] = [];
  let items: string[] = [];
  const flush = () => { if (items.length) { out.push(<ul key={out.length}>{items.map((x, i) => <li key={i}>{x}</li>)}</ul>); items = []; } };
  for (const line of lines) {
    if (/^\s*[-•]\s+/.test(line)) items.push(line.replace(/^\s*[-•]\s+/, ''));
    else { flush(); if (line.trim()) out.push(<p key={out.length}>{line}</p>); }
  }
  flush();
  return <>{out}</>;
}

export function AskBody({ onDone }: { onDone?: () => void }) {
  const guide = useAssistant()?.mode !== 'cevap';
  const navigate = useNavigate();
  const [turns, setTurnsRaw] = useState<Turn[]>(talk);
  // Konuşma her değişiklikte hemen dışarıya da yazılır: ekran açılıp panel kapanınca son durum kaybolmasın
  const setTurns = (next: Turn[] | ((t: Turn[]) => Turn[])) => { talk = typeof next === 'function' ? next(talk) : next; setTurnsRaw(talk); };
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const end = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLInputElement>(null);
  // Yazılan cümlenin yapay zekâya gidecek hali: sunucu üretir, yani görünen gerçekten gidecek olandır
  const [sent, setSent] = useState<string | null>(null);
  const [warn, setWarn] = useState<string | null>(null);
  useEffect(() => {
    if (!text.trim()) { setSent(null); setWarn(null); return; }
    const timer = setTimeout(() => { api<{ sent: string; warn: string | null }>('/assistant/preview', 'POST', { question: text }).then((r) => { setSent(r.sent); setWarn(r.warn); }, () => { setSent(null); setWarn(null); }); }, 250);
    return () => clearTimeout(timer);
  }, [text]);
  /** Seçili sözü [[ ]] içine alır: o söz yapay zekâya gitmez. */
  const hide = () => {
    const el = input.current;
    const a = el?.selectionStart ?? 0, b = el?.selectionEnd ?? 0;
    if (!el || a === b) { toast('Önce gitmesini istemediğiniz sözü seçin, sonra Gizle\'ye basın', true); return; }
    setText(text.slice(0, a) + '[[' + text.slice(a, b) + ']]' + text.slice(b));
    el.focus();
  };
  useEffect(() => { end.current?.scrollIntoView({ block: 'end' }); }, [turns, busy]);

  const ask = (question: string) => {
    const q = question.trim();
    if (!q || busy) return;
    const history = turns.filter((t) => t.a && !t.failed).slice(-6).map((t) => ({ q: t.q, a: t.a }));
    setTurns((t) => [...t, { q }]);
    setText('');
    setBusy(true);
    api<{ answer: string; steps: string[]; url: string | null; choices: { label: string; url: string }[]; warn: string | null }>('/assistant/ask', 'POST', { question: q, history: guide ? [] : history })
      .then((r) => {
        setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, a: r.answer, steps: r.steps, choices: r.choices, warn: r.warn } : x)));
        // Gizlenen söz kayıtlarda yoksa ekran açılmaz: uyarı görünür kalsın
        if (!r.url || r.warn) return;
        // Aynı sayfa yeni süzgeçle isteniyorsa baştan yüklenir (liste arama sözünü açılışta okur)
        if (r.url.split('?')[0] === window.location.pathname) window.location.assign(r.url);
        else { navigate(r.url); onDone?.(); }
      })
      .catch((e: Error) => setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, a: e.message, failed: true } : x))))
      .finally(() => setBusy(false));
  };

  return (
    <div className="ask">
      <div className="ask-talk">
        {!turns.length && <div className="ask-empty">
          <p>{guide ? 'Ne görmek ya da ne yapmak istediğinizi yazın, ilgili ekranı açayım. Yapay zekâya yalnızca yazdığınız cümle gider; kayıtlarınız gitmez.'
            : 'Bir yapay zekâ ile konuşuyorsunuz. Firmanızın kayıtları hakkında düz Türkçe soru sorun; yalnızca görme yetkiniz olan veriye bakılır, hiçbir kayıt değişmez.'}</p>
          {(guide ? GUIDE_SAMPLES : SAMPLES).map((s) => <button key={s} type="button" className="ask-sample" data-view onClick={() => ask(s)}>{s}</button>)}
        </div>}
        {turns.map((t, i) => (
          <div key={i} className="ask-turn">
            <p className="ask-q">{t.q.replace(/\[\[(.+?)\]\]/g, '$1')}</p>
            {t.a ? <div className={`ask-a${t.failed ? ' failed' : ''}`}><AnswerText text={t.a} />
              {!!t.choices?.length && <div className="ask-choices">{t.choices.map((c) => <Link key={c.url} to={c.url}>{c.label}</Link>)}</div>}
              {t.warn && <p className="ask-warn">{t.warn}</p>}
              {!guide && !!t.steps?.length && <small>Bakılan: {t.steps.join(', ')}</small>}</div>
              : <div className="ask-a wait">{guide ? 'Ekran bulunuyor…' : 'Kayıtlara bakılıyor…'}</div>}
          </div>
        ))}
        <div ref={end} />
      </div>
      <form className="ask-form" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
        <input ref={input} value={text} onChange={(e) => setText(e.target.value)} placeholder={guide ? 'Ne açmak istiyorsunuz?' : 'Sorunuzu yazın'} maxLength={2000} aria-label="Soru" autoFocus />
        <button type="button" className="btn" data-view title="Seçtiğiniz söz yapay zekâya gitmez" onClick={hide}>Gizle</button>
        <button className="btn primary" data-view disabled={busy || !text.trim()}>Sor</button>
      </form>
      {sent && <p className="ask-sent"><small>Yapay zekâya gidecek cümle</small>
        {sent.split(/(GIZLI_\d+)/).map((part, i) => (/^GIZLI_\d+$/.test(part) ? <mark key={i}>gizli</mark> : <span key={i}>{part}</span>))}</p>}
      {warn && text.trim() && <p className="ask-warn">{warn}</p>}
      {!!turns.length && <button type="button" className="ask-clear" data-view onClick={() => setTurns([])}>Konuşmayı temizle</button>}
      <small className="ask-note">{guide ? 'Ekranı bir yapay zekâ seçer; yanlış yeri açarsa başka sözlerle yeniden yazın. Yazdığınız cümle yapay zekâ hizmetine gider; içine sağlık bilgisi gibi özel kişisel veri yazmayın.' : 'Cevabı yapay zekâ yazar ve yanılabilir; önemli bir karardan önce rakamı ilgili ekrandan doğrulayın. Sağlık bilgisi gibi özel kişisel veri yazmayın.'} <a href="/yapay-zeka-bilgilendirme" target="_blank" rel="noreferrer"><u>Verilerim nasıl işleniyor?</u></a></small>
    </div>
  );
}

// ---- Herkese açık belge sayfası

export function publicApiDocs(): ReactElement | null {
  return window.location.pathname.replace(/\/$/, '') === '/gelistirici' ? <DocsPage /> : null;
}

function DocsPage() {
  const docs = useGet<Docs>('/public/api-docs');
  const origin = window.location.origin;
  const groups = [...new Set((docs.data?.endpoints ?? []).map((e) => e.group))];
  return (
    <main className="landing">
      <header className="lp-nav"><a className="lp-brand" href="/">derlip</a><div><a className="lp-btn ghost" href="/">Ana sayfa</a></div></header>
      <section className="landing-text apidoc">
        <h1>Derlip'e bağlanmak</h1>
        <p>Başka bir program (internet sitesi, e-ticaret, muhasebe) ya da bir yapay zekâ aracı Derlip'teki kayıtları okuyabilir ve kayıt açabilir. Bağlantı, firmanın yöneticisinin Ayarlar, API ve yapay zekâ ekranından açtığı anahtarla kurulur.</p>

        <h2>Anahtar ve güvenlik</h2>
        <ul>
          <li>Her istekte <code>Authorization: Bearer dk_…</code> başlığı gönderilir. Adres firmanın kendi adresidir: <code>{origin}/api/v1</code>.</li>
          <li>Anahtar bir role bağlıdır: o rolün göremediğini göremez, yapamadığını yapamaz. Yetki olmayan istek 403 döner.</li>
          <li>Anahtar “yalnızca okur” açılmışsa hiçbir kaydı açamaz ve değiştiremez.</li>
          <li>Bir anahtar dakikada en çok 120 istek atabilir; aşılırsa 429 döner. Hatalı anahtar denemeleri de sınırlıdır.</li>
          <li>Anahtarı tarayıcıda çalışan koda ya da herkesin görebildiği bir yere yazmayın; yalnızca sunucudan kullanın. Sızdığını düşünürseniz silip yenisini açın.</li>
        </ul>

        <h2>Listeler</h2>
        <p>Liste adresleri sayfalıdır. Parametreler: <code>q</code> (arama), <code>f</code> (süzgeç), <code>sort</code> ve <code>desc</code> (sıralama), <code>page</code> (0'dan başlar), <code>size</code> (en çok 500). Cevapta <code>rows</code> kayıtları, <code>total</code> toplam sayıyı verir.</p>
        <pre className="apidoc-code">{`curl -H "Authorization: Bearer dk_..." "${origin}/api/v1/customers?q=ornek&size=20"`}</pre>

        {groups.map((g) => (
          <div key={g}>
            <h2>{g}</h2>
            {docs.data!.endpoints.filter((e) => e.group === g).map((e) => (
              <div key={e.method + e.path} className="apidoc-row">
                <p><span className={`apidoc-method ${e.method.toLowerCase()}`}>{e.method}</span> <code>{e.path}</code> <b>{e.title}</b>{e.writes && <small> · kayıt açabilen anahtar ister</small>}</p>
                {e.desc && <p className="muted">{e.desc}</p>}
                {e.body && <pre className="apidoc-code">{e.body}</pre>}
              </div>
            ))}
          </div>
        ))}

        <h2>Hatalar</h2>
        <p>Hata cevabı <code>{'{"message": "…"}'}</code> biçimindedir ve iletisi Türkçedir. 400 ve 422: gönderilen veri eksik ya da kurala aykırı; 401: anahtar yok ya da geçersiz; 403: yetki yok; 404: kayıt ya da adres yok; 429: istek sınırı.</p>

        <h2>Bir şey olduğunda haber almak</h2>
        <p>Ayarlar, Otomasyon'da bir kurala “Bir adrese haber ver” eylemi seçilir (fatura kesildi, servis tamamlandı, tahsilat girildi gibi). Derlip o adrese kaydın bilgisini JSON olarak gönderir. Adres https olmalıdır.
          Her gönderimde <code>X-Derlip-Imza: sha256=…</code> başlığı bulunur: gövdenin, kuralın sayfasında yazan gizli anahtarla alınmış HMAC-SHA256 özetidir. İsteğin gerçekten Derlip'ten geldiğini bununla doğrulayın.</p>

        <h2>Yapay zekâ araçları (MCP)</h2>
        <p>Claude, ChatGPT gibi araçlar Derlip'e MCP ile bağlanır. Bağlantı adresi <code>{origin}/api/mcp</code>, kimlik yine aynı anahtardır. Yapay zekâ, anahtarın rolünün gördüğü kayıtları okur; anahtar kayıt açabiliyorsa yalnızca müşteri, teklif taslağı, servis kaydı ve not açabilir. Fatura kesemez, tahsilat giremez, stok oynatamaz.</p>
        <pre className="apidoc-code">{`claude mcp add --transport http derlip ${origin}/api/mcp --header "Authorization: Bearer dk_..."`}</pre>
        <p>Anahtar kopyalamadan bağlanmak için (claude.ai, ChatGPT gibi araçların “bağlantı ekle” ekranı) yalnızca adres yazılır: <code>{origin}/api/mcp</code>. Araç kullanıcıyı Derlip'in onay ekranına gönderir; kullanıcı kendi hesabıyla girip onaylar (OAuth 2.1, PKCE). Bunun için firmanın yöneticisi Ayarlar, API ve yapay zekâ'da “Kullanıcıların kendi yapay zekâ araçları”nı açmış olmalıdır.
          Kişisel verilerin nasıl işlendiği <a href="/yapay-zeka-bilgilendirme"><u>bilgilendirme sayfasındadır</u></a>.</p>
        {(docs.data?.tools ?? []).map((t) => (
          <div key={t.name} className="apidoc-row"><p><code>{t.name}</code> <b>{t.title}</b>{t.write && <small> · kayıt açabilen anahtar ister</small>}</p><p className="muted">{t.desc}</p></div>
        ))}
        {!docs.data && <p className="muted">Yükleniyor…</p>}
      </section>
    </main>
  );
}
