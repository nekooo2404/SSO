// QTS Identity PWA Service Worker — safe network-first shell + branded offline fallback + Web Push
const CACHE_NAME = "qts-sso-shell-v3";
const OFFLINE_ASSETS = ["/offline.html", "/offline.js", "/qts-logo.png", "/manifest.webmanifest"];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) =>
        Promise.all(
          OFFLINE_ASSETS.map((asset) =>
            cache.add(new Request(asset, { cache: "reload" }))
          )
        )
      )
      .then(() => self.skipWaiting())
  );
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
      )
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  // Never intercept API, OAuth2, Keycloak realms, or cross-origin requests
  if (
    url.origin !== self.location.origin ||
    url.pathname.startsWith("/api/") ||
    url.pathname.startsWith("/oauth2/") ||
    url.pathname.startsWith("/login/") ||
    url.pathname.startsWith("/realms/")
  ) {
    return;
  }

  // Navigation requests: always bypass browser disk cache (no-store), fall back to offline.html only when unreachable
  if (req.mode === "navigate") {
    event.respondWith(
      fetch(req.url, {
        cache: "no-store",
        credentials: "same-origin",
        headers: { Accept: req.headers.get("Accept") || "text/html" }
      }).catch(async () => {
        const cached = await caches.match("/offline.html");
        return cached || new Response("Offline", { status: 503, headers: { "Content-Type": "text/plain" } });
      })
    );
  }
});

self.addEventListener("push", (event) => {
  let payload = {
    title: "QTS Identity",
    body: "Bạn có thông báo bảo mật hoặc yêu cầu phê duyệt mới.",
    url: "/#/approvals"
  };
  try {
    if (event.data) {
      payload = { ...payload, ...event.data.json() };
    }
  } catch {
    if (event.data) {
      payload.body = event.data.text();
    }
  }
  event.waitUntil(
    self.registration.showNotification(payload.title, {
      body: payload.body,
      icon: "/qts-logo.png",
      badge: "/qts-logo.png",
      tag: payload.tag || "qts-sso-alert",
      data: { url: payload.url || "/" }
    })
  );
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const rawUrl = (event.notification.data && event.notification.data.url) || "/";
  let targetUrl = "/";
  try {
    if (
      typeof rawUrl === "string" &&
      rawUrl.startsWith("/") &&
      !rawUrl.startsWith("//") &&
      !rawUrl.includes("\\")
    ) {
      targetUrl = rawUrl;
    } else if (typeof rawUrl === "string") {
      const parsed = new URL(rawUrl, self.location.origin);
      if (parsed.origin === self.location.origin) {
        targetUrl = parsed.href;
      }
    }
  } catch {
    targetUrl = "/";
  }
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clientList) => {
      for (const client of clientList) {
        if ("focus" in client) {
          client.navigate(targetUrl).catch(() => undefined);
          return client.focus();
        }
      }
      if (self.clients.openWindow) {
        return self.clients.openWindow(targetUrl);
      }
      return undefined;
    })
  );
});
