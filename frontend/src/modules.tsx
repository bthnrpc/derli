import { can, canWrite, type Dashboard, isOffice, may, type Me } from './api';
import { money } from './format';

/** [adres, ad, açılan alt menü] */
export type NavDef = [string, string, [string, string][]?];
export interface Module {
  key: string; name: string; path: string; color: string; icon: string; desc: string;
  links: NavDef[]; sector?: boolean; /** Başka bir programa bağlanan uygulama (Jira gibi); ana ekranda ayrı başlıkta durur. */ integration?: boolean; area?: string; status: (d: Dashboard) => { text: string; alert?: boolean } | null;
}

/** perm: bu özel izin yoksa uygulama görünmez. without: bu izin varsa görünmez (kendi mesaisi kutusu, herkesi yönetene gerekmez). */
export const MODULES: (Module & { needs?: string; office?: boolean; /** Yalnızca yönetici: ayarlar ve Mağaza. */ admin?: boolean; /** Yalnızca ortak bulutun ana adresinde. */ platform?: boolean; perm?: string; without?: string })[] = [
  {
    key: 'servis', area: 'servis', needs: 'servis', sector: true, name: 'Teknik servis', path: '/servis', color: '#c94f22', desc: 'Yerinde ve atölyede onarım, bakım',
    icon: 'M14.500 5.500a4 4 0 0 0 4.800 4.800L21 8.600A6 6 0 0 1 13.300 16L7 22l-5-5 6.300-6.300A6 6 0 0 1 15.800 3z',
    links: [['/servis', 'Kayıtlar', [['/servis', 'Kayıt listesi'], ['/servis/yeni', 'Yeni servis kaydı']]], ['/servis/takvim', 'Takvim'], ['/atolye', 'Atölye'], ['/cihazlar', 'Müşteri cihazları', [['/cihazlar', 'Müşteri cihazları listesi'], ['/cihazlar/yeni', 'Yeni müşteri cihazı']]], ['/sozlesmeler', 'Sözleşmeler', [['/sozlesmeler', 'Sözleşme listesi'], ['/sozlesmeler/yeni', 'Yeni sözleşme']]], ['/ayarlar/servis', 'Ayarlar']],
    status: (d) => (d.urgent ? { text: `${d.urgent} acil iş`, alert: true } : d.toDeliver ? { text: `${d.toDeliver} cihaz teslime hazır` } : { text: d.open ? `${d.open} açık iş` : 'Açık iş yok' }),
  },
  {
    key: 'proje', area: 'proje', needs: 'proje', name: 'Projeler', path: '/projeler', color: '#4a51c4', desc: 'Plan, iş takibi ve takvim',
    icon: 'M3 5h10M7 12h12M5 19h9M3 3v18', links: [['/projeler', 'Projeler', [['/projeler', 'Proje listesi'], ['/projeler/yeni', 'Yeni proje'], ['/projeler/jira', "Jira'dan aktar"]]], ['/islerim', 'İşlerim', [['/islerim', 'İş listesi'], ['/isler/yeni', 'Yeni iş']]], ['/planlar', 'Planlar'], ['/sablonlar', 'Şablonlar'], ['/ayarlar/proje', 'Ayarlar']],
    status: (d) => (d.myLateTasks ? { text: `${d.myLateTasks} işiniz gecikti`, alert: true } : { text: d.myTasks ? `Üzerinizde ${d.myTasks} iş var` : d.office ? `${d.office.projects} proje, ${d.office.plans} plan` : 'Açık işiniz yok' }),
  },
  {
    key: 'jira', integration: true, area: 'proje', needs: 'proje', perm: 'proje.hepsi', name: 'Jira', path: '/jira', color: '#1d5fd0', desc: 'Jira projelerini buradan izleyin ve yönetin',
    icon: 'M12 3l9 9-9 9-9-9zM12 8l4 4-4 4-4-4z', links: [['/jira', 'Projeler'], ['/jira/ayarlar', 'Bağlantı']],
    status: () => null,
  },
  {
    key: 'bilgi', area: 'bilgi', name: 'Bilgi defteri', path: '/bilgi', color: '#7a5a12', desc: 'Kurulum, nasıl yapılır, arıza çözümleri',
    icon: 'M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h11M9 8h6M9 11h4', links: [['/bilgi', 'Yazılar', [['/bilgi', 'Yazı listesi'], ['/bilgi/yeni', 'Yeni yazı']]], ['/ayarlar/bilgi', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'calisan', area: 'ik', perm: 'ik.hepsi', name: 'İnsan kaynakları', path: '/calisanlar', color: '#946200', desc: 'Çalışan, organizasyon, mesai, izin',
    icon: 'M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21v-1c0-4 3.500-6 8-6M17.500 21a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM17.500 15.500V17l1 1', links: [['/calisanlar', 'Çalışanlar', [['/calisanlar', 'Çalışan listesi'], ['/calisanlar/yeni', 'Yeni çalışan']]], ['/organizasyon', 'Organizasyon'], ['/calisma-plani', 'Çalışma planı'], ['/bordro', 'Bordro verileri'], ['/mesaim', 'Mesaim'], ['/ayarlar/personel', 'Ayarlar']],
    status: (d) => (d.office?.leaveRequests ? { text: `${d.office.leaveRequests} izin onay bekliyor`, alert: true } : d.office?.expiringDocuments ? { text: `${d.office.expiringDocuments} belgenin süresi doluyor`, alert: true } : { text: `${d.office?.people ?? 0} çalışan` }),
  },
  {
    key: 'mesai', area: 'ik', needs: 'personel', without: 'ik.hepsi', name: 'Mesaim', path: '/mesaim', color: '#946200', desc: 'Giriş çıkış, puantaj ve izin',
    icon: 'M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2', links: [['/mesaim', 'Mesaim'], ['/calisma-plani', 'Çalışma planı']], status: () => null,
  },
  {
    key: 'isealim', area: 'isealim', needs: 'isealim', name: 'İşe alım', path: '/ise-alim', color: '#7d4a9a', desc: 'Açık pozisyonlar, adaylar, başvuru formu',
    icon: 'M10 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM3 21c0-4 3-6 7-6 1.300 0 2.500.200 3.500.600M18 14v6M15 17h6',
    links: [['/ise-alim', 'Adaylar', [['/ise-alim', 'Aday listesi'], ['/ise-alim?g=pano', 'Pano'], ['/ise-alim/yeni', 'Yeni aday']]], ['/ise-alim/pozisyonlar', 'Pozisyonlar', [['/ise-alim/pozisyonlar', 'Pozisyon listesi'], ['/ise-alim/pozisyon/yeni', 'Yeni pozisyon']]], ['/ayarlar/isealim', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'performans', area: 'performans', needs: 'performans', name: 'Performans', path: '/performans', color: '#a8563b', desc: 'Hedefler, dönem değerlendirmesi, kendi değerlendirmem',
    icon: 'M4 20V10M10 20V4M16 20v-7M21 20H3M16 8l2-2 3 3', links: [['/performans', 'Değerlendirmeler'], ['/ayarlar/performans', 'Ayarlar']], status: () => null,
  },
  {
    key: 'musteri', area: 'musteri', name: 'Müşteriler', path: '/musteriler', color: '#0b7285', desc: 'Kartlar, bakiye ve hareketler',
    icon: 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21c0-4 3-6 7-6s7 2 7 6M16 3.500a4 4 0 0 1 0 7M18 15c2.500.600 4 2.500 4 6', links: [['/musteriler', 'Müşteriler', [['/musteriler', 'Müşteri listesi'], ['/musteriler/yeni', 'Yeni müşteri']]], ['/ayarlar/musteri', 'Ayarlar']],
    status: (d) => (d.office && d.office.overdue > 0 ? { text: `${money(d.office.overdue)} gecikmiş`, alert: true } : { text: `${d.office?.customers ?? 0} müşteri` }),
  },
  {
    key: 'stok', area: 'stok', needs: 'stok', name: 'Stok', path: '/stok', color: '#2b7a4b', desc: 'Ürünler, giriş ve sayım',
    icon: 'M12 2l9 5v10l-9 5-9-5V7zM3 7l9 5 9-5M12 12v10', links: [['/stok', 'Ürünler', [['/stok', 'Ürün listesi'], ['/stok/yeni', 'Yeni ürün']]], ['/depo', 'Depo işleri', [['/depo', 'Bugünün işleri'], ['/depo/hareketsiz', 'Hareketsiz stok']]], ['/depolar', 'Depolar'], ['/stok/sayim', 'Barkodla sayım'], ['/stok/seri', 'Seri ve parti'], ['/ayarlar/stok', 'Ayarlar']],
    status: (d) => (d.office?.lowStockCount ? { text: `${d.office.lowStockCount} ürün azaldı`, alert: true } : { text: `${d.office?.products ?? 0} ürün` }),
  },
  {
    key: 'uretim', area: 'uretim', needs: 'uretim', name: 'Üretim', path: '/uretim', color: '#6a5a1c', desc: 'Reçete ve üretim emirleri',
    icon: 'M3 21V11l6 3.500V11l6 3.500V5h6v16zM7.500 17.500h1M12.500 17.500h1M17.500 9v9',
    links: [['/uretim', 'Üretim emirleri', [['/uretim', 'Emir listesi'], ['/uretim?g=pano', 'Pano'], ['/uretim/yeni', 'Yeni üretim emri']]], ['/uretim/atolye', 'Atölye'], ['/uretim/eksik', 'Eksik malzemeler'], ['/receteler', 'Reçeteler', [['/receteler', 'Reçete listesi'], ['/receteler/yeni', 'Yeni reçete'], ['/uretim/istasyonlar', 'İş istasyonları']]]],
    status: () => null,
  },
  {
    key: 'satis', area: 'satis', needs: 'satis', name: 'Satış', path: '/satislar', color: '#a3327a', desc: 'Teklif, satış ve fatura',
    icon: 'M6 2h12v20l-3-2-3 2-3-2-3 2zM9 7h6M9 11h6M9 15h3', links: [['/satislar', 'Satışlar', [['/satislar', 'Satış listesi'], ['/satislar/yeni', 'Yeni satış'], ['/satislar/teklif', 'Yeni teklif'], ['/satislar/kanal', 'Kanal siparişleri']]], ['/faturalar', 'Faturalar'], ['/fiyat-listeleri', 'Fiyat listeleri'], ['/stok', 'Ürünler ve hizmetler'], ['/ayarlar/satis', 'Ayarlar']],
    status: (d) => (d.office?.toInvoice ? { text: `${d.office.toInvoice} iş fatura bekliyor`, alert: true } : { text: d.office?.draftInvoices ? `${d.office.draftInvoices} taslak fatura` : 'Bekleyen yok' }),
  },
  {
    key: 'satinalma', area: 'satinalma', needs: 'satinalma', name: 'Satınalma', path: '/alislar', color: '#8a4a1f', desc: 'Sipariş, alış, tedarikçi, bütçe ve demirbaş',
    icon: 'M3 4h3l2.500 11h10l2-8H7M9.500 20a1 1 0 1 0 0-2 1 1 0 0 0 0 2zM17.500 20a1 1 0 1 0 0-2 1 1 0 0 0 0 2z', links: [['/alislar', 'Alışlar', [['/alislar', 'Alış listesi'], ['/alislar/yeni', 'Yeni alış'], ['/alislar/gelen', 'Gelen faturalar']]], ['/siparisler', 'Siparişler', [['/siparisler', 'Sipariş listesi'], ['/siparisler/yeni', 'Yeni sipariş'], ['/siparisler/oneri', 'Sipariş önerisi']]], ['/tedarikciler', 'Tedarikçiler', [['/tedarikciler', 'Tedarikçi listesi'], ['/tedarikciler/yeni', 'Yeni tedarikçi']]],
      ['/butceler', 'Bütçeler', [['/butceler', 'Bütçe listesi'], ['/butceler/yeni', 'Yeni bütçe']]], ['/demirbaslar', 'Demirbaşlar', [['/demirbaslar', 'Demirbaş listesi'], ['/demirbaslar/yeni', 'Yeni demirbaş']]]],
    status: () => null,
  },
  {
    key: 'finans', area: 'finans', needs: 'finans', name: 'Finans', path: '/finans', color: '#1f6f54', desc: 'Kasa, banka, çek ve kazanç',
    icon: 'M3 10l9-6 9 6M5 10v8M10 10v8M14 10v8M19 10v8M3 21h18', links: [['/finans', 'Kasa ve banka'], ['/finans/banka', 'Banka hareketleri'], ['/cekler', 'Çek ve senet'], ['/kazanc', 'Kazanç'], ['/muhasebe', 'Muhasebe']],
    status: (d) => ({ text: money(d.office?.cash ?? 0) }),
  },
  {
    key: 'talep', area: 'talep', needs: 'talep', name: 'Talepler', path: '/talepler', color: '#3d6f8f', desc: 'İste, onayla, takip et',
    icon: 'M5 4h14v16H5zM9 9h6M9 13h6M9 17h3', links: [['/talepler', 'Talepler', [['/talepler', 'Talep listesi'], ['/talepler/yeni', 'Yeni talep']]], ['/ayarlar/talep', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'firsat', area: 'firsat', needs: 'firsat', name: 'Fırsatlar', path: '/firsatlar', color: '#b5562b', desc: 'Satışa dönecek işler, aşama aşama',
    icon: 'M3 5h18l-7 8v6l-4 2v-8z', links: [['/firsatlar', 'Fırsatlar', [['/firsatlar', 'Fırsat listesi'], ['/firsatlar?g=pano', 'Pano'], ['/firsatlar/yeni', 'Yeni fırsat']]], ['/ayarlar/firsat', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'pos', area: 'pos', needs: 'pos', name: 'Satış noktası', path: '/satis-noktasi', color: '#1f7a6b', desc: 'Tezgâhta hızlı satış ve tahsilat',
    icon: 'M4 4h16v9H4zM2 13h20v7H2zM8 16.500h2M14 16.500h2M7 8h10', links: [['/satis-noktasi', 'Satış'], ['/satis-noktasi/gun-sonu', 'Gün sonu']],
    status: () => null,
  },
  {
    key: 'abonelik', area: 'abonelik', needs: 'abonelik', name: 'Abonelikler', path: '/abonelikler', color: '#5b4fb0', desc: 'Düzenli faturalanan işler',
    icon: 'M4 12a8 8 0 0 1 14-5.300M20 4v4h-4M20 12a8 8 0 0 1-14 5.300M4 20v-4h4', links: [['/abonelikler', 'Abonelikler', [['/abonelikler', 'Abonelik listesi'], ['/abonelikler/yeni', 'Yeni abonelik']]], ['/ayarlar/abonelik', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'kiralama', area: 'kiralama', needs: 'kiralama', name: 'Kiralama', path: '/kiralamalar', color: '#96690f', desc: 'Kiraya verilen ürünler ve kiraları',
    icon: 'M15 7a4 4 0 1 1-3.900 4.900L3 20v-3h2v-2h2l2.200-2.200A4 4 0 0 1 15 7zM16.500 9.500h.010', links: [['/kiralamalar', 'Kiralamalar', [['/kiralamalar', 'Kiralama listesi'], ['/kiralamalar/yeni', 'Kiraya ver']]]],
    status: () => null,
  },
  {
    key: 'destek', area: 'destek', needs: 'destek', name: 'Yardım masası', path: '/destek', color: '#2a6fa8', desc: 'Müşteri soruları ve istekleri',
    icon: 'M4 5h16v11H9l-5 4zM8 9h8M8 12.500h5', links: [['/destek', 'Destek talepleri', [['/destek', 'Talep listesi'], ['/destek/yeni', 'Yeni talep']]], ['/ayarlar/destek', 'Ayarlar']],
    status: () => null,
  },
  {
    key: 'portal', area: 'portal', needs: 'portal', name: 'Müşteri portalı', path: '/musteri-portali', color: '#2f7f86', desc: 'Müşteri faturasını, teklifini, hesabını kendisi görür',
    icon: 'M3 5h18v12H3zM8 21h8M12 17v4M8 10h5M8 13h8', links: [['/musteri-portali', 'Bağlantılar']], status: () => null,
  },
  {
    key: 'rapor', office: true, name: 'Raporlar', path: '/raporlar', color: '#3f5f9a', desc: 'Kendi raporunuzu kurun: satır, sütun, ölçü',
    icon: 'M4 20V4M4 20h16M8 16v-4M12 16V8M16 16v-6', links: [['/raporlar', 'Raporlar']], status: () => null,
  },
  {
    key: 'ayarlar', admin: true, name: 'Ayarlar', path: '/ayarlar', color: '#56616d', desc: 'Listeler, uyarılar, kullanıcılar',
    icon: 'M4 7h9M19 7h1M4 17h1M11 17h9M16 4.500v5M8 14.500v5', links: [['/ayarlar', 'Ayarlar']], status: () => null,
  },
  {
    key: 'uygulamalar', admin: true, name: 'Mağaza', path: '/uygulamalar', color: '#6b5bb5', desc: 'Uygulamalar ve sektör paketleri',
    icon: 'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM17 14v6M14 17h6', links: [['/uygulamalar', 'Mağaza']], status: () => null,
  },
  {
    // Yalnızca ortak bulutun ana adresinde: kaydolan firmaların yönetimi
    key: 'firmalar', admin: true, platform: true, name: 'Firmalar', path: '/firmalar', color: '#0b5f7a', desc: 'Kaydolan firmalar, deneme süreleri',
    icon: 'M3 21V7l9-4 9 4v14M9 21v-6h6v6M8 10h.01M12 10h.01M16 10h.01', links: [['/firmalar', 'Firmalar'], ['/firmalar/destek', 'Destek talepleri']], status: () => null,
  },
];

/** Menü maddesini açmak için gereken özel izin; yazılmayan madde bölümü gören herkese açıktır. Ayar sayfaları ofis ister. */
const LINK_PERM: Record<string, string> = {
  '/cihazlar': 'servis.hepsi', '/sozlesmeler': 'servis.ucret', '/planlar': 'proje.hepsi', '/sablonlar': 'proje.hepsi', '/projeler/yeni': 'proje.hepsi', '/projeler/jira': 'proje.hepsi',
  '/calisanlar': 'ik.hepsi', '/organizasyon': 'ik.hepsi', '/bordro': 'ik.bordro', '/kazanc': 'finans.rapor', '/muhasebe': 'finans.muhasebe', '/satis-noktasi/gun-sonu': 'pos.gunsonu', '/butceler/yeni': 'satinalma.butce', '/stok/sayim': 'stok.hareket', '/finans/banka': 'finans.hareket',
};
const linkOk = (me: Me, p: string) => (!LINK_PERM[p] || may(me, LINK_PERM[p])) && (!p.startsWith('/ayarlar') || me.role === 'ADMIN');

export const modulesFor = (me: Me): Module[] =>
  MODULES.filter((m) => (!m.area || can(me, m.area)) && (!m.needs || me.modules.includes(m.needs)) && (!m.office || isOffice(me)) && (!m.admin || me.role === 'ADMIN') && (!m.platform || me.platform) && (!m.perm || may(me, m.perm)) && (!m.without || !may(me, m.without))).map((m) => ({
    ...m,
    links: m.links.filter(([p]) => linkOk(me, p)).map(([p, l, sub]): NavDef => [p, l, sub?.filter(([x]) => (!m.area || canWrite(me, m.area) || !/\/(yeni|jira|teklif|istasyonlar)$/.test(x)) && linkOk(me, x))]).filter(([p]) => (p !== '/fiyat-listeleri' || me.features?.includes('fiyat-listesi')) && (p !== '/depolar' || me.features?.includes('depo')) && (p !== '/stok/seri' || me.features?.includes('seri')) && (p !== '/stok' || m.key === 'stok' || !me.modules.includes('stok')) && (p !== '/sozlesmeler' || me.modules.includes('satis')) && (!['/mesaim', '/ayarlar/personel', '/calisma-plani', '/bordro'].includes(p) || me.modules.includes('personel'))),
  }));

export const ModuleIcon = ({ m, size = 52 }: { m: Module; size?: number }) => (
  <span className="module-icon" style={{ background: `linear-gradient(150deg, color-mix(in srgb, ${m.color} 78%, white), ${m.color})`, width: size, height: size, borderRadius: Math.max(3, Math.round(size * 0.1)) }}>
    <svg viewBox="0 0 24 24" width={size * 0.54} height={size * 0.54} aria-hidden="true"><path d={m.icon} fill="none" stroke="#fff" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg>
  </span>
);
