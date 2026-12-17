-- "En fazla kaç kişi" sınırı yerine azalan katkı katsayısı geldi; kayıtlı planlar başlangıç değerine çevrilir.
update plan set data = regexp_replace(regexp_replace(data::text, '"maxPeople": null', '"decay": null', 'g'),
                                      '"maxPeople": [0-9]+', '"decay": 0.7', 'g')::jsonb;
