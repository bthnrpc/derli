"""Örnek alış, gider, satış, proje işi, puantaj ve izin yükler (yalnızca deneme içindir; bütün veriler uydurmadır).

demo.py ve demo_proje.py'den sonra çalışır. Kullanım: python tools/demo_ekip.py http://localhost:8095 admin <şifre>
"""
import datetime as dt
import http.cookiejar
import json
import random
import sys
import urllib.error
import urllib.request

base, username, password = sys.argv[1:4]
today = dt.date.today()
random.seed(7)


def session(user):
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
    api("/auth/login", {"username": user, "password": password})
    return api


api = session(username)
if api("/suppliers"):
    sys.exit("Tedarikçi listesi boş değil, örnek veri yüklenmedi.")
defs = {(d["kind"], d["name"]): d["id"] for d in api("/lookup/definitions")}
expense = [k[1] for k in defs if k[0] == "EXPENSE_TYPE"]
task_type = next(v for k, v in defs.items() if k[0] == "TASK_TYPE")
products = api("/products")
customers = api("/lookup/customers")

# Alış ve gider
goods = api("/suppliers", {"title": "Örnek Toner Toptan", "phone": "0212 000 00 01", "city": "İstanbul", "paymentDays": 30, "active": True})["id"]
office = api("/suppliers", {"title": "Örnek İş Merkezi", "city": "İstanbul", "paymentDays": 5, "active": True})["id"]
for i in range(8):
    picked = random.sample(products, 2)
    api("/purchases", {"supplierId": goods, "no": f"TT-{100 + i}", "docDate": today.isoformat(),
                       "lines": [{"productId": p["id"], "qty": random.randint(3, 8), "unitPrice": round(p["salePrice"] * 0.6, 2), "vatRate": 20} for p in picked]})
    api("/purchases", {"supplierId": office, "no": f"GDR-{100 + i}", "docDate": today.isoformat(),
                       "lines": [{"expenseTypeId": defs[("EXPENSE_TYPE", expense[i % len(expense)])], "qty": 1, "unitPrice": random.randint(8, 30) * 100, "vatRate": 20}]})
# Satış
for i in range(16):
    stocked = [p for p in api("/products") if p["stockQty"] > 5]
    lines = [{"productId": p["id"], "qty": random.randint(1, 3), "unitPrice": p["salePrice"]} for p in random.sample(stocked, min(3, len(stocked)))]
    inv = api("/invoices", {"customerId": random.choice(customers)["id"], "lines": lines})
    api(f"/invoices/{inv['id']}/issue", {})

# Elle açılmış proje ve detaylı plandan dökülen proje
users = {u["username"]: u["id"] for u in api("/users")}
staff = [users[u] for u in ("mehmet", "ayse", "ofis") if u in users]
web = api("/projects", {"key": "WEB", "name": "Web sitesi yenileme", "customerId": customers[0]["id"], "startOn": (today - dt.timedelta(days=30)).isoformat(),
                        "dueOn": (today + dt.timedelta(days=25)).isoformat(), "memberIds": staff, "description": "Kurumsal sitenin yeni tasarımla yenilenmesi"})["id"]
flow = {s["category"]: s["id"] for s in reversed(api(f"/projects/{web}")["statuses"])}
ids = []
for i, (title, effort, cat) in enumerate([("İçerik envanteri", 2, "DONE"), ("Ana sayfa tasarımı", 4, "DONE"), ("Ürün sayfası tasarımı", 3, "DONE"), ("Ana sayfa kodlama", 5, "DOING"), ("Ürün sayfası kodlama", 5, "DOING"),
                                          ("İletişim formu", 1, "TODO"), ("Hız iyileştirmesi", 2, "TODO"), ("Yayına alma", 1, "TODO")]):
    t = api("/tasks", {"projectId": web, "title": title, "description": "", "typeId": task_type, "priority": "HIGH" if i == 3 else "NORMAL", "statusId": flow[cat],
                       "assigneeId": staff[i % len(staff)], "startOn": (today + dt.timedelta(days=i * 5 - 28)).isoformat(), "dueOn": (today + dt.timedelta(days=i * 5 - 22)).isoformat(), "effort": effort,
                       "progress": 0, "labels": ["tasarım"] if "tasarım" in title else ["yazılım"]})["id"]
    ids.append(t)
api(f"/tasks/{ids[6]}/links", {"otherId": ids[7], "kind": "BLOCKS"})
api(f"/comments/TASK/{ids[3]}", {"body": "@mehmet banner görselleri geldi, bugün ekleyebilir misin?"})
api(f"/tasks/{ids[3]}/work", {"date": today.isoformat(), "minutes": 180, "note": "Üst bölüm"})
detail = next((p for p in api("/plans") if p["kind"] == "DETAIL" and not p["parentId"]), None)
if detail:
    api("/projects", {"key": "ETC", "name": "Örnek e-ticaret uygulaması", "planId": detail["id"], "memberIds": staff})

# Puantaj: geçen ayın başından düne
first = (today.replace(day=1) - dt.timedelta(days=1)).replace(day=1)
days_off = {h["date"] for y in {first.year, today.year} for h in api(f"/plans/holidays?year={y}") if h["part"] == 1}
for n, p in enumerate([p for p in api("/people") if p["active"]]):
    d = first
    while d < today:
        if d.weekday() < 5 and d.isoformat() not in days_off and random.random() > 0.03:
            late = random.choice([0, 0, 0, 30, 60, 120]) if n < 3 else 0
            end = dt.datetime(2000, 1, 1, 18) + dt.timedelta(minutes=late)
            api("/staff/entries", {"personId": p["id"], "day": d.isoformat(), "start": "09:00", "end": end.strftime("%H:%M"), "breakMinutes": 60})
        elif d.weekday() == 5 and n == 0:
            api("/staff/entries", {"personId": p["id"], "day": d.isoformat(), "start": "09:00", "end": "14:00", "breakMinutes": 0})
        d += dt.timedelta(days=1)
annual = defs[("LEAVE_TYPE", "Yıllık izin")]
if "mehmet" in users and any(p["userId"] == users["mehmet"] for p in api("/people")):
    session("mehmet")("/staff/leaves", {"typeId": annual, "fromDay": (today + dt.timedelta(days=14)).isoformat(), "toDay": (today + dt.timedelta(days=18)).isoformat(), "halfDay": False, "note": "Aile ziyareti"})
print("Örnek alış, satış, proje, puantaj ve izin yüklendi.")
