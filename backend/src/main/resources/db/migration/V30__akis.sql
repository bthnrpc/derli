-- Akış: geçmişteki kayıtlardan yalnızca durum değişiklikleri. Kayıt sayfasında ayrı sekmede gösterilir.
alter table activity add column flow boolean not null default false;
alter table ticket_event add column flow boolean not null default false;
alter table task_event add column flow boolean not null default false;
update ticket_event set flow = true where message in ('Kayıt açıldı', 'Cihaz dış servisten döndü', 'İşleme alındı', 'Parça bekleniyor', 'Tamamlandı', 'İptal edildi', 'Açıldı')
  or message like 'Cihaz müşteriden teslim alındı%' or message like 'Teslim geri alındı%' or message like 'Dış servise gönderildi%' or message like 'Teslim edildi%';
update task_event set flow = true where message = 'İş açıldı' or message like 'Durum: %';
update activity set flow = true where message like 'Teklif oluşturuldu%' or message like 'Satış kaydedildi%' or message like 'Faturasız tamamlandı%' or message like 'Yeniden açıldı%' or message like 'Teklif onaylandı%'
  or message like 'Fatura taslağı oluşturuldu%' or message like 'İptal edildi%' or message like 'Taslak oluşturuldu%' or message like 'Fatura kesildi%' or message like 'Alış kaydedildi%'
  or (entity = 'CHEQUE');
