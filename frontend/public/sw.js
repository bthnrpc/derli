// Derlip: bağlantı yokken programın açılabilmesi için. Sayfa her zaman önce ağdan istenir; yalnızca ağ yoksa son açılan sayfa verilir.
// Derlenen dosyalar (/assets, adlarında içerik özeti vardır) ve simgeler bir kez indirilir. /api istekleri buradan geçmez.
const CACHE = 'derlip-1';
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener('fetch', (e) => {
  const r = e.request;
  if (r.method !== 'GET') return;
  const u = new URL(r.url);
  if (u.origin !== self.location.origin || u.pathname.startsWith('/api/')) return;
  if (r.mode === 'navigate') {
    e.respondWith(fetch(r).then((res) => {
      if (res.ok && res.type === 'basic') { const copy = res.clone(); caches.open(CACHE).then((c) => c.put('/__kabuk', copy)); }
      return res;
    }).catch(() => caches.match('/__kabuk').then((m) => m || Response.error())));
    return;
  }
  if (u.pathname.startsWith('/assets/') || /\.(png|svg)$/.test(u.pathname)) {
    e.respondWith(caches.match(r).then((m) => m || fetch(r).then((res) => {
      if (res.ok && res.type === 'basic') { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(r, copy)); }
      return res;
    })));
  }
});
