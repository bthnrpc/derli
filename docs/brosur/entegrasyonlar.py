# Entegrasyon listesini üretir (tek sayfa, A4): çıktı docs/brosur/derlip-entegrasyonlar.html, PDF Chrome ile basılır (broşürle aynı komut).
# Yeni bağlantı yazılınca ya da birinin durumu değişince GROUPS güncellenip yeniden çalıştırılır. Durum: D doğrudan bağlantı, F dosyayla, H hazırlanıyor.
import html, os
here = os.path.dirname(os.path.abspath(__file__))
e = html.escape
GROUPS = [
    ('e-Fatura ve e-Arşiv', 'Kendi entegratörünüzle; kontörü ondan siz alırsınız.', [
        ('Uyumsoft', 'D', 'Fatura ve e-İrsaliye gönderme, durum sorgulama, gelen faturaları alma'),
        ('EDM Bilişim', 'D', 'Fatura gönderme, durum sorgulama, gelen fatura; e-İrsaliye dosyayla'),
        ('Nilvera', 'D', 'Fatura ve e-İrsaliye gönderme, durum sorgulama, gelen faturaları alma'),
        ('QNB eSolutions, Mikro, Türkfatura, Ödeal', 'H', 'Şimdilik dosyayla: fatura dosyası entegratörün ekranından gönderilir'),
        ('Diğer bütün entegratörler', 'F', 'Fatura ve e-İrsaliye dosya olarak iner; gelen fatura dosyası yüklenir')]),
    ('Pazaryeri ve e-ticaret', 'Sipariş gelir, satışa döner, stoktan düşer.', [
        ('Trendyol, Hepsiburada, N11, Amazon, idefix', 'D', 'İşlenmeyi bekleyen siparişleri alma'),
        ('WooCommerce, ikas, Shopify', 'D', 'Ödemesi alınmış siparişleri alma, alıcının müşteri kartını açma'),
        ('Pazarama, Ticimax, IdeaSoft', 'H', 'Sipariş alma'),
        ('Stok ve fiyatı kanala gönderme', 'H', 'Derlip\'teki stok ve fiyatın pazaryerine yazılması')]),
    ('Muhasebe ve mali müşavir', 'Derlip günlük işi yürütür; resmî defter mali müşavirinizin programında kalır.', [
        ('Mali müşavir paketi', 'F', 'Ay sonu tek dosya: faturalar, KDV özeti, kasa, banka, cari bakiyeler (Excel)'),
        ('Mali müşavir kullanıcısı', 'D', 'Müşaviriniz yalnızca gören kendi kullanıcısıyla girer, dosyayı kendisi indirir'),
        ('Mikro', 'D', 'Müşteri kartı ve satış faturaları doğrudan Mikro\'ya yazılır'),
        ('Logo', 'F', 'Satış ve alış faturaları Logo\'nun veri alma dosyası olarak iner'),
        ('Zirve, Luca, Paraşüt, Netsis ve diğerleri', 'F', 'Excel dosyalarıyla; doğrudan alınan biçim hazırlanıyor')]),
    ('Banka ve tahsilat', 'Hesap hareketleri elle tek tek girilmez.', [
        ('Banka ekstresi', 'F', 'Ekstre yapıştırılır; hareketler müşteriyle, tedarikçiyle ve belgeyle eşleşir'),
        ('Bankaya doğrudan bağlanma', 'H', 'İzinli bir açık bankacılık kuruluşu üzerinden hesap hareketleri')]),
    ('Google İşletme Profili', 'Yorumlarınız ve görünürlüğünüz, işinizi yürüttüğünüz ekranda.', [
        ('Müşteriden yorum isteme', 'D', 'İşi biten müşteriye yorum bağlantınız kendiliğinden gider'),
        ('Yorumlar, gönderiler, istatistik', 'D', 'Yorumları cevaplama, duyuru paylaşma, aranma ve tıklanma sayıları'),
        ('Fotoğraf, etkinlik ve kampanya gönderisi', 'H', 'Profil fotoğrafları ve tarihli gönderiler')]),
    ('Yapay zekâ', 'Kayıtlarınız sizde kalarak; neyin gideceğine siz karar verirsiniz.', [
        ('Claude', 'D', 'Program içindeki "Sor" kutusu: yazın, ilgili ekran hazır açılsın'),
        ('Başka hizmet ya da kendi modeliniz', 'D', 'OpenAI biçimini konuşan her hizmet ve şirket içinde çalışan modeller'),
        ('Kendi yapay zekâ aracınız', 'D', 'Claude, ChatGPT ve benzeri araçlar bağlanır; bağlayanın yetkisi kadar görür')]),
    ('Diğer programlarınız', 'İnternet siteniz, e-ticaret mağazanız ya da kendi yazılımınız.', [
        ('Açık bağlantı (API)', 'D', 'Müşteri, ürün, teklif, servis kaydı okuma ve açma; her anahtarın yetkisi ayrı'),
        ('Olay bildirimi', 'D', 'Fatura kesildi, servis tamamlandı gibi olaylar seçtiğiniz adrese haber verilir'),
        ('Jira', 'D', 'Jira üzerinde doğrudan çalışma; projeyi bütün geçmişiyle Derlip\'e aktarma'),
        ('E-posta', 'D', 'Fatura, teklif, ekstre ve hatırlatmalar kendi e-posta hesabınızdan gider'),
        ('Excel', 'F', 'Müşteri, ürün ve cihaz listesi yapıştırarak içeri alınır; her liste Excel\'e aktarılır'),
        ('Barkod', 'D', 'Telefon kamerasıyla okutma, etiket basma, barkodla sayım')]),
]
NAME = {'D': 'Doğrudan', 'F': 'Dosyayla', 'H': 'Hazırlanıyor'}
def row(r):
    name, st, text = r
    return f'<tr><td class="n">{e(name)}</td><td><span class="st {st}">{NAME[st]}</span></td><td class="t">{e(text)}</td></tr>'
def group(g):
    title, lead, rows = g
    return f'<div class="g"><h2>{e(title)} <span class="gl">{e(lead)}</span></h2><table>{"".join(row(r) for r in rows)}</table></div>'
out = f'''<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Derlip entegrasyonlar</title><style>
@page {{ size: A4; margin: 0; }}
* {{ box-sizing: border-box; -webkit-print-color-adjust: exact; print-color-adjust: exact; }}
body {{ margin: 0; font: 8.7pt/1.35 'Segoe UI', 'Helvetica Neue', Arial, sans-serif; color: #10222c; }}
.page {{ position: relative; width: 210mm; height: 297mm; padding: 12mm 14mm 16mm; overflow: hidden; }}
.brand {{ font-weight: 800; letter-spacing: -0.03em; font-size: 19pt; color: #0a3d50; }} .brand::after {{ content: ''; display: inline-block; width: 0.5em; height: 0.16em; margin-left: 0.1em; background: #ffc845; }}
.top {{ display: flex; justify-content: space-between; align-items: baseline; }} .top span {{ color: #7a8a95; font-size: 8.6pt; }}
h1 {{ margin: 2.5mm 0 1mm; font-size: 18pt; line-height: 1.1; letter-spacing: -0.02em; color: #0a3d50; }} p {{ margin: 0; }}
.lead {{ color: #51636f; font-size: 9.4pt; max-width: 165mm; }}
.legend {{ display: flex; gap: 6mm; margin: 3mm 0 0; font-size: 8.4pt; color: #51636f; }}
.st {{ display: inline-block; min-width: 19mm; padding: 0.4mm 2mm; border-radius: 0.8mm; font-size: 7.6pt; font-weight: 700; text-align: center; }}
.st.D {{ background: #e3f3ea; color: #1c7a45; }} .st.F {{ background: #e6f0f6; color: #0f6a88; }} .st.H {{ background: #fff3d1; color: #8a6400; }}
.g {{ margin-top: 2.5mm; }} h2 {{ margin: 0; font-size: 10.6pt; color: #0a3d50; }} .gl {{ margin-left: 2mm; font-size: 7.6pt; font-weight: 400; color: #7a8a95; }} h2 {{ margin-bottom: 0.8mm !important; white-space: nowrap; overflow: hidden; }}
table {{ width: 100%; border-collapse: collapse; }} td {{ padding: 0.62mm 2mm 0.62mm 0; border-top: 0.25mm solid #e1e9ee; vertical-align: top; }}
td.n {{ width: 61mm; font-weight: 600; font-size: 8.3pt; white-space: nowrap; }} td:nth-child(2) {{ width: 22mm; }} td.t {{ color: #3d4f5a; font-size: 7.7pt; }}
footer {{ position: absolute; left: 15mm; right: 15mm; bottom: 8mm; padding-top: 2.5mm; border-top: 0.3mm solid #e1e9ee; color: #7a8a95; font-size: 7.6pt; line-height: 1.4; }}
</style></head><body><section class="page">
<div class="top"><div class="brand">derlip</div><span>Entegrasyonlar · Aralık 2026</span></div>
<h1>Kullandıklarınızla birlikte çalışır</h1>
<p class="lead">Derlip, e-Fatura entegratörünüzün, mali müşavirinizin programının ve diğer araçlarınızın yerine geçmez; onlara bağlanır.</p>
<div class="legend"><span><span class="st D">Doğrudan</span> Bilgiyi bir kez girersiniz, gerisi kendiliğinden</span><span><span class="st F">Dosyayla</span> Dosya indirilir ya da yüklenir</span><span><span class="st H">Hazırlanıyor</span> Yolda</span></div>
{''.join(group(g) for g in GROUPS)}
<footer>Doğrudan bağlantılar ilk kurulumda entegratörün deneme ortamında sizinle birlikte doğrulanır. Listede olmayan bir programla çalışıyorsanız yazın; bağlantı belgesi olan her programa bağlanılabilir. derlip.com</footer>
</section></body></html>'''
open(os.path.join(here, 'derlip-entegrasyonlar.html'), 'w', encoding='utf-8', newline='\n').write(out)
print('yazildi')
