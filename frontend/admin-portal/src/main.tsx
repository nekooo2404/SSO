import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import "./index.css";
import { App } from "./App";

if (typeof window !== "undefined" && "serviceWorker" in navigator) {
  const hadController = Boolean(navigator.serviceWorker.controller);
  let reloadedForSwUpdate = false;

  // Automatically reload once when an existing Service Worker is replaced by a newer version
  navigator.serviceWorker.addEventListener("controllerchange", () => {
    if (!hadController || reloadedForSwUpdate) return;
    try {
      const last = Number(window.sessionStorage.getItem("qts_sw_reloaded_at") || "0");
      if (Date.now() - last < 30_000) return;
      window.sessionStorage.setItem("qts_sw_reloaded_at", String(Date.now()));
    } catch {
      // ignore storage errors in restricted contexts
    }
    reloadedForSwUpdate = true;
    window.location.reload();
  });

  window.addEventListener("load", () => {
    navigator.serviceWorker
      .register("/sw.js", { updateViaCache: "none" })
      .then((reg) => {
        reg.update().catch(() => undefined);
        document.addEventListener("visibilitychange", () => {
          if (document.visibilityState === "visible") {
            reg.update().catch(() => undefined);
          }
        });
      })
      .catch(() => {
        // Service Worker registration is best-effort (requires HTTPS or localhost)
      });
  });
}

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>
);
