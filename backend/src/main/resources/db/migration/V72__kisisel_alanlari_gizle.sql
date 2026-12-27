-- Dışarıdan bağlanan program ve yapay zekâ aracı için veri azaltma: işaretliyken telefon, e-posta, adres, kimlik ve vergi numarası, banka hesabı ve notlar verilmez.
-- Yeni anahtar ve bağlantıda varsayılan gizlidir; var olan anahtarlar eskisi gibi tam görür (çalışan bağlantı bozulmasın).
alter table api_key add column hide_personal boolean not null default false;
alter table oauth_code add column hide_personal boolean not null default true;
alter table oauth_grant add column hide_personal boolean not null default true;
