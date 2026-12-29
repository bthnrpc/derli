import { useQueryClient } from '@tanstack/react-query';
import { type CSSProperties, type FormEvent, useEffect, useState } from 'react';
import { Link, NavLink, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { api, ApiError, can, type Me, type Org, usePickedBranches, useGet, may } from './api';
import { type Module, ModuleIcon, modulesFor } from './modules';
import { ChequePage, Cheques } from './pages/Cheques';
import { ContractPage, Contracts, NewContract } from './pages/Contracts';
import { CustomerPage, Customers, NewCustomer } from './pages/Customers';
import { FirmGroupPage, PaymentPage } from './pages/CustomerExtras';
import { DevicePage, Devices, NewDevice } from './pages/Devices';
import { Apps } from './pages/Apps';
import { Home } from './pages/Home';
import { InvoicePage, Invoices } from './pages/Invoices';
import { NewSaleOrder, SalePage, Sales } from './pages/Sales';
import { Accounting } from './pages/Accounting';
import { Earnings } from './pages/Earnings';
import { Account, AccountRows } from './pages/Menu';
import { NotificationList, Notifications, SeenButton, type Inbox } from './pages/Notifications';
import { DetailPage } from './pages/plan/DetailPage';
import { PlanPage } from './pages/plan/PlanPage';
import { Plans } from './pages/plan/Plans';
import { NewProduct, ProductPage, Products } from './pages/Products';
import { Incoming, IncomingPage } from './pages/Incoming';
import { DerlipHelp, DerlipHelpTicket, SupportInbox, SupportTicket } from './pages/Support';
import { ChannelOrderPage, ChannelOrders, EDespatchPage } from './pages/Channels';
import { NewPurchase, NewSupplier, PurchasePage, Purchases, SupplierPage, Suppliers } from './pages/Purchases';
import { AssetPage, Assets, BudgetPage, Budgets, NewAsset, NewBudget } from './pages/Budgets';
import { NewRequest, RequestPage, Requests } from './pages/Requests';
import { DeliveryPage, InvoiceReturnPage, OffsetPage, PurchaseReturnPage } from './pages/Partials';
import { PriceListPage, PriceLists } from './pages/PriceLists';
import { LeadPage, Leads, NewLead } from './pages/Leads';
import { SubscriptionForm, SubscriptionPage, Subscriptions } from './pages/Subscriptions';
import { NewRental, RentalPage, Rentals } from './pages/Rentals';
import { Pos, PosDay } from './pages/Pos';
import { HelpPage, HelpRequests, NewHelp, publicHelpPage } from './pages/Help';
import { Finance } from './pages/Finance';
import { PortalLinks, publicPortalPage } from './pages/Portal';
import { AskBody, publicApiDocs, useAssistant } from './pages/ApiSettings';
import { ConnectPage, publicAiNotice } from './pages/Connect';
import { BankLines } from './pages/Bank';
import { Reports } from './pages/Reports';
import { ServicePlan } from './pages/Planning';
import { BomForm, Boms, NewProduction, ProductionOrders, ProductionPage, ProductionShortage, ShopFloor, WorkCenters } from './pages/Production';
import { DepotPage, Depots } from './pages/Depots';
import { StockCount, UnitFind } from './pages/Units';
import { OrderForm, OrderPage, Orders, OrderSuggestions } from './pages/Orders';
import { Organization } from './pages/staff/Organization';
import { Receipt } from './pages/Workshop';
import { Signature } from './pages/Signature';
import { ArticleForm, ArticlePage, Knowledge } from './pages/Knowledge';
import { TemplatePage, Templates } from './pages/work/Templates';
import { MyTime, NewStaff, Staff, StaffPage } from './pages/staff/Staff';
import { NewProject, Projects } from './pages/work/Projects';
import { ProjectPage } from './pages/work/ProjectPage';
import { JiraImport } from './pages/work/JiraImport';
import { Signup, type SignupInfo } from './pages/Signup';
import { Forgot, publicAuthPage } from './pages/Public';
import { Landing, publicLegalPage } from './pages/Landing';
import { FirmPage, Firms } from './pages/Firms';
import { JiraBoard, JiraHome, JiraSettings } from './pages/jira/Jira';
import { MyTasks, NewTask, TaskPage } from './pages/work/Tasks';
import { SearchBody, SearchPage } from './pages/Search';
import { SettingsPage } from './pages/Settings';
import { CandidatePage, Candidates, NewCandidate, NewOpening, OpeningPage, Openings, publicApplyPage } from './pages/Recruit';
import { CyclePage, NewCycle, ReviewPage, Reviews } from './pages/Reviews';
import { IdleStock, Picking, Receive, WarehouseBoard } from './pages/Warehouse';
import { Payroll } from './pages/staff/Payroll';
import { WorkPlan } from './pages/staff/WorkPlan';
import { TwoFactorBody } from './pages/Security';
import { NewTicket, TicketPage, Tickets, Workshop } from './pages/Tickets';

/** Son giren kullanıcının bilgisi bu cihazda saklanır (şifre ya da oturum anahtarı değil): bağlantı yokken program açılabilsin diye. */
const ME = 'derli-ben';
const lastMe = (): Me | null => { try { const v = localStorage.getItem(ME); return v ? (JSON.parse(v) as Me) : null; } catch { return null; } };
const forgetMe = () => { try { localStorage.removeItem(ME); } catch { /* saklanamıyorsa silinecek de yoktur */ } };

/** Sunucunun sayfaya koyduğu ilk bilgi (tenant/SeoController): kayıt açık mı, ziyaretçinin oturumu var mı. */
const boot = (window as unknown as { __derli?: { signup?: SignupInfo; guest?: boolean } }).__derli;

export function App() {
  const me = useGet<Me>('/auth/me');
  useEffect(() => { if (me.data) try { localStorage.setItem(ME, JSON.stringify(me.data)); } catch { /* yer yoksa bağlantısız açılış olmaz */ } }, [me.data]);
  // Herkese açık destek formu ve izleme sayfası oturum aramaz
  const open = publicHelpPage() ?? publicPortalPage() ?? publicApiDocs() ?? publicAiNotice() ?? publicAuthPage() ?? publicApplyPage() ?? publicLegalPage();
  if (open) return open;
  // Sunucu sayfayla birlikte ziyaretçinin oturumu olmadığını söylediyse cevabı beklemeden giriş ya da tanıtım çizilir; arada başka ekran görünüp kaybolmaz
  if (me.isPending) return boot?.guest ? <Login /> : <p className="hint">Yükleniyor…</p>;
  if (me.error instanceof ApiError && me.error.status === 401) { forgetMe(); return <Login />; }
  // Bağlantı yokken açıldıysa en son giren kullanıcının bilgisiyle açılır: satış noktası bağlantısız çalışır, diğer ekranlar bağlantı gelince dolar
  if (!me.data && me.error instanceof ApiError && me.error.status === 0) { const last = lastMe(); if (last) return <Shell user={last} />; }
  // Bağlantı anlık koparsa eldeki veriyle devam edilir
  if (!me.data) return <div className="hint"><p>{me.error?.message}</p><button className="btn" onClick={() => me.refetch()}>Tekrar dene</button></div>;
  // Firma iki adımlı girişi zorunlu tutuyor ve bu kullanıcı kurmadı: kurana kadar başka ekran açılmaz
  if (me.data.twoFactor === 'MUST') return <MustSetup />;
  return <Shell user={me.data} />;
}

function MustSetup() {
  const client = useQueryClient();
  const out = async () => { await api('/auth/logout', 'POST', {}); await client.resetQueries(); };
  return <main className="tf-must"><p className="brand">derlip</p><TwoFactorBody forced /><p><button className="btn quiet" onClick={out}>Çıkış yap</button></p></main>;
}

function Shell({ user }: { user: Me }) {
  const { pathname } = useLocation();
  const modules = modulesFor(user);
  const admin = user.role === 'ADMIN';
  const inbox = useGet<Inbox>('/notifications', true, 60_000);
  const unseen = inbox.data?.unseen ?? 0;
  const has = (m: string) => user.modules.includes(m);
  const [drawer, setDrawer] = useState(false);
  const [panel, setPanel] = useState<'bildirim' | 'hesap' | 'ara' | 'sor' | null>(null);
  const assistant = useAssistant();
  const canAsk = !!assistant?.enabled && assistant.ready;
  useEffect(() => {
    if (!panel) return;
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape' && !document.querySelector('.dd-menu')) setPanel(null); };
    document.addEventListener('keydown', esc);
    return () => document.removeEventListener('keydown', esc);
  }, [panel]);
  // Tahsilatın sayfası Müşteriler uygulamasına aittir (müşterinin hesap hareketlerinden açılır)
  const current = modules.find((m) => m.links.some(([p]) => pathname === p || pathname.startsWith(p + '/')) || (m.key === 'proje' && pathname.startsWith('/isler/')) || (m.key === 'musteri' && pathname.startsWith('/tahsilatlar/')));
  // Süslü parantez şart: yeni tarayıcılarda scrollTo bir Promise döner, React onu temizlik fonksiyonu sanır
  useEffect(() => {
    window.scrollTo(0, 0);
  }, [pathname]);
  return (
    <div className="shell" data-readonly={user.trial?.expired || (current?.area && user.access[current.area] === 'READ') ? '' : undefined} style={{ '--accent': current?.color ?? '#0f6a88' } as CSSProperties}>
      <header className="bar">
        <AppMenu modules={modules} />
        {current ? <Link to={current.path} className="bar-module"><ModuleIcon m={current} size={30} />{current.name}</Link> : <Link to="/" className="brand">derlip</Link>}
        <nav aria-label="Uygulama menüsü">{current && current.links.length > 1 && current.links.map(([to, label, sub]) => <NavItem key={to} to={to} label={label} sub={sub} />)}</nav>
        <button className="bar-search" aria-expanded={panel === 'ara'} onClick={() => setPanel(panel === 'ara' ? null : 'ara')}><Icon d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" /><span>Ara</span></button>
        {canAsk && <button className="bar-search bar-ask" aria-expanded={panel === 'sor'} onClick={() => setPanel(panel === 'sor' ? null : 'sor')}><Icon d="M12 3l1.8 4.7L18.5 9.5l-4.7 1.8L12 16l-1.8-4.7L5.5 9.5l4.7-1.8zM18.5 15l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z" /><span>Sor</span></button>}
        <BranchLabel onClick={() => setPanel(panel === 'hesap' ? null : 'hesap')} />
        <button className="bell" aria-expanded={panel === 'bildirim'} aria-label={unseen ? `Bildirimler, ${unseen} yeni` : 'Bildirimler'} onClick={() => setPanel(panel === 'bildirim' ? null : 'bildirim')}><Icon d={BELL} />{unseen > 0 && <b>{unseen > 99 ? '99+' : unseen}</b>}</button>
        <button className="avatar" aria-expanded={panel === 'hesap'} aria-label={`Hesabım: ${user.fullName}`} title={user.fullName} onClick={() => setPanel(panel === 'hesap' ? null : 'hesap')}>{user.fullName.split(' ').map((w) => w[0]).slice(0, 2).join('')}</button>
      </header>
      {user.trial && <div className={user.trial.expired ? 'trial-bar over' : 'trial-bar'} role="status">{user.trial.expired
        ? 'Deneme süreniz doldu. Kayıtlarınız duruyor ve görüntülenebilir; kullanmaya devam etmek için bizimle iletişime geçin.'
        : user.trial.daysLeft <= 1 ? 'Denemenizin son günü. Kullanmaya devam etmek için bizimle iletişime geçin.' : `Deneme sürümü: ${user.trial.daysLeft} gün kaldı.`}</div>}
      {panel && (
        <div className="panel-back" onPointerDown={(e) => { if (e.target === e.currentTarget) setPanel(null); }}>
          <aside className={`panel ${panel}`} aria-label={PANELS[panel]} onClick={(e) => { if ((e.target as HTMLElement).closest('a')) setPanel(null); }}>
            <header><h2>{PANELS[panel]}</h2>{panel === 'bildirim' && <SeenButton />}<button className="icon-btn" aria-label="Kapat" onClick={() => setPanel(null)}><Icon d="M6 6l12 12M18 6L6 18" /></button></header>
            <div className="panel-body">{panel === 'hesap' ? <AccountRows me={user} /> : panel === 'ara' ? <SearchBody me={user} /> : panel === 'sor' ? <AskBody onDone={() => setPanel(null)} /> : <NotificationList />}</div>
          </aside>
        </div>
      )}
      {/* Telefonda üst çubuk; menü soldan açılır, modülün sayfaları ve alt sayfaları içindedir */}
      <header className="mbar">
        <button className="icon-btn" aria-label="Menü" aria-expanded={drawer} onClick={() => setDrawer(true)}><Icon d="M4 6h16M4 12h16M4 18h16" /></button>
        {current ? <Link to={current.path} className="bar-module"><ModuleIcon m={current} size={26} />{current.name}</Link> : <Link to="/" className="brand">derlip</Link>}
        <span className="mbar-right">
          <BranchLabel onClick={() => setPanel('hesap')} />
          {canAsk && <button className="icon-btn" aria-label="Soruyla sor" aria-expanded={panel === 'sor'} onClick={() => setPanel('sor')}><Icon d="M12 3l1.8 4.7L18.5 9.5l-4.7 1.8L12 16l-1.8-4.7L5.5 9.5l4.7-1.8zM18.5 15l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z" /></button>}
          <button className="icon-btn" aria-label="Ara" aria-expanded={panel === 'ara'} onClick={() => setPanel('ara')}><Icon d="M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14zM20 20l-4-4" /></button>
          <button className="icon-btn mbell" aria-label={unseen ? `Bildirimler, ${unseen} yeni` : 'Bildirimler'} aria-expanded={panel === 'bildirim'} onClick={() => setPanel('bildirim')}><Icon d={BELL} />{unseen > 0 && <b>{unseen > 99 ? '99+' : unseen}</b>}</button>
          <button className="avatar" aria-label={`Hesabım: ${user.fullName}`} aria-expanded={panel === 'hesap'} onClick={() => setPanel('hesap')}>{user.fullName.split(' ').map((w) => w[0]).slice(0, 2).join('')}</button>
        </span>
      </header>
      {drawer && (
        <div className="drawer-back" onPointerDown={(e) => { if (e.target === e.currentTarget) setDrawer(false); }}>
          <nav className="drawer" aria-label="Menü" onClick={(e) => { if ((e.target as HTMLElement).closest('a')) setDrawer(false); }}>
            <header><Link to="/" className="brand">derlip</Link><button className="icon-btn" aria-label="Kapat" onClick={() => setDrawer(false)}><Icon d="M6 6l12 12M18 6L6 18" /></button></header>
            <div className="drawer-body">
              {current && current.links.length > 0 && (
                <section className="drawer-module" style={{ '--accent': current.color } as CSSProperties}>
                  <h3><ModuleIcon m={current} size={30} />{current.name}</h3>
                  {current.links.map(([to, label, sub]) => sub && sub.length > 1
                    ? <div key={to} className="drawer-group"><span>{label}</span>{sub.map(([p, l]) => <NavLink key={p} to={p} end className="drawer-link sub">{l}</NavLink>)}</div>
                    : <NavLink key={to} to={to} className="drawer-link">{label}</NavLink>)}
                </section>
              )}
              <NavLink to="/" end className="drawer-link home"><Icon d="M4 11l8-7 8 7v9h-5v-6H9v6H4z" />Ana ekran</NavLink>
              <section className="drawer-apps"><h3>{current && current.links.length > 0 ? 'Diğer uygulamalar' : 'Uygulamalar'}</h3><AppGrid modules={modules} /></section>
            </div>
          </nav>
        </div>
      )}
      <Routes>
        <Route path="/" element={<Home me={user} />} />
        <Route path="/ara" element={<SearchPage me={user} />} />
        <Route path="/baglan" element={<ConnectPage me={user} />} />
        <Route path="/bildirimler" element={<Notifications />} />
        {has('personel') && <><Route path="/mesaim" element={<MyTime me={user} />} /><Route path="/calisma-plani" element={<WorkPlan />} /></>}
        {has('personel') && may(user, 'ik.hepsi') && may(user, 'ik.bordro') && <Route path="/bordro" element={<Payroll />} />}
        {has('isealim') && <><Route path="/ise-alim" element={<Candidates />} /><Route path="/ise-alim/yeni" element={<NewCandidate />} /><Route path="/ise-alim/aday/:id" element={<CandidatePage />} /><Route path="/ise-alim/pozisyonlar" element={<Openings />} /><Route path="/ise-alim/pozisyon/yeni" element={<NewOpening />} /><Route path="/ise-alim/pozisyon/:id" element={<OpeningPage />} /></>}
        {has('performans') && <><Route path="/performans" element={<Reviews />} />{may(user, 'performans.hepsi') && <Route path="/performans/donem/yeni" element={<NewCycle />} />}<Route path="/performans/donem/:id" element={<CyclePage />} /><Route path="/performans/degerlendirme/:id" element={<ReviewPage />} /></>}
        {has('stok') && <><Route path="/depo" element={<WarehouseBoard />} /><Route path="/depo/kabul/:id" element={<Receive />} /><Route path="/depo/toplama" element={<Picking />} /><Route path="/depo/hareketsiz" element={<IdleStock />} /></>}
        <Route path="/hesap" element={<Account me={user} />} />
        {has('servis') && (
          <>
            <Route path="/servis" element={<Tickets me={user} />} />
            <Route path="/servis/yeni" element={<NewTicket me={user} />} />
            <Route path="/servis/takvim" element={<ServicePlan />} />
            <Route path="/servis/:id" element={<TicketPage me={user} />} />
            <Route path="/servis/:id/fis" element={<Receipt />} />
            <Route path="/servis/:id/imza" element={<Signature />} />
            <Route path="/atolye" element={<Workshop />} />
          </>
        )}
        {can(user, 'bilgi') && (
          <>
            <Route path="/bilgi" element={<Knowledge />} />
            <Route path="/bilgi/yeni" element={<ArticleForm />} />
            <Route path="/bilgi/:id" element={<ArticlePage me={user} />} />
            <Route path="/bilgi/:id/duzenle" element={<ArticleForm />} />
          </>
        )}
        {(
          <>
            {can(user, 'musteri') && <><Route path="/musteriler" element={<Customers />} /><Route path="/musteriler/yeni" element={<NewCustomer />} /><Route path="/musteriler/grup/:id" element={<FirmGroupPage me={user} />} /><Route path="/musteriler/:id" element={<CustomerPage me={user} />} /><Route path="/tahsilatlar/:id" element={<PaymentPage />} /></>}
            {can(user, 'ik') && may(user, 'ik.hepsi') && <><Route path="/calisanlar" element={<Staff me={user} />} /><Route path="/organizasyon" element={<Organization />} /><Route path="/calisanlar/yeni" element={<NewStaff />} /><Route path="/calisanlar/:id" element={<StaffPage me={user} />} /></>}
            {admin && <Route path="/ayarlar/:section?" element={<SettingsPage me={user} />} />}
            {user.office && <Route path="/raporlar" element={<Reports />} />}
            {admin && <Route path="/uygulamalar" element={<Apps me={user} />} />}
            {admin && user.platform && <><Route path="/firmalar" element={<Firms />} /><Route path="/firmalar/:slug" element={<FirmPage />} /></>}
            {admin && <><Route path="/firmalar/destek" element={<SupportInbox />} /><Route path="/firmalar/destek/:id" element={<SupportTicket />} /></>}
            <Route path="/yardim" element={<DerlipHelp />} />
            <Route path="/yardim/:id" element={<DerlipHelpTicket />} />
          </>
        )}
        {has('servis') && may(user, 'servis.hepsi') && (
          <>
            <Route path="/cihazlar" element={<Devices />} />
            <Route path="/cihazlar/yeni" element={<NewDevice />} />
            <Route path="/cihazlar/:id" element={<DevicePage me={user} />} />
          </>
        )}
        {has('servis') && has('satis') && may(user, 'servis.ucret') && (
          <>
            <Route path="/sozlesmeler" element={<Contracts />} />
            <Route path="/sozlesmeler/yeni" element={<NewContract />} />
            <Route path="/sozlesmeler/:id" element={<ContractPage />} />
          </>
        )}
        {(has('stok') || has('satis') || has('satinalma')) && (
          <>
            <Route path="/stok" element={<Products />} />
            <Route path="/stok/yeni" element={<NewProduct />} />
            <Route path="/stok/:id" element={<ProductPage />} />
            {has('stok') && may(user, 'stok.hareket') && <Route path="/stok/sayim" element={<StockCount />} />}
            {has('stok') && user.features?.includes('seri') && <Route path="/stok/seri" element={<UnitFind />} />}
            {has('stok') && user.features?.includes('depo') && <><Route path="/depolar" element={<Depots />} /><Route path="/depolar/:id" element={<DepotPage />} /></>}
          </>
        )}
        {has('satis') && (
          <>
            <Route path="/satislar" element={<Sales />} />
            <Route path="/satislar/yeni" element={<NewSaleOrder />} />
            <Route path="/satislar/teklif" element={<NewSaleOrder quote />} />
            <Route path="/satislar/kanal" element={<ChannelOrders />} />
            <Route path="/satislar/kanal/:id" element={<ChannelOrderPage />} />
            <Route path="/satislar/e-irsaliye/:id" element={<EDespatchPage />} />
            <Route path="/satislar/:id" element={<SalePage />} />
            <Route path="/satislar/:id/irsaliye" element={<DeliveryPage />} />
            <Route path="/fiyat-listeleri" element={<PriceLists />} />
            <Route path="/fiyat-listeleri/:id" element={<PriceListPage />} />
            <Route path="/faturalar" element={<Invoices />} />
            <Route path="/faturalar/:id" element={<InvoicePage />} />
            <Route path="/faturalar/:id/iade" element={<InvoiceReturnPage />} />
            <Route path="/musteriler/:id/mahsup" element={<OffsetPage />} />
          </>
        )}
        {has('uretim') && <><Route path="/uretim/atolye" element={<ShopFloor />} /><Route path="/uretim/eksik" element={<ProductionShortage me={user} />} /><Route path="/uretim/istasyonlar" element={<WorkCenters />} /><Route path="/uretim" element={<ProductionOrders />} /><Route path="/uretim/yeni" element={<NewProduction />} /><Route path="/uretim/:id" element={<ProductionPage />} /><Route path="/receteler" element={<Boms />} /><Route path="/receteler/yeni" element={<BomForm />} /><Route path="/receteler/:id" element={<BomForm />} /></>}
        {has('portal') && <Route path="/musteri-portali" element={<PortalLinks />} />}
        {has('firsat') && <><Route path="/firsatlar" element={<Leads />} /><Route path="/firsatlar/yeni" element={<NewLead />} /><Route path="/firsatlar/:id" element={<LeadPage />} /></>}
        {has('destek') && <><Route path="/destek" element={<HelpRequests />} /><Route path="/destek/yeni" element={<NewHelp />} /><Route path="/destek/:id" element={<HelpPage />} /></>}
        {has('abonelik') && <><Route path="/abonelikler" element={<Subscriptions />} /><Route path="/abonelikler/yeni" element={<SubscriptionForm />} /><Route path="/abonelikler/:id" element={<SubscriptionPage />} /><Route path="/abonelikler/:id/duzenle" element={<SubscriptionForm />} /></>}
        {has('kiralama') && <><Route path="/kiralamalar" element={<Rentals />} /><Route path="/kiralamalar/yeni" element={<NewRental />} /><Route path="/kiralamalar/:id" element={<RentalPage />} /></>}
        {has('pos') && <><Route path="/satis-noktasi" element={<Pos />} />{may(user, 'pos.gunsonu') && <Route path="/satis-noktasi/gun-sonu" element={<PosDay />} />}</>}
        {has('talep') && (
          <>
            <Route path="/talepler" element={<Requests me={user} />} />
            <Route path="/talepler/yeni" element={<NewRequest />} />
            <Route path="/talepler/:id" element={<RequestPage me={user} />} />
          </>
        )}
        {has('satinalma') && (
          <>
            <Route path="/siparisler" element={<Orders />} />
            <Route path="/siparisler/yeni" element={<OrderForm />} />
            <Route path="/siparisler/oneri" element={<OrderSuggestions />} />
            <Route path="/siparisler/:id" element={<OrderPage />} />
            <Route path="/siparisler/:id/duzenle" element={<OrderForm />} />
            <Route path="/alislar" element={<Purchases />} />
            <Route path="/alislar/yeni" element={<NewPurchase />} />
            <Route path="/alislar/gelen" element={<Incoming />} />
            <Route path="/alislar/gelen/:id" element={<IncomingPage />} />
            <Route path="/alislar/:id" element={<PurchasePage />} />
            <Route path="/alislar/:id/iade" element={<PurchaseReturnPage />} />
            <Route path="/tedarikciler" element={<Suppliers />} />
            <Route path="/tedarikciler/yeni" element={<NewSupplier />} />
            <Route path="/tedarikciler/:id" element={<SupplierPage />} />
            <Route path="/butceler" element={<Budgets />} />
            <Route path="/butceler/yeni" element={<NewBudget />} />
            <Route path="/butceler/:id" element={<BudgetPage me={user} />} />
            <Route path="/demirbaslar" element={<Assets />} />
            <Route path="/demirbaslar/yeni" element={<NewAsset />} />
            <Route path="/demirbaslar/:id" element={<AssetPage />} />
          </>
        )}
        {has('finans') && (
          <>
            <Route path="/finans" element={<Finance />} />
            {may(user, 'finans.hareket') && <Route path="/finans/banka" element={<BankLines />} />}
            {may(user, 'finans.rapor') && <Route path="/kazanc" element={<Earnings />} />}
            {may(user, 'finans.muhasebe') && <Route path="/muhasebe" element={<Accounting />} />}
            <Route path="/cekler" element={<Cheques />} />
            <Route path="/cekler/:id" element={<ChequePage />} />
          </>
        )}
        {has('proje') && may(user, 'proje.hepsi') && (
          <>
            <Route path="/sablonlar" element={<Templates />} />
            <Route path="/sablonlar/:id" element={<TemplatePage />} />
            <Route path="/planlar" element={<Plans />} />
            <Route path="/planlar/:id" element={<PlanPage />} />
            <Route path="/planlar/detay/:id" element={<DetailPage />} />
          </>
        )}
        {has('proje') && (
          <>
            <Route path="/projeler" element={<Projects me={user} />} />
            {may(user, 'proje.hepsi') && <Route path="/projeler/yeni" element={<NewProject />} />}
            {may(user, 'proje.hepsi') && <Route path="/projeler/jira" element={<JiraImport />} />}
            {may(user, 'proje.hepsi') && <><Route path="/jira" element={<JiraHome />} /><Route path="/jira/ayarlar" element={<JiraSettings me={user} />} /><Route path="/jira/p/:key" element={<JiraBoard />} /></>}
            <Route path="/projeler/:id" element={<ProjectPage me={user} />} />
            <Route path="/islerim" element={<MyTasks />} />
            <Route path="/isler/yeni" element={<NewTask me={user} />} />
            <Route path="/isler/:id" element={<TaskPage me={user} />} />
          </>
        )}
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </div>
  );
}

/** Üst menü maddesi; alt menüsü varsa üstüne gelince açılır, bir maddeye tıklanınca kapanır. */
function NavItem({ to, label, sub }: { to: string; label: string; sub?: [string, string][] }) {
  const [shut, setShut] = useState(false);
  if (!sub || sub.length < 2) return <NavLink to={to}>{label}</NavLink>;
  return (
    <div className={shut ? 'nav-item shut' : 'nav-item'} onMouseLeave={() => setShut(false)}>
      <NavLink to={to} aria-haspopup="menu">{label}<svg viewBox="0 0 20 20" width="14" height="14" aria-hidden="true"><path d="M5 7.500l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg></NavLink>
      <div className="nav-sub" role="menu" onClick={() => setShut(true)}>{sub.map(([p, l]) => <NavLink key={p} to={p} end role="menuitem">{l}</NavLink>)}</div>
    </div>
  );
}

/** Sol üstteki kutucuk: üstüne gelince açık uygulamalar görünür, tıklanınca ana ekrana gider. */
function AppMenu({ modules }: { modules: Module[] }) {
  const [open, setOpen] = useState(false);
  return (
    <div className="app-menu" onMouseEnter={() => setOpen(true)} onMouseLeave={() => setOpen(false)}>
      <Link to="/" className="bar-home" aria-label="Ana ekran" title="Ana ekran" onClick={() => setOpen(false)}>
        <svg viewBox="0 0 20 20" aria-hidden="true">{[2, 8, 14].flatMap((y) => [2, 8, 14].map((x) => <rect key={`${x}-${y}`} x={x} y={y} width="4" height="4" rx="1.200" />))}</svg>
      </Link>
      {open && <div className="app-pop" onClick={() => setOpen(false)}><Link to="/" className="app-pop-home"><Icon d="M4 11l8-7 8 7v9h-5v-6H9v6H4z" />Ana ekran</Link><AppGrid modules={modules} /></div>}
    </div>
  );
}

/** Birden fazla şube varsa üst çubukta hangisine bakıldığı yazar; tıklanınca hesap menüsündeki seçim açılır. */
function BranchLabel({ onClick }: { onClick: () => void }) {
  const org = useGet<Org>('/org').data;
  const all = usePickedBranches();
  if (!org || org.allowed.length < 2) return null;
  const picked = all.filter((id) => org.allowed.includes(id));
  const name = (id: number) => org.companies.flatMap((c) => c.branches).find((b) => b.id === id)?.name;
  return <button className="bar-branch" onClick={onClick} title="Şube seçimi">{!picked.length ? 'Bütün şubeler' : picked.length === 1 ? name(picked[0]) : `${picked.length} şube`}</button>;
}

const PANELS = { hesap: 'Hesabım', bildirim: 'Bildirimler', ara: 'Ara', sor: 'Soruyla sor' };
/** Açık uygulamalar; bilgisayarda sol üst kutucuğun altında, telefonda alt menüdeki panelde. */
const AppGrid = ({ modules }: { modules: Module[] }) => {
  const { pathname } = useLocation();
  return <div className="app-pop-grid">{modules.map((m) => <Link key={m.key} to={m.path} aria-current={m.links.some(([p]) => pathname === p || pathname.startsWith(p + '/')) ? 'page' : undefined}><ModuleIcon m={m} size={34} /><span>{m.name}</span></Link>)}</div>;
};

const BELL = 'M6 10a6 6 0 0 1 12 0c0 6 2 7 2 7H4s2-1 2-7M10 20a2 2 0 0 0 4 0';
const Icon = ({ d }: { d: string }) => (
  <svg viewBox="0 0 24 24" aria-hidden="true"><path d={d} fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" /></svg>
);

function Login() {
  const client = useQueryClient();
  // Çok firmalı kurulumun ana adresinde yeni firma kaydı da yapılabilir
  const asked = useGet<SignupInfo>('/signup/info', !boot?.signup);
  const signup = boot?.signup ?? asked.data;
  const [forgot, setForgot] = useState(false);
  // Ortak bulutun ana adresinde ziyaretçi önce tanıtım sayfasını görür; giriş ve kayıt kendi adresindedir (/giris, /kayit), geri tuşu çalışır
  const { pathname } = useLocation();
  const go = useNavigate();
  const register = pathname === '/kayit';
  const setRegister = (on: boolean) => go(on ? '/kayit' : '/giris');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  // Şifre doğru, hesapta iki adımlı giriş açık: aynı formda kod da sorulur
  const [needCode, setNeedCode] = useState(false);
  const submit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    setBusy(true);
    try {
      const me = await api<Me>('/auth/login', 'POST', { username: f.get('username'), password: f.get('password'), code: f.get('code') || undefined });
      // Önceki kullanıcının verisi kalmasın; /auth/me silinmez, yoksa App güncellemeyi duymaz
      client.removeQueries({ predicate: (q) => q.queryKey[0] !== '/auth/me' });
      client.setQueryData(['/auth/me'], me);
    } catch (err) {
      if (err instanceof ApiError && err.status === 428) { setNeedCode(true); setError(''); } else setError((err as Error).message);
      setBusy(false);
    }
  };
  // Kayıt bilgisi gelmeden giriş ekranı çizilmez: tanıtım açılacaksa önce giriş ekranı görünüp kayboluyordu
  if (!signup && asked.isPending) return null;
  if (register && signup?.open) return <Signup info={signup} onBack={() => setRegister(false)} />;
  if (forgot) return <Forgot onBack={() => setForgot(false)} />;
  if (signup?.open && pathname === '/') return <Landing info={signup} onSignup={() => setRegister(true)} onLogin={() => go('/giris')} />;
  return (
    <main className="login">
      <form onSubmit={submit}>
        {signup?.open ? <Link to="/" className="brand">derlip</Link> : <p className="brand">derlip</p>}
        <p className="muted">Hesabınızla giriş yapın</p>
        <div className="field"><label htmlFor="u">Kullanıcı adı</label><input id="u" name="username" autoComplete="username" autoCapitalize="none" required /></div>
        <div className="field"><label htmlFor="p">Şifre</label><input id="p" name="password" type="password" autoComplete="current-password" required /></div>
        {needCode && <div className="field"><label htmlFor="c">Doğrulama kodu</label><input id="c" name="code" inputMode="numeric" autoComplete="one-time-code" maxLength={12} required autoFocus />
          <small className="muted">Telefonunuzdaki doğrulama uygulamasının gösterdiği altı haneli kod. Telefonunuz yanınızda değilse yedek kodlarınızdan birini yazın.</small></div>}
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy}>{busy ? 'Giriş yapılıyor…' : needCode ? 'Doğrula ve gir' : 'Giriş yap'}</button>
        <button type="button" className="btn quiet" onClick={() => setForgot(true)}>Şifremi unuttum</button>
        {signup?.open && <button type="button" className="btn" onClick={() => setRegister(true)}>{signup.trialDays} gün ücretsiz deneyin</button>}
      </form>
    </main>
  );
}
