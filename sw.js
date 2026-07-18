/**
 * ALPHA-TRACKER — Service Worker du poste de contrôle
 * @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
 *
 * · Coquille (HTML/Leaflet)  → cache-first     : ouverture instantanée
 * · Positions (Supabase)     → network-only    : jamais de position périmée
 * · Tuiles OSM               → stale-while-revalidate
 * · APK                      → jamais mis en cache (fichier lourd)
 */

const CACHE = 'alpha-tracker-v2';

const SHELL = [
  './',
  './index.html',
  './manifest.webmanifest',
  './icon-192.png',
  './icon-512.png',
  'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css',
  'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE)
      .then((c) => c.addAll(SHELL).catch(() => {}))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const url = new URL(event.request.url);

  // Positions : jamais de cache. Une position périmée serait dangereuse.
  if (url.hostname.endsWith('supabase.co')) {
    event.respondWith(fetch(event.request));
    return;
  }

  // APK : téléchargement direct, jamais mis en cache.
  if (url.pathname.endsWith('.apk')) {
    event.respondWith(fetch(event.request));
    return;
  }

  // Tuiles : affichage immédiat, revalidation en tâche de fond.
  if (url.hostname.endsWith('openstreetmap.org')) {
    event.respondWith(
      caches.open(CACHE).then((cache) =>
        cache.match(event.request).then((hit) => {
          const net = fetch(event.request)
            .then((res) => { if (res.ok) cache.put(event.request, res.clone()); return res; })
            .catch(() => hit);
          return hit || net;
        })
      )
    );
    return;
  }

  // Coquille : cache d'abord, réseau en secours.
  event.respondWith(
    caches.match(event.request).then((hit) =>
      hit || fetch(event.request).catch(() => caches.match('./index.html'))
    )
  );
});
