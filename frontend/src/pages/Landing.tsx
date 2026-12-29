import { type MouseEvent, type ReactElement, type ReactNode, useEffect, useMemo, useRef, useState } from 'react';
import { api } from '../api';
import { MODULES } from '../modules';
import type { SignupInfo } from './Signup';
// Tanıtımın metinleri tek yerde durur: sunucu da aynı dosyadan arama motorları için düz sayfayı üretir (tenant/SeoController)
import content from '../../public/tanitim.json';

export interface Legal { terms: string | null; privacy: string | null; email?: string | null; phone?: string | null; sla?: string | null; dpa?: string | null }
/** Koşul metinleri ana kurulumdan okunur; boş olan gösterilmez. */
export function useLegal() {
  const [legal, setLegal] = useState<Legal | null>(null);
  useEffect(() => {
    api<Legal>('/public/legal').then(setLegal).catch(() => setLegal({ terms: null, privacy: null }));
  }, []);
  return legal;
}

/** Tanıtımda gösterilen uygulamalar: [anahtar, ad, tek satır vaat, açıklama]. Simge ve renk uygulamanın kendisinden gelir. */
const APPS = content.apps.map((a): [string, string, string, string] => [a.key, a.name, a.tag, a.text]);
const mod = (key: string) => MODULES.find((m) => m.key === key)!;

function Icon({ k, size = 48 }: { k: string; size?: number }) {
  const m = mod(k);
  return (
    <span className="lp-icon" style={{ background: `linear-gradient(150deg, color-mix(in srgb, ${m.color} 72%, white), ${m.color})`, width: size, height: size }}>
      <svg viewBox="0 0 24 24" width={size * 0.54} height={size * 0.54} aria-hidden="true"><path d={m.icon} fill="none" stroke="#fff" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg>
    </span>
  );
}

/** Gerçek bağlantı (arama motoru izler), tıklanınca sayfa yenilenmeden geçilir. */
const link = (run: () => void) => (e: MouseEvent) => { e.preventDefault(); run(); };
const go = (id: string) => document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' });

const STEPS: [string, string][] = [
  ['Servis kaydını aç', 'Müşteri ve cihaz seçilir, arıza yazılır'],
  ['Parçayı ekle', 'Stoktan kendiliğinden düşer'],
  ['İşi tamamla', 'Müşteri ekranda imzalar'],
  ['Faturayı kes', 'Kalemler hazır gelir'],
  ['Tahsilatı gir', 'Müşterinin hesabı kapanır'],
];
const STEP_MS = 3400;

/** Kendi kendine dönen gösterim: bir işin arızadan tahsilata beş adımı. Adlar ve rakamlar örnektir; adımın üstüne gelince durur. */
function Demo() {
  const [step, setStep] = useState(0);
  const [hold, setHold] = useState(false);
  useEffect(() => {
    if (hold || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const t = setTimeout(() => setStep((s) => (s + 1) % STEPS.length), STEP_MS);
    return () => clearTimeout(t);
  }, [step, hold]);
  // Beş sahne üst üste durur, yalnız biri görünür: kutunun boyu en uzununa göredir, adım değişince sayfa oynamaz. Görünen sahne yeniden kurulur ki hareketi baştan oynasın
  const sceneKey = (i: number) => (i === step ? `on${i}` : `${i}`);
  const sceneClass = (i: number, extra = '') => `lp-scene${extra}${i === step ? '' : ' off'}`;
  const typed = (text: string, order: number) => <b className="lp-type" style={{ animationDelay: `${order * 0.55}s`, animationTimingFunction: `steps(${text.length})` }}>{text}</b>;
  return (
    <div className={`lp-screen lp-demo${hold ? ' hold' : ''}`} onMouseEnter={() => setHold(true)} onMouseLeave={() => setHold(false)}>
      <div className="lp-screen-bar"><i /><i /><i /><span>derlip</span><em>Arızadan tahsilata, beş adım</em></div>
      <div className="lp-demo-body">
        <ol className="lp-demo-steps">
          {STEPS.map(([t, d], i) => (
            <li key={t} className={i === step ? 'on' : i < step ? 'done' : ''}>
              <button onClick={() => setStep(i)}><span>{i < step ? '✓' : i + 1}</span><div><b>{t}</b><small>{d}</small></div></button>
              {i === step && <i key={step} style={{ animationDuration: `${STEP_MS}ms` }} />}
            </li>
          ))}
        </ol>
        <div className="lp-demo-stage" aria-hidden="true">
          <div key={sceneKey(0)} className={sceneClass(0)}>
            <h4>Yeni servis kaydı</h4>
            <label><small>Müşteri</small>{typed('Akın Matbaa', 0)}</label>
            <label><small>Cihaz</small>{typed('Canon iR 2630', 1)}</label>
            <label><small>Arıza</small>{typed('Kâğıt sıkıştırıyor', 2)}</label>
            <span className="lp-scene-btn" style={{ animationDelay: '2.2s' }}>Kaydet</span>
          </div>
          <div key={sceneKey(1)} className={sceneClass(1)}>
            <h4>SRV-2027-00118 <em className="lp-badge">İşlemde</em></h4>
            <p className="muted">Akın Matbaa · Canon iR 2630</p>
            <div className="lp-scene-line in" style={{ animationDelay: '0.4s' }}><span>Tambur ünitesi · 1 adet</span><b>₺4.200</b></div>
            <div className="lp-scene-line in" style={{ animationDelay: '1.1s' }}><span>İşçilik</span><b>₺1.300</b></div>
            <span className="lp-scene-chip pop" style={{ animationDelay: '1.8s' }}>Stok kendiliğinden düştü: 8 → 7</span>
          </div>
          <div key={sceneKey(2)} className={sceneClass(2)}>
            <h4>SRV-2027-00118 <em className="lp-badge ok pop" style={{ animationDelay: '0.3s' }}>Tamamlandı</em></h4>
            <p className="muted">Akın Matbaa · Canon iR 2630</p>
            <div className="lp-sign draw"><svg viewBox="0 0 160 44"><path pathLength={1} d="M6 32c10-22 18-24 20-8s8 10 14-2 10-14 14 0 8 12 16-4 12-10 18 2 14 8 22-6 20-4 40 6" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" /></svg><small>Müşteri imzası</small></div>
            <span className="lp-scene-chip pop" style={{ animationDelay: '2.1s' }}>Servis formu hazır</span>
          </div>
          <div key={sceneKey(3)} className={sceneClass(3)}>
            <h4>Fatura FTR-2027-00042 <em className="lp-badge ok pop" style={{ animationDelay: '1.9s' }}>Kesildi</em></h4>
            <div className="lp-scene-line in" style={{ animationDelay: '0.2s' }}><span>Tambur ünitesi · 1 adet</span><b>₺4.200</b></div>
            <div className="lp-scene-line in" style={{ animationDelay: '0.5s' }}><span>İşçilik</span><b>₺1.300</b></div>
            <div className="lp-scene-sum in" style={{ animationDelay: '0.9s' }}><span>KDV %20</span><b>₺1.100</b></div>
            <div className="lp-scene-sum total in" style={{ animationDelay: '1.2s' }}><span>Toplam</span><b>₺6.600</b></div>
          </div>
          <div key={sceneKey(4)} className={sceneClass(4, ' center')}>
            <span className="lp-scene-check pop"><svg viewBox="0 0 24 24"><path d="M5 12.500l4.500 4.500L19 7.500" fill="none" stroke="#fff" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round" /></svg></span>
            <h4>₺6.600 tahsil edildi</h4>
            <p className="muted">Banka havalesi · bugün</p>
            <div className="lp-scene-line in" style={{ animationDelay: '0.9s' }}><span>Akın Matbaa kalan borç</span><b>₺0</b></div>
          </div>
        </div>
      </div>
    </div>
  );
}

const VALUE_ICONS = ["M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM8 12l3 3 5-6", "M13 2L4 14h7l-1 8 9-12h-7z", "M12 3l2.700 5.600 6.100.800-4.500 4.300 1.100 6.100L12 16.900l-5.400 2.900 1.100-6.100L3.200 9.400l6.100-.800z", "M3 17l6-6 4 4 8-8M15 7h6v6", "M4 7h9M19 7h1M4 17h1M11 17h9M16 4.500v5M8 14.500v5", "M3 21V7l9-4 9 4v14M9 21v-6h6v6M8 10h.01M12 10h.01M16 10h.01"];
const VALUES = content.values.map((v, i): [string, string, string] => [v.name, VALUE_ICONS[i], v.text]);

/**
 * Programın ekranlarının çizimi: bir servis işi baştan sona (kayıt, parça ve işçilik, tamamlama, fatura, tahsilat).
 * Ekran görüntüsü değildir; gerçek ekranların düzeni, yazıları ve renkleri elle çizilmiştir, bu yüzden her boyutta keskindir.
 * Gerçek ekran değişirse buradaki çizim de güncellenir. Tuval 1120×600'dür, kutuya sığacak biçimde ölçeklenir;
 * her sahnede tıklanacak öğe data-go ile işaretlenir, imleç oraya gider.
 */
const REC_STEPS: [string, string][] = [
  ['Servis kaydı açılır', 'Müşteri ve cihazı seçilir, arıza yazılır, teknisyen atanır. Kayıt numarasını program verir.'],
  ['Parça ve işçilik eklenir', 'Değişen parça stoktan kendiliğinden düşer; 45 dakikalık işçilikle müşteriye yansıyacak tutar hesaplanır.'],
  ['İş tamamlanır', 'Teknisyen ne yaptığını yazar. Kayıt kapanır, işin geçmişine saatiyle işlenir.'],
  ['Fatura kesilir', 'Kalemler ve KDV servis kaydından hazır gelir. Tek onayla fatura numaralanır, müşterinin hesabına borç yazılır.'],
  ['Tahsilat girilir', 'Tutar ve fatura seçili gelir. Kaydedince fatura "Ödendi" olur, kalan borç sıfırlanır.'],
];
const RC_W = 1120;
const RC_H = 600;
/** İmlecin tur başındaki yeri: telefonda sol üst köşe görünürken de ekranın içinde kalır. */
const RC_START: [number, number] = [430, 330];
const Chev = () => <svg className="rc-chev" viewBox="0 0 24 24"><path d="M6 9l6 6 6-6" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>;

function RcFrame({ app, menu, title, sub, acts, children }: { app: string; menu: string[]; title: string; sub: string; acts?: ReactNode; children: ReactNode }) {
  return (
    <>
      <div className="rc-bar">
        <svg viewBox="0 0 24 24" width="18" height="18"><path d="M5 5h.01M12 5h.01M19 5h.01M5 12h.01M12 12h.01M19 12h.01M5 19h.01M12 19h.01M19 19h.01" stroke="#fff" strokeWidth="3" strokeLinecap="round" /></svg>
        <Icon k={app} size={24} /><b>{mod(app).name}</b>
        <nav>{menu.map((m, i) => <span key={m} className={i === 0 ? 'on' : ''}>{m}</span>)}</nav>
        <span className="rc-search">Ara</span><span className="rc-me">Y</span>
      </div>
      <div className="rc-head">
        <svg viewBox="0 0 24 24" width="20" height="20"><path d="M15 5l-7 7 7 7" fill="none" stroke="#143b4e" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>
        <div><b>{title}</b><small>{sub}</small></div>
        <div className="rc-acts">{acts}</div>
      </div>
      <div className="rc-body">{children}</div>
    </>
  );
}
const SERVIS_MENU = ['Kayıtlar', 'Atölye', 'Müşteri cihazları', 'Sözleşmeler', 'Ayarlar'];
const Field = ({ label, value, area, tall, typing, hint, half, delay }: { label: string; value?: string; area?: boolean; tall?: boolean; typing?: boolean; hint?: string; half?: boolean; /** Değer bu kadar saniye sonra belirir (form kendiliğinden dolarken). */ delay?: number }) => (
  <label className={`rc-field${half ? ' half' : ''}`}><span>{label}</span>
    <div className={`rc-input${area ? ' area' : ''}${tall ? ' tall' : ''}`}>
      {typing ? <b className="lp-type" style={{ animationDuration: '0.85s', animationDelay: `${delay ?? 0}s`, animationTimingFunction: `steps(${(value ?? '').length})` }}>{value}</b>
        : <b className={delay != null ? 'rc-fill' : ''} style={delay != null ? { animationDelay: `${delay}s` } : undefined}>{value}</b>}
      {!area && <Chev />}
    </div>{hint && <small>{hint}</small>}</label>
);

/** Yeni servis kaydı formu: alanlar sırayla kendiliğinden dolar, sonra "Kaydı aç"a basılır. */
function RcNewTicket() {
  return (
    <RcFrame app="servis" menu={SERVIS_MENU} title="Yeni servis kaydı" sub="Teknik servis">
      <div className="rc-card rc-form">
        <div className="rc-field"><span>Ne için?</span><div className="rc-chips"><em className="on">Arıza</em><em>Periyodik bakım</em><em>Kurulum</em></div></div>
        <Field label="Müşteri *" value="Çınar Hukuk Bürosu" delay={0.25} />
        <Field label="Cihaz" value="Konica Minolta bizhub C300i (DEMO-KM-2002)" delay={0.6} />
        <Field label="Arıza veya yapılacak iş *" area tall typing value="Kâğıt sıkıştırıyor, baskıda çizgi var" delay={0.95} />
        <Field label="Teknisyen" value="Mehmet Usta" delay={1.9} />
        <div className="rc-foot"><span className="rc-btn primary" data-go>Kaydı aç</span></div>
      </div>
    </RcFrame>
  );
}

/** Servis kaydı sayfası. rows: 0 boş, 1 parça, 2 parça ve işçilik. go: tıklanacak düğme. */
function RcTicket({ rows, done, go }: { rows: number; done?: boolean; go: 'parca' | 'sure' | 'durum' | 'fatura' }) {
  const amount = ['₺0,00', '₺320,00', '₺882,50'][rows];
  return (
    <RcFrame app="servis" menu={SERVIS_MENU} title="Çınar Hukuk Bürosu" sub="SRV-2026-00017, Arıza" acts={<>
      <span className="rc-tag">Ücretli</span><span className="rc-btn">Servis formu</span>
      <span className={`rc-btn status${done ? ' ok' : ''}`} data-go={go === 'durum' || undefined}>{done ? 'Tamamlandı' : 'Açık'}<Chev /></span>
      {done && <><span className="rc-btn">Cari servis olarak kapat</span><span className="rc-btn primary" data-go={go === 'fatura' || undefined}>Fatura oluştur</span></>}
    </>}>
      <div className="rc-cols">
        <div className="rc-stack">
          <div className="rc-card pad">
            <small>Yapılacak iş</small><p>Kâğıt sıkıştırıyor, baskıda çizgi var</p>
            {done && <p className="in"><b>Yapılan işlem:</b> Kâğıt alma lastiği değişti, test baskısı alındı</p>}
            <div className="rc-sum">
              <div><small>Müşteri</small><u>Çınar Hukuk Bürosu</u><em>Örnek Mah. Adliye Sok. No:5 Şişli İstanbul</em></div>
              <div><small>Cihaz</small><u>Konica Minolta bizhub C300i</u><em>2. kat arşiv</em></div>
              <div><small>Teknisyen</small><b>Mehmet Usta</b></div>
              <div><small>Müşteriye yansıyacak</small><b key={amount} className="rc-amount">{amount}</b><em>{rows > 1 ? 'İşçilik ₺750,00/saat × 45 dk, parça ücretli. KDV hariç.' : 'İşçilik ₺750,00/saat, parça ücretli. KDV hariç.'}</em></div>
            </div>
          </div>
          <div className="rc-card">
            <div className="rc-card-head"><div><b>Çalışma ve parçalar</b>{rows > 1 && <small>Toplam 45 dk</small>}</div>
              {!done && <><span className="rc-btn" data-go={go === 'sure' || undefined}>Süre ekle</span><span className="rc-btn" data-go={go === 'parca' || undefined}>Parça ekle</span></>}</div>
            {rows === 0 && <p className="rc-none">Henüz süre ya da parça girilmedi.</p>}
            {rows > 1 && <div className={`rc-row${rows === 2 && !done ? ' in' : ''}`}><div><b>45 dk</b><small>Mehmet Usta, 24 Ara 2026</small></div></div>}
            {rows > 0 && <div className={`rc-row${rows === 1 ? ' in' : ''}`}><div><b>Kağıt alma lastiği C300</b><small>1 Adet × ₺320,00</small></div><b>₺320,00</b></div>}
          </div>
        </div>
        <RcSide flow={done ? [['Tamamlandı', 'Mehmet Usta, 24 Ara 18:30'], ['Kayıt açıldı', 'Yönetici, 24 Ara 18:29']] : [['Kayıt açıldı', 'Yönetici, 24 Ara 18:29']]} count={2 + rows + (done ? 1 : 0)} files />
      </div>
    </RcFrame>
  );
}
function RcSide({ flow, count, files }: { flow: [string, string][]; count: number; files?: boolean }) {
  return (
    <div className="rc-stack">
      <div className="rc-card">
        <div className="rc-tabs"><b>Akış</b><span>Geçmiş <i>{count}</i></span><span>Notlar</span><span>Bildirimler</span></div>
        <ul className="rc-flow">{flow.map(([t, s], i) => <li key={t} className={i === 0 ? 'now' : ''}><b>{t}</b><small>{s}</small></li>)}</ul>
      </div>
      {files && <div className="rc-card"><div className="rc-card-head"><b>Dosyalar ve fotoğraflar</b><span className="rc-btn">Dosya ekle</span></div><p className="rc-none">Henüz dosya yok.</p></div>}
    </div>
  );
}
const SATIS_MENU = ['Faturalar', 'Satışlar', 'Fiyat listeleri', 'Ayarlar'];
/** Fatura sayfası: taslak, onay penceresi, kesilmiş, ödenmiş. */
function RcInvoice({ stage }: { stage: 'draft' | 'confirm' | 'issued' | 'paid' }) {
  const draft = stage === 'draft' || stage === 'confirm';
  return (
    <RcFrame app="satis" menu={SATIS_MENU} title={draft ? 'Fatura taslağı' : 'FTR-2026-00020'} sub="Çınar Hukuk Bürosu" acts={<>
      <span className={`rc-tag ${draft ? 'warn' : stage === 'paid' ? 'ok' : 'info'}`}>{draft ? 'Taslak' : stage === 'paid' ? 'Ödendi' : 'Ödeme bekliyor'}</span>
      <span className="rc-btn">Yazdır / PDF</span>
      {draft && <span className="rc-btn primary" data-go={stage === 'draft' || undefined}>Kesinleştir</span>}
      {stage === 'issued' && <span className="rc-btn" data-go>Tahsilat gir</span>}
    </>}>
      <div className="rc-cols">
        <div className="rc-stack">
          <div className="rc-card">
            <div className="rc-tr head"><span>Kalem</span><span>Miktar</span><span>Birim fiyat</span><span>KDV</span><span>Tutar</span></div>
            <div className="rc-tr"><b>Servis işçiliği - SRV-2026-00017</b><span>0,75 Saat</span><span>750 ₺</span><span>%20</span><span>₺562,50</span></div>
            <div className="rc-tr"><b>Kağıt alma lastiği C300</b><span>1 Adet</span><span>320 ₺</span><span>%20</span><span>₺320,00</span></div>
          </div>
          <div className="rc-two">
            <div className="rc-card pad"><b>Toplam</b>
              <div className="rc-kv"><span>Ara toplam</span><span>₺882,50</span></div><div className="rc-kv"><span>KDV</span><span>₺176,50</span></div>
              <div className="rc-kv total"><span>Ödenecek</span><span>₺1.059,00</span></div></div>
            <div className="rc-card pad"><b>Bilgiler</b>
              <div className="rc-kv"><span>Kaynak</span><span>Servis, SRV-2026-00017</span></div>
              {!draft && <><div className="rc-kv"><span>Tarih</span><span>24 Ara 2026</span></div><div className="rc-kv"><span>Vade</span><span>23 Oca 2027</span></div>
                <div className="rc-kv"><span>Kalan borç</span><b key={stage} className="rc-amount">{stage === 'paid' ? '₺0,00' : '₺1.059,00'}</b></div></>}</div>
          </div>
        </div>
        <RcSide count={draft ? 1 : stage === 'paid' ? 3 : 2} flow={draft ? [['Taslak oluşturuldu (SRV-2026-00017)', 'Yönetici, 24 Ara 18:30']] : [['Fatura kesildi: FTR-2026-00020', 'Yönetici, 24 Ara 18:30'], ['Taslak oluşturuldu (SRV-2026-00017)', 'Yönetici, 24 Ara 18:30']]} />
      </div>
      {stage === 'confirm' && <div className="rc-veil"><div className="rc-dialog"><b>Kesinleştir</b><p>₺1.059,00 tutarında fatura numaralanıp Çınar Hukuk Bürosu hesabına borç yazılacak.</p>
        <div><span className="rc-btn">Vazgeç</span><span className="rc-btn primary" data-go>Kesinleştir</span></div></div></div>}
    </RcFrame>
  );
}
function RcPayment() {
  return (
    <RcFrame app="musteri" menu={['Müşteriler', 'Ayarlar']} title="Tahsilat gir" sub="Çınar Hukuk Bürosu, bakiye ₺195.998,00">
      <div className="rc-card rc-form">
        <div className="rc-pair"><Field half label="Tutar (₺) *" value="1059" area /><Field half label="Tarih *" value="24.12.2026" area /></div>
        <Field label="Ödeme yöntemi *" value="Havale/EFT" />
        <Field label="Hangi fatura ya da iş için?" value="Fatura FTR-2026-00020, kalan ₺1.059,00" hint="Seçerseniz tahsilat o faturayı, satışı ya da servis işini kapatır." />
        <div className="rc-foot"><span className="rc-btn">Vazgeç</span><span className="rc-btn primary" data-go>Kaydet</span></div>
      </div>
    </RcFrame>
  );
}

/** Sahneler: [adım, ekran türü (aynı türde ekran yeniden kurulmaz, yalnız değişen yer oynar), ekran, bekleme, üstte çıkan etiket]. */
const SCENES: [number, string, () => ReactElement, number, string?][] = [
  [0, 'form', () => <RcNewTicket />, 2500],
  [1, 'kayit', () => <RcTicket rows={0} go="parca" />, 500, 'Kayıt açıldı: SRV-2026-00017'],
  [1, 'kayit', () => <RcTicket rows={1} go="sure" />, 550, 'Parça stoktan kendiliğinden düştü'],
  [2, 'kayit', () => <RcTicket rows={2} go="durum" />, 550, 'İşçilik tutara eklendi'],
  [2, 'kayit', () => <RcTicket rows={2} done go="fatura" />, 650, 'İş tamamlandı'],
  [3, 'fatura', () => <RcInvoice stage="draft" />, 650, 'Kalemler ve KDV hazır geldi'],
  [3, 'fatura', () => <RcInvoice stage="confirm" />, 350],
  [3, 'fatura', () => <RcInvoice stage="issued" />, 650, 'Fatura kesildi, borç yazıldı'],
  [4, 'tahsilat', () => <RcPayment />, 650, 'Tutar ve fatura seçili geldi'],
  [4, 'fatura', () => <RcInvoice stage="paid" />, 2600, 'Tahsil edildi, hesap kapandı'],
];

function Recording() {
  const stage = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(0);
  const [seen, setSeen] = useState(false);
  const [at, setAt] = useState(0);
  // idle: sahne duruyor. move: imleç tıklanacak yere gidiyor. press: düğmeye basıldı
  const [phase, setPhase] = useState<'idle' | 'move' | 'press'>('idle');
  // İmleç son tıkladığı yerde kalır, sonraki tıklamaya oradan gider (tuval ölçüsüyle)
  const [pos, setPos] = useState<[number, number]>(RC_START);
  const calm = useMemo(() => window.matchMedia('(prefers-reduced-motion: reduce)').matches, []);
  useEffect(() => {
    const el = stage.current;
    if (!el) return;
    const size = new ResizeObserver(() => setW(el.clientWidth));
    size.observe(el);
    // Ekrana iyice girmeden oynamaz: bakan kişi ilk sahneyi baştan görsün
    const io = new IntersectionObserver(([e]) => { if (e.isIntersecting) { setSeen(true); io.disconnect(); } }, { threshold: 0.35 });
    io.observe(el);
    return () => { size.disconnect(); io.disconnect(); };
  }, []);
  const narrow = w > 0 && w < 620;
  const last = at === SCENES.length - 1;
  // Kamera yaklaşıp uzaklaşmaz (kullanıcı: "sürekli yakınlaştır uzaklaştır yapıyor"): bilgisayarda ekranın tamamı görünür, telefonda yakın durur ve imleci yumuşakça izler
  const zoom = calm || !narrow ? 1 : 1.9;
  const scale = (w / RC_W) * zoom;
  const height = narrow ? w * 0.85 : (RC_H * w) / RC_W;
  const shift = (center: number, full: number, view: number) => Math.min(0, Math.max(view - full, view / 2 - center));
  // Tur başında kamera sol üstte durur: önce üst çubuk ve sayfanın adı görünür (nerede olunduğu anlaşılır), sonra imleçle birlikte kayar
  const cam = at === 0 && phase === 'idle' ? [0, 0] : pos;
  const dx = shift(cam[0] * scale, RC_W * scale, w);
  const dy = shift(cam[1] * scale, RC_H * scale, height);
  useEffect(() => {
    if (!seen || calm) return;
    const wait = phase === 'idle' ? SCENES[at][3] : phase === 'move' ? 560 : 230;
    const t = setTimeout(() => {
      if (phase === 'idle' && !last) {
        const base = canvas.current?.getBoundingClientRect();
        const target = canvas.current?.querySelector('[data-go]')?.getBoundingClientRect();
        if (base?.width && target) { const k = base.width / RC_W; setPos([(target.left + target.width / 2 - base.left) / k, (target.top + target.height / 2 - base.top) / k]); }
        setPhase('move');
      } else if (phase === 'move') setPhase('press');
      else { if (last) setPos(RC_START); setAt(last ? 0 : at + 1); setPhase('idle'); }
    }, wait);
    return () => clearTimeout(t);
  }, [seen, calm, at, phase, last]);
  const [step, kind, Screen, , tip] = SCENES[at];
  const jump = (to: number) => { if (to === 0) setPos(RC_START); setAt(SCENES.findIndex((x) => x[0] === to)); setPhase('idle'); };
  return (
    <section id="ekranlar" className="lp-rec">
      <p className="lp-kicker">Bu kadar basit</p>
      <h2>Arızadan tahsilata, <mark>hiç durmadan.</mark></h2>
      <p className="lp-sub">Kayıt açılır, parça eklenir, iş kapanır, fatura kesilir, para tahsil edilir. Her adım bir öncekinin devamıdır; hiçbir bilgiyi iki kez yazmazsınız.</p>
      <div className="lp-screen lp-rec-screen">
        <ol className="lp-rec-steps">
          {REC_STEPS.map(([t], i) => <li key={t} className={i === step ? 'on' : i < step ? 'done' : ''}><button onClick={() => jump(i)}><span>{i < step ? '✓' : i + 1}</span><b>{t}</b></button></li>)}
        </ol>
        <div ref={stage} className="lp-rec-stage" style={{ height }} aria-hidden="true">
          <div ref={canvas} className={`rc${phase === 'press' ? ' pressing' : ''}`} style={{ transform: `translate(${dx}px, ${dy}px) scale(${scale})` }}>
            <div key={kind} className="rc-scene"><Screen /></div>
            {!calm && <i className={`rc-cursor${phase === 'press' ? ' press' : ''}`} style={{ left: pos[0], top: pos[1] }}>
              <svg viewBox="0 0 24 24"><path d="M5 3l14 8-6 1.500L10 19z" fill="#10222c" stroke="#fff" strokeWidth="1.500" strokeLinejoin="round" /></svg></i>}
          </div>
          {tip && <span key={at} className="lp-rec-tip">{tip}</span>}
        </div>
        {/* Beş açıklama üst üste durur, yalnız biri görünür: kutunun boyu en uzununa göredir, adım değişince sayfa oynamaz */}
        <div className="lp-rec-note">{REC_STEPS.map(([t, d], i) => <p key={t} className={i === step ? 'on' : ''}><b>{i + 1}. {t}.</b> {d}</p>)}</div>
      </div>
    </section>
  );
}

function Feature({ id, kicker, title, text, points, flip, children }: { id?: string; kicker: string; title: ReactNode; text: string; points: string[]; flip?: boolean; children: ReactNode }) {
  return (
    <section id={id} className={`lp-feature${flip ? ' flip' : ''}`}>
      <div className="lp-feature-text">
        <p className="lp-kicker">{kicker}</p>
        <h2>{title}</h2>
        <p>{text}</p>
        <ul>{points.map((p) => <li key={p}>{p}</li>)}</ul>
      </div>
      <div className="lp-feature-art" aria-hidden="true">{children}</div>
    </section>
  );
}

/**
 * Ortak bulutun ana adresinde, giriş yapmamış ziyaretçinin gördüğü sayfa: ne işe yarar, ücretsiz deneme ve giriş.
 * Firma adreslerinde (ad.alanadi) bu sayfa çıkmaz, doğrudan giriş ekranı açılır.
 */
export function Landing({ info, onSignup: signup, onLogin: login }: { info: SignupInfo; onSignup: () => void; onLogin: () => void }) {
  // Form sayfanın başından açılsın; tanıtımın kaydırılmış yeri formda kalmasın
  const onSignup = () => { window.scrollTo(0, 0); signup(); };
  const onLogin = () => { window.scrollTo(0, 0); login(); };
  const legal = useLegal();
  // Arama sonuçlarında ve sekmede ne olduğu görünsün; giriş yapınca eski ad geri gelir
  useEffect(() => { const old = document.title; document.title = content.title; return () => { document.title = old; }; }, []);
  const [open, setOpen] = useState('servis');
  const shown = APPS.find((a) => a[0] === open)!;
  const trial = `${info.trialDays} gün ücretsiz deneyin`;
  return (
    <main className="landing">
      <header className="lp-nav">
        <p className="lp-brand">derlip</p>
        <nav>
          <button onClick={() => go('uygulamalar')}>Uygulamalar</button>
          <button onClick={() => go('ekranlar')}>Nasıl çalışır</button>
          <button onClick={() => go('nasil')}>Neler yapar</button>
          <button onClick={() => go('sektor')}>Sektörler</button>
          <button onClick={() => go('kurulum')}>Bulut ve sunucu</button>
        </nav>
        <div><a className="lp-btn ghost" href="/giris" onClick={link(onLogin)}>Giriş yap</a><a className="lp-btn" href="/kayit" onClick={link(onSignup)}>Ücretsiz deneyin</a></div>
      </header>

      <section className="lp-hero">
        <p className="lp-pill">Basit, hızlı, kurumsal ERP</p>
        <h1>İşinizin tamamı, <mark>tek programda.</mark></h1>
        <p className="lp-lead">{content.lead}</p>
        <div className="lp-cta"><button className="lp-btn big" onClick={onSignup}>{trial}</button><button className="lp-btn big ghost" onClick={() => go('uygulamalar')}>Uygulamalara göz atın</button></div>
        <small>Kart bilgisi istenmez · Kurulum yok · Bir dakikada hazır</small>
        <Demo />
      </section>

      <section className="lp-strip">
        <div><b>15</b><span>uygulama, tek giriş</span></div>
        <div><b>1 dk</b><span>kayıt, hemen kullanım</span></div>
        <div><b>{info.trialDays} gün</b><span>ücretsiz, bütün özelliklerle</span></div>
        <div><b>0</b><span>kurulum, her cihazdan</span></div>
      </section>

      <section className="lp-values">
        <p className="lp-kicker">Neden Derlip</p>
        <h2>Kurumsal yazılım, <mark>karmaşık olmak zorunda değil.</mark></h2>
        <p className="lp-sub">ERP programları genellikle güçlüdür ama zordur; kolay programlar ise yetersiz kalır. Derlip ikisini bir araya getirmek için yazıldı.</p>
        <div>{VALUES.map(([name, icon, text]) => (
          <article key={name}><span><svg viewBox="0 0 24 24" aria-hidden="true"><path d={icon} fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg></span><h3>{name}</h3><p>{text}</p></article>
        ))}</div>
      </section>

      <section id="uygulamalar" className="lp-apps">
        <p className="lp-kicker">Uygulamalar</p>
        <h2>Her ihtiyaca <mark>bir uygulama.</mark></h2>
        <p className="lp-sub">Hepsini birden açmak zorunda değilsiniz. Bugün işinize yarayanla başlayın, büyüdükçe yenisini tek tıkla ekleyin.</p>
        <div className="lp-grid">
          {APPS.map(([k, name]) => (
            <button key={k} className={k === open ? 'on' : ''} onClick={() => setOpen(k)} onMouseEnter={() => setOpen(k)}><Icon k={k} size={64} /><b>{name}</b></button>
          ))}
        </div>
        <div className="lp-app-card" style={{ borderColor: mod(shown[0]).color }}>
          <Icon k={shown[0]} size={56} />
          <div><small style={{ color: mod(shown[0]).color }}>{shown[2]}</small><h3>{shown[1]}</h3><p>{shown[3]}</p></div>
        </div>
      </section>

      <Recording />

      <div id="nasil" />
      <Feature kicker="Birbirine bağlı" title={<>Bir kez yazın, <mark>her yere işlesin.</mark></>}
        text="Ayrı ayrı programlar, Excel dosyaları, elle taşınan rakamlar bitti. Servis kaydındaki parça stoktan düşer, iş faturaya döner, fatura müşterinin hesabına yazılır."
        points={['Aynı bilgiyi iki yere yazmazsınız', 'Fatura kesilince stok ve cari kendiliğinden güncellenir', 'Her kaydın geçmişi: kim, ne zaman, ne yaptı']}>
        <div className="lp-chain">
          <div><Icon k="servis" size={36} /><b>Servis kaydı</b><small>Tambur değişti, işçilik eklendi</small><em>Tamamlandı</em></div>
          <div><Icon k="stok" size={36} /><b>Stok</b><small>1 adet tambur düştü</small><em>Kalan 7</em></div>
          <div><Icon k="satis" size={36} /><b>Fatura</b><small>FTR-2027-00042</small><em>₺18.600</em></div>
          <div><Icon k="musteri" size={36} /><b>Müşteri hesabı</b><small>Vade 15 gün</small><em>Borç yazıldı</em></div>
        </div>
      </Feature>

      <Feature flip kicker="Alacak takibi" title={<>Kim ne kadar borçlu, <mark>bir bakışta.</mark></>}
        text="Vadesi geçen alacak, bekleyen fatura, kasadaki para: sormadan önünüze gelir. Ekstreyi tek tuşla müşteriye gönderirsiniz."
        points={['Vadesi geçenler kırmızıyla, en üstte', 'Tahsilat faturaya bağlanır, hangi fatura açık belli olur', 'Çek, senet, kasa ve banka aynı ekranda']}>
        <div className="lp-ledger">
          <div className="lp-ledger-head"><div><small>Toplam alacak</small><b>₺184.300</b></div><div><small>Vadesi geçen</small><b className="red">₺21.400</b></div></div>
          {[['Akın Matbaa', 86, '₺62.800', ''], ['Yıldız Kırtasiye', 58, '₺41.250', ''], ['Demir Hukuk Bürosu', 40, '₺28.900', 'late'], ['Güneş Koleji', 24, '₺17.600', '']].map(([n, w, t, c]) => (
            <div key={n} className="lp-ledger-row"><span>{n}</span><i><u className={c as string} style={{ width: `${w}%` }} /></i><b>{t}</b></div>
          ))}
        </div>
      </Feature>

      <Feature kicker="Telefonda" title={<>Ofis masada kalmasın, <mark>cebinize girsin.</mark></>}
        text="Derlip önce telefon için tasarlandı. Teknisyen müşterinin yanında işi açar, parçayı ekler, imzayı ekranda alır. Siz ofisten anında görürsünüz."
        points={['Yüklenecek uygulama yok, tarayıcıdan açılır', 'Müşteri imzası telefon ekranında', 'Fotoğraf ve belge işin üstüne eklenir']}>
        <div className="lp-phone">
          <div className="lp-phone-top">Servis · SRV-2027-00118</div>
          <div className="lp-phone-body">
            <span className="lp-badge">İşlemde</span>
            <b>Kâğıt sıkıştırıyor</b><small>Akın Matbaa · Merkez şube</small>
            <div className="lp-phone-line"><span>Tambur ünitesi</span><b>1 adet</b></div>
            <div className="lp-phone-line"><span>İşçilik</span><b>45 dk</b></div>
            <div className="lp-sign"><svg viewBox="0 0 160 44"><path d="M6 32c10-22 18-24 20-8s8 10 14-2 10-14 14 0 8 12 16-4 12-10 18 2 14 8 22-6 20-4 40 6" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" /></svg><small>Müşteri imzası</small></div>
            <div className="lp-phone-btn">Tamamla</div>
          </div>
        </div>
      </Feature>

      <Feature flip kicker="Yetki" title={<>Herkes yalnızca <mark>kendi işini görsün.</mark></>}
        text="Kasiyer satış yapar ama maliyeti görmez. Teknisyen kendi işini görür ama müşterinin borcunu görmez. Kim neyi görecek, neyi değiştirecek; rol rol siz seçersiniz."
        points={['Uygulama başına ayrı yetki: görmez, görür, düzenler, siler', 'Hassas bilgiler için ayrı izin: bakiye, maliyet, fatura', 'Hazır rol önerileriyle iki dakikada kurulur']}>
        <div className="lp-roles">
          <div className="lp-roles-head"><span /><b>Satış</b><b>Stok</b><b>Finans</b></div>
          {[['Muhasebe', 3, 1, 3], ['Kasiyer', 2, 1, 0], ['Teknisyen', 0, 2, 0], ['Depo sorumlusu', 1, 3, 0]].map(([r, ...v]) => (
            <div key={r} className="lp-roles-row"><span>{r}</span>{(v as number[]).map((x, i) => <em key={i} className={`l${x}`}>{['Görmez', 'Görür', 'Düzenler', 'Tam yetki'][x]}</em>)}</div>
          ))}
        </div>
      </Feature>

      <section id="sektor" className="lp-sectors">
        <p className="lp-kicker">Sektörler</p>
        <h2>Her sektöre uyar, <mark>sizin işinize göre kurulur.</mark></h2>
        <p className="lp-sub">{content.sectorsLead}</p>
        <div>
          {content.sectors.map((x, i) => (
            <article key={x.name}>
              <small>{String(i + 1).padStart(2, '0')}</small><h3>{x.name}</h3><p>{x.text}</p>
              <footer><em>Uygulamalar</em><div>{x.apps.map((k) => <span key={k} title={mod(k).name}><Icon k={k} size={28} /></span>)}</div></footer>
            </article>
          ))}
        </div>
        <p className="lp-sectors-more">Sektörünüz listede yok mu? Uygulamaları, alanları ve iş adımlarını kendi düzeninize göre siz seçersiniz; Derlip çoğu işletmeye birkaç dakikada uyar.</p>
      </section>

      <section id="kurulum" className="lp-deploy">
        <p className="lp-kicker">Nasıl isterseniz</p>
        <h2>Bulutta ya da <mark>kendi sunucunuzda.</mark></h2>
        <p className="lp-sub">Aynı program, iki seçenek. Hangisi işinize uyuyorsa onunla başlayın; sonradan diğerine geçebilirsiniz.</p>
        <div>
          <article className="main">
            <small>Bulut</small><h3>Hemen başlayın</h3>
            <ul><li>Kurulum yok, bir dakikada hazır</li><li>Güncellemeler kendiliğinden gelir</li><li>Yedekler her gece alınır</li><li>Her yerden, her cihazdan erişim</li></ul>
            <button className="lp-btn big gold" onClick={onSignup}>{trial}</button>
          </article>
          <article>
            <small>Kendi sunucunuz</small><h3>Sizin çatınız altında</h3>
            <ul><li>Bütün kayıtlar kendi sunucunuzda kalır</li><li>Şirket ağınızın içinde çalışır</li><li>Kurulumu ve güncellemeyi birlikte yaparız</li><li>İşleyişinize göre uyarlanır</li></ul>
            {legal?.email ? <a className="lp-btn big ghost" href={`mailto:${legal.email}`}>Bize yazın</a> : legal?.phone ? <a className="lp-btn big ghost" href={`tel:${legal.phone}`}>Bizi arayın</a> : <p>Kurulum için bizimle iletişime geçin.</p>}
          </article>
        </div>
      </section>

      <section className="lp-steps">
        <h2>Üç adımda başlayın</h2>
        <ol>
          <li><b>Kaydolun</b><span>Kısa bir form, bir dakika. Kart bilgisi istenmez.</span></li>
          <li><b>İşinizi seçin</b><span>Uygulamalar ve hazır tanımlar sektörünüze göre gelir.</span></li>
          <li><b>Çalışmaya başlayın</b><span>Müşterinizi, ürününüzü Excel'den aktarın; ekibinizi ekleyin.</span></li>
        </ol>
      </section>

      <section id="sss" className="lp-faq">
        <p className="lp-kicker">Merak edilenler</p>
        <h2>Sık sorulan sorular</h2>
        <div>{content.faq.map((f, i) => <details key={f.q} open={i === 0}><summary>{f.q}</summary><p>{f.a}</p></details>)}</div>
      </section>

      <section className="lp-final">
        <h2>Kendi işinizle deneyin.</h2>
        <p>{info.trialDays} gün boyunca bütün özellikler açık. Firmanız kendi adresinden açılır: <b>firmaniz.{info.domain}</b></p>
        <div className="lp-cta"><button className="lp-btn big gold" onClick={onSignup}>{trial}</button><button className="lp-btn big onDark" onClick={onLogin}>Hesabım var</button></div>
        <small>Kart bilgisi istenmez. Deneme bitince kayıtlarınız silinmez.</small>
      </section>

      <footer className="lp-foot">
        <div>
          <div className="lp-foot-brand"><p className="lp-brand">derlip</p><p>Servis, satış, stok, finans, proje ve personel için basit, hızlı, kurumsal ERP yazılımı.</p></div>
          <nav><b>Ürün</b><button onClick={() => go('uygulamalar')}>Uygulamalar</button><button onClick={() => go('nasil')}>Neler yapar</button><button onClick={() => go('sektor')}>Sektörler</button><button onClick={() => go('kurulum')}>Bulut ve kendi sunucunuz</button></nav>
          <nav><b>Başlayın</b><a href="/kayit" onClick={link(onSignup)}>Ücretsiz deneyin</a><a href="/giris" onClick={link(onLogin)}>Giriş yap</a><button onClick={() => go('sss')}>Sık sorulan sorular</button></nav>
          <nav><b>Güven</b>
            <a href="/durum">Sistem durumu</a>{legal?.sla && <a href="/hizmet-taahhudu">Hizmet taahhüdü</a>}
            {legal?.terms && <a href="/kosullar">Kullanım koşulları</a>}{legal?.privacy && <a href="/kvkk">Kişisel verilerin korunması</a>}{legal?.dpa && <a href="/veri-isleme">Veri işleme sözleşmesi</a>}</nav>
          {(legal?.email || legal?.phone) && <nav><b>İletişim</b>
            {legal.email && <a href={`mailto:${legal.email}`}>{legal.email}</a>}{legal.phone && <a href={`tel:${legal.phone}`}>{legal.phone}</a>}</nav>}
        </div>
        <small>© {new Date().getFullYear()} Derlip. Bütün hakları saklıdır.</small>
      </footer>
    </main>
  );
}

/** Kullanım koşulları ve aydınlatma metni: oturum istemez; metni ana adresin yöneticisi Firmalar ekranından yazar. */
export function publicLegalPage(): ReactElement | null {
  const path = window.location.pathname;
  if (path === '/kosullar') return <LegalPage kind="terms" title="Kullanım koşulları" />;
  if (path === '/kvkk') return <LegalPage kind="privacy" title="Kişisel verilerin korunması" />;
  if (path === '/hizmet-taahhudu') return <LegalPage kind="sla" title="Hizmet taahhüdü" />;
  if (path === '/veri-isleme') return <LegalPage kind="dpa" title="Veri işleme sözleşmesi" />;
  if (path === '/durum') return <StatusPage />;
  return null;
}

function LegalPage({ kind, title }: { kind: keyof Legal; title: string }) {
  const legal = useLegal();
  return (
    <main className="landing">
      <header className="lp-nav"><a className="lp-brand" href="/">derlip</a><div><a className="lp-btn ghost" href="/">Ana sayfa</a></div></header>
      <section className="landing-text"><h1>{title}</h1>{!legal ? <p className="muted">Yükleniyor…</p> : legal[kind] ? <p className="pre">{legal[kind]}</p> : <p className="muted">Bu metin henüz yayımlanmadı.</p>}</section>
    </main>
  );
}

interface StatusData { open: boolean; percent: number | null; since: string | null; days: { day: string; percent: number | null }[];
  notices: { id: number; kind: 'INCIDENT' | 'MAINTENANCE' | 'NOTE'; title: string; body: string | null; startsAt: string; endsAt: string | null }[] }
const NOTICE = { INCIDENT: 'Kesinti', MAINTENANCE: 'Planlı bakım', NOTE: 'Duyuru' };
const when = (iso: string) => new Date(iso).toLocaleString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric', hour: '2-digit', minute: '2-digit' });

/** Sistem durumu: herkese açık. Çalışma oranı dakikada bir atılan işaretten hesaplanır; duyuruları ana adresin yöneticisi yazar. */
function StatusPage() {
  const [d, setD] = useState<StatusData | null>(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const load = () => api<StatusData>('/public/status').then((x) => { setD(x); setFailed(false); }).catch(() => setFailed(true));
    void load();
    const t = setInterval(load, 60_000);
    return () => clearInterval(t);
  }, []);
  const now = Date.now();
  const active = (d?.notices ?? []).filter((n) => n.kind !== 'NOTE' && new Date(n.startsAt).getTime() <= now && (!n.endsAt || new Date(n.endsAt).getTime() > now));
  const planned = (d?.notices ?? []).filter((n) => new Date(n.startsAt).getTime() > now);
  const past = (d?.notices ?? []).filter((n) => !active.includes(n) && !planned.includes(n));
  const state = failed ? 'bad' : active.some((n) => n.kind === 'INCIDENT') ? 'bad' : active.length ? 'warn' : 'ok';
  const item = (n: StatusData['notices'][number]) => (
    <li key={n.id}><b>{NOTICE[n.kind]}: {n.title}</b><small>{when(n.startsAt)}{n.endsAt ? ` - ${when(n.endsAt)}` : n.kind === 'NOTE' ? '' : ', sürüyor'}</small>{n.body && <p className="pre">{n.body}</p>}</li>
  );
  return (
    <main className="landing">
      <header className="lp-nav"><a className="lp-brand" href="/">derlip</a><div><a className="lp-btn ghost" href="/">Ana sayfa</a></div></header>
      <section className="landing-text st">
        <h1>Sistem durumu</h1>
        {!d && !failed ? <p className="muted">Yükleniyor…</p> : <>
          <p className={`st-now ${state}`}>{failed ? 'Derlip\'e şu an ulaşılamıyor' : state === 'bad' ? 'Kesinti var, üzerinde çalışıyoruz' : state === 'warn' ? 'Planlı bakım sürüyor' : 'Bütün sistemler çalışıyor'}</p>
          {active.length > 0 && <ul className="st-list">{active.map(item)}</ul>}
          {d && <>
            <h2>Son 90 gün{d.percent != null && <span>% {d.percent.toLocaleString('tr-TR', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} çalışma</span>}</h2>
            <div className="st-bars" role="img" aria-label="Günlük çalışma oranı">{d.days.map((x) => <i key={x.day} className={x.percent == null ? 'none' : x.percent >= 99.9 ? 'ok' : x.percent >= 99 ? 'warn' : 'bad'}
              title={`${new Date(x.day).toLocaleDateString('tr-TR')}: ${x.percent == null ? 'kayıt yok' : `% ${x.percent.toLocaleString('tr-TR')}`}`} />)}</div>
            <p className="st-legend"><span>90 gün önce</span><span>Bugün</span></p>
            {d.since && <p className="muted">Ölçüm {when(d.since)} tarihinde başladı; öncesi için kayıt yoktur. Oran, programın ve veritabanının birlikte çalıştığı dakikaların payıdır.</p>}
            {planned.length > 0 && <><h2>Planlanan</h2><ul className="st-list">{planned.map(item)}</ul></>}
            <h2>Geçmiş duyurular</h2>
            {past.length ? <ul className="st-list">{past.map(item)}</ul> : <p className="muted">Son 90 günde duyuru yok.</p>}
          </>}
        </>}
      </section>
    </main>
  );
}
