import { useState } from 'react';
import { Link } from 'react-router-dom';
import type { Me } from '../api';
import { FilterBox } from '../filter';
import { fold } from '../format';
import { ModuleIcon, MODULES } from '../modules';
import { Page, Tabs } from '../ui';
import { ModuleManager } from './ModuleManager';

/** module: modules.tsx içindeki anahtar. Yoksa uygulama henüz yazılmamıştır. */
interface App { name: string; desc: string; category: string; module?: string; core?: boolean }
const APPS: App[] = [
  { category: 'Temel', module: 'musteri', core: true, name: 'Müşteriler', desc: 'Müşteri kartı, bakiye, verilen ve alınanlar' },
  { category: 'Temel', module: 'calisan', core: true, name: 'İnsan kaynakları', desc: 'Çalışan, organizasyon, mesai, izin, belge ve zimmet' },
  { category: 'Temel', module: 'ayarlar', core: true, name: 'Ayarlar', desc: 'Tanım listeleri, uyarı eşikleri, kullanıcılar, özel alanlar, otomasyon kuralları' },
  { category: 'Temel', module: 'rapor', core: true, name: 'Raporlar', desc: 'Kendi raporunuzu kurun: satır, sütun, ölçü; kaydedin ve paylaşın' },
  { category: 'Satış', module: 'satis', name: 'Satış', desc: 'Teklif, satış, fatura, e-Fatura' },
  { category: 'Satış', module: 'satinalma', name: 'Satınalma', desc: 'Sipariş, sipariş önerisi, alış faturası, tedarikçi, bütçe ve demirbaş' },
  { category: 'Satış', module: 'portal', name: 'Müşteri portalı', desc: 'Müşteri kendi bağlantısından faturasını, teklifini, servis kaydını ve hesabını görür; teklifi onaylar' },
  { category: 'Satış', module: 'firsat', name: 'Fırsat takibi', desc: 'Satışa dönmemiş iş ihtimalleri: aşama, beklenen gelir, kazanılan ve kaybedilen' },
  { category: 'Satış', module: 'pos', name: 'Satış noktası', desc: 'Tezgâhta hızlı satış, barkod, anında tahsilat, gün sonu' },
  { category: 'Satış', module: 'abonelik', name: 'Abonelik', desc: 'Düzenli aralıkla faturalanan işler' },
  { category: 'Satış', module: 'kiralama', name: 'Kiralama', desc: 'Stoktaki ürünü kiraya verme, geri alma, kira faturası' },
  { category: 'Proje ve hizmet', module: 'destek', name: 'Yardım masası', desc: 'Müşteri soruları ve istekleri, herkese açık form, cevap süresi takibi' },
  { category: 'Finans', module: 'finans', name: 'Finans', desc: 'Kasa, banka, çek ve senet, kazanç, muhasebe programına aktarım' },
  { category: 'Stok ve üretim', module: 'stok', name: 'Stok', desc: 'Ürün, giriş çıkış, sayım, azalan stok uyarısı; depolar, seri ve parti, barkod' },
  { category: 'Stok ve üretim', module: 'uretim', name: 'Üretim', desc: 'Reçete ve üretim emri; malzeme stoktan düşer, ürün maliyetiyle stoğa girer' },
  { category: 'Proje ve hizmet', module: 'proje', name: 'Projeler', desc: 'Kaba ve detaylı plan, iş takibi, pano, şablonla proje açma' },
  { category: 'İletişim', name: 'Mesajlaşma', desc: 'Kanal ve birebir yazışma' },
];

/** uses: paketin dayandığı modül (ticari modül adı). Yoksa paket henüz hazırlanmamıştır. */
interface Sector { name: string; desc: string; category: string; uses?: string }
const SECTORS: Sector[] = [
  { category: 'Teknik servis', uses: 'servis', name: 'Fotokopi ve yazıcı servisi', desc: 'Sayaç, kopya başı sözleşme, yerinde servis, atölye' },
  { category: 'Teknik servis', name: 'Klima ve kombi servisi', desc: 'Dönemsel bakım, montaj, yerinde servis' },
  { category: 'Teknik servis', name: 'Beyaz eşya servisi', desc: 'Garanti takibi, parça, yerinde servis' },
  { category: 'Teknik servis', name: 'Asansör bakım', desc: 'Aylık bakım sözleşmesi, arıza çağrısı' },
  { category: 'Teknik servis', name: 'Bilgisayar ve telefon tamiri', desc: 'Atölye kabul, teklif onayı, teslim' },
  { category: 'Teknik servis', name: 'Oto servis', desc: 'Araç kabul, iş emri, parça ve işçilik' },
  { category: 'Danışmanlık ve ofis', uses: 'proje', name: 'Yazılım firması', desc: 'Proje planı, iş takibi, bakım dönemi' },
  { category: 'Danışmanlık ve ofis', name: 'Muhasebe bürosu', desc: 'Mükellef, dönemsel işler, tahsilat' },
  { category: 'Danışmanlık ve ofis', name: 'Hukuk bürosu', desc: 'Dosya, duruşma takvimi, masraf' },
  { category: 'Danışmanlık ve ofis', name: 'Reklam ajansı', desc: 'Müşteri işi, onay, teslim' },
  { category: 'Perakende', name: 'Kırtasiye ve ofis malzemesi', desc: 'Kasa, stok, cari satış' },
  { category: 'Perakende', name: 'Elektronik mağazası', desc: 'Seri no, garanti, taksit' },
  { category: 'Perakende', name: 'Giyim mağazası', desc: 'Beden ve renk, sezon, iade' },
  { category: 'Perakende', name: 'Mobilya mağazası', desc: 'Sipariş, teslimat, montaj' },
  { category: 'Yeme içme ve konaklama', name: 'Restoran ve kafe', desc: 'Masa, adisyon, mutfak' },
  { category: 'Yeme içme ve konaklama', name: 'Otel ve pansiyon', desc: 'Oda, rezervasyon, konaklama faturası' },
  { category: 'Üretim', name: 'Mobilya atölyesi', desc: 'Sipariş üzerine üretim, malzeme' },
  { category: 'Üretim', name: 'Matbaa', desc: 'İş emri, kâğıt stoku, teslim' },
  { category: 'Üretim', name: 'Metal işleme', desc: 'Fason iş, makine planı' },
  { category: 'Üretim', name: 'Gıda üretimi', desc: 'Reçete, parti ve son kullanma takibi' },
  { category: 'İnşaat ve emlak', name: 'Müteahhit', desc: 'Şantiye, hakediş, taşeron' },
  { category: 'İnşaat ve emlak', name: 'Mimarlık ofisi', desc: 'Proje aşamaları, çizim teslimi' },
  { category: 'İnşaat ve emlak', name: 'Emlak ofisi', desc: 'Portföy, kira takibi' },
  { category: 'Sağlık ve bakım', name: 'Muayenehane ve klinik', desc: 'Randevu, hasta kartı, tahsilat' },
  { category: 'Sağlık ve bakım', name: 'Veteriner', desc: 'Hasta kartı, aşı takvimi' },
  { category: 'Sağlık ve bakım', name: 'Güzellik salonu', desc: 'Randevu, paket satış' },
  { category: 'Sağlık ve bakım', name: 'Spor salonu', desc: 'Üyelik, dönem, yoklama' },
  { category: 'Eğitim', name: 'Kurs ve etüt merkezi', desc: 'Öğrenci, sınıf, taksit' },
  { category: 'Eğitim', name: 'Sürücü kursu', desc: 'Kursiyer, ders programı, sınav' },
];
const SECTOR_COLOR = '#c94f22';

type Tab = 'modul' | 'uygulama' | 'sektor';
interface Item { key: string; name: string; desc: string; category: string; state: 'on' | 'off' | 'soon'; to?: string; color: string; icon?: (typeof MODULES)[number] }

export function Apps({ me }: { me: Me }) {
  const [tab, setTab] = useState<Tab>('modul');
  const [q, setQ] = useState('');
  const [category, setCategory] = useState('');
  const [state, setState] = useState('');
  const has = (key?: string) => {
    const m = MODULES.find((x) => x.key === key);
    return !!m && (!m.needs || me.modules.includes(m.needs));
  };
  const apps: Item[] = APPS.map((a) => {
    const m = MODULES.find((x) => x.key === a.module);
    return { key: a.name, name: a.name, desc: a.desc, category: a.category, state: !m ? 'soon' : has(a.module) ? 'on' : 'off', to: m && has(a.module) ? m.path : undefined, color: m?.color ?? '#7b8a96', icon: m };
  });
  const sectors: Item[] = SECTORS.map((s) => {
    const m = MODULES.find((x) => x.needs === s.uses && (x.sector || s.uses === 'proje'));
    return { key: s.name, name: s.name, desc: s.desc, category: s.category, state: !s.uses ? 'soon' : me.modules.includes(s.uses) ? 'on' : 'off', to: m && me.modules.includes(s.uses!) ? m.path : undefined, color: m?.color ?? SECTOR_COLOR, icon: m };
  });
  const all = tab === 'uygulama' ? apps : sectors;
  const categories = [...new Set(all.map((a) => a.category))];
  const found = all.filter((a) => (!state || a.state === state) && fold(`${a.name} ${a.desc} ${a.category}`).includes(fold(q)));
  const shown = found.filter((a) => !category || a.category === category);
  const count = (c: string) => found.filter((a) => a.category === c).length;
  return (
    <Page title="Mağaza" sub="Temel uygulamalar herkeste açıktır. Diğerleri tek tek ya da sektör paketiyle anlaşmanıza eklenir.">
      <Tabs value={tab} onChange={(t) => { setTab(t); setCategory(''); }} options={[['modul', 'Uygulamalarım'], ['uygulama', 'Bütün uygulamalar', apps.length], ['sektor', 'Sektör paketleri', sectors.length]]} />
      {tab === 'modul' ? <ModuleManager me={me} /> : <>
      <FilterBox q={q} onQ={setQ} placeholder={tab === 'uygulama' ? 'Uygulama ara' : 'Sektör ara'} groups={[
        { label: 'Durum', value: state, onChange: setState, options: [['', 'Hepsi'], ['on', 'Açık'], ['off', 'Anlaşmanızda yok'], ['soon', 'Yakında']] },
        { label: 'Kategori', value: category, onChange: setCategory, options: [['', 'Tüm kategoriler'], ...categories.map((c): [string, string, number] => [c, c, count(c)])] }]} />
      <div className="with-side">
        <nav className="side" aria-label="Kategoriler">
          <button aria-pressed={!category} onClick={() => setCategory('')}><span>Hepsi</span><i>{found.length}</i></button>
          {categories.map((c) => <button key={c} aria-pressed={c === category} onClick={() => setCategory(c)}><span>{c}</span><i>{count(c)}</i></button>)}
        </nav>
        <div className="stack">
          {categories.filter((c) => shown.some((a) => a.category === c)).map((c) => (
            <section key={c} className="stack">
              <h2>{c}</h2>
              <div className="apps">{shown.filter((a) => a.category === c).map((a) => {
                const body = <>
                  {a.icon ? <ModuleIcon m={a.icon} size={46} /> : <span className="module-icon blank" style={{ width: 46, height: 46, borderRadius: 4, background: `color-mix(in srgb, ${a.color} 16%, var(--surface))`, color: a.color }}>{a.name[0]}</span>}
                  <span className="app-text"><b>{a.name}</b><small>{a.desc}</small></span>
                  <span className={`badge ${a.state === 'on' ? 'green' : a.state === 'off' ? 'amber' : 'gray'}`}>{a.state === 'on' ? 'Açık' : a.state === 'off' ? 'Anlaşmanızda yok' : 'Yakında'}</span>
                </>;
                return a.to ? <Link key={a.key} to={a.to} className="card app">{body}</Link> : <div key={a.key} className="card app off">{body}</div>;
              })}</div>
            </section>
          ))}
          {!shown.length && <div className="card hint">Aramaya uyan kayıt yok.</div>}
          <p className="muted">Açık olmayan bir uygulamayı Uygulamalarım sekmesinden açabilirsiniz; anlaşmanızda olmayanlar için Derlip ile görüşün. "Yakında" yazanlar henüz hazır değildir.</p>
        </div>
      </div>
      </>}
    </Page>
  );
}
