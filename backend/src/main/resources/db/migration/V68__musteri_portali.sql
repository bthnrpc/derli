-- Müşteri portalı: müşteriye verilen gizli bağlantı. Müşteri giriş yapmadan kendi faturalarını, tekliflerini, servis kayıtlarını ve hesabını görür.
create table customer_portal (
  customer_id bigint primary key references customer on delete cascade,
  token varchar(64) not null unique,
  active boolean not null default true,
  created_at timestamptz not null default now(),
  created_by varchar(120),
  last_seen timestamptz
);
-- Müşterinin portaldan teklife verdiği cevap. Teklifi satışa çevirmek yine ofisin işidir (stoktan düşülsün mü kararı onundur).
alter table sale_order add column portal_answer varchar(10) check (portal_answer in ('ACCEPTED','REJECTED'));
alter table sale_order add column portal_answer_at timestamptz;
alter table sale_order add column portal_note varchar(500);
-- Yeni uygulama var olan firmada kapalı gelir
insert into module_choice (key, open) values ('portal', false) on conflict (key) do nothing;
