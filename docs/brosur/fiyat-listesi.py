# Fiyat listesini üretir (tek sayfa, A4): çıktı docs/brosur/derlip-fiyat-listesi.html, PDF Chrome ile basılır (broşürle aynı komut).
# Fiyatlar yalnızca burada durur; tanıtım sayfasına yazılmaz (kullanıcı kararı, 28 Aralık 2026). Fiyat değişince PLANS güncellenip yeniden çalıştırılır.
import html, os
here = os.path.dirname(os.path.abspath(__file__))
e = html.escape
tl = lambda n: f'{n:,}'.replace(',', '.')
# (ad, kimler için, kullanıcı, aylık fiyat: yıllık ödemede, KDV hariç)
PLANS = [('Tek kişi', 'Tek başına çalışan usta, serbest çalışan', '1 kullanıcı', 690),
         ('Küçük ekip', 'Ofiste bir kişi, sahada bir iki kişi', '3 kullanıcıya kadar', 1490),
         ('İşletme', 'Ofisi, sahası ve deposu olan firma', '10 kullanıcıya kadar', 2990),
         ('Büyük ekip', 'Birkaç birimi ya da şubesi olan firma', '25 kullanıcıya kadar', 5990)]
EXTRA_USER = 150      # 25 kullanıcıdan sonra kişi başı, aylık
MONTHLY_RATE = 1.2    # aylık ödemede fark
AI_DAILY = 40         # pakete dahil günlük soru
INCLUDED = ['Teknik servis, satış, satınalma, stok, finans', 'Müşteriler, fırsat takibi, abonelik, kiralama', 'Projeler, insan kaynakları, talep ve onay', 'Üretim, satış noktası, yardım masası, müşteri portalı',
            'Raporlar ve otomasyon kuralları', 'Telefondan kullanım, sınırsız müşteri ve belge', 'e-Fatura bağlantısı ve gelen faturalar', 'Mali müşavir paketi ve mali müşavir kullanıcısı',
            f'Yapay zekâ ile soruyla sorma: günde {AI_DAILY} soru', 'Gecelik yedek, güncellemeler ve destek']
def plan(p, best):
    name, who, users, price = p
    return f'''<div class="plan{' best' if best else ''}"><h3>{e(name)}</h3><p class="who">{e(who)}</p><div class="users">{e(users)}</div>
<div class="price"><b>{tl(price)} ₺</b><span>/ ay</span></div><p class="year">Yıllık ödemede: {tl(price * 12)} ₺</p><p class="month">Aylık ödemede: {tl(round(price * MONTHLY_RATE))} ₺ / ay</p></div>'''
out = f'''<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Derlip fiyat listesi</title><style>
@page {{ size: A4; margin: 0; }}
* {{ box-sizing: border-box; -webkit-print-color-adjust: exact; print-color-adjust: exact; }}
body {{ margin: 0; font: 10.2pt/1.45 'Segoe UI', 'Helvetica Neue', Arial, sans-serif; color: #10222c; }}
.page {{ position: relative; width: 210mm; height: 297mm; padding: 16mm 16mm 18mm; overflow: hidden; }}
.brand {{ font-weight: 800; letter-spacing: -0.03em; font-size: 20pt; color: #0a3d50; }} .brand::after {{ content: ''; display: inline-block; width: 0.5em; height: 0.16em; margin-left: 0.1em; background: #ffc845; }}
.top {{ display: flex; justify-content: space-between; align-items: baseline; }} .top span {{ color: #7a8a95; font-size: 9pt; }}
h1 {{ margin: 6mm 0 2mm; font-size: 26pt; line-height: 1.1; letter-spacing: -0.02em; color: #0a3d50; }} h2 {{ margin: 5.5mm 0 2.5mm; font-size: 13pt; color: #0a3d50; }}
p {{ margin: 0; }} .lead {{ color: #51636f; font-size: 11pt; max-width: 160mm; }}
.plans {{ display: grid; grid-template-columns: repeat(4, 1fr); gap: 3.5mm; margin-top: 6mm; }}
.plan {{ padding: 4mm 4.5mm; border: 0.3mm solid #d5e2e9; border-top: 1.4mm solid #0f6a88; }} .plan.best {{ border-top-color: #ffc845; background: #f3f7fa; }}
.plan h3 {{ margin: 0 0 1mm; font-size: 12.5pt; color: #0a3d50; }} .who {{ min-height: 11mm; font-size: 8.4pt; line-height: 1.35; color: #51636f; }}
.users {{ margin: 2.5mm 0 3mm; font-size: 9.4pt; font-weight: 700; color: #0f6a88; }}
.price b {{ font-size: 19pt; letter-spacing: -0.02em; }} .price span {{ margin-left: 1mm; color: #51636f; font-size: 9pt; }}
.year, .month {{ margin-top: 1.2mm; font-size: 7.9pt; color: #51636f; white-space: nowrap; }}
.more {{ margin-top: 3.5mm; padding: 3mm 4.5mm; background: #f3f7fa; font-size: 9.4pt; }}
.inc {{ display: grid; grid-template-columns: 1fr 1fr; gap: 1.6mm 8mm; font-size: 9.6pt; }} .inc div {{ padding-left: 5.5mm; position: relative; }}
.inc div::before {{ content: ''; position: absolute; left: 0; top: 1.5mm; width: 2.6mm; height: 1.3mm; border-left: 0.6mm solid #1c7a45; border-bottom: 0.6mm solid #1c7a45; transform: rotate(-45deg); }}
.two {{ display: grid; grid-template-columns: 1fr 1fr; gap: 7mm; margin-top: 5.5mm; }} .box {{ padding: 4mm 5mm; border: 0.3mm solid #d5e2e9; border-left: 1.2mm solid #ffc845; }}
.box h3 {{ margin: 0 0 1.5mm; font-size: 10.6pt; color: #0a3d50; }} .box p, .box li {{ font-size: 8.9pt; line-height: 1.42; color: #51636f; }} .box ul {{ margin: 0; padding-left: 4.5mm; }}
.try {{ margin-top: 5mm; padding: 3.5mm 6mm; background: #0a3d50; color: #fff; display: flex; justify-content: space-between; align-items: center; }} .try b {{ font-size: 12pt; }} .try span {{ color: #ffc845; font-weight: 700; font-size: 12pt; }}
footer {{ position: absolute; left: 16mm; right: 16mm; bottom: 9mm; padding-top: 3mm; border-top: 0.3mm solid #e1e9ee; color: #7a8a95; font-size: 7.8pt; line-height: 1.4; }}
</style></head><body><section class="page">
<div class="top"><div class="brand">derlip</div><span>Fiyat listesi · Aralık 2026</span></div>
<h1>Kaç kişi kullanacaksanız,<br>o kadar ödersiniz</h1>
<p class="lead">Bütün uygulamalar her pakette açıktır. Uygulama başına ayrı ücret yoktur; işiniz büyüdükçe yalnızca kullanıcı sayınız değişir.</p>
<div class="plans">{''.join(plan(p, i == 2) for i, p in enumerate(PLANS))}</div>
<p class="more">25 kullanıcıdan sonra her kullanıcı için ayda <b>{tl(EXTRA_USER)} ₺</b> eklenir. Fiyatlar aylık tutardır, yıllık ödemede geçerlidir ve KDV hariçtir.</p>
<h2>Her pakette</h2>
<div class="inc">{''.join(f'<div>{e(x)}</div>' for x in INCLUDED)}</div>
<div class="two">
<div class="box"><h3>Ayrıca ücretlenenler</h3><ul>
<li>e-Fatura kontörü: entegratörünüzden kendiniz alırsınız, Derlip araya girmez.</li>
<li>Günde {AI_DAILY} sorudan fazlası için ek yapay zekâ soru hakkı. Kendi yapay zekâ anahtarınızı girerseniz sınır uygulanmaz.</li>
<li>Eski programınızdan veri aktarımı ve yerinde eğitim: işin büyüklüğüne göre teklif verilir.</li>
<li>Kendi sunucunuza kurulum: ayrıca teklif verilir.</li></ul></div>
<div class="box"><h3>Bilmeniz gerekenler</h3><ul>
<li>Kullanıcı, programa kendi adıyla giren kişidir. Müşterileriniz portalı ücretsiz kullanır, kullanıcı sayılmaz. Mali müşaviriniz için açtığınız kullanıcı paketinizdeki kullanıcılardan biridir.</li>
<li>Paketinizi istediğiniz zaman büyütürsünüz; fark kalan süreye göre hesaplanır.</li>
<li>Ayrılırsanız kayıtlarınızı Excel olarak alırsınız.</li>
<li>İlk on müşterimize ilk yıl yarı fiyat uygulanır.</li></ul></div>
</div>
<div class="try"><b>10 gün ücretsiz deneyin. Kart bilgisi istenmez.</b><span>derlip.com</span></div>
<footer>Bu liste Aralık 2026 tarihlidir; fiyatlar önceden haber verilerek değiştirilebilir. Yıllık ödemede tutar peşin alınır. Resmî muhasebe ve bordro Derlip'in kapsamında değildir; mali müşavirinizin programıyla birlikte kullanılır.</footer>
</section></body></html>'''
open(os.path.join(here, 'derlip-fiyat-listesi.html'), 'w', encoding='utf-8').write(out)
print('yazıldı')
