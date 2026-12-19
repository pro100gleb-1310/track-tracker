/* Автопарк: offline shell for the website / iPhone "На экран Домой".
   Own files: network first (updates arrive at once), cache as fallback when there is no signal.
   Firebase traffic is never touched: Firestore keeps its own offline copy in IndexedDB. */
const CACHE="park-v1";
const SHELL=["./","./index.html","./fb.js","./config.js","./manifest.webmanifest","./icons/apple-touch-icon.png","./icons/icon-192.png"];
self.addEventListener("install",e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(SHELL)).then(()=>self.skipWaiting()))});
self.addEventListener("activate",e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CACHE).map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener("fetch",e=>{
  const r=e.request;if(r.method!=="GET")return;
  const u=new URL(r.url);
  const own=u.origin===location.origin;
  const font=u.hostname==="fonts.googleapis.com"||u.hostname==="fonts.gstatic.com";
  if(!own&&!font)return;
  if(font){ // fonts never change: cache first
    e.respondWith(caches.match(r).then(m=>m||fetch(r).then(res=>{const c=res.clone();caches.open(CACHE).then(ca=>ca.put(r,c));return res})));return}
  e.respondWith(fetch(r).then(res=>{if(res.ok){const c=res.clone();caches.open(CACHE).then(ca=>ca.put(r,c))}return res})
    .catch(()=>caches.match(r,{ignoreSearch:true}).then(m=>m||(r.mode==="navigate"?caches.match("./index.html"):undefined)).then(m=>m||Response.error())));
});
