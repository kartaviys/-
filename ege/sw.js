/* Офлайн-кэш: приложение работает без интернета после первого открытия */
const CACHE = 'egequest-v22';
const ASSETS = [
  './', 'index.html', 'manifest.webmanifest', 'css/style.css',
  'js/markup.js?v=22', 'js/app.js?v=22', 'js/task1.js?v=22', 'js/kit.js?v=22', 'js/task17.js?v=22', 'js/theory16.js?v=22', 'js/theory18.js?v=22', 'js/theory19.js?v=22', 'js/zachet.js?v=22', 'js/games.js?v=22', 'js/practice-data.js?v=22', 'js/practice16.js?v=22', 'js/practice.js?v=22', 'css/style.css?v=22',
  'assets/map-forest.jpg', 'assets/map-hills.jpg', 'assets/map-lake.jpg', 'assets/map-mountains.jpg', 'assets/map-castle.jpg',
  'assets/punctuation.pdf', 'assets/algorithm17.png', 'icons/icon-192.png', 'icons/icon-512.png', 'icons/apple-touch-icon.png',
  ...['1', '2', '3', '4', '5a', '5b', '6', '7', '8a', '8b', '9', '10'].map((i) => `assets/pr/t16_${i}.jpg`),
  ...Array.from({ length: 10 }, (_, i) => `assets/pr/t19_${i + 1}.jpg`),
  ...['1', '2', '3a', '3b', '4', '5', '6a', '6b', '7', '8', '9a', '9b', '10'].map((i) => `assets/pr/t21_${i}.jpg`),
];
self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(ASSETS)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim()));
});
// Сначала сеть (чтобы обновления приходили сразу), при отсутствии сети — кэш
self.addEventListener('fetch', (e) => {
  if (e.request.method !== 'GET') return;
  e.respondWith(
    fetch(e.request, { cache: 'no-cache' })
      .then((r) => { const copy = r.clone(); caches.open(CACHE).then((c) => c.put(e.request, copy)); return r; })
      .catch(() => caches.match(e.request, { ignoreSearch: true }).then((r) => r || caches.match('index.html')))
  );
});
