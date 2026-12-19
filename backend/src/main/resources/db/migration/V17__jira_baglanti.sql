-- Jira modülünün kayıtlı bağlantısı ve eşleme seçimleri; tek satır. API anahtarı şifreli durur, anahtarı dosya deposundadır.
create table jira_settings (
  id int primary key check (id = 1),
  site varchar(200) not null,
  email varchar(200) not null,
  token_enc bytea not null,
  root_type varchar(80),
  completion_field varchar(60),
  completion_format varchar(10) not null default 'FRACTION' check (completion_format in ('FRACTION','PERCENT')),
  start_field varchar(60)
);
