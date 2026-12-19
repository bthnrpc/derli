-- Şube başına stok. product.stock_qty şirketin toplamıdır, ortalama maliyet ortaktır; branch_stock toplamın şubelere dağılımıdır.
create table branch_stock (
  product_id bigint not null references product,
  branch_id bigint not null references branch,
  qty numeric(15,3) not null default 0,
  primary key (product_id, branch_id)
);
insert into branch_stock (product_id, branch_id, qty) select id, (select min(id) from branch), stock_qty from product where stock_qty <> 0;
alter table stock_move add column branch_id bigint references branch;
update stock_move set branch_id = (select min(id) from branch);
alter table stock_move alter column branch_id set not null;
create trigger stock_move_branch before insert on stock_move for each row execute function fill_branch();
alter table stock_move drop constraint stock_move_type_check;
alter table stock_move add constraint stock_move_type_check check (type in ('PURCHASE','SALE','SERVICE','RETURN','COUNT','TRANSFER'));
