-- İzin talebi ortak talep ve onay yapısına bağlanır: çalışan izin isteyince türü "İzin talebi" olan bir talep açılır ve onay zincirinden geçer;
-- onaylanınca izin kesinleşir. İzin kaydının kendisi (tarihler, tür, puantaj ve plan etkisi) leave_request tablosunda kalır.
alter table definition drop constraint definition_behavior_check;
alter table definition add constraint definition_behavior_check check (behavior in ('REPAIR','MAINTENANCE','OTHER','ANNUAL','PAID','UNPAID','COMP','REFERRAL','STAFF','PURCHASE','LEAVE'));
alter table request add column leave_id bigint references leave_request(id) on delete set null;
create index on request (leave_id) where leave_id is not null;
insert into definition (kind, name, behavior, sort, active) values ('REQUEST_TYPE', 'İzin talebi', 'LEAVE', 3, true);
insert into approval_rule (type_id, step_no, who) select id, 1, 'MANAGER' from definition where kind = 'REQUEST_TYPE' and behavior = 'LEAVE';
