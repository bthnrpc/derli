# Proje yönetimi modülü: tasarım taslağı

**Durum:** taslak. Kullanıcının planlama Excel'i geldiğinde hesap kuralları ona göre kesinleşecek. `?` ile işaretli maddeler açıktır.

## Çözülecek sorun

- Jira iş takibinde iyi, planlamada zayıf: süre ve ağırlıktan takvim çıkarmıyor.
- MS Project planlamada güçlü ama hantal; plan ile günlük iş ayrı yerlerde yaşıyor.
- Kullanıcı bu boşluğu formüllü ve ağırlıklı bir Excel ile kapatıyor. Excel'de de plan, görevlere elle taşınıyor.

## Hedef akış

1. **Planla:** Excel gibi bir tabloda aşama ve işleri yaz, ağırlık/süre gir. Tarihler ve yüzdeler yazdıkça hesaplanır.
2. **Dök:** tek düğmeyle plan satırları görev olur; sorumlu ve tarih hazır gelir.
3. **Yürüt:** ekip telefondan görevini görür, durumunu ve süresini girer.
4. **Karşılaştır:** ilerleme plana geri akar. Planlanan ile gerçekleşen, sapma ve tahmini bitiş görünür.

Temel ilke (kullanıcı düzeltti, 17 Aralık 2026): **planlama ayrı bir aşamadır ve işten önce gelir.** Plan serbestçe denenir, değiştirilir; onaylanınca görevlere dökülür. Görev hangi plan satırından geldiğini bilir, ilerleme böylece plana geri akar.

## Planlama motoru: kullanıcının anlattığı ihtiyaç

- İş büyüklüğü **adam-gün** ile girilir, süre atanan kişi sayısından çıkar.
- Kişiler projeye **farklı zamanlarda katılıp ayrılabilir**; kalan işin süresi o günden itibaren yeniden hesaplanır.
  Hesap, aşağıdaki normalizasyonla yapılır; düz bölme kullanılmaz.
- İşler birbirini **bloklar**; öndeki iş kayınca arkadakiler de kayar.
- **Normalizasyon (kullanıcı açıkladı):** kişi sayısı artınca süre aynı oranda kısalmaz. 20 adam-günlük işi 2 kişi 10 günde bitirmez; araya bir normalizasyon değeri girer. Belli bir kişi sayısından sonra eklenen kişi süreyi **hiç** değiştirmez (doyma noktası).
  Aday formül, Excel'e göre kesinleşecek: `etkin kişi = 1 + (min(kişi, üst sınır) - 1) x verim`, `süre = adam-gün / etkin kişi`.
  Açık (?): değer tek mi, iş türüne göre mi, yoksa kişi sayısına göre tablo mu?
- **Kişi gücü (kullanıcı açıkladı), ekip normalizasyonundan ayrı bir hesaptır:** herkesin performansı aynı değildir, ör. biri 1,0, diğeri 0,7 adam gücünde. 1 adam-gün = 1,0 gücündeki kişinin bir günü.
  İki hesap birlikte uygulanır: önce kişilerin gücü, sonra ekip kaybı ve doyma. Birleştirme sırası ve formülü Excel'e göre kesinleşecek.
  Açık (?): güç kişi başına tek mi, iş türüne göre değişiyor mu? Doyma kişi sayısına göre mi, toplam güce göre mi?
  Kişi gücünü yalnızca planlayan ve yönetici görür; çalışana gösterilmez (öneri).
- Bir planın birden fazla denemesi (senaryo) yan yana karşılaştırılabilmeli (?).

## İş takibi (Jira'nın karşılığı): Excel'i beklemez

Planlama olmadan da tek başına kullanılabilir.

**İlk sürüm**
- Proje; iş ve alt iş oluşturma; iş türü, öncelik, etiket, son tarih
- Atama, işi açan, takip edenler
- Bağlı işler: bloklar / bloklanır, ilişkili, kopyası. "Bloklar" bağı planlamadaki bağımlılıkla aynı kayıttır
- Yorum ve @kişi ile bahsetme; ek dosya ve telefondan fotoğraf
- Değişiklik geçmişi, uygulama içi bildirim
- Pano (sürükle bırak), liste, arama ve filtre, "Görevlerim"
- İşe süre yazma (`work_log`)

**Sonra**
- Projeye göre durum akışı ve özel alanlar (Jira aktarımından önce şart)
- Kayıtlı filtre, e-posta bildirimi, toplu düzenleme, sprint/backlog
- Mevcut Jira uygulamasındaki raporlar: özet, zaman, iş yükü, detay, aktivite

Yorum, ek, geçmiş ve bildirim **ortak altyapı** olarak yazılır; servis kaydı da aynısını kullanır (servis fotoğrafı, müşteri formu).

## Bakım ve proje ayrımı (öneri, 17 Aralık 2026)

Biten proje bakıma **yeni ve bağlı bir kayıtla** geçer, aynı projenin içinde sürmez.

- **Proje:** başı, sonu, planı ve bütçesi vardır. Teslimde kapanır; plan/gerçekleşen rakamları donar ve sonraki tahminlere veri olur.
- **Bakım:** bitiş tarihi yerine süresi ve koşulu vardır: sözleşme dönemi, aylık adam-gün hakkı, cevap süresi. İşler hata, destek, küçük geliştirme diye gelir.
- "Bakıma devret" düğmesi açık kalan işleri taşır, müşteri, ekip ve geçmiş bağı korunur. Üstte ikisini birleştiren **ürün/iş** kaydı durur.
- Bakımda büyük bir istek çıkarsa oradan yeni proje açılır.

## Jira uygulamasından taşınacak kurallar

Kaynak: `JiraService/jira-oauth-demo`, `JiraReportService`. Orada çalışan davranış:

- **Ağırlıklı tamamlanma:** `toplam(ağırlık × tamamlanma) / toplam(ağırlık)`
- **Bitti önceliği:** iş "bitti" durumundaysa tamamlanma %100 sayılır, girilen yüzde dikkate alınmaz.
- **Ağırlık kaynağı tektir:** iş türünden, işin kendisinden veya alan değerinden. Yöntemler karıştırılmaz. Birden fazla alan eşleşirse ağırlıkların ortalaması alınır, hiçbiri eşleşmezse varsayılan kullanılır.
- **Tahmini bitiş:** `toplam gün = geçen gün / tamamlanma oranı`. Hız sabit kabul edilir, takvim günüyle hesaplanır.
- **Özel durumlar:** başlangıç yok, başlangıç ileride, ilerleme sıfır, proje bitmiş. Sıfır ilerlemede tahmin üretilmez.
- **İşlemde geçen süre:** durum geçmişinden, seçilen durumlarda kalınan süre toplanır.
- **Proje şablonu:** ör. "Avan Proje" seçilince alt işleri hazır gelir, istenmeyen çıkarılır.

Sabit hız varsayımı, proje başında ve ağır işler sona kaldığında yanıltır. Planlanan takvime göre ikinci bir tahmin de göstermek düşünülmeli (?).

## Veri modeli fikri

- `plan`, `plan_item`, `plan_member` (kişi, katılış/ayrılış tarihi, günlük kapasite): görevlerden ayrı tutulur
- `project`: ad, müşteri, başlangıç, hedef bitiş, durum, şablon
- `task`: kaynak plan satırı, proje, üst iş, sıra, ad, tür, sorumlu, ağırlık, planlanan başlangıç/süre/bitiş, gerçekleşen başlangıç/bitiş, tamamlanma, durum
- `task_dependency`: önce bitmesi gereken iş
- `project_baseline`: onaylanan planın kopyası; sapma buna göre ölçülür
- Yorum, ek dosya ve geçmiş servis kayıtlarıyla ortak kullanılabilir (?)
- Çalışma süresi mevcut `work_log` tablosuna `task_id` eklenerek tutulur

## Ekranlar

- **Plan tablosu** (masaüstü): klavyeyle hızlı giriş, Excel'den yapıştırma, yanında zaman çizelgesi
- **Pano:** duruma göre sütunlar
- **Görevlerim** (telefon): bugün yapılacaklar, tek dokunuşla durum ve süre
- **Proje özeti:** plan/gerçekleşen, geciken işler, kişi yükü, tahmini bitiş

## Excel'den öğrenilecekler

1. Ağırlık neye göre veriliyor: süre, metrekare, zorluk, para, disiplin?
2. Süre ağırlıktan mı çıkıyor, yoksa ağırlık süreden mi?
3. Tarihler iş gününe göre mi? Hafta sonu ve resmî tatil düşülüyor mu?
4. İşler birbirini bekliyor mu, paralel yürüyen işler nasıl hesaplanıyor?
5. Tamamlanma yüzdesini kim, nasıl giriyor? Aşamalı mı (ör. taslak %30, onay %100)?
6. Gecikince kalan işler otomatik kayıyor mu?
7. Kişi kapasitesi hesaba katılıyor mu?
8. Hangi hücreler girdi, hangileri formül; en çok bakılan sonuç hangisi?

## Uygulama sırası

Güncel sıra [yol-haritasi.md](yol-haritasi.md) dosyasındadır. Planlama hesabında kural: formüller yazılı kurala çevrilip kullanıcıya onaylatılır, motor saf Java yazılır, Excel'in kendi sonuçları test verisi olur ve aynı girdide aynı sonucu verir.

## Şablon ve özel alan (yapıldı)

- **Şablon**: durum akışı, kullanılacak iş türleri ve hazır işler. İş, kişiye değil göreve bağlıdır ("Saha teknisyeni"); proje açarken her göreve kişi seçilir. Tarihler iş günü olarak tutulur, başlangıçtan itibaren tatiller atlanarak hesaplanır.
- Varsayılan şablon, boş projenin durumlarını belirler. Her proje sonradan kendi durumlarını ve iş türlerini değiştirebilir.
- Biten projeden şablon çıkarılır; görev adı, işi yapanın çalışan kartındaki görevinden gelir.
- **Özel alan**: yazı, sayı, tarih, liste, evet/hayır. İş, proje, servis kaydı, cihaz, müşteri ve çalışana eklenir; iş ve serviste türe göre gösterilebilir.
- Jira'da olup burada henüz olmayanlar: durum geçişine kural koyma (kim, neyi hangi duruma alabilir), özel alana göre liste filtresi, sprint.
