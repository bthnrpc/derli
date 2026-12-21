"""Aktarılmış müşterilerin devir borçlarını, eski Excel dosyasının "kayıt" sayfasındaki kalemleriyle satışa ve faturaya çevirir.

Önce excel_musteri_dosyalari.py çalışmış olmalıdır (müşteriler ve devir hareketleri yazılmış, durum.json oluşmuş).

Kayıt sayfası (kayıt, f.kayıt, toner satış ya da eski şablonda Sayfa3): tarihli bir satır bir işi başlatır ("07.02.2023 YAPILANLAR:", "E-FATURA");
altındaki satırlarda A sütununda ne verildiği, yanında adet, birim fiyat ve toplam (KDV hariç) yazar. Eski dosyalarda sütunlar bir kayıktır;
sütun yerine sayıların dizilişine bakılır (ardışık üç sayı adet x fiyat = toplam, ardışık iki sayı adet ve fiyat).

Eşleştirme: aynı tarihte cari sayfasında (yani devir hareketlerinde) borcu olan satır aranır.
  - Kalemlerin toplamı borca eşitse iş faturasızdır: faturasız tamamlanmış satış olur (KDV yok).
  - Toplam + KDV (%20, %18, %10, %8, %1) borca eşitse iş faturalıdır: satış ve o tarihli kesilmiş fatura olur.
  - Fatura yalnızca "fatura kesim" klasöründeki müşterilerde aranır; diğer klasörlerdeki işler faturasızdır.
  - Tarihi ya da tutarı tutmayan iş çevrilmez; borç devir olarak, kalemler müşterinin notunda kalır.
Kuruşu kuruşuna tutmayan hiçbir şey çevrilmez; sunucu da aynı denetimi yapar. Borç yeniden yazılmaz, aynı cari satırı belgenin hareketine döner:
müşterinin bakiyesi değişmez, kasa ve stok etkilenmez. Yeniden çalıştırmak güvenlidir (çevrilen satır artık devir değildir).

Kullanım:
  python -I tools/aktarim/gecmis_satislar.py <klasör> <durum.json> --kuru                         # yalnızca okur, özet verir
  python -I tools/aktarim/gecmis_satislar.py <klasör> <durum.json> <adres> <kullanıcı> <şifre>
"""
import collections
import datetime
import importlib.util
import json
import os
import sys

spec = importlib.util.spec_from_file_location('aktarim', os.path.join(os.path.dirname(os.path.abspath(__file__)), 'excel_musteri_dosyalari.py'))
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)
import openpyxl  # noqa: E402

RATES = [0, 20, 18, 10, 8, 1]


def blocks_of(ws):
    """Kayıt sayfasını tarihli işlere böler: [{date, lines: [(açıklama, adet, birim fiyat, toplam)]}]."""
    blocks, cur = [], None
    for r in ws.iter_rows(min_row=1, max_col=9):
        first = r[0].value
        t = base.text(first)
        if not any(base.text(c.value) for c in r):
            continue
        d = base.as_date(first) if (isinstance(first, datetime.datetime) or (base.DATE.search(t) and len(t) < 70)) else None
        if d is not None:
            cur = {'date': d, 'lines': []}
            blocks.append(cur)
            continue
        if cur is None or not t:
            continue
        nums = [(i, base.number(c.value)) for i, c in enumerate(r) if i >= 1 and base.number(c.value) is not None]
        qty = price = total = None
        for k in range(len(nums) - 2):
            (i1, a), (i2, b), (i3, c) = nums[k:k + 3]
            if i2 == i1 + 1 and i3 == i2 + 1 and abs(a * b - c) < 0.011:
                qty, price, total = a, b, c
                break
        if total is None:
            for k in range(len(nums) - 1):
                (i1, a), (i2, b) = nums[k:k + 2]
                if i2 == i1 + 1 and i1 >= 3:
                    qty, price, total = a, b, a * b
                    break
        if total is None and len(nums) == 1 and nums[0][0] >= 4:
            qty, price, total = 1.0, nums[0][1], nums[0][1]
        if total is None or total <= 0:
            continue
        total = round(total, 2)
        # Sunucu satır tutarını adet x birim fiyattan hesaplar; adet ve fiyat yuvarlanınca tutar değişiyorsa tek kalem olarak yazılır
        q, p = round(qty, 3), round(price, 4)
        if q <= 0 or p < 0 or abs(round(q * p, 2) - total) > 0.001:
            q, p = 1.0, total
        cur['lines'].append({'description': t[:300], 'qty': q, 'unitPrice': p, 'net': round(q * p, 2)})
    return [b for b in blocks if b['lines']]


def match(blocks, carry, rates=RATES):
    """carry: [(id, tarih, borç)]. rates: denenecek KDV oranları (0 faturasız). Dönüş: (çevrilecekler, sayaçlar)."""
    by_day = collections.defaultdict(list)
    for b in blocks:
        by_day[b['date']].extend(b['lines'])
    rows = collections.defaultdict(list)
    for i, d, debit in carry:
        rows[d].append((i, debit))
    items, stat, used = [], collections.Counter(), set()
    for d, lines in sorted(by_day.items()):
        net = round(sum(l['net'] for l in lines), 2)
        if d not in rows:
            stat['o tarihte borç yok'] += 1
            continue
        hit = None
        for i, debit in rows[d]:
            if i in used:
                continue
            for rate in rates:
                # Fatura toplamı: KDV toplam matrahtan bir kez yuvarlanır (sunucudaki InvoiceTotals ile aynı)
                if abs(round(net + round(net * rate / 100, 2), 2) - debit) < 0.005:
                    hit = (i, rate, debit)
                    break
            if hit:
                break
        if not hit:
            stat['tarih tutuyor, tutar tutmuyor'] += 1
            continue
        used.add(hit[0])
        stat['faturasız' if hit[1] == 0 else 'faturalı %' + str(hit[1])] += 1
        stat['tutar'] += hit[2]
        items.append({'entryId': hit[0], 'vatRate': hit[1] or None, 'lines': [{k: l[k] for k in ('description', 'qty', 'unitPrice')} for l in lines][:300]})
    return items, stat


def main():
    root, state_path = sys.argv[1], sys.argv[2]
    dry = '--kuru' in sys.argv
    state = json.load(open(state_path, encoding='utf-8'))
    api = None if dry else base.Api(*sys.argv[3:6])
    carry_all = None
    if dry:
        # Kuru çalıştırma veritabanını doğrudan okur (yalnızca yerel deneme): python ... --kuru <psql komutu çıktısı dosyası>
        carry_all = collections.defaultdict(list)
        for line in open(sys.argv[sys.argv.index('--kuru') + 1], encoding='utf-8'):
            c, i, d, debit = line.strip().split('|')
            carry_all[int(c)].append((int(i), datetime.date.fromisoformat(d), round(float(debit), 2)))
    total, failed = collections.defaultdict(collections.Counter), []
    for n, (key, st) in enumerate(state.items(), 1):
        folder, name = key.split('\\', 1)
        t = total[folder]
        ws = base.sheets_of(openpyxl.load_workbook(os.path.join(root, folder, name), data_only=True))[3]
        if ws is None:
            t['kayıt sayfası yok'] += 1
            continue
        if dry:
            carry = carry_all.get(st['id'], [])
        else:
            carry = [(l['id'], datetime.date.fromisoformat(l['date']), round(l['debit'], 2)) for l in api.call('GET', f"/customers/{st['id']}/ledger") if l['type'] == 'CARRY' and l['debit'] > 0]
        t['devir borç satırı'] += len(carry)
        # Fatura kesilen müşterilerin klasöründe iş faturalı da faturasız da olabilir; diğer klasörlerdeki işler faturasızdır (kullanıcı kararı):
        # orada tutar KDV'li haliyle tutsa bile fatura uydurulmaz, borç devir olarak kalır
        items, stat = match(blocks_of(ws), carry, RATES if 'fatura' in base.fold(folder) else [0])
        t.update(stat)
        if dry or not items:
            continue
        try:
            for k in range(0, len(items), 400):
                api.call('POST', f"/sales/history/{st['id']}", items[k:k + 400])
            t['çevrildi'] += len(items)
        except RuntimeError:
            # Toplu istek reddedildiyse tek tek denenir; tutmayan satır devir olarak kalır
            for it in items:
                try:
                    api.call('POST', f"/sales/history/{st['id']}", [it])
                    t['çevrildi'] += 1
                except RuntimeError as e:
                    t['sunucu reddetti'] += 1
                    failed.append(f'{name}: {e}')
        if n % 50 == 0:
            print(f'{n}/{len(state)}')
    for folder, t in total.items():
        print('==', folder)
        for k, v in sorted(t.items()):
            print('   %-32s %s' % (k, f'{v:,.2f}' if isinstance(v, float) else v))
    for f in failed[:40]:
        print('  reddedilen:', f)


if __name__ == '__main__':
    main()
