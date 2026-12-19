-- Jira bağlantısının standart yolu OAuth 2.0 (3LO): kullanıcı Atlassian'da onay verir, burada yalnızca erişim ve yenileme anahtarı şifreli durur.
-- API anahtarıyla bağlantı (TOKEN) eski kurulumlar ve OAuth uygulaması açamayanlar için kalır.
alter table jira_settings add column mode varchar(10) not null default 'TOKEN' check (mode in ('TOKEN','OAUTH'));
alter table jira_settings add column cloud_id varchar(80);
alter table jira_settings add column access_enc bytea;
alter table jira_settings add column refresh_enc bytea;
alter table jira_settings add column access_expires timestamptz;
alter table jira_settings alter column email drop not null;
alter table jira_settings alter column token_enc drop not null;
