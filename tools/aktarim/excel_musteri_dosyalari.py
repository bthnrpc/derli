"""Müşteri başına bir Excel dosyası tutan firmaların eski kayıtlarını Derlip'e aktarır.

Beklenen düzen (fotokopi/servis firmalarında yaygın "fatura kesim dosyası"):
  - her .xlsx bir müşteridir; klasör adı müşterinin türüdür,
  - "fatura" sayfası: A9-A12 unvan ve adres, 15. satır vergi dairesi ve numarası,
  - "kayıt" (ya da "f.kayıt", "toner satış") sayfası: üstte NERDEN / REFERANS / KURUMSAL / BİREYSEL / ADRES / TEL, altında tarih başlıklarıyla yapılan işler,
  - "servis" sayfası: tarihli servis notları,
  - "cari" sayfası: A tarih, B not, F borç, G alacak; sonraki yıllar ve alt hesaplar adı "cari" içeren ek sayfalardadır ("CARİ 2025").
Eski şablonlu dosyalarda sayfalar Sayfa1 (servis), Sayfa2 (fatura), Sayfa3 (kayıt) adını taşır; içerikten tanınır.

Ne aktarılır:
  - müşteri kartı (unvan, bilinen ad, telefon, adres, vergi bilgisi, tür, edinme şekli, referans eden; ham bilgiler nota yazılır),
  - cari sayfasındaki her satır "devir" hareketi olarak, kendi tarihiyle (kasa ve bankayı etkilemez),
  - geçmiş işler ve servis notları müşteri kartına not olarak, en yeniden en eskiye,
  - özgün Excel dosyası müşteri kartına dosya olarak eklenir (hiçbir bilgi kaybolmaz).
Müşteriler son hareket tarihine göre en yeniden en eskiye sırayla aktarılır. Yarıda kesilirse durum dosyasından kaldığı yerden sürer.

Kullanım:
  python -I tools/aktarim/excel_musteri_dosyalari.py <klasör> --kuru                      # yalnızca okur, özet verir
  python -I tools/aktarim/excel_musteri_dosyalari.py <klasör> <adres> <kullanıcı> <şifre> <durum.json>
openpyxl gerekir (pip install openpyxl). Gerçek müşteri verisi repoya konmaz; durum dosyası repo dışında tutulur.
"""
import datetime
import http.cookiejar
import io
import json
import os
import re
import sys
import urllib.error
import urllib.request
import uuid
import warnings

import openpyxl

warnings.filterwarnings('ignore')
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', line_buffering=True)
TODAY = datetime.date.today()
DATE = re.compile(r'(\d{1,2})\s*[./-]\s*(\d{1,2})\s*[./-]\s*(\d{2,4})')
COMPANY = re.compile(r'\b(SAN|TİC|TIC|LTD|ŞTİ|STI|A\.Ş|AŞ|VE|İNŞ|INS|MÜH|PAZ|HİZ|İTH|İHR|DERNEĞİ|VAKFI|MÜDÜRLÜĞÜ)\b', re.I)
ADDRESS = re.compile(r'\b(MAH|CAD|CD|SOK|SK|BULV|BLV|NO\s*:|KM|KAT|SİT|APT|BLOK|OSB|ORGANİZE)\b|\d', re.I)
PHONE = re.compile(r'(?<!\d)0?\s*(5\d{2})[\s-]*(\d{3})[\s-]*(\d{2})[\s-]*(\d{2})(?!\d)')


def fold(s):
    """Türkçe harf ve büyük küçük harf farkını giderir (sayfa adı ve anahtar kelime karşılaştırması için)."""
    return str(s or '').replace('İ', 'i').replace('I', 'i').lower().replace('i̇', 'i').replace('ı', 'i').strip()


def text(v):
    if v is None:
        return ''
    if isinstance(v, datetime.datetime):
        return v.strftime('%d.%m.%Y') if (v.hour, v.minute, v.second) == (0, 0, 0) else v.strftime('%d.%m.%Y %H:%M')
    if isinstance(v, datetime.time):
        return v.strftime('%H:%M')
    if isinstance(v, float):
        return ('%.2f' % v).rstrip('0').rstrip('.').replace('.', ',')
    return re.sub(r'\s+', ' ', str(v)).strip()


def number(v):
    return float(v) if isinstance(v, (int, float)) and not isinstance(v, bool) else None


def placeholder(s):
    """Doldurulmamış şablon değeri mi? (xxxxx, XXX, 0000000000)"""
    return not s or re.fullmatch(r'[xX0 /\-.:]+', s) is not None


def as_date(v):
    if isinstance(v, datetime.datetime):
        return v.date()
    m = DATE.search(str(v or ''))
    if not m:
        return None
    d, mo, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
    y += 2000 if y < 100 else 0
    try:
        return datetime.date(y, mo, d)
    except ValueError:
        return None


def tax_valid(no):
    """Vergi kimlik (10 hane) ve TC kimlik (11 hane) kontrol basamağı; sunucudaki TaxNumber ile aynı."""
    if not re.fullmatch(r'\d{10,11}', no):
        return False
    d = [int(c) for c in no]
    if len(d) == 10:
        total = 0
        for i in range(9):
            t = (d[i] + 9 - i) % 10
            v = t * (1 << (9 - i)) % 9
            total += 9 if t != 0 and v == 0 else v
        return (10 - total % 10) % 10 == d[9]
    if d[0] == 0:
        return False
    odd, even = d[0] + d[2] + d[4] + d[6] + d[8], d[1] + d[3] + d[5] + d[7]
    return (odd * 7 - even) % 10 == d[9] and (odd + even + d[9]) % 10 == d[10]


def sheets_of(wb):
    """Sayfaları rolüne göre bulur: ada, olmazsa eski şablondaki sıraya bakar."""
    by = {fold(ws.title): ws for ws in wb.worksheets}
    cari = by.get('cari')
    fatura = by.get('fatura')
    kayit = next((by[k] for k in ('kayit', 'f.kayit', 'toner satis', 'toner satiş') if k in by), None)
    servis = by.get('servis')
    old = [by.get('sayfa1'), by.get('sayfa2'), by.get('sayfa3')]
    # Eski şablon: Sayfa1 servis, Sayfa2 fatura, Sayfa3 geçmiş kayıtlar
    if fatura is None and old[1] is not None and (text(old[1]['A9'].value) or number(old[1]['H42'].value) is not None):
        fatura = old[1]
    if kayit is None and old[2] is not None:
        kayit = old[2]
    if servis is None and old[0] is not None and old[0] is not fatura:
        servis = old[0]
    used = {id(x) for x in (cari, fatura, kayit, servis) if x is not None}
    # Adında "cari" geçen diğer sayfalar hesabın devamıdır (sonraki yıllar, alt hesaplar)
    more = [ws for ws in wb.worksheets if id(ws) not in used and 'cari' in fold(ws.title)]
    used |= {id(ws) for ws in more}
    return cari, more, fatura, kayit, servis, [ws for ws in wb.worksheets if id(ws) not in used]


def rows_text(ws, skip_head=False):
    """Sayfayı okunur satırlara çevirir; tarihli satırlar yeni bir blok başlatır. Dönüş: [(tarih ya da None, [satır, ...])]."""
    blocks = []
    for r in ws.iter_rows():
        cells = [c for c in r if text(c.value)]
        if not cells:
            continue
        first = r[0].value
        key = fold(text(first)).rstrip(':').strip()
        if skip_head and r[0].row <= 7 and key in ('nerden', 'referans', 'kurumsal', 'bireysel', 'adres', 'tel'):
            continue
        line = '  '.join(text(c.value) for c in cells)
        head = as_date(first) if (isinstance(first, datetime.datetime) or (DATE.search(text(first)) and len(text(first)) < 70)) else None
        if head is not None or not blocks:
            blocks.append((head, []))
        blocks[-1][1].append(line)
    return blocks


def parse(path, folder):
    wb = openpyxl.load_workbook(path, data_only=True)
    cari, more, fatura, kayit, servis, extra = sheets_of(wb)
    name = os.path.basename(path)[:-5]
    out = {'path': path, 'folder': folder, 'file': name, 'carry': [], 'notes': [], 'warnings': []}

    # Müşteri başlığı: kayıt sayfasının ilk satırları
    head = {}
    if kayit is not None:
        for r in kayit.iter_rows(min_row=1, max_row=7, max_col=9):
            k = fold(text(r[0].value)).rstrip(':').strip()
            if k in ('nerden', 'referans', 'kurumsal', 'bireysel', 'adres', 'tel'):
                head[k] = ' '.join(text(c.value) for c in r[1:] if text(c.value))
    head = {k: v for k, v in head.items() if v}

    # Fatura şablonu: unvan, adres, vergi
    title = address = office = taxno = ''
    if fatura is not None:
        a9, a10 = text(fatura['A9'].value), text(fatura['A10'].value)
        if not placeholder(a9):
            cont = a10 and not placeholder(a10) and COMPANY.search(a10) and not ADDRESS.search(a10)
            title = (a9 + ' ' + a10).strip() if cont else a9
            parts = ([] if cont else [a10]) + [text(fatura.cell(r, c).value) for r in (11, 12) for c in (1, 2, 3, 4)]
            address = ' '.join(p for p in parts if p and not placeholder(p))
        tax = ' '.join(text(fatura.cell(15, c).value) for c in (1, 2, 3, 4) if text(fatura.cell(15, c).value))
        m = re.search(r'\d{10,11}', tax.replace(' ', ''))
        if m and not placeholder(m.group(0)):
            taxno = m.group(0)
        office = re.sub(r'(?i)\bNO\b|[\d:/\-.]', ' ', tax)
        office = re.sub(r'\s+', ' ', office).strip()
        office = '' if placeholder(office) else office

    phone = ''
    # Telefon çoğu dosyada adın içinde yazılıdır (başta ya da ortada); yoksa TEL satırından alınır
    m = re.search(r'(?<!\d)(5\d{2})(\d{3})(\d{2})(\d{2})(?!\d)', name) or PHONE.search(head.get('tel', '')) or PHONE.search(' '.join(head.values()))
    if m:
        phone = '0 %s %s %s %s' % m.groups()
    clean = re.sub(r'\s+', ' ', re.sub(r'(?<!\d)5\d{9}(?!\d)', ' ', name)).strip(' -')
    clean = re.sub(r'(?i)\bfatu[ıi]?ra\b', '', clean).strip() or clean
    # Unvan faturadan geldiyse dosya adı firmanın müşteriyi tanıdığı addır; unvanın içinde zaten geçmiyorsa "bilinen ad" olarak saklanır
    alias = clean if title and clean and fold(clean) not in fold(title) and fold(title) not in fold(clean) else ''
    if not title:
        title = clean or head.get('bireysel') or head.get('kurumsal') or phone or name
    address = address or head.get('adres', '')
    all_text = fold(address + ' ' + head.get('adres', ''))
    out['customer'] = {
        'title': title[:200], 'alias': alias[:120] or None, 'phone': phone or None, 'address': address[:500] or None, 'city': 'Ankara' if 'ankara' in all_text else None,
        'taxNo': taxno if taxno and tax_valid(taxno) else None, 'taxOffice': office[:80] or None,
    }
    if taxno and not tax_valid(taxno):
        out['warnings'].append('vergi no doğrulanamadı: ' + taxno)
    out['head'] = head
    labels = [('nerden', 'Nerden'), ('referans', 'Referans'), ('kurumsal', 'Kurumsal'), ('bireysel', 'Bireysel'), ('adres', 'Adres'), ('tel', 'Tel')]
    note = [f'{l}: {head[k]}' for k, l in labels if head.get(k)]
    if taxno and not tax_valid(taxno):
        note.append('Vergi no (doğrulanamadı): ' + taxno)
    note.append(f'Eski dosya: {folder} / {name}')
    out['customer']['note'] = '\n'.join(note)[:1000]

    # Cari: A tarih, B not, F borç, G alacak. Ana "cari" sayfasından başka, adı "cari" içeren her sayfa da hesabın parçasıdır:
    # sonraki yılların devamı ("CARİ 2024", "CARİ 2025") ya da aynı müşterinin ayrı tutulan alt hesabı ("mustafa cari").
    # Yeni sayfa açılırken eski sayfanın açık kalemleri çoğu dosyada yeni sayfaya kopyalanmış ya da "devir" satırı yazılmıştır;
    # bunlar ikinci kez sayılmaz.
    plausible = lambda d: d is not None and d.year >= 2005
    mtime = min(TODAY, datetime.date.fromtimestamp(os.path.getmtime(path)))

    def first_date(ws):
        return next((d for d in (as_date(r[0].value) for r in ws.iter_rows(min_row=3, max_col=1)) if plausible(d)), datetime.date.max)

    ledgers = ([cari] if cari is not None else []) + sorted(more, key=first_date)
    seen, running, out['sheets'] = {}, 0.0, []
    for order, ws in enumerate(ledgers):
        rows = list(ws.iter_rows(min_row=3, max_col=8))
        # Tarihi yazılmamış satır bir önceki satırın, o da yoksa sonraki tarihli satırın, hiç tarih yoksa dosyanın son değiştirilme gününü alır.
        # 2005'ten eski tarih yazım hatasıdır ("0224", "2002" gibi); tarihsiz sayılır ve notta dosyadaki hali yazılır
        fallback = next((d for d in (as_date(r[0].value) for r in rows) if plausible(d)), None) or mtime
        label = '' if ws is cari else f'[{ws.title.strip()}] '
        last, own, skipped, taken, before = None, 0.0, 0.0, [], running
        for r in rows:
            debit, credit = number(r[5].value) or 0.0, number(r[6].value) or 0.0
            if not debit and not credit:
                continue
            if debit < 0:
                debit, credit = 0.0, credit - debit
            if credit < 0:
                debit, credit = debit - credit, 0.0
            debit, credit = round(debit, 2), round(credit, 2)
            own += debit - credit
            day = as_date(r[0].value)
            first = text(r[0].value) if day is None else ''
            memo = ' '.join(x for x in [first] + [text(c.value) for c in r[1:5]] if x)
            if order > 0:
                # Önceki sayfadan taşınan kalem: aynı tarih ve tutarla önceki sayfalarda zaten var
                key = (day, debit, credit)
                if plausible(day) and seen.get(key, 0) > 0:
                    seen[key] -= 1
                    skipped += debit - credit
                    continue
                # "2019 devir" gibi devreden bakiye satırı: tutarı o ana kadarki bakiyeyi tutuyorsa yeniden yazılmaz
                if any(w in fold(memo) for w in ('devir', 'devreden', 'devreder')) and abs((debit - credit) - before) < 0.01:
                    skipped += debit - credit
                    continue
            sure = plausible(day) and day <= TODAY
            if day is not None and not plausible(day):
                day, memo = last or fallback, (memo + f' (dosyadaki tarih {text(r[0].value)}, hatalı yazılmış)').strip()
            elif day is None:
                day, memo = last or fallback, (memo + ' (tarih yazılmamış)').strip()
            if day > TODAY:
                day, memo = TODAY, (memo + f' (dosyadaki tarih {text(r[0].value)})').strip()
            last = day
            taken.append({'date': day.isoformat(), 'debit': debit, 'credit': credit, 'note': (label + memo).strip()[:500] or None, 'row': r[0].row, 'order': order, 'sure': sure,
                          'key': (as_date(r[0].value), debit, credit)})
        for e in taken:
            seen[e['key']] = seen.get(e['key'], 0) + 1
        if skipped and abs(skipped - before) > 0.01:
            out['warnings'].append(f'"{ws.title.strip()}" sayfasına taşınan kalemler ({skipped:.2f}) önceki bakiyeyi ({before:.2f}) tutmuyor, elle bakılmalı')
        running += own - skipped
        out['carry'].extend(taken)
        if own or taken:
            out['sheets'].append({'title': ws.title.strip(), 'own': round(own, 2), 'skipped': round(skipped, 2), 'rows': len(taken)})
    # Yürüyen bakiye kayıt sırasına göre hesaplandığı için en eski en önce yazılır; aynı gündeki satırlar sayfa ve satır sırasını korur
    out['carry'].sort(key=lambda e: (e['date'], e['order'], e['row']))
    out['balance'] = round(sum(e['debit'] - e['credit'] for e in out['carry']), 2)

    # Geçmiş: işler, servis notları ve diğer sayfalar; en yeni blok en önce
    def section(label, ws, skip_head=False):
        blocks = rows_text(ws, skip_head)
        if not blocks:
            return
        dated = [b for b in blocks if b[0]]
        # Tarihsiz baştaki satırlar (genel notlar) en üstte kalır, tarihli bloklar en yeniden en eskiye dizilir
        order = [b for b in blocks if not b[0]] + sorted(dated, key=lambda b: b[0], reverse=True)
        out['notes'].append((label, ['\n'.join(lines) for _, lines in order]))
        out.setdefault('dates', []).extend(b[0] for b in dated if b[0] <= TODAY)

    if kayit is not None:
        section('Geçmiş işler ve kesilen faturalar', kayit, skip_head=True)
    if servis is not None:
        section('Servis notları', servis)
    for ws in extra:
        section(f'"{ws.title}" sayfası', ws)
    # Sıralama için yalnızca dosyada gerçekten yazan tarihler sayılır
    dates = [datetime.date.fromisoformat(e['date']) for e in out['carry'] if e['sure']] + out.get('dates', [])
    out['last'] = max(dates).isoformat() if dates else None
    out.pop('dates', None)
    out['empty'] = not out['carry'] and not out['notes'] and not head and placeholder(text(fatura['A9'].value) if fatura is not None else '')
    return out


def chunks(label, blocks, limit=9000):
    """Blokları not boyuna sığacak parçalara böler; her parça kendi başlığını taşır."""
    parts, cur = [], ''
    for b in blocks:
        b = b if len(b) <= limit else b[:limit] + '\n…(devamı ekli Excel dosyasında)'
        if cur and len(cur) + len(b) + 2 > limit:
            parts.append(cur)
            cur = ''
        cur = (cur + '\n\n' + b) if cur else b
    if cur:
        parts.append(cur)
    return [f'Eski kayıtlardan aktarıldı. {label}' + (f' ({i + 1}/{len(parts)})' if len(parts) > 1 else '') + ':\n\n' + p for i, p in enumerate(parts)]


class Api:
    def __init__(self, base, user, password):
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.opener.open(self.base + '/api/auth/csrf').read()
        self.call('POST', '/auth/login', {'username': user, 'password': password})

    def token(self):
        return next((c.value for c in self.jar if c.name == 'XSRF-TOKEN'), '')

    def call(self, method, path, body=None, raw=None, content_type='application/json'):
        data = raw if raw is not None else (json.dumps(body).encode('utf-8') if body is not None else None)
        req = urllib.request.Request(self.base + '/api' + path, data=data, method=method, headers={'Content-Type': content_type, 'X-XSRF-TOKEN': self.token()})
        try:
            with self.opener.open(req) as r:
                t = r.read().decode('utf-8')
                return json.loads(t) if t else None
        except urllib.error.HTTPError as e:
            detail = e.read().decode('utf-8', 'replace')
            try:
                detail = json.loads(detail).get('message', detail)
            except ValueError:
                pass
            raise RuntimeError(f'{method} {path}: {e.code} {detail[:300]}') from None

    def upload(self, path, file_path, name):
        boundary = uuid.uuid4().hex
        with open(file_path, 'rb') as f:
            content = f.read()
        head = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\n'
                'Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet\r\n\r\n').encode('utf-8')
        self.call('POST', path, raw=head + content + f'\r\n--{boundary}--\r\n'.encode('utf-8'), content_type=f'multipart/form-data; boundary={boundary}')


def definition(api, kind, name, behavior=None):
    """Tanım listesinde adı bulur, yoksa ekler."""
    for d in api.call('GET', '/lookup/definitions'):
        if d['kind'] == kind and fold(d['name']) == fold(name):
            return d['id']
    count = sum(1 for d in api.call('GET', '/lookup/definitions') if d['kind'] == kind)
    return api.call('POST', '/definitions', {'kind': kind, 'name': name, 'behavior': behavior, 'sort': count + 1, 'active': True})['id']


def collect(root):
    files = []
    for folder in sorted(os.listdir(root)):
        fp = os.path.join(root, folder)
        if not os.path.isdir(fp):
            continue
        for name in sorted(os.listdir(fp)):
            if name.endswith('.xlsx') and not name.startswith('~$'):
                files.append((folder, os.path.join(fp, name)))
    return files


def main():
    root = sys.argv[1]
    dry = '--kuru' in sys.argv
    parsed, skipped = [], []
    for folder, path in collect(root):
        # Şablon dosyaları müşteri değildir
        if 'yeni kayit' in fold(os.path.basename(path)):
            skipped.append((path, 'şablon'))
            continue
        try:
            p = parse(path, folder)
        except Exception as e:  # bozuk dosya aktarımı durdurmaz, raporlanır
            skipped.append((path, f'okunamadı: {e}'))
            continue
        if p['empty']:
            skipped.append((path, 'boş'))
            continue
        parsed.append(p)
    # En yeni hareketi olan müşteri en önce; hiç tarihi olmayanlar en sonda
    parsed.sort(key=lambda p: p['last'] or '0000', reverse=True)
    print(f'{len(parsed)} müşteri dosyası, {len(skipped)} atlanan')
    for path, why in skipped:
        print('  atlandı:', os.path.relpath(path, root), '-', why)
    print('cari hareket:', sum(len(p['carry']) for p in parsed), '| borçlu:', sum(1 for p in parsed if p['balance'] > 0.005), '| toplam borç:',
          round(sum(p['balance'] for p in parsed if p['balance'] > 0), 2), '| alacaklı toplam:', round(sum(p['balance'] for p in parsed if p['balance'] < 0), 2))
    print('not parçası:', sum(len(chunks(l, b)) for p in parsed for l, b in p['notes']), '| vergi no:', sum(1 for p in parsed if p['customer']['taxNo']), '| telefon:', sum(1 for p in parsed if p['customer']['phone']),
          '| uyarı:', sum(len(p['warnings']) for p in parsed))
    if dry:
        step = max(1, len(parsed) // 40) if '--ornek' in sys.argv else 1
        for p in (parsed[::step] if '--ornek' in sys.argv else parsed[:12]):
            c = p['customer']
            print('  ', p['last'], '|', p['folder'][3:9], '|', c['title'][:46], '|', c['phone'], '|', c['taxOffice'], c['taxNo'], '|', (c['address'] or '')[:40], '| bakiye', p['balance'], '| hareket', len(p['carry']), '| not', sum(len(b) for _, b in p['notes']))
        if '--sayfalar' in sys.argv:
            for p in parsed:
                if len(p['sheets']) > 1 or (p['sheets'] and fold(p['sheets'][0]['title']) != 'cari'):
                    print('  ', p['file'][:30].ljust(30), '| bakiye', str(p['balance']).rjust(10), '|', ' ; '.join(f"{x['title'][:14]} {x['own']:.2f}" + (f" (taşınan {x['skipped']:.2f})" if x['skipped'] else '') for x in p['sheets']))
        for p in parsed:
            for w in p['warnings']:
                print('  uyarı:', p['file'], '-', w)
        return

    base, user, password, state_path = sys.argv[2:6]
    state = json.load(open(state_path, encoding='utf-8')) if os.path.exists(state_path) else {}
    api = Api(base, user, password)
    groups = {folder: definition(api, 'CUSTOMER_GROUP', re.sub(r'^AA\s+', '', folder).strip().capitalize()) for folder in {p['folder'] for p in parsed}}
    konum, referans = definition(api, 'CUSTOMER_SOURCE', 'Konum'), definition(api, 'CUSTOMER_SOURCE', 'Referans', 'REFERRAL')
    done = failed = 0
    for n, p in enumerate(parsed, 1):
        key = os.path.relpath(p['path'], root)
        st = state.setdefault(key, {})
        try:
            if 'id' not in st:
                h = p['head']
                ref = h.get('referans', '')
                where = fold(h.get('nerden', ''))
                source = referans if ref and fold(ref) not in ('yol', 'konum') else konum if ('konum' in fold(p['folder']) or any(w in where for w in ('yol', 'konum', 'basinev'))) else None
                body = {**p['customer'], 'email': None, 'district': None, 'withholdingCode': None, 'paymentDays': 30, 'creditLimit': None, 'groupId': groups[p['folder']], 'accountingCode': None, 'active': True,
                        'sourceId': source, 'referrerName': ref[:120] if source == referans else None}
                st['id'] = api.call('POST', '/customers', body)['id']
                save(state, state_path)
            cid = st['id']
            if p['carry'] and not st.get('carry'):
                api.call('POST', f'/customers/{cid}/carry', [{k: e[k] for k in ('date', 'debit', 'credit', 'note')} for e in p['carry']])
                st['carry'] = len(p['carry'])
                save(state, state_path)
            parts = [c for label, blocks in p['notes'] for c in chunks(label, blocks)]
            for i in range(st.get('notes', 0), len(parts)):
                api.call('POST', f'/comments/CUSTOMER/{cid}', {'body': parts[i].replace('@', '(at)')})
                st['notes'] = i + 1
                save(state, state_path)
            if not st.get('file'):
                api.upload(f'/files/CUSTOMER/{cid}', p['path'], os.path.basename(p['path']))
                st['file'] = True
                save(state, state_path)
            st.pop('error', None)
            done += 1
        except Exception as e:
            st['error'] = str(e)[:300]
            save(state, state_path)
            failed += 1
            print(f'  HATA {key}: {e}')
        if n % 50 == 0:
            print(f'  {n}/{len(parsed)} işlendi')
    print(f'bitti: {done} müşteri aktarıldı, {failed} hatalı')


def save(state, path):
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(state, f, ensure_ascii=False, indent=0)


if __name__ == '__main__':
    main()
