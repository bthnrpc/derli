-- Saha planlama: servis kaydının hangi gün (istenirse saat) yapılacağı. Teknisyen kaydın kendi alanıdır; plan yalnızca günü ve saati ekler.
alter table ticket add column planned_on date;
alter table ticket add column planned_at time;
create index on ticket (planned_on) where planned_on is not null;
