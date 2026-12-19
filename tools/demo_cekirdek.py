"""Örnek organizasyon, özlük, atölye, finans ve şablonlu proje yükler (yalnızca deneme içindir; bütün veriler uydurmadır).

demo_ekip.py'den sonra çalışır. Kullanım: python tools/demo_cekirdek.py http://localhost:8095 admin <şifre>
"""
import datetime as dt
import http.cookiejar
import json
import sys
import urllib.error
import urllib.request

base, username, password = sys.argv[1:4]
today = dt.date.today()
jar = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar))


def api(path, body=None, method=None):
    token = next((c.value for c in jar if c.name == "XSRF-TOKEN"), "")
    req = urllib.request.Request(base + "/api" + path, method=method or ("GET" if body is None else "POST"), data=None if body is None else json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json", "X-XSRF-TOKEN": token})
    try:
        text = opener.open(req).read().decode()
    except urllib.error.HTTPError as e:
        sys.exit(f"{path}: {e.code} {e.read().decode()}")
    return json.loads(text) if text else None


def day(n):
    return (today + dt.timedelta(days=n)).isoformat()


api("/auth/csrf")
api("/auth/login", {"username": username, "password": password})
if api("/departments"):
    sys.exit("Organizasyon boş değil, örnek veri yüklenmedi.")
defs = {(d["kind"], d["name"]): d["id"] for d in api("/lookup/definitions")}
people = {p["name"]: p for p in api("/people")}

# Organizasyon ve özlük
api("/departments", {"name": "Genel müdürlük"})
root = api("/departments")[0]["id"]
for name in ("Teknik servis", "Yazılım", "Satış ve muhasebe"):
    api("/departments", {"name": name, "parentId": root})
dep = {d["name"]: d["id"] for d in api("/departments")}
jobs = {"Mehmet Usta": ("Teknik servis", "Saha teknisyeni"), "Ayşe Teknik": ("Teknik servis", "Atölye"), "Elif Ofis": ("Satış ve muhasebe", "Ofis"), "Selin Analist": ("Yazılım", "Analist"),
        "Kerem Analist": ("Yazılım", "Analist"), "Arda Yazılımcı": ("Yazılım", "Yazılımcı"), "Deniz Yazılımcı": ("Yazılım", "Yazılımcı"), "Ece Arayüz": ("Yazılım", "Tasarımcı"), "Can Arayüz": ("Yazılım", "Tasarımcı")}
for name, (d, title) in jobs.items():
    if name in people:
        p = people[name]
        api(f"/people/{p['id']}", {**p, "departmentId": dep[d], "title": title, "employmentTypeId": defs[("EMPLOYMENT_TYPE", "Tam zamanlı")], "startedOn": p["startedOn"] or day(-900)}, "PUT")
for d, boss in (("Teknik servis", "Mehmet Usta"), ("Yazılım", "Selin Analist"), ("Satış ve muhasebe", "Elif Ofis")):
    if boss in people:
        api(f"/departments/{dep[d]}", {"name": d, "parentId": root, "managerId": people[boss]["id"]}, "PUT")
if "Mehmet Usta" in people:
    who = people["Mehmet Usta"]["id"]
    api("/hr/documents", {"personId": who, "typeId": defs[("DOCUMENT_TYPE", "Sürücü belgesi")], "number": "ÖRNEK-1", "validUntil": day(20)})
    api("/hr/documents", {"personId": who, "typeId": defs[("DOCUMENT_TYPE", "İSG eğitimi")], "validUntil": day(300)})
    api("/hr/assets", {"personId": who, "name": "Alet çantası", "serialNo": "AC-04", "givenOn": day(-200)})

# Özel alan
api("/definitions/fields", {"entity": "TICKET", "name": "Kargo takip no", "kind": "TEXT", "choices": [], "typeIds": [], "required": False, "sort": 1, "active": True})

# Atölye
users = {u["label"]: u["id"] for u in api("/lookup/technicians")}
customers = api("/lookup/customers")


def repair(n, item, text, place="CARRY_IN", who="Ayşe Teknik", **kw):
    return api("/tickets", {"customerId": customers[n % len(customers)]["id"], "typeId": defs[("TICKET_TYPE", "Arıza")], "priority": "NORMAL", "complaint": text, "technicianId": users.get(who),
                            "workshop": {"place": place, "itemName": item, **kw}})["id"]


repair(0, "HP LaserJet 1020", "Kağıt çekmiyor", accessories="Güç kablosu", shelf="A3", promisedOn=day(2))
repair(1, "Epson L3250", "Yazıcı kafası tıkalı", place="PICKUP", who="Mehmet Usta")
waiting = repair(2, "Canon MF445", "Açılmıyor", shelf="B1", conditionNote="Ön kapağı çizik", promisedOn=day(-1))
api(f"/tickets/{waiting}/quote", {"status": "WAITING", "amount": 3200, "note": "Güç kartı değişimi"}, "PUT")
busy = repair(0, "Brother DCP-L2540", "Drum sesi", shelf="A1")
api(f"/tickets/{busy}/status", {"status": "IN_PROGRESS"}, "PUT")
away = repair(1, "Kyocera M2040", "Ana kart arızası", shelf="B2")
api(f"/tickets/{away}/custody", {"to": "EXTERNAL", "note": "Yetkili servis"})
ready = repair(2, "Samsung M2070", "Kağıt sıkışıyor", shelf="C1", loaner="Yedek Canon LBP6030")
api(f"/tickets/{ready}/work", {"date": day(0), "minutes": 45})
api(f"/tickets/{ready}/status", {"status": "COMPLETED", "resolution": "Pickup lastiği değiştirildi"}, "PUT")

# Şablondan proje
kit = next(t for t in api("/templates") if t["name"] == "Cihaz kurulumu")
api("/projects", {"key": "KRL", "name": "Yeni şube cihaz kurulumu", "customerId": customers[0]["id"], "startOn": day(3), "memberIds": [], "templateId": kit["id"],
                  "assign": {"Saha teknisyeni": users["Mehmet Usta"], "Atölye": users["Ayşe Teknik"], "Ofis": users["Elif Ofis"]}})

# Finans
bank = next(a for a in api("/finance/accounts") if a["kind"] == "BANK")
api("/finance/entries", {"accountId": bank["id"], "date": day(0), "amount": 150000, "out": False, "title": "Örnek açılış bakiyesi"})
print("Örnek organizasyon, atölye, proje ve finans yüklendi.")
