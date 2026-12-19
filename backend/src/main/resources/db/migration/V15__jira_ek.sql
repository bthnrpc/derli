-- Jira'dan gelen ekin Jira'daki numarası; yeniden aktarımda aynı dosya ikinci kez inmez.
alter table attachment add column jira_id varchar(60) unique;
-- Aynı Jira işi iki ayrı projeye aktarılabilir (bir kez iş tipine göre, bir kez projenin tamamı olarak)
alter table task drop constraint task_jira_key_key;
create unique index on task (project_id, jira_key);
alter table comment alter column jira_id type varchar(80);
