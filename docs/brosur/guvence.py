# Güvenlik ve güvence belgesini üretir (iki sayfa, A4): çıktı docs/brosur/derlip-guvenlik-ve-guvence.html, PDF Chrome ile basılır (broşürle aynı komut).
# Sunumda kurumsal alıcının sorduğu sorulara cevap verir. KURAL: yalnızca programda gerçekten olan "Var" yazılır; olmayan "Hazırlanıyor" ya da "Planlanan"dır.
# Programda güvenlik, denetim, dışa aktarım, yedek ya da sözleşmelerle ilgili bir şey değişince PAGES güncellenip yeniden çalıştırılır.
import html, os
here = os.path.dirname(os.path.abspath(__file__))
e = html.escape
P1 = [
    ('Giriş ve yetki', 'Kim girer, girince neyi görür.', [
        ('İki adımlı giriş', 'V', 'Şifreden sonra telefondaki doğrulama uygulamasının kodu sorulur. Firma bütün kullanıcıları için zorunlu tutabilir'),
        ('Yedek kodlar ve sıfırlama', 'V', 'Telefonunu kaybeden tek kullanımlık yedek koduyla girer; yoksa yönetici sıfırlar'),
        ('Rol ve yetki', 'V', 'Her uygulama için ayrı düzey: görmez, görür, düzenler, siler. Rolleri firma kendisi tanımlar'),
        ('İşlem düzeyinde izin', 'V', 'Tahsilat girme, fatura kesme, maliyeti ve cariyi görme gibi işler ayrı ayrı verilir'),
        ('Şube kısıtı', 'V', 'Kullanıcı yalnızca izinli olduğu şubelerin kayıtlarını görür'),
        ('Giriş denemesi sınırı', 'V', 'Aynı hesaba 15 dakikada 8 hatalı denemeden sonra giriş bir süre kapanır'),
        ('Şifre yenileme', 'V', 'Bir saat geçerli, tek kullanımlık bağlantıyla; şifreler geri çevrilemeyen özet olarak saklanır')]),
    ('Denetim ve iz', 'Kim, ne zaman, ne yaptı.', [
        ('Denetim kaydı', 'V', 'Girişler, hatalı giriş denemeleri, kullanıcı, rol ve ayar değişiklikleri; bağlantı adresiyle birlikte'),
        ('Kayıt geçmişi', 'V', 'Her fatura, satış, servis kaydı ve müşteride kimin ne zaman ne yaptığı kaydın üzerinde durur'),
        ('Silinemeyen kayıt', 'V', 'Denetim kaydı ekrandan silinmez ve değiştirilmez; Excel\'e aktarılır'),
        ('Para ve stokta ters kayıt', 'V', 'Cari, kasa ve stok hareketi silinmez; yanlış hareket ters kayıtla düzeltilir, ikisi de görünür'),
        ('Kapatılan dönem', 'V', 'Kapatılan ayın puantajı sonradan değiştirilemez'),
        ('Dışarıdan bağlananın izi', 'V', 'Bağlantı anahtarıyla ve yapay zekâ aracıyla yapılan her işlem, kimin adına yapıldığıyla kayıtlıdır')]),
    ('Veriniz sizin', 'İstediğiniz an alır, istediğiniz an ayrılırsınız.', [
        ('Ayrı veritabanı', 'V', 'Her firmanın verisi diğerlerinden ayrı bir veritabanında tutulur; ortak tablo yoktur'),
        ('Bütün veriyi indirme', 'V', 'Tek düğmeyle bütün kayıtlar ve eklenen dosyalar tek arşiv olarak iner; her kayıt türü Excel\'de açılır'),
        ('Eksiksiz dışa aktarım', 'V', 'Arşiv, veritabanındaki her tabloyu kendiliğinden kapsar; programa eklenen her yeni özellik de girer'),
        ('Listeleri Excel\'e aktarma', 'V', 'Her liste, süzgeciyle birlikte Excel\'e aktarılır'),
        ('Ayrılırken', 'V', 'Hesap kapansa da veriniz okunur ve indirilir kalır; sürenin sonunda silinir'),
        ('Kendi sunucunuzda', 'V', 'İsteyen firma Derlip\'i kendi sunucusuna kurdurur; veri binanızdan çıkmaz')]),
    ('Saklama ve yedek', 'Veri nerede, nasıl korunuyor.', [
        ('Şifreli bağlantı', 'V', 'Tarayıcı ile sunucu arasındaki bütün trafik şifrelidir'),
        ('Şifreli anahtarlar', 'V', 'Entegratör, pazaryeri ve e-posta hesabı şifreleri şifrelenmiş saklanır; hiçbir ekranda geri gösterilmez'),
        ('Gecelik yedek', 'V', 'Her gece bütün verinin yedeği alınır, 14 gün saklanır; her güncellemeden önce ayrıca yedek alınır'),
        ('Yedeğin ayrı yerde kopyası', 'H', 'Yedeğin, sunucunun bulunduğu yerden ayrı bir yerde ikinci kopyası'),
        ('Türkiye\'de barındırma', 'H', 'Sunucu bugün Almanya\'dadır; verinin Türkiye\'de durmasını şart koşan kurumlar için yurt içi seçenek')]),
]
P2 = [
    ('Yapay zekâ ve dış bağlantılar', 'Kapalı gelir; neyin gideceğine siz karar verirsiniz.', [
        ('Kapalı gelir', 'V', 'Yapay zekâ özelliklerini firma yöneticisi açmadıkça hiçbir bilgi dışarı gitmez'),
        ('Kayıt göndermeyen çalışma şekli', 'V', 'Varsayılan şekilde yapay zekâya yalnızca yazdığınız cümle gider; kayıtlarınız gitmez, ilgili ekran açılır'),
        ('Kişisel bilginin gizlenmesi', 'V', 'Telefon, e-posta, kimlik ve vergi numarası ile kayıtlı kişi adları gönderilmeden önce gizlenir'),
        ('Gideni görme', 'V', 'Soruyu göndermeden önce yapay zekâya gidecek cümle ekranda görünür; istediğiniz sözü gizlersiniz'),
        ('Kısa saklama', 'V', 'Sorulan sorular 90 gün sonra silinir'),
        ('Anahtar başına yetki', 'V', 'Dışarıdan bağlanan her program kendi anahtarıyla ve yalnızca verilen yetkiyle çalışır; anahtar istenince iptal edilir'),
        ('Kendi modeliniz', 'V', 'İsteyen firma kendi yapay zekâ hesabını ya da şirket içinde çalışan modelini bağlar')]),
    ('Süreklilik', 'Çalışıyor mu, çalışmadığında ne olur.', [
        ('Durum sayfası', 'V', 'Herkese açık sayfada sistemin anlık durumu ve son 90 günün her günü için çalışma oranı'),
        ('Kesinti ve bakım duyurusu', 'V', 'Kesinti ve planlı bakım durum sayfasından duyurulur; planlı bakım önceden yazılır'),
        ('İzleme ve uyarı', 'V', 'Sunucu ve veritabanı sürekli izlenir; sorun olduğunda ekibe uyarı gider'),
        ('Kısa güncelleme', 'V', 'Yeni sürüme geçiş bir dakikadan kısa sürer; önce yedek alınır'),
        ('Hizmet taahhüdü', 'H', 'Çalışma oranı sözü, taahhüt tutulmazsa indirim, destek cevap süreleri; metin hukukçu incelemesinde')]),
    ('Destek', 'Takıldığınızda kime, nasıl ulaşırsınız.', [
        ('Derlip\'e yaz', 'V', 'Her kullanıcı programın içinden hata bildirir, soru sorar; bulunduğu sayfa kendiliğinden eklenir, cevap bildirim olarak döner'),
        ('Kullanım kılavuzu', 'V', 'Kurulum ve günlük kullanım adım adım yazılıdır'),
        ('Kurulumda birlikte', 'V', 'Eski kayıtlarınızın aktarılması ve bağlantıların ilk denemesi sizinle birlikte yapılır')]),
    ('Sözleşmeler', 'Yazılı olarak neyi üstleniyoruz.', [
        ('Kullanım koşulları', 'H', 'Hesap, ücret, verinin sahipliği, sona erme; hukukçu incelemesinde'),
        ('Aydınlatma metni', 'H', 'Hangi kişisel veri, hangi amaçla, ne kadar süre; hukukçu incelemesinde'),
        ('Veri işleme sözleşmesi', 'H', 'Sizin müşteri ve çalışan verinizi hangi kurallarla işlediğimiz, alt işleyenler, ihlal bildirimi; hukukçu incelemesinde')]),
]
ROAD = ['Çalışma planı: kim ofiste, kim uzaktan, kim sahada', 'İşe alım ve performans değerlendirme', 'Bordro (değerlendiriliyor)', 'İnternet kesilince de çalışan satış noktası',
        'Üretim ve depoda ayrıntılı ekranlar', 'Müşterinin faturasını bağlantıdan kartla ödemesi', 'Yedeğin ayrı yerde kopyası ve yurt içi barındırma']
QA = [('Verim başka firmalarla aynı yerde mi?', 'Hayır. Her firmanın ayrı veritabanı vardır.'),
      ('Ayrılırsam verimi alabilir miyim?', 'Evet. Bütün veri tek düğmeyle, Excel\'de açılan dosyalar olarak iner.'),
      ('Bir çalışanın şifresi çalınırsa?', 'İki adımlı giriş açıksa şifre tek başına yetmez. Girişler ve hatalı denemeler denetim kaydında görünür.'),
      ('Yapay zekâ müşterilerimin bilgisini görüyor mu?', 'Siz açmadıkça hiçbir şey gitmez. Açınca da varsayılan şekilde kayıt gitmez; kişisel bilgiler gizlenir.'),
      ('Kim neyi değiştirdi, görebilir miyim?', 'Evet. Yönetim işlemleri denetim kaydında, kayıtlardaki işlemler her kaydın geçmişinde durur.'),
      ('Sistem çalışmıyorsa nereden öğrenirim?', 'Durum sayfasından. Kesinti ve planlı bakım orada duyurulur.')]
NAME = {'V': 'Var', 'H': 'Hazırlanıyor'}
def row(r):
    name, st, text = r
    return f'<tr><td class="n">{e(name)}</td><td><span class="st {st}">{NAME[st]}</span></td><td class="t">{e(text)}</td></tr>'
def group(g):
    title, lead, rows = g
    return f'<div class="g"><h2>{e(title)} <span class="gl">{e(lead)}</span></h2><table>{"".join(row(r) for r in rows)}</table></div>'
CSS = '''
@page { size: A4; margin: 0; }
* { box-sizing: border-box; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
body { margin: 0; font: 8.9pt/1.38 'Segoe UI', 'Helvetica Neue', Arial, sans-serif; color: #10222c; }
.page { position: relative; width: 210mm; height: 297mm; padding: 12mm 14mm 16mm; overflow: hidden; page-break-after: always; }
.brand { font-weight: 800; letter-spacing: -0.03em; font-size: 19pt; color: #0a3d50; } .brand::after { content: ''; display: inline-block; width: 0.5em; height: 0.16em; margin-left: 0.1em; background: #ffc845; }
.top { display: flex; justify-content: space-between; align-items: baseline; } .top span { color: #7a8a95; font-size: 8.6pt; }
h1 { margin: 2.5mm 0 1mm; font-size: 18pt; line-height: 1.1; letter-spacing: -0.02em; color: #0a3d50; } p { margin: 0; }
.lead { color: #51636f; font-size: 9.6pt; max-width: 170mm; }
.legend { display: flex; gap: 6mm; margin: 3mm 0 0; font-size: 8.4pt; color: #51636f; }
.st { display: inline-block; min-width: 19mm; padding: 0.4mm 2mm; border-radius: 0.8mm; font-size: 7.6pt; font-weight: 700; text-align: center; }
.st.V { background: #e3f3ea; color: #1c7a45; } .st.H { background: #fff3d1; color: #8a6400; }
.g { margin-top: 3mm; } h2 { margin: 0 0 1mm; font-size: 11pt; color: #0a3d50; white-space: nowrap; overflow: hidden; } .gl { margin-left: 2mm; font-size: 7.8pt; font-weight: 400; color: #7a8a95; }
table { width: 100%; border-collapse: collapse; } td { padding: 0.72mm 2mm 0.72mm 0; border-top: 0.25mm solid #e1e9ee; vertical-align: top; }
td.n { width: 43mm; white-space: nowrap; font-weight: 600; font-size: 8.5pt; } td:nth-child(2) { width: 21mm; } td.t { color: #3d4f5a; font-size: 8pt; }
.two { display: grid; grid-template-columns: 1.25fr 1fr; gap: 6mm; margin-top: 4mm; }
.box { padding: 3mm 4mm; border: 0.3mm solid #d5e0e6; border-radius: 1mm; } .box h3 { margin: 0 0 1.5mm; font-size: 10pt; color: #0a3d50; }
.box dl { margin: 0; } .box dt { margin-top: 1.2mm; font-weight: 700; font-size: 8.3pt; } .box dd { margin: 0; color: #3d4f5a; font-size: 8pt; }
.box ul { margin: 0; padding-left: 4mm; color: #3d4f5a; font-size: 8.2pt; } .box li { margin-top: 1.2mm; } .box small { display: block; margin-top: 2.5mm; color: #7a8a95; font-size: 7.4pt; }
footer { position: absolute; left: 14mm; right: 14mm; bottom: 8mm; padding-top: 2.5mm; border-top: 0.3mm solid #e1e9ee; color: #7a8a95; font-size: 7.6pt; line-height: 1.4; }
'''
out = f'''<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Derlip güvenlik ve güvence</title><style>{CSS}</style></head><body>
<section class="page">
<div class="top"><div class="brand">derlip</div><span>Güvenlik ve güvence · Aralık 2026 · 1 / 2</span></div>
<h1>Verinize ve işinize nasıl sahip çıkıyoruz</h1>
<p class="lead">İşinizi bir programa emanet etmeden önce sorulması gereken soruların cevapları. Olanı olduğu gibi yazdık; henüz olmayanı da.</p>
<div class="legend"><span><span class="st V">Var</span> Bugün programda çalışıyor</span><span><span class="st H">Hazırlanıyor</span> Üzerinde çalışılıyor</span></div>
{''.join(group(g) for g in P1)}
<footer>Bu belge programın bugünkü halini anlatır; bir uygunluk beyanı ya da sözleşme değildir. Bağlayıcı olan, imzalanan sözleşmelerdir. derlip.com</footer>
</section>
<section class="page">
<div class="top"><div class="brand">derlip</div><span>Güvenlik ve güvence · Aralık 2026 · 2 / 2</span></div>
{''.join(group(g) for g in P2)}
<div class="two">
<div class="box"><h3>Sık sorulanlar</h3><dl>{''.join(f"<dt>{e(q)}</dt><dd>{e(a)}</dd>" for q, a in QA)}</dl></div>
<div class="box"><h3>Sırada ne var</h3><ul>{''.join(f"<li>{e(x)}</li>" for x in ROAD)}</ul><small>Sıra ve kapsam müşterilerimizin ihtiyacına göre belirlenir; burada yazanlar söz değil, yöndür.</small></div>
</div>
<footer>Kişisel verilerin korunması gözetilerek tasarlandı. Hukuki metinlerin son hali ve hizmet taahhüdündeki rakamlar sözleşme aşamasında paylaşılır. derlip.com</footer>
</section></body></html>'''
open(os.path.join(here, 'derlip-guvenlik-ve-guvence.html'), 'w', encoding='utf-8', newline='\n').write(out)
print('yazildi')
