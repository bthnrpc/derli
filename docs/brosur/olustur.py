# Tanıtım broşürünü üretir: metinler frontend/public/tanitim.json'dan gelir, çıktı docs/brosur/derlip-brosur.html.
# PDF: chrome --headless --print-to-pdf (README'de komutu var). Metin değişince yeniden çalıştırılır.
import json, html, os
here = os.path.dirname(os.path.abspath(__file__))
d = json.load(open(os.path.join(here, '..', '..', 'frontend', 'public', 'tanitim.json'), encoding='utf-8'))
e = html.escape
COLORS = {'servis': '#0f6a88', 'satis': '#257de0', 'stok': '#00a383', 'musteri': '#6a4ce2', 'finans': '#1c7a45', 'satinalma': '#f47230', 'proje': '#7b52d6', 'calisan': '#e0689a',
          'talep': '#c98a00', 'firsat': '#ec4647', 'abonelik': '#0b8fa8', 'kiralama': '#8a6d3b', 'pos': '#d2571b', 'destek': '#2f8f5b', 'uretim': '#566573', 'portal': '#3c6fd1', 'rapor': '#a24fbf', 'bilgi': '#4a7a8c'}
apps = d['apps']
def tile(a):
    return f'<div class="tile"><i style="background:{COLORS.get(a["key"], "#0f6a88")}">{e(a["name"][0])}</i><span>{e(a["name"])}</span></div>'
def app(a):
    return f'<div class="app"><i style="background:{COLORS.get(a["key"], "#0f6a88")}"></i><div><b>{e(a["name"])}</b><em>{e(a["tag"])}</em><p>{e(a["text"])}</p></div></div>'
steps = [('Kayıt açılır', 'Müşteri arar; cihazı ve şikâyeti yazılır, teknisyene düşer.'), ('İş yapılır', 'Teknisyen telefondan parçayı ve işçiliği ekler; parça stoktan düşer.'),
         ('Müşteri imzalar', 'İmza ekranda alınır, servis formu hazırdır.'), ('Fatura kesilir', 'Tek dokunuşla; kalemler ve KDV hazır gelir.'), ('Tahsilat girilir', 'Kasa, banka ve müşterinin hesabı aynı anda güncellenir.')]
extras = [('Kendiliğinden çalışır', 'Kurallarınızı bir kez koyun: vadesi geçen faturayı hatırlatsın, stok azalınca sipariş taslağını hazırlasın, servis tamamlanınca müşteriye haber versin.'),
          ('Müşteriniz kendi sayfasından görür', 'Faturasını, teklifini, servisinin durumunu ve hesabını sormadan görür; teklifi oradan onaylar.'),
          ('Diğer programlarınızla konuşur', 'İnternet siteniz, e-ticaret mağazanız ya da muhasebe programınız Derlip\'e bağlanır; her bağlantının yetkisini siz belirlersiniz.')]
ai = [('Yazın, ekran açılsın', '“Gecikmiş alacaklarımı göster”, “bu yıl aylara göre satışım”, “yeni teklif hazırla”. Düz Türkçe yazarsınız, Derlip ilgili ekranı hazır açar.'),
      ('Kayıtlarınız yapay zekâya gönderilmez', 'Yapay zekâ yalnızca yazdığınız cümleyi görür ve hangi ekranın açılacağını söyler. Müşteriyi, faturayı, tutarı Derlip kendi içinde bulur ve kendi ekranında gösterir.'),
      ('Neyin gittiğini yazarken görürsünüz', 'Cümlenizin yapay zekâya gidecek hali gözünüzün önündedir. Kayıtlı müşteri ve kişi adları, telefon, e-posta ve kimlik numarası kendiliğinden gizlenir; dilediğiniz sözü siz de gizlersiniz.'),
      ('Karar sizde', 'Yapay zekâ her firmada kapalı gelir; yöneticiniz açar. Hangi bilgilerin hiç verilmeyeceğini siz seçersiniz; kimin ne sorduğu kayıt altındadır.'),
      ('Cevap da yazsın isterseniz', 'Dilerseniz yapay zekâ cevabı cümleyle yazar. O zaman yalnızca tutar ve tarihler gider; adlar takma adla gönderilir, cevap size gerçek adlarla gösterilir.'),
      ('Kendi yapay zekânızla da çalışır', 'Kullandığınız yapay zekâ aracını Derlip\'e bağlayın ya da kendi modelinizi gösterin. Bağlanan araç, bağlayan kişinin yetkisi kadar görür; fatura kesemez, kayıt silemez.')]
acct = [('e-Faturanız kendi entegratörünüzle', 'Entegratörünüzün bağlantı bilgisini bir kez girin; kestiğiniz fatura oradan gitsin. Kontörü nereden alacağınıza siz karar verirsiniz.'),
        ('Gelen faturayı elle yazmayın', 'Tedarikçinin kestiği e-Fatura programa gelir, tek dokunuşla alışa döner. Kalemi bir kez eşlersiniz, sonrakinde hazır gelir.'),
        ('Ay sonunda müşavire tek dosya', 'Faturalar, kasa, banka, cari bakiyeler ve KDV özeti tek dosyada. Dilerseniz müşaviriniz yalnızca gören kendi kullanıcısıyla baksın.')]
page = lambda cls, body: f'<section class="page {cls}">{body}</section>'
foot = lambda n: f'<footer><span class="brand small">derlip</span><span>derlip.com</span><span>{n}</span></footer>'
out = f'''<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Derlip tanıtım broşürü</title><style>
@page {{ size: A4; margin: 0; }}
* {{ box-sizing: border-box; -webkit-print-color-adjust: exact; print-color-adjust: exact; }}
body {{ margin: 0; font: 10.2pt/1.45 'Segoe UI', 'Helvetica Neue', Arial, sans-serif; color: #10222c; }}
.page {{ position: relative; width: 210mm; height: 297mm; padding: 17mm 16mm 18mm; overflow: hidden; page-break-after: always; }}
.brand {{ font-weight: 800; letter-spacing: -0.03em; }} .brand::after {{ content: ''; display: inline-block; width: 0.5em; height: 0.16em; margin-left: 0.1em; background: #ffc845; }}
h1 {{ margin: 0; font-size: 34pt; line-height: 1.08; letter-spacing: -0.02em; }} h2 {{ margin: 0 0 3mm; font-size: 19pt; letter-spacing: -0.01em; color: #0a3d50; }}
h3 {{ margin: 0 0 1mm; font-size: 11pt; color: #0a3d50; }} p {{ margin: 0; }} .lead {{ color: #51636f; font-size: 10.6pt; margin-bottom: 6mm; max-width: 165mm; }}
footer {{ position: absolute; left: 16mm; right: 16mm; bottom: 9mm; display: flex; justify-content: space-between; align-items: center; padding-top: 3mm; border-top: 0.3mm solid #e1e9ee; color: #7a8a95; font-size: 8.5pt; }}
footer .brand {{ color: #0a3d50; font-size: 11pt; }}
.cover {{ background: #0a3d50; color: #fff; padding: 22mm 18mm; }} .cover .brand {{ font-size: 30pt; }} .cover h1 {{ margin-top: 26mm; }}
.cover .sub {{ margin-top: 7mm; font-size: 13pt; line-height: 1.5; color: #cfe3eb; max-width: 150mm; }}
.cover ul {{ margin: 9mm 0 0; padding: 0; list-style: none; font-size: 11.5pt; }} .cover li {{ margin-bottom: 2.5mm; padding-left: 7mm; position: relative; }} .cover li::before {{ content: ''; position: absolute; left: 0; top: 0.55em; width: 3.2mm; height: 1.1mm; background: #ffc845; }}
.screen {{ position: absolute; left: 18mm; right: 18mm; bottom: 30mm; padding: 6mm; background: #f3f7fa; border-radius: 2mm; }}
.screen .bar {{ height: 7mm; margin: -6mm -6mm 5mm; padding: 0 4mm; display: flex; align-items: center; background: #0c5068; border-radius: 2mm 2mm 0 0; color: #fff; font-size: 9pt; font-weight: 800; }}
.tiles {{ display: grid; grid-template-columns: repeat(6, 1fr); gap: 4mm 3mm; }} .tile {{ text-align: center; color: #2a3945; font-size: 7.6pt; line-height: 1.2; }}
.tile i {{ display: flex; align-items: center; justify-content: center; width: 11mm; height: 11mm; margin: 0 auto 1.5mm; border-radius: 1.6mm; color: #fff; font-style: normal; font-weight: 700; font-size: 12pt; }}
.cover .web {{ position: absolute; left: 18mm; bottom: 14mm; font-size: 12pt; font-weight: 700; color: #ffc845; }} .cover .try {{ position: absolute; right: 18mm; bottom: 14mm; font-size: 10.5pt; color: #cfe3eb; }}
.apps {{ display: grid; grid-template-columns: repeat(3, 1fr); gap: 3mm 6mm; }} .app {{ display: flex; gap: 2.5mm; }} .app i {{ flex: none; width: 1.6mm; border-radius: 1mm; }}
.app b {{ display: block; font-size: 10.6pt; color: #10222c; }} .app em {{ display: block; margin-bottom: 0.8mm; font-style: normal; font-weight: 600; font-size: 8.4pt; color: #0f6a88; }} .app p {{ font-size: 8.5pt; line-height: 1.38; color: #51636f; }}
.steps {{ display: grid; grid-template-columns: repeat(5, 1fr); gap: 3mm; margin-bottom: 9mm; }} .step {{ padding: 3.2mm 3.5mm; background: #f3f7fa; border-top: 1mm solid #0f6a88; }}
.step span {{ display: block; margin-bottom: 1.5mm; font-size: 16pt; font-weight: 800; color: #0f6a88; line-height: 1; }} .step b {{ display: block; margin-bottom: 1mm; font-size: 10pt; }} .step p {{ font-size: 8.5pt; line-height: 1.38; color: #51636f; }}
.grid3 {{ display: grid; grid-template-columns: repeat(3, 1fr); gap: 5mm 7mm; margin-bottom: 9mm; }} .grid2 {{ display: grid; grid-template-columns: repeat(2, 1fr); gap: 4mm 7mm; }}
.val p, .sec p {{ font-size: 8.9pt; line-height: 1.42; color: #51636f; }} .box {{ padding: 3.2mm 4.5mm; border: 0.3mm solid #d5e2e9; border-left: 1.2mm solid #ffc845; }} .box p {{ font-size: 8.6pt; line-height: 1.38; color: #51636f; }}
.sec {{ padding-top: 2.5mm; border-top: 0.3mm solid #d5e2e9; }} .sec h3 {{ font-size: 10.2pt; }}
.two {{ display: grid; grid-template-columns: 1fr 1fr; gap: 7mm; margin: 8mm 0 0; }} .panel {{ padding: 5mm 6mm; background: #0a3d50; color: #fff; }} .panel h3 {{ color: #ffc845; font-size: 12pt; margin-bottom: 2mm; }} .panel p {{ font-size: 9.2pt; color: #dbe9ef; }}
.start {{ padding: 5mm 6mm; background: #f3f7fa; }} .start ol {{ margin: 0; padding-left: 5mm; font-size: 9.4pt; }} .start li {{ margin-bottom: 1.4mm; }}
.ai {{ margin-top: 2mm; padding: 7mm 7mm 6mm; background: #0a3d50; color: #fff; }} .ai h2 {{ color: #fff; margin-bottom: 1mm; }} .ai .sub {{ color: #cfe3eb; font-size: 9.6pt; margin-bottom: 4mm; }}
.ai .grid3 {{ margin: 0; gap: 4mm 7mm; }} .ai h3 {{ color: #ffc845; font-size: 10.2pt; }} .ai p {{ font-size: 8.7pt; line-height: 1.4; color: #dbe9ef; }}
.small-lead {{ color: #51636f; font-size: 9.8pt; margin-bottom: 4mm; max-width: 170mm; }} .tight {{ margin-bottom: 6mm; }} .box3 {{ display: grid; grid-template-columns: repeat(3, 1fr); gap: 4mm; margin-bottom: 6mm; }}
.strip {{ margin-top: 5mm; padding: 3.5mm 5mm; background: #0a3d50; color: #dbe9ef; font-size: 9.2pt; line-height: 1.4; }} .strip b {{ color: #ffc845; }}
.stamp {{ margin-top: 7mm; height: 26mm; padding: 3mm 4mm; border: 0.3mm dashed #9fb3bf; color: #7a8a95; font-size: 8.5pt; }}
</style></head><body>
{page('cover', f"""<div class="brand">derlip</div>
<h1>İşinizin tamamı,<br>tek programda</h1>
<p class="sub">{e(d['lead'])}</p>
<ul><li>Servis, satış, fatura, stok, müşteri hesabı, proje ve ekip bir arada</li><li>Telefondan da bilgisayardan da aynı kolaylıkta</li><li>Bulutta ya da kendi sunucunuzda</li></ul>
<div class="screen"><div class="bar">derlip</div><div class="tiles">{''.join(tile(a) for a in apps)}</div></div>
<div class="web">derlip.com</div><div class="try">10 gün ücretsiz deneyin</div>""")}
{page('', f"""<h2>Her ihtiyaca bir uygulama</h2><p class="lead" style="margin-bottom:4.5mm">İhtiyacınız olanı açın, gerisi kapalı kalsın. Uygulamalar birbirine bağlıdır: bir yere girdiğiniz bilgi, gereken her yerde hazırdır.</p>
<div class="apps">{''.join(app(a) for a in apps)}</div>
<h2 style="margin-top:6mm;font-size:16pt">İşiniz sizi beklemesin</h2><div class="box3" style="margin-bottom:0">{''.join(f'<div class="box"><h3>{e(t)}</h3><p>{e(x)}</p></div>' for t, x in extras)}</div>{foot(2)}""")}
{page('', f"""<h2>Bu kadar basit</h2><p class="small-lead">Bir servis işi baştan sona beş adım. Hiçbir bilgi ikinci kez yazılmaz; stok, fatura ve müşterinin hesabı arkadan kendiliğinden işler.</p>
<div class="steps tight">{''.join(f'<div class="step"><span>{i + 1}</span><b>{e(t)}</b><p>{e(x)}</p></div>' for i, (t, x) in enumerate(steps))}</div>
<h2>Neden Derlip?</h2><div class="grid3 tight">{''.join(f'<div class="val"><h3>{e(v["name"])}</h3><p>{e(v["text"])}</p></div>' for v in d['values'])}</div>
<div class="ai"><h2>Yapay zekâ, kayıtlarınız sizde kalarak</h2><p class="sub">Kişisel verilerin korunması gözetilerek tasarlandı: yapay zekâdan yararlanmak için kayıtlarınızı elden çıkarmanız gerekmez. Neyin gidip neyin gitmeyeceğine siz karar verirsiniz.</p>
<div class="grid3">{''.join(f'<div><h3>{e(t)}</h3><p>{e(x)}</p></div>' for t, x in ai)}</div></div>{foot(3)}""")}
{page('', f"""<h2>Sektörünüzün diliyle</h2><p class="lead" style="margin-bottom:4mm">Kayıt olurken işinizi seçersiniz; uygulamalar ve hazır tanımlar ona göre gelir.</p>
<div class="grid3" style="margin-bottom:0">{''.join(f'<div class="sec"><h3>{e(s["name"])}</h3><p>{e(s["text"])}</p></div>' for s in d['sectors'])}</div>
<h2 style="margin-top:5mm;font-size:15pt">Mali müşavirinizle birlikte</h2><div class="box3" style="margin-bottom:0">{''.join(f'<div class="box"><h3>{e(t)}</h3><p>{e(x)}</p></div>' for t, x in acct)}</div>
<div class="strip"><b>Bulutta ya da kendi sunucunuzda.</b> Kaydolun, firmanız bir dakikada kendi adresinde açılsın; kurulum, yedek ve güncelleme bizde. Dilerseniz aynı programı şirketinizin içine kuralım, bütün kayıtlar sizde dursun.</div>
<div class="two" style="margin-top:5mm"><div class="start"><h3>Başlamak üç adım</h3><ol><li><b>derlip.com</b> adresinden firmanızı açın, işinizi seçin.</li><li>Müşteri ve ürün listenizi Excel'den yapıştırın.</li><li>Ekibinizi ekleyin, yetkilerini verin; aynı gün çalışmaya başlayın.</li></ol></div>
<div><h3>10 gün ücretsiz deneyin</h3><p style="font-size:9.2pt;color:#51636f">Deneme bittiğinde kayıtlarınız silinmez; devam etmeye karar verdiğinizde kaldığınız yerden sürdürürsünüz.</p><div class="stamp">İletişim</div></div></div>{foot(4)}""")}
</body></html>'''
open(os.path.join(here, 'derlip-brosur.html'), 'w', encoding='utf-8', newline='\n').write(out)
print('yazildi', len(out))
