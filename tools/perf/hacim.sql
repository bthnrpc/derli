-- Performans ölçümü için gerçekçi hacim: 3.000 müşteri, 6.000 cihaz, 30.000 fatura, 20.000 servis kaydı, yaklaşık 49.000 cari hareket.
-- Yalnızca boş bir deneme veritabanına yüklenir (bkz. olc.sh). Veri uydurmadır.
\set ON_ERROR_STOP on
begin;
insert into customer (title, phone, city, payment_days, active) select 'Müşteri ' || g || ' Ticaret Ltd.', '0212 ' || (1000000 + g), (array['İstanbul','Ankara','İzmir','Bursa','Antalya'])[1 + g % 5], 30, true from generate_series(1, 3000) g;
insert into product (sku, name, type_id, unit, sale_price, vat_rate, stock_qty, avg_cost, max_stock, active)
  select 'URN-' || g, 'Ürün ' || g, (select min(id) from definition where kind = 'PRODUCT_TYPE'), 'Adet', 100 + g, 20, 50, 60, 0, true from generate_series(1, 1000) g;
insert into device (customer_id, brand, model, serial_no, color, active) select (select min(id) from customer) + (g % 3000), 'Canon', 'iR ' || (2000 + g % 50), 'SN-' || g, g % 3 = 0, true from generate_series(1, 6000) g;
insert into invoice (no, customer_id, status, source, issue_date, due_date, net, vat, withheld, payable, created_at)
  select 'FTR-P-' || g, (select min(id) from customer) + (g % 3000), 'ISSUED', 'SALE', current_date - (g % 900), current_date - (g % 900) + 30, 1000 + g % 500, (1000 + g % 500) * 0.2, 0, (1000 + g % 500) * 1.2, now() from generate_series(1, 30000) g;
insert into invoice_line (invoice_id, description, qty, unit, unit_price, vat_rate, net) select i.id, 'Kalem ' || n, 1, 'Adet', i.net / 2, 20, i.net / 2 from invoice i cross join generate_series(1, 2) n;
insert into ledger_entry (customer_id, entry_date, type, debit, credit, reference, created_by) select customer_id, issue_date, 'INVOICE', payable, 0, no, 'admin' from invoice;
insert into ledger_entry (customer_id, entry_date, type, debit, credit, method, created_by, link_kind, link_id)
  select i.customer_id, i.issue_date + 10, 'PAYMENT', 0, i.payable, 'Havale/EFT', 'admin', case when i.id % 2 = 0 then 'INVOICE' end, case when i.id % 2 = 0 then i.id end from invoice i where i.id % 10 < 6;
insert into ticket (no, customer_id, device_id, type, type_id, priority, status, state_id, complaint, coverage, labor_covered, parts_covered, labor_rate, opened_at, completed_at, technician_id)
  select 'SRV-P-' || g, d.customer_id, d.id, 'REPAIR', (select min(id) from definition where kind = 'TICKET_TYPE' and behavior = 'REPAIR'), 'NORMAL',
         case when g % 20 = 0 then 'OPEN' when g % 20 = 1 then 'IN_PROGRESS' else 'COMPLETED' end,
         (select min(id) from ticket_state where category = case when g % 20 = 0 then 'OPEN' when g % 20 = 1 then 'IN_PROGRESS' else 'COMPLETED' end),
         'Kağıt sıkıştırıyor ' || g, 'NONE', false, false, 750, now() - (g % 900) * interval '1 day', case when g % 20 > 1 then now() - (g % 900) * interval '1 day' end, (select min(id) from app_user)
  from generate_series(1, 20000) g join device d on d.id = (select min(id) from device) + (g % 6000);
insert into ticket_event (ticket_id, at, by_user, message, flow) select t.id, t.opened_at, 'Yönetici', 'Kayıt açıldı', true from ticket t;
insert into sale_order (no, customer_id, status, order_date, net, vat, total, created_by) select 'STS-P-' || g, (select min(id) from customer) + (g % 3000), case when g % 4 = 0 then 'DONE' else 'CONFIRMED' end, current_date - (g % 600), 500, 100, 600, 'Yönetici' from generate_series(1, 3000) g;
insert into ledger_entry (customer_id, entry_date, type, debit, credit, reference, note, created_by, link_kind, link_id) select customer_id, order_date, 'SALE', net, 0, no, 'Faturasız satış', 'admin', 'SALE', id from sale_order where status = 'DONE';
commit;
analyze;
select 'musteri', count(*) from customer union all select 'cihaz', count(*) from device union all select 'fatura', count(*) from invoice union all select 'cari hareket', count(*) from ledger_entry union all select 'servis', count(*) from ticket union all select 'satis', count(*) from sale_order;
