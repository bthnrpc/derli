import type { Dashboard, Me } from './api';
import { money } from './format';

export interface Module {
  key: string; name: string; path: string; color: string; icon: string; desc: string;
  links: [string, string][]; status: (d: Dashboard) => { text: string; alert?: boolean } | null;
}

const MODULES: (Module & { needs?: string; office?: boolean; admin?: boolean })[] = [
  {
    key: 'servis', needs: 'servis', name: 'Servis', path: '/servis', color: '#c94f22', desc: 'Arıza, bakım ve cihazlar',
    icon: 'M14.500 5.500a4 4 0 0 0 4.800 4.800L21 8.600A6 6 0 0 1 13.300 16L7 22l-5-5 6.300-6.300A6 6 0 0 1 15.800 3z',
    links: [['/servis', 'Kayıtlar'], ['/cihazlar', 'Cihazlar'], ['/sozlesmeler', 'Sözleşmeler']],
    status: (d) => (d.urgent ? { text: `${d.urgent} acil iş`, alert: true } : { text: d.open ? `${d.open} açık iş` : 'Açık iş yok' }),
  },
  {
    key: 'proje', needs: 'proje', office: true, name: 'Projeler', path: '/planlar', color: '#4a51c4', desc: 'Planlama, ekip ve takvim',
    icon: 'M3 5h10M7 12h12M5 19h9M3 3v18', links: [['/planlar', 'Planlar'], ['/kisiler', 'Kişiler ve ekipler']],
    status: (d) => ({ text: d.office?.plans ? `${d.office.plans} plan` : 'İlk planı oluşturun' }),
  },
  {
    key: 'musteri', office: true, name: 'Müşteriler', path: '/musteriler', color: '#0b7285', desc: 'Kartlar, bakiye ve hareketler',
    icon: 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21c0-4 3-6 7-6s7 2 7 6M16 3.500a4 4 0 0 1 0 7M18 15c2.500.600 4 2.500 4 6', links: [['/musteriler', 'Müşteriler']],
    status: (d) => (d.office && d.office.overdue > 0 ? { text: `${money(d.office.overdue)} gecikmiş`, alert: true } : { text: `${d.office?.customers ?? 0} müşteri` }),
  },
  {
    key: 'stok', needs: 'stok', office: true, name: 'Stok', path: '/stok', color: '#2b7a4b', desc: 'Ürünler, giriş ve sayım',
    icon: 'M12 2l9 5v10l-9 5-9-5V7zM3 7l9 5 9-5M12 12v10', links: [['/stok', 'Ürünler']],
    status: (d) => (d.office?.lowStockCount ? { text: `${d.office.lowStockCount} ürün azaldı`, alert: true } : { text: `${d.office?.products ?? 0} ürün` }),
  },
  {
    key: 'satis', needs: 'satis', office: true, name: 'Satış', path: '/faturalar', color: '#a3327a', desc: 'Fatura, tahsilat, çek ve senet',
    icon: 'M6 2h12v20l-3-2-3 2-3-2-3 2zM9 7h6M9 11h6M9 15h3', links: [['/faturalar', 'Faturalar'], ['/cekler', 'Çek ve senet']],
    status: (d) => (d.office?.toInvoice ? { text: `${d.office.toInvoice} iş fatura bekliyor`, alert: true } : { text: d.office?.draftInvoices ? `${d.office.draftInvoices} taslak` : 'Bekleyen yok' }),
  },
  {
    key: 'ayarlar', office: true, name: 'Ayarlar', path: '/ayarlar', color: '#56616d', desc: 'Listeler, uyarılar, kullanıcılar',
    icon: 'M4 7h9M19 7h1M4 17h1M11 17h9M16 4.500v5M8 14.500v5', links: [['/ayarlar', 'Ayarlar']], status: () => null,
  },
];

export const modulesFor = (me: Me): Module[] =>
  MODULES.filter((m) => (!m.needs || me.modules.includes(m.needs)) && (!m.office || me.role !== 'TECHNICIAN')).map((m) => ({
    ...m,
    links: m.links.filter(([p]) => me.role !== 'TECHNICIAN' || p === '/servis').filter(([p]) => p !== '/sozlesmeler' || me.modules.includes('satis')),
  }));

export const ModuleIcon = ({ m, size = 52 }: { m: Module; size?: number }) => (
  <span className="module-icon" style={{ background: m.color, width: size, height: size, borderRadius: size * 0.27 }}>
    <svg viewBox="0 0 24 24" width={size * 0.54} height={size * 0.54} aria-hidden="true"><path d={m.icon} fill="none" stroke="#fff" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" /></svg>
  </span>
);
