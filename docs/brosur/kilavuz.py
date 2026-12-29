# Müşteri kılavuzunu (docs/fotokopi-kurulum-ve-kullanim.md) basılabilir HTML'e çevirir.
# Çalıştırma:  python docs/brosur/kilavuz.py
# PDF:         chrome --headless=new --no-pdf-header-footer --print-to-pdf=docs/brosur/derlip-kullanim-kilavuzu.pdf docs/brosur/derlip-kullanim-kilavuzu.html
# Ek kitaplık istemez; kılavuzda kullanılan yazım (başlık, madde, numaralı liste, tablo, kod, kalın, eğik) çevrilir.
import html
import io
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, '..', 'fotokopi-kurulum-ve-kullanim.md')
OUT = os.path.join(HERE, 'derlip-kullanim-kilavuzu.html')


def inline(t):
    t = html.escape(t, quote=False)
    codes = []

    def keep(m):
        codes.append(m.group(1))
        return '\x00%d\x00' % (len(codes) - 1)

    t = re.sub(r'`([^`]+)`', keep, t)
    t = re.sub(r'\*\*(.+?)\*\*', r'<b>\1</b>', t)
    t = re.sub(r'(?<![\w*])\*([^*\n]+?)\*(?![\w*])', r'<i>\1</i>', t)
    t = t.replace(' → ', ' › ').replace(' &gt; ', ' › ')
    return re.sub('\x00(\\d+)\x00', lambda m: '<code>%s</code>' % codes[int(m.group(1))], t)


ITEM = re.compile(r'^(\s*)([-*]|\d+\.)\s+(.*)$')


def lists(lines):
    """Girintiye göre iç içe madde ve numaralı liste."""
    out, stack = [], []  # stack: (girinti, etiket)
    for line in lines:
        m = ITEM.match(line)
        if not m:  # maddenin devam satırı
            out.append(' ' + inline(line.strip()))
            continue
        ind, tag = len(m.group(1)), 'ol' if m.group(2)[0].isdigit() else 'ul'
        while stack and stack[-1][0] > ind:
            out.append('</li></%s>' % stack.pop()[1])
        if stack and stack[-1][0] == ind:
            out.append('</li>')
            if stack[-1][1] != tag:
                out.append('</%s><%s>' % (stack[-1][1], tag))
                stack[-1] = (ind, tag)
        else:
            out.append('<%s>' % tag)
            stack.append((ind, tag))
        out.append('<li>' + inline(m.group(3)))
    while stack:
        out.append('</li></%s>' % stack.pop()[1])
    return ''.join(out)


def table(lines):
    rows = [[c.strip() for c in l.strip().strip('|').split('|')] for l in lines]
    head, body = rows[0], rows[2:]
    h = '<table><thead><tr>%s</tr></thead><tbody>' % ''.join('<th>%s</th>' % inline(c) for c in head)
    for r in body:
        h += '<tr>%s</tr>' % ''.join('<td>%s</td>' % inline(c) for c in r)
    return h + '</tbody></table>'


def convert(text):
    lines, out, toc, i, n = text.split('\n'), [], [], 0, 0
    while i < len(lines):
        l = lines[i]
        if not l.strip():
            i += 1
        elif l.startswith('```'):
            j = i + 1
            while j < len(lines) and not lines[j].startswith('```'):
                j += 1
            out.append('<pre>%s</pre>' % html.escape('\n'.join(lines[i + 1:j])))
            i = j + 1
        elif l.strip() == '---':
            i += 1
        elif l.startswith('#'):
            level = len(l) - len(l.lstrip('#'))
            title = l[level:].strip()
            if level == 1:
                i += 1  # kapakta yazıyor
                continue
            n += 1
            if level <= 3:
                toc.append((level, title, n))
            out.append('<h%d id="b%d">%s</h%d>' % (level, n, inline(title), level))
            i += 1
        elif l.lstrip().startswith('|'):
            j = i
            while j < len(lines) and lines[j].lstrip().startswith('|'):
                j += 1
            out.append(table(lines[i:j]))
            i = j
        elif ITEM.match(l):
            j = i
            while j < len(lines) and lines[j].strip() and (ITEM.match(lines[j]) or lines[j].startswith(' ')):
                j += 1
            out.append(lists(lines[i:j]))
            i = j
        elif l.startswith('>'):
            out.append('<blockquote>%s</blockquote>' % inline(l.lstrip('> ')))
            i += 1
        else:
            j = i
            while j < len(lines) and lines[j].strip() and not lines[j].startswith(('#', '|', '```', '>')) and not ITEM.match(lines[j]):
                j += 1
            out.append('<p>%s</p>' % inline(' '.join(x.strip() for x in lines[i:j])))
            i = j
    return ''.join(out), toc


CSS = """
@page { size: A4; margin: 18mm 17mm 18mm 17mm; }
* { box-sizing: border-box; }
body { font-family: 'Segoe UI', Arial, sans-serif; font-size: 10.4pt; line-height: 1.5; color: #1d2b33; margin: 0; }
.cover { height: 255mm; display: flex; flex-direction: column; justify-content: center; page-break-after: always; }
.cover .brand { font-size: 44pt; font-weight: 700; color: #0f4c5c; letter-spacing: -1px; }
.cover .brand span { border-bottom: 5px solid #e0a526; }
.cover h1 { font-size: 24pt; font-weight: 600; margin: 14mm 0 4mm; color: #1d2b33; }
.cover p { font-size: 12pt; color: #5b6b73; margin: 0; max-width: 120mm; }
.toc { page-break-after: always; }
.toc h2 { border: 0; margin-top: 0; }
.toc a { display: block; color: #1d2b33; text-decoration: none; padding: 1.4pt 0; }
.toc a.l2 { font-weight: 600; margin-top: 7pt; color: #0f4c5c; }
.toc a.l3 { padding-left: 14pt; font-size: 9.8pt; }
.toc .cols { column-count: 2; column-gap: 12mm; }
h2 { font-size: 16pt; color: #0f4c5c; border-bottom: 2px solid #0f4c5c; padding-bottom: 3pt; margin: 22pt 0 9pt; page-break-after: avoid; }
h3 { font-size: 12pt; color: #0f4c5c; margin: 15pt 0 5pt; page-break-after: avoid; }
p { margin: 0 0 6pt; }
ul, ol { margin: 0 0 7pt; padding-left: 17pt; }
li { margin-bottom: 2.5pt; }
li ul, li ol { margin: 2.5pt 0 0; }
b { color: #12333d; }
code { font-family: Consolas, monospace; font-size: 9.2pt; background: #eef2f4; padding: 0 3pt; border-radius: 2px; }
pre { font-family: Consolas, monospace; font-size: 9.2pt; background: #eef2f4; padding: 6pt 8pt; border-radius: 3px; white-space: pre-wrap; }
blockquote { margin: 0 0 7pt; padding: 4pt 9pt; border-left: 3px solid #e0a526; background: #fbf6ea; }
table { width: 100%; border-collapse: collapse; margin: 4pt 0 9pt; font-size: 9.6pt; page-break-inside: avoid; }
th { text-align: left; background: #0f4c5c; color: #fff; padding: 4pt 6pt; font-weight: 600; }
td { padding: 4pt 6pt; border-bottom: 1px solid #d9e1e5; vertical-align: top; }
"""


def main():
    text = io.open(SRC, encoding='utf-8').read()
    body, toc = convert(text)
    links = ''.join('<a class="l%d" href="#b%d">%s</a>' % (lv, n, inline(t)) for lv, t, n in toc)
    page = ('<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Derlip kullanım kılavuzu</title><style>%s</style></head><body>'
            '<div class="cover"><div class="brand"><span>derlip</span></div><h1>Kurulum ve kullanım kılavuzu</h1>'
            '<p>İlk ayarlar ve günlük kullanım: ne nerede yapılır, uygulama uygulama.</p></div>'
            '<div class="toc"><h2>İçindekiler</h2><div class="cols">%s</div></div>%s</body></html>') % (CSS, links, body)
    io.open(OUT, 'w', encoding='utf-8', newline='').write(page)
    print(OUT)


if __name__ == '__main__':
    main()
