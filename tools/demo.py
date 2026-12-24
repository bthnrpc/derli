"""Boş bir Derli kurulumuna örnek fotokopi servisi verisi yükler (yalnızca deneme içindir).

Kullanım: python tools/demo.py http://localhost:8095 admin <şifre>
"""
import datetime as dt
import http.cookiejar
import json
import sys
import urllib.error
import urllib.request

base, username, password = sys.argv[1:4]
today = dt.date.today()


def days(n):
    return (today + dt.timedelta(days=n)).isoformat()


def login(user, pw):
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar))

    def call(path, body=None, method=None):
        token = next((c.value for c in jar if c.name == "XSRF-TOKEN"), "")
        req = urllib.request.Request(
            base + "/api" + path, method=method or ("GET" if body is None else "POST"),
            data=None if body is None else json.dumps(body).encode(),
            headers={"Content-Type": "application/json", "X-XSRF-TOKEN": token})
        try:
            text = opener.open(req).read().decode()
        except urllib.error.HTTPError as e:
            sys.exit(f"{path}: {e.code} {e.read().decode()}")
        return json.loads(text) if text else None

    call("/auth/csrf")
    call("/auth/login", {"username": user, "password": pw})
    return call


api = login(username, password)
if api("/customers"):
    sys.exit("Veritabanı boş değil, örnek veri yüklenmedi.")

# Hazır rol yoktur: roller açık uygulamalara göre önerilen şablonlardan açılır
templates = {t["name"]: t for t in api("/roles/options")["templates"]}
roles = {}
for t in ["Teknisyen", "Ofis çalışanı"]:
    roles[t] = api("/roles", {"name": t, "permissions": templates[t]["levels"], "perms": templates[t]["perms"]})["id"]
for u, name, role in [("mehmet", "Mehmet Usta", "Teknisyen"), ("ayse", "Ayşe Teknik", "Teknisyen"), ("ofis", "Elif Ofis", "Ofis çalışanı")]:
    api("/users", {"username": u, "fullName": name, "roleId": roles[role], "active": True, "password": "derli-demo"})
defs = {d["name"]: d["id"] for d in api("/lookup/definitions")}
tech = {t["label"]: t["id"] for t in api("/lookup/technicians")}


def customer(title, **kw):
    return api("/customers", {"title": title, "paymentDays": 30, "active": True, **kw})["id"]


okul = customer("Örnek Koleji", phone="0212 000 00 01", city="İstanbul", address="Örnek Mah. Okul Cad. No:1 Kadıköy İstanbul")
hukuk = customer("Çınar Hukuk Bürosu", phone="0212 000 00 02", city="İstanbul", address="Örnek Mah. Adliye Sok. No:5 Şişli İstanbul", creditLimit=20000)
kurum = customer("Örnek Belediyesi", phone="0212 000 00 03", city="İstanbul", withholdingCode="603", paymentDays=60)


def product(sku, name, kind, price, cost, qty, lo=0, hi=0):
    i = api("/products", {"sku": sku, "name": name, "typeId": defs[kind], "unit": "Adet", "salePrice": price, "vatRate": 20,
                          "minStock": lo or None, "maxStock": hi, "active": True})["id"]
    api(f"/products/{i}/receive", {"qty": qty, "unitCost": cost, "note": "Açılış stoğu"})
    return i


toner = product("TN-2630", "Canon iR 2630 toner", "Sarf malzeme", 1450, 900, 12, 4, 15)
drum = product("DR-2630", "Canon iR 2630 drum ünitesi", "Yedek parça", 4200, 2900, 2, 2, 5)
pickup = product("PR-C300", "Kağıt alma lastiği C300", "Yedek parça", 320, 140, 8, 3, 10)
printer = product("MFP-M428", "HP LaserJet M428 yazıcı", "Cihaz", 14500, 11200, 3)


def device(cust, brand, model, sn, **kw):
    return api("/devices", {"customerId": cust, "brand": brand, "model": model, "serialNo": sn, "color": False, "active": True, **kw})["id"]


d1 = device(okul, "Canon", "iR 2630", "DEMO-CN-1001", location="Öğretmenler odası", maintenanceMonths=3, nextMaintenanceOn=days(2))
d2 = device(hukuk, "Konica Minolta", "bizhub C300i", "DEMO-KM-2002", color=True, location="2. kat arşiv")
d3 = device(kurum, "HP", "LaserJet M428", "DEMO-HP-3003", location="Evrak kayıt", warrantyUntil=days(200))
d4 = device(kurum, "Canon", "iR 2630", "DEMO-CN-1002", location="Yazı işleri")

api("/contracts", {"deviceId": d1, "startOn": days(0), "endOn": days(365), "monthlyFee": 1500, "includedBw": 5000, "includedColor": 0,
                   "bwPrice": 0.35, "colorPrice": 0, "vatRate": 20, "startBw": 120000, "startColor": 0, "coversLabor": True, "coversParts": True})
api(f"/devices/{d1}/readings", {"readOn": days(0), "bw": 127400, "color": 0})


def ticket(cust, dev, text, who=None, prio="NORMAL", kind="Arıza"):
    return api("/tickets", {"customerId": cust, "deviceId": dev, "typeId": defs[kind], "priority": prio, "complaint": text,
                            "technicianId": tech.get(who)})["id"]


ticket(hukuk, d2, "Kağıt sıkıştırıyor, alt kaset çekmiyor", "Mehmet Usta", "URGENT")
ticket(kurum, d3, "Ağdan yazdırmıyor")
waiting = ticket(okul, d1, "Baskıda dikey çizgi var", "Ayşe Teknik")
api(f"/tickets/{waiting}/status", {"status": "WAITING_PART"}, "PUT")

done = ticket(kurum, d4, "Drum ömrü doldu, baskı soluk", "Mehmet Usta")
api(f"/tickets/{done}/parts", {"productId": drum, "qty": 1})
api(f"/tickets/{done}/work", {"date": days(0), "minutes": 90, "note": "Yerinde değişim"})
api(f"/tickets/{done}/status", {"status": "COMPLETED", "resolution": "Drum ünitesi değiştirildi, test baskısı alındı"}, "PUT")

sale = api("/invoices", {"customerId": hukuk, "lines": [{"productId": toner, "qty": 2, "unitPrice": 1450}, {"productId": printer, "qty": 1, "unitPrice": 14500}]})["id"]
api(f"/invoices/{sale}/issue", {})
api("/cheques", {"customerId": hukuk, "kind": "CHEQUE", "serialNo": "DEMO-0001", "bank": "Örnek Bank", "amount": 10000, "receivedOn": days(0), "dueOn": days(5)})
print("Örnek veri yüklendi. Kullanıcılar: mehmet, ayse, ofis (şifre: derli-demo)")
