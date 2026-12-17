import { useQueryClient } from '@tanstack/react-query';
import { type FormEvent, useEffect, useState } from 'react';
import { Link, NavLink, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { api, ApiError, type Me, useGet } from './api';
import { ModuleIcon, modulesFor } from './modules';
import { ChequePage, Cheques } from './pages/Cheques';
import { ContractPage, Contracts, NewContract } from './pages/Contracts';
import { CustomerPage, Customers, NewCustomer } from './pages/Customers';
import { DevicePage, Devices, NewDevice } from './pages/Devices';
import { Home } from './pages/Home';
import { InvoicePage, Invoices, NewSale } from './pages/Invoices';
import { Account } from './pages/Menu';
import { People } from './pages/People';
import { DetailPage } from './pages/plan/DetailPage';
import { PlanPage } from './pages/plan/PlanPage';
import { Plans } from './pages/plan/Plans';
import { NewProduct, ProductPage, Products } from './pages/Products';
import { SearchPage } from './pages/Search';
import { SettingsPage } from './pages/Settings';
import { NewTicket, TicketPage, Tickets } from './pages/Tickets';

export function App() {
  const me = useGet<Me>('/auth/me');
  if (me.isPending) return <p className="hint">Yükleniyor…</p>;
  if (me.error instanceof ApiError && me.error.status === 401) return <Login />;
  // Bağlantı anlık koparsa eldeki veriyle devam edilir
  if (!me.data) return <div className="hint"><p>{me.error?.message}</p><button className="btn" onClick={() => me.refetch()}>Tekrar dene</button></div>;
  return <Shell user={me.data} />;
}

function Shell({ user }: { user: Me }) {
  const { pathname } = useLocation();
  const modules = modulesFor(user);
  const office = user.role !== 'TECHNICIAN';
  const has = (m: string) => user.modules.includes(m);
  const current = modules.find((m) => m.links.some(([p]) => pathname === p || pathname.startsWith(p + '/')));
  // Süslü parantez şart: yeni tarayıcılarda scrollTo bir Promise döner, React onu temizlik fonksiyonu sanır
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);
  return (
    <>
      <header className="bar">
        <Link to="/" className="bar-home" aria-label="Ana ekran" title="Ana ekran"><svg viewBox="0 0 20 20" aria-hidden="true">{[2, 8, 14].flatMap((y) => [2, 8, 14].map((x) => <rect key={`${x}-${y}`} x={x} y={y} width="4" height="4" rx="1.200" />))}</svg></Link>
        {current ? <Link to={current.path} className="bar-module"><ModuleIcon m={current} size={30} />{current.name}</Link> : <Link to="/" className="brand">derli</Link>}
        <nav aria-label="Modül menüsü">{current && current.links.length > 1 && current.links.map(([to, label]) => <NavLink key={to} to={to}>{label}</NavLink>)}</nav>
        <Link to="/ara" className="bar-search"><Icon d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" /><span>Ara</span></Link>
        {has('servis') && <Link to="/servis/yeni" className="btn small primary bar-new">Servis aç</Link>}
        <NavLink to="/hesap" className="avatar" aria-label={`Hesabım: ${user.fullName}`} title={user.fullName}>{user.fullName.split(' ').map((w) => w[0]).slice(0, 2).join('')}</NavLink>
      </header>
      <Routes>
        <Route path="/" element={<Home me={user} />} />
        <Route path="/ara" element={<SearchPage me={user} />} />
        <Route path="/hesap" element={<Account me={user} />} />
        {has('servis') && (
          <>
            <Route path="/servis" element={<Tickets me={user} />} />
            <Route path="/servis/yeni" element={<NewTicket me={user} />} />
            <Route path="/servis/:id" element={<TicketPage me={user} />} />
          </>
        )}
        {office && (
          <>
            <Route path="/musteriler" element={<Customers />} />
            <Route path="/musteriler/yeni" element={<NewCustomer />} />
            <Route path="/musteriler/:id" element={<CustomerPage me={user} />} />
            <Route path="/ayarlar/:section?" element={<SettingsPage me={user} />} />
          </>
        )}
        {office && has('servis') && (
          <>
            <Route path="/cihazlar" element={<Devices />} />
            <Route path="/cihazlar/yeni" element={<NewDevice />} />
            <Route path="/cihazlar/:id" element={<DevicePage me={user} />} />
          </>
        )}
        {office && has('servis') && has('satis') && (
          <>
            <Route path="/sozlesmeler" element={<Contracts />} />
            <Route path="/sozlesmeler/yeni" element={<NewContract />} />
            <Route path="/sozlesmeler/:id" element={<ContractPage />} />
          </>
        )}
        {office && has('stok') && (
          <>
            <Route path="/stok" element={<Products />} />
            <Route path="/stok/yeni" element={<NewProduct />} />
            <Route path="/stok/:id" element={<ProductPage />} />
          </>
        )}
        {office && has('satis') && (
          <>
            <Route path="/faturalar" element={<Invoices />} />
            <Route path="/faturalar/yeni" element={<NewSale />} />
            <Route path="/faturalar/:id" element={<InvoicePage />} />
            <Route path="/cekler" element={<Cheques />} />
            <Route path="/cekler/:id" element={<ChequePage />} />
          </>
        )}
        {office && has('proje') && (
          <>
            <Route path="/planlar" element={<Plans />} />
            <Route path="/planlar/:id" element={<PlanPage />} />
            <Route path="/planlar/detay/:id" element={<DetailPage />} />
            <Route path="/kisiler" element={<People />} />
          </>
        )}
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
      <nav className="tabs" aria-label="Alt menü">
        <NavLink to="/" end><Icon d="M4 11l8-7 8 7v9h-5v-6H9v6H4z" />Ana ekran</NavLink>
        {has('servis') ? <NavLink to="/servis" end><Icon d="M5 4h14v16H5zM9 9h6M9 13h6M9 17h3" />Servis</NavLink> : <NavLink to="/planlar"><Icon d="M3 5h10M7 12h12M5 19h9" />Projeler</NavLink>}
        {has('servis') ? <Link to="/servis/yeni" className="tab-add" aria-label="Yeni servis kaydı"><Icon d="M12 5v14M5 12h14" /></Link> : <span />}
        <NavLink to="/ara"><Icon d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" />Ara</NavLink>
        <NavLink to="/hesap"><Icon d="M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-4 3.500-6 8-6s8 2 8 6" />Hesabım</NavLink>
      </nav>
    </>
  );
}

const Icon = ({ d }: { d: string }) => (
  <svg viewBox="0 0 24 24" aria-hidden="true"><path d={d} fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>
);

function Login() {
  const client = useQueryClient();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    setBusy(true);
    try {
      const me = await api<Me>('/auth/login', 'POST', { username: f.get('username'), password: f.get('password') });
      // Önceki kullanıcının verisi kalmasın; /auth/me silinmez, yoksa App güncellemeyi duymaz
      client.removeQueries({ predicate: (q) => q.queryKey[0] !== '/auth/me' });
      client.setQueryData(['/auth/me'], me);
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  };
  return (
    <main className="login">
      <form onSubmit={submit}>
        <p className="brand">derli</p>
        <div className="field"><label htmlFor="u">Kullanıcı adı</label><input id="u" name="username" autoComplete="username" autoCapitalize="none" required /></div>
        <div className="field"><label htmlFor="p">Şifre</label><input id="p" name="password" type="password" autoComplete="current-password" required /></div>
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy}>{busy ? 'Giriş yapılıyor…' : 'Giriş yap'}</button>
      </form>
    </main>
  );
}
