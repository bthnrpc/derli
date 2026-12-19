-- Jira'dan aktarılan kayıtların Jira'daki anahtarı; aynı proje yeniden aktarılınca kayıt çoğalmaz, güncellenir.
alter table project add column jira_key varchar(40) unique;
alter table task add column jira_key varchar(40) unique;
alter table comment add column jira_id varchar(40) unique;
