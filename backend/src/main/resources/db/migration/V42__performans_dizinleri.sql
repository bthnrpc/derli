-- Tanım listesi her ekranda okunur ve her tanımın kullanılıp kullanılmadığına bakar; bu sütunlarda dizin olmayınca
-- kullanılmayan her tanım için bütün tablo taranıyordu (20.000 servis kaydında 70 ms).
create index if not exists ticket_type_id_idx on ticket (type_id);
create index if not exists ticket_stage_id_idx on ticket (stage_id) where stage_id is not null;
create index if not exists ticket_fault_group_id_idx on ticket (fault_group_id) where fault_group_id is not null;
create index if not exists product_type_id_idx on product (type_id);
create index if not exists product_unit_idx on product (unit);
create index if not exists customer_group_id_idx on customer (group_id) where group_id is not null;
create index if not exists customer_source_id_idx on customer (source_id) where source_id is not null;
create index if not exists contract_type_id_idx on contract (type_id);
-- Fatura bekleyen servisler ana ekranda ve servis listesinde her açılışta sayılır
create index if not exists ticket_to_invoice_idx on ticket (id) where status = 'COMPLETED' and invoice_id is null and not closed_unbilled;
-- Açık borç dağılımı kesilmiş faturaları müşteriye göre okur
create index if not exists invoice_customer_issued_idx on invoice (customer_id) where status = 'ISSUED';
