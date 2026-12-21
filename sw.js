// Cache do app para abrir mesmo sem internet. Os dados (api.github.com) nunca são cacheados aqui.
const CACHE = 'academia-v19';
const SHELL = ['./', './index.html', './manifest.json', './icon.svg', './icon-192.png', './icon-512.png', './vendor/firebase.js'];
self.addEventListener('install', e => { e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL.map(u => new Request(u, {cache: 'reload'})))).catch(() => {})); self.skipWaiting(); });
self.addEventListener('activate', e => { e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE).map(k => caches.delete(k))))); self.clients.claim(); });
self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (url.origin !== location.origin || e.request.method !== 'GET') return;
  // Rede primeiro (para pegar atualizações); se demorar mais de 3s, abre com a cópia guardada.
  e.respondWith((async () => {
    const cached = await caches.match(e.request, {ignoreSearch: true}) || await caches.match('./index.html');
    const net = fetch(e.request, {cache: 'no-cache'}).then(r => {
      if (r && r.ok) { const copy = r.clone(); caches.open(CACHE).then(c => c.put(e.request, copy)); }
      return r;
    });
    if (!cached) return net;
    return Promise.race([net.catch(() => cached), new Promise(res => setTimeout(() => res(cached), 3000))]);
  })());
});
