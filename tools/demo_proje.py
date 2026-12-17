"""Örnek ekip ve detaylı proje planı yükler (yalnızca deneme içindir; bütün veriler uydurmadır).

Kullanım: python tools/demo_proje.py http://localhost:8095 admin <şifre>
"""
import datetime as dt
import http.cookiejar
import json
import random
import sys
import urllib.error
import urllib.request

base, username, password = sys.argv[1:4]
jar = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar))


def api(path, body=None, method=None):
    token = next((c.value for c in jar if c.name == "XSRF-TOKEN"), "")
    req = urllib.request.Request(base + "/api" + path, method=method or ("GET" if body is None else "POST"),
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json", "X-XSRF-TOKEN": token})
    try:
        text = opener.open(req).read().decode()
    except urllib.error.HTTPError as e:
        sys.exit(f"{path}: {e.code} {e.read().decode()}")
    return json.loads(text) if text else None


api("/auth/csrf")
api("/auth/login", {"username": username, "password": password})
if api("/people"):
    sys.exit("Kişi listesi boş değil, örnek proje yüklenmedi.")

team = {n: api("/teams", {"name": n})["id"] for n in ("Analiz", "Backend", "Frontend", "Test")}
for name, skills in [("Selin Analist", {"Analiz": 1}), ("Kerem Analist", {"Analiz": 0.8}), ("Arda Yazılımcı", {"Backend": 1}),
                     ("Deniz Yazılımcı", {"Backend": 0.8, "Frontend": 0.6}), ("Ece Arayüz", {"Frontend": 1}), ("Can Arayüz", {"Frontend": 0.7}), ("Derya Test", {"Test": 1})]:
    api("/people", {"name": name, "annualLeaveDays": 14, "active": True, "leaves": [], "skills": [{"teamId": team[t], "power": p} for t, p in skills.items()]})

start = dt.date.today() + dt.timedelta(days=20)
phases = {
    "Temel ekranlar": ["Giriş ve şifre", "Kullanıcı profili", "Adres defteri", "Bildirim ayarları", "Dil seçimi"],
    "Katalog": ["Ürün listesi", "Ürün detayı", "Kategori yönetimi", "Arama", "Filtreler", "Favoriler", "Yorum ve puan"],
    "Sipariş": ["Sepet", "Kampanya kodu", "Ödeme", "Fatura bilgisi", "Sipariş takibi", "İade"],
    "Raporlar": ["Satış raporu", "Stok raporu", "Müşteri raporu", "Yönetici ekranı"],
}
rough = api("/plans", {"name": "Örnek e-ticaret uygulaması"})
data = rough["data"]
data["start"] = start.isoformat()
random.seed(5)
work = {p: [(n, {"analiz": random.randint(2, 7), "backend": random.randint(3, 10), "frontend": random.randint(2, 8), "test": random.randint(1, 4)}) for n in names]
        for p, names in phases.items()}
for i, (p, rows) in enumerate(work.items()):
    total = {k: round(sum(r[1][k] for r in rows) * (0.8 if i == 2 else 1)) for k in rows[0][1]}
    data["items"].append({"key": f"f{i}", "group": None, "name": p, "team": data["teams"][0]["key"], "notBefore": None, "after": [], "effort": total, "overrides": {}})
api(f"/plans/{rough['id']}", {"version": rough["version"], "name": rough["name"], "data": data}, "PUT")

detail = api("/details", {"name": "Örnek e-ticaret uygulaması (detay)", "sourceId": rough["id"]})
d = detail["data"]
d["groups"][1]["after"] = ["f0"]
d["groups"][3]["after"] = ["f2"]
d["items"] = [{"key": f"i{i}-{j}", "group": f"f{i}", "name": n, "notBefore": None, "after": [], "people": [], "effort": e}
              for i, rows in enumerate(work.values()) for j, (n, e) in enumerate(rows)]
api(f"/details/{detail['id']}", {"version": detail["version"], "name": detail["name"], "data": d}, "PUT")
print("Örnek proje yüklendi.")
