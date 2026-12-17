# Planlama hesabı: kullanıcının yönteminden çıkan kurallar

Kaynak: kullanıcının planlama Excel'i ve ProjectLibre planı (17 Aralık 2026'da incelendi). Dosyalar kullanıcının Downloads klasöründe. **Gerçek bir kurumun projesidir: içerik, ad ve rakamları bu repoya, teste veya demoya konmaz.** Test verisi anonim üretilir.

## 1. Süre formülü (Excel, 15 satırın 15'i birebir doğrulandı)

Aşamalar: Analiz (A), Backend (B), Frontend (F), Test (T). Her aşama için:

- `etkin kişi = kişi > 1 ? kişi x paralellik : kişi`
- `güç = etkin kişi - (1 - kapasite)`
- `aşama süresi = adam-gün / güç x (1 + risk)`

Toplam:

- `F' = F x (1 + (1 - BE-FE katsayısı))`
- `geliştirme = max(B, F')`
- `toplam = A + geliştirme x (1 - analiz-geliştirme geçişi) + T x (1 - geliştirme-test geçişi)`, tam güne yuvarlanır (yarım yukarı; `BigDecimal` kullan, double 202,5'i aşağı yuvarlıyor)
- `bitiş = başlangıç + toplam iş günü` (hafta sonu hariç, resmî tatil dahil değil)

Geçiş katsayısı = sonraki aşamanın ne kadarının öncekiyle aynı anda yürüdüğü.

## 2. Formülde düzeltilmesi gerekenler (kullanıcıya soruldu, onay bekliyor)

- **Doyma yok:** paralellik sabit çarpan; kişi arttıkça süre sonsuza kadar kısalıyor. Kullanıcının tarif ettiği üst sınır eklenmeli.
- **Geçiş sınırsız:** örtüşme önceki aşamanın süresini aşabiliyor, toplam süre tek bir aşamadan kısa çıkabiliyor. Örtüşme öncekinin süresiyle sınırlanmalı.
- **Kapasite tek kişilik:** `(1 - kapasite)` bir kez düşülüyor; ekipte iki zayıf kişi ifade edilemiyor. Kişi gücü kişi kartında tutulmalı.
- Resmî tatil, izin ve aynı ekibin çakışan işleri hesapta yok; başlangıç tarihleri elle.

## 3. Takvim üretimi (ProjectLibre planı, 588 işin 587'si birebir doğrulandı)

Kullanıcı yalnızca paket adı, 4 süre, kişi ve faz sırasını verir. Bağlar kuraldan üretilir:

- Paket içi: A -> B, A -> F, (B ve F) -> T
- Kişi sırası: her iş, aynı kişinin önceki işinden sonra başlar
- Faz sırası: kullanıcının kurduğu faz bağları

Elle girilen bağların tamamı bu üç kuraldan çıkıyor; paketler arası gerçek iş bağı hiç girilmemiş.

## 4. Ürüne etkisi

- **Paket şablonu:** "Analiz/Backend/Frontend/Test" gibi kalıp tanımlanır; her satır bir paket, her sütun bir aşama. Excel'den yapıştırılır.
- **Bağlar varsayılan olarak otomatik,** elle yalnızca istisna eklenir.
- **Senaryo:** kişi ekle/çıkar, gücü değiştir, fazları iç içe geçir; bitiş ve kişi doluluğu yan yana görünür.
- Uyarılar: boşta kalan kişi, darboğaz rol, aynı kişiye çakışan iş, kapasitesinden fazla atama.
- Kişi rolleri ve aşamalar ayarlanabilir olmalı; yazılım projesine gömülmez.
- İçe aktarma: ProjectLibre `.pod` dosyasının içindeki MS Project XML'i okunur (Java nesnesi açılmaz, güvenlik).

## 5. Ürün kararı (kullanıcı, 17 Aralık 2026): parametrik ve yol gösteren plan

Hiçbir katsayı koda gömülmez. Parametreler açıklayıcı soruyla girilir, sistem hesaplar; eksikleri, yanlışları ve daha iyi seçenekleri **modülün kendisi söyler**.

### İki seviye
- **Kaba plan** (Excel'in karşılığı): satır = teslimat; rol başına adam-gün, ekip, katsayılar. Amaç hızlı tarih ve kadro kararı.
- **Detaylı plan** (ProjectLibre'nin karşılığı): satır = iş paketi; aşama süreleri ve kişiler. Amaç takvim ve görev.
- Kaba satır detaya açılır. Detayın toplamı kaba planla sürekli karşılaştırılır, fark gösterilir. Kaba planla yetinmek de mümkündür.

### Parametreler
Değer üç yerden gelir: şirket varsayılanı, proje, satır. Alttaki üsttekini ezer; ekranda nereden geldiği görünür.

| Ekrandaki soru | Katsayı |
|---|---|
| Bu kişi bu işte ne kadar güçlü? | kişi gücü (rol/iş türüne göre değişebilir) |
| Zamanının ne kadarını bu projeye veriyor? | kapasite; güçten ayrı tutulur |
| İki kişi çalışınca kaç kişilik iş çıkar? | paralellik |
| Sonraki her kişi, bir öncekinin yüzde kaçı kadar katkı verir? | azalan katkı (`decay`) |
| Geliştirmenin ne kadarı analiz sürerken yapılabilir? | geçiş |
| Frontend, backend'i beklerken ne kadar kaybeder? | BE-FE |
| Bu aşama genelde ne kadar uzar? | risk |
| Fazlar sırayla mı, iç içe mi? | faz bağı |
| Hangi günler çalışılmaz? | takvim: tatil, izin |

Her sorunun yanında kısa açıklama, varsayılan ve değerin bitiş tarihine canlı etkisi durur.

### Plan denetçisi
Kurala dayalıdır, tahmin yürütmez. Her bulgu neyin, neden, kaç gün etkilediğini söyler; eşikler parametredir.

- **Hata:** toplam süre tek aşamadan kısa, aynı kişiye çakışan iş, kapasiteden fazla atama, süresi/kişisi boş iş, döngüsel bağ
- **Risk:** kaba-detay farkı, tatilsiz takvim, tek kişiye bağlı rol, uzun süre boşta ekip, doymuş işe fazla kişi
- **Öneri:** motor seçenekleri kendisi dener (her role +1 kişi, iş devri, fazları iç içe geçirme), kazandırdığı güne ve adam-gün maliyetine göre sıralar

Sistem planı kendiliğinden değiştirmez. "Dene" düğmesi senaryo kopyası açar, kullanıcı beğenirse uygular.

### Zamana göre değişen ekip ve parametreler (kullanıcı, 17 Aralık 2026)

- Motor **gün gün** hesaplar: her gün işte kim varsa onun gücü, zamanı ve ekip kaybıyla o günün üretimi bulunur, kalan adam-günden düşülür. Tek formülle bölme yapılmaz; Excel formülü sabit ekipli özel durumdur ve test olarak aynı sonucu vermelidir.
- **Tarih aralığıyla girilenler:** ekipteki kişi, zaman yüzdesi, izin, kişi gücü. Yeni gelen için alışma süresi (ör. ilk haftalarda düşük güç).
- **Faz veya satır bazında girilenler:** paralellik, doyma, geçiş, risk. Kullanıcının Excel'i de böyle: paralellik ve geçiş aşamadan aşamaya değişiyor. Bunlara ayrıca tarih aralığı konmaz, gereksiz karmaşa olur.
- Geçmiş dondurulur: iş başladıktan sonra değişen parametre yalnızca kalan işi etkiler.

### Varsayılan değerler
- Paralellik, doyma, geçiş ve risk için herkesin kabul ettiği tek bir standart yoktur; ekranda "standart" değil **"başlangıç değeri"** denir.
- Hazır setler: yazılım için kullanıcının Excel'indeki değerler; başka sektörler için kaynağı araştırılıp yazılmış değerler. Kaynaksız sayı konmaz.
- Kesin olanlar hazır gelir: resmî tatiller, hafta sonu, günlük çalışma süresi.
- İşler bittikçe gerçekleşen değerler hesaplanıp öneri olarak sunulur; kullanıcı onaylamadan değişmez.

## 6. Uygulanan durum (17 Aralık 2026)

`backend/.../plan`: `PlanEngine` (gün gün hesap), `PlanAdvisor` (seçenek deneme), `Holidays`, `WorkCalendar`. Arayüz: `frontend/src/pages/plan`.

- Gerçek Excel'le karşılaştırıldı: 15 satırın 13'ü aynı; farklı çıkan 2 satır, örtüşmesi sığmayan satırlar (bilerek düzeltildi).
- Hazır: kaba plan, Excel'den yapıştırma, dönemli ekip, güç ve zaman yüzdesi, yıllık izin, resmî tatil, cumartesi ve fazla mesai, bağlı işler, plan kontrolü, seçenek deneme, senaryo, yazdırma.
- Yok: göreve dökme, maliyet, PDF/Excel çıktısı, `.pod` içe aktarma, gerçekleşenden öğrenme, iş ortasında plan değişince geçmişin dondurulması.
- **Azalan katkı (kullanıcı kararı):** "en fazla kaç kişi" sınırı kaldırıldı. Katkılar güçlüden zayıfa 1, p, p x d, p x d², ... (`p = iki kişilik iş - 1`, `d = azalan katkı`). Başlangıç değeri %70 varsayımdır, kaynağı yok.
- Bu kural Excel'deki `kişi x paralellik` hesabından 3 ve üzeri kişide bilerek ayrılır; 1-2 kişide aynıdır.
- Dini bayramlar hicri takvimden hesaplanır; 2026 ve 2027 basında yayımlanan Diyanet tarihleriyle tutuyor.

## 7. Detaylı plan (17 Aralık 2026)

`DetailEngine`: iş paketlerini kişilere dağıtır. Her aşamayı tek bir uzmanlık ekibi yapar; kişi yalnızca ekibinin işini alır, bir işe başladıysa bitirir, boşa çıkınca sıradaki uygun işe geçer.

- Kullanıcı kararları: geçiş katsayısı **kalır** (parça sayısı önerisi reddedildi); azalan katkı **tek katsayıdır**; dağıtımı detaylı planda sistem yapar.
- Kişiler ortak listeden gelir (`person`, `work_team`); ekip başına güç girilir. Aynı kişi birden çok ana planda toplam %100'ü aşarsa hata gösterilir, senaryolar sayılmaz.
- Kullanıcının gerçek planıyla denendi (kaydedilmedi): 147 paket 0,2 saniyede dağıtıldı; aynı süre, kişi ve faz bağlarıyla 1.179 yerine 1.009 iş günü çıktı.
- "Daha erken biter" önerileri gerçekten denenip ölçülür; maliyet henüz hesaba katılmaz.
