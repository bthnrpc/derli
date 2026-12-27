import { type ReactElement, useState } from 'react';
import { api, type Me, useGet, useSend } from '../api';
import { moment } from '../format';
import { toast } from '../toast';
import { Card, ConfirmButton, Page, Row } from '../ui';

interface ClientInfo { name: string; host: string; enabled: boolean; canWrite: boolean }
interface Grant { id: number; client: string; user: string; canWrite: boolean; hidePersonal: boolean; createdAt: string; lastUsedAt: string | null; mine: boolean }

/** Bağlı yapay zekâ araçları: kullanıcı kendisininkileri, yönetici hepsini görür ve keser. */
export function GrantList({ all }: { all?: boolean }) {
  const grants = useGet<Grant[]>('/oauth/grants');
  const send = useSend('Bağlantı kesildi');
  return (
    <>
      {(grants.data ?? []).map((g) => (
        <Row key={g.id} title={g.client} sub={[all && g.user, g.canWrite ? 'kayıt açabilir' : 'yalnızca okur', g.hidePersonal ? 'kişisel bilgiler gizli' : 'kişisel bilgileri görür', `bağlandı ${moment(g.createdAt)}`, g.lastUsedAt ? `son kullanım ${moment(g.lastUsedAt)}` : 'hiç kullanılmadı'].filter(Boolean).join(', ')}
          right={<ConfirmButton className="btn small danger" label="Kes" confirm="Bağlantıyı kes" question={`${g.client} bağlantısı kesilecek; araç o anda kayıtlara erişemez olur.`}
            onConfirm={() => send.mutate({ path: `/oauth/grants/${g.id}`, method: 'DELETE' })} />} />
      ))}
      {grants.data && !grants.data.length && <p className="muted">Bağlı araç yok.</p>}
    </>
  );
}

/**
 * Yapay zekâ aracının bağlanma isteği (OAuth onay ekranı). Araç kullanıcıyı buraya gönderir; kullanıcı kendi hesabıyla girmiş olmalıdır.
 * Adreste istek yoksa kullanıcının kendi bağlantılarını gösterir.
 */
export function ConnectPage({ me }: { me: Me }): ReactElement {
  const q = new URLSearchParams(window.location.search);
  const clientId = q.get('client_id'), redirectUri = q.get('redirect_uri'), challenge = q.get('code_challenge');
  const asked = !!clientId && !!redirectUri;
  const valid = asked && q.get('response_type') === 'code' && q.get('code_challenge_method') === 'S256' && !!challenge;
  const info = useGet<ClientInfo>(`/oauth/client?clientId=${encodeURIComponent(clientId ?? '')}&redirectUri=${encodeURIComponent(redirectUri ?? '')}`, valid);
  const [write, setWrite] = useState(false);
  const [personal, setPersonal] = useState(false);
  const [busy, setBusy] = useState(false);

  if (!asked) return <Page title="Yapay zekâ bağlantılarım" back="/" narrow><Card sub="Hesabınızla bağladığınız yapay zekâ araçları. Kestiğiniz araç kayıtlara o anda erişemez olur."><GrantList /></Card></Page>;

  const answer = (deny: boolean) => {
    setBusy(true);
    api<{ url: string }>('/oauth/approve', 'POST', { clientId, redirectUri, codeChallenge: challenge, state: q.get('state'), allowWrite: write, showPersonal: personal, deny })
      .then((r) => { window.location.href = r.url; })
      .catch((e: Error) => { toast(e.message, true); setBusy(false); });
  };

  return (
    <Page title="Bağlantı isteği" narrow>
      {!valid && <Card><p className="muted">Bu bağlantı isteği eksik ya da desteklenmeyen biçimde. Aracı yeniden bağlamayı deneyin.</p></Card>}
      {valid && info.error && <Card><p className="muted">{(info.error as Error).message}</p></Card>}
      {valid && info.data && (
        <Card title={`${info.data.name} hesabınıza bağlanmak istiyor`} sub={`Onaylarsanız ${info.data.host} adresine geri gönderilirsiniz.`}>
          {!info.data.enabled ? <p className="who-note">Bu firmada yapay zekâ araçlarının bağlanması açık değil. Yöneticiniz Ayarlar, API ve yapay zekâ'dan açabilir.</p> : <>
            <ul className="connect-list">
              <li><b>{me.fullName}</b> olarak, sizin yetkinizle çalışır: ekranda göremediğiniz kaydı o da göremez.</li>
              <li>Müşteri, ürün, satış, fatura ve servis kayıtlarını okur; rapor çalıştırır.</li>
              <li>Fatura kesemez, tahsilat giremez, stok oynatamaz, hiçbir kaydı silemez.</li>
            </ul>
            <label className="connect-check"><input type="checkbox" checked={write} onChange={(e) => setWrite(e.target.checked)} />
              <span><b>Kayıt açmasına da izin ver</b><small>Müşteri, teklif taslağı, servis kaydı ve not açabilir. İşaretlemezseniz yalnızca okur.</small></span></label>
            <label className="connect-check"><input type="checkbox" checked={personal} onChange={(e) => setPersonal(e.target.checked)} />
              <span><b>İletişim ve kimlik bilgilerini de görsün</b><small>İşaretlemezseniz telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve notlar araca verilmez.</small></span></label>
            <p className="who-note">Onayladığınızda, aracın istediği kayıtlar bu aracın sağlayıcısına gönderilir ve orada o sağlayıcının koşullarına göre işlenir.
              Yalnızca güvendiğiniz ve firmanızın kullanmanıza izin verdiği aracı bağlayın. Bağlantıyı Hesabım, Yapay zekâ bağlantılarım'dan istediğiniz an kesebilirsiniz.
              {' '}<a href="/yapay-zeka-bilgilendirme" target="_blank" rel="noreferrer"><u>Ayrıntılı bilgi</u></a></p>
            <div className="actions">
              <button className="btn" disabled={busy} onClick={() => answer(true)}>Reddet</button>
              <button className="btn primary" disabled={busy} onClick={() => answer(false)}>Bağlan</button>
            </div>
          </>}
        </Card>
      )}
    </Page>
  );
}

// ---- Herkese açık bilgilendirme sayfası

export function publicAiNotice(): ReactElement | null {
  return window.location.pathname.replace(/\/$/, '') === '/yapay-zeka-bilgilendirme' ? <NoticePage /> : null;
}

/**
 * Yapay zekâ özelliklerinin kişisel veriyi nasıl işlediği. Metin, programın gerçekte yaptığını anlatır; davranış değişirse metin de değişir.
 * Hukuki metin değildir: firmanın kendi aydınlatma metnine girecek cümleleri hukukçusu yazar.
 */
function NoticePage() {
  return (
    <main className="landing">
      <header className="lp-nav"><a className="lp-brand" href="/">derlip</a><div><a className="lp-btn ghost" href="/">Ana sayfa</a></div></header>
      <section className="landing-text apidoc">
        <h1>Yapay zekâ özellikleri ve kişisel veriler</h1>
        <p>Derlip'teki yapay zekâ özellikleri her firmada kapalı gelir. Firmanın yöneticisi açmadıkça hiçbir kayıt bir yapay zekâ hizmetine gönderilmez. Bu sayfa, açıldığında neyin nereye gittiğini anlatır.</p>

        <h2>Kim neyin sorumlusu?</h2>
        <ul>
          <li><b>Firma</b>, Derlip'e girdiği müşteri, çalışan ve tedarikçi kayıtlarının veri sorumlusudur. Yapay zekâ özelliğini açıp açmamaya firma karar verir.</li>
          <li><b>Derlip</b>, bu kayıtları firmanın adına ve talimatıyla işler (veri işleyen).</li>
          <li><b>Yapay zekâ sağlayıcısı</b>, yalnızca soruyu cevaplamak için kendisine gönderilen veriyi işler.</li>
        </ul>

        <h2>Soruyla sor kutusu</h2>
        <p>Kutu iki şekilde çalışır; hangisinin kullanılacağına firmanın yöneticisi karar verir. İlk açıldığında birincisi geçerlidir.</p>
        <h3>1. Yalnızca ilgili ekranı açar (kayıtlar yapay zekâya gitmez)</h3>
        <ul>
          <li><b>Ne gider:</b> yalnızca kullanıcının yazdığı cümle ve programdaki ekranların adları. Cümlede kayıtlı bir müşterinin, tedarikçinin, çalışanın ya da yetkili kişinin adı geçiyorsa Derlip onu kendiliğinden gizler; o ad yapay zekâya gitmez.</li>
          <li><b>Ne gitmez:</b> hiçbir kayıt. Bakiye, tutar, liste, fatura, iletişim bilgisi gönderilmez. Yapay zekâ yalnızca hangi ekranın açılacağını söyler; kaydı Derlip bulur ve kendi ekranında gösterir.</li>
        </ul>
        <h3>2. Cevabı kendisi yazar (cevap için gereken kayıtlar gider)</h3>
        <ul>
          <li><b>Ne gider:</b> kullanıcının yazdığı soru ve cevap için gereken kayıtlardaki tutar, tarih, ürün adı, servis kaydının konusu gibi bilgiler. Yönetici bu şekle geçerken bunu ayrıca kabul eder.</li>
          <li><b>Adlar takma adla gider:</b> müşteri, tedarikçi, çalışan ve firma grubu adları yapay zekâya “GİZLİ_1”, “GİZLİ_2” gibi yer tutucularla gönderilir. Yapay zekâ kimin kim olduğunu bilmeden sayıları görür; cevap size gösterilirken adlar Derlip tarafından geri konur. Eşleme yalnızca o sorunun içinde yaşar, saklanmaz.</li>
          <li><b>Ne gitmez:</b> telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve serbest notlar. Şifreler ve dosyalar hiçbir zaman gönderilmez.</li>
        </ul>
        <h3>İkisinde de</h3>
        <ul>
          <li><b>Kime gider:</b> firma başka bir hizmet seçmediyse Anthropic'in Claude hizmetine (Anthropic, PBC; Amerika Birleşik Devletleri); bu, yurt dışına aktarımdır. Firma kendi seçtiği bir yapay zekâ hizmetini ya da kendi sunucusundaki modeli de kullanabilir; o zaman veri oraya gider, kendi sunucusundaki modelde şirketin dışına çıkmaz.</li>
          <li><b>Ne için kullanılır:</b> yalnızca yazılanı karşılamak için. Derlip bu veriyi yapay zekâ modeli eğitmek için kullanmaz; Anthropic'in ticari hizmet koşullarına göre API üzerinden gelen veri model eğitiminde kullanılmaz. Firmanın kendi seçtiği hizmette o hizmetin koşulları geçerlidir.</li>
          <li><b>Kim görebilir:</b> soran kişi yalnızca programda görme yetkisi olan veriyi görür. Kutu hiçbir kaydı değiştirmez.</li>
          <li><b>Ne kadar saklanır:</b> Derlip yazılan soruyu ve verilen karşılığı 90 gün saklar, sonra siler; firmanın yöneticisi kimin ne sorduğunu görebilir. Sağlayıcı, kötüye kullanım denetimi için kendisine gideni kendi koşullarındaki süre kadar saklayabilir.</li>
          <li><b>Yazdığınız cümlede neyin gittiğini görürsünüz:</b> kutunun altında, yapay zekâya gidecek cümle yazarken gösterilir. Telefon, e-posta, kimlik ve vergi numarası ve IBAN'a benzeyen yerler kendiliğinden gizlenir; kayıtlı müşteri, tedarikçi ve çalışan adları da kendiliğinden gizlenir; kayıtlı olmayan bir adı ya da başka bir sözü seçip “Gizle”ye basarak siz gizleyebilirsiniz. Gizlenen söz yapay zekâya gitmez; kaydı Derlip kendi içinde o sözle bulur.</li>
          <li><b>Hangi bilgilerin verilmeyeceğini firma seçer:</b> yönetici Ayarlar'dan telefon ve e-posta, adres, kimlik ve vergi numarası, banka hesabı, notlar, şehir, maliyet, çalışan adları gibi grupları işaretler.</li>
          <li><b>Yapay zekâ ile konuştuğunuzu bilin:</b> ekranı ya da cevabı bir yapay zekâ seçer ve yanılabilir. Kutuya sağlık bilgisi gibi özel nitelikli kişisel veri yazmayın.</li>
        </ul>

        <h2>Kendi yapay zekâ aracınızı bağlamak</h2>
        <p>Firma izin verdiyse kullanıcı kendi yapay zekâ aracını (Claude, ChatGPT gibi) hesabına bağlayabilir ya da yönetici bir bağlantı anahtarı açabilir. Bağlantı açılırken aksi seçilmedikçe telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve notlar araca verilmez. Bu durumda aracın istediği kayıtlar o aracın sağlayıcısına gider ve orada o sağlayıcının koşullarına göre işlenir; hangi aracın bağlanacağına firma karar verir. Araç, bağlayan kullanıcının yetkisiyle çalışır; bağlantı istenen an kesilir.</p>

        <h2>Firmanın yapması gerekenler</h2>
        <ul>
          <li>Kendi aydınlatma metninde, kayıtların bir yapay zekâ hizmetiyle ve yurt dışında işlenebileceğini müşterilerine ve çalışanlarına bildirmek.</li>
          <li>Yurt dışına aktarım için 6698 sayılı Kanun'un 9. maddesindeki yollardan birini (örneğin standart sözleşme) hukukçusuyla birlikte tamamlamak.</li>
          <li>Özelliği yalnızca gereken kullanıcılara açık tutmak; kullanılmayan bağlantıları kesmek.</li>
        </ul>

        <h2>Haklarınız</h2>
        <p>Kayıtlarınızla ilgili 6698 sayılı Kanun'un 11. maddesindeki haklarınızı (bilgi alma, düzeltme, silme, itiraz) kayıtlarınızı tutan firmaya başvurarak kullanırsınız. Derlip, firmanın talimatıyla bu başvuruların yerine getirilmesine yardımcı olur.</p>
      </section>
    </main>
  );
}
