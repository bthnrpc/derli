-- Talebin kaynağı genelleşir: talebi başka bir modül açtıysa (izin, ileride masraf, avans, fazla mesai) kendi kaydını tür ve numarayla bağlar.
-- Talep yapısı kaynağın ne olduğunu bilmez; satışın kaynağındaki kalıbın aynısıdır. İzne özel sütun kalkar.
alter table request add column source_kind varchar(20);
alter table request add column source_id bigint;
update request set source_kind = 'LEAVE', source_id = leave_id where leave_id is not null;
alter table request drop column leave_id;
create index on request (source_kind, source_id) where source_kind is not null;
