import { useEffect, useState } from "react";
import { CloseMarkIcon } from "./Icons";
import { QtsBrandMark } from "./QtsBrandMark";
import type { Locale } from "../i18n/messages";

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}

const DISMISS_KEY = "qts_sso_pwa_install_dismissed_at";
const DISMISS_DAYS_MS = 14 * 24 * 60 * 60 * 1000;

function isDismissedRecently(): boolean {
  try {
    const raw = window.localStorage.getItem(DISMISS_KEY);
    if (!raw) return false;
    return Date.now() - Number(raw) < DISMISS_DAYS_MS;
  } catch {
    return false;
  }
}

function isStandaloneMode(): boolean {
  if (typeof window === "undefined") return true;
  const nav = window.navigator as Navigator & { standalone?: boolean };
  return (
    nav.standalone === true ||
    (typeof window.matchMedia === "function" && window.matchMedia("(display-mode: standalone)").matches)
  );
}

function isIosSafari(): boolean {
  if (typeof navigator === "undefined") return false;
  const ua = navigator.userAgent || "";
  const isIos = /iPhone|iPad|iPod/i.test(ua);
  const isSafari = /Safari/i.test(ua) && !/CriOS|FxiOS|EdgiOS/i.test(ua);
  return isIos && isSafari;
}

export function PwaInstallBanner({ locale }: { locale: Locale }) {
  const isVi = locale === "vi";
  const [deferredPrompt, setDeferredPrompt] = useState<BeforeInstallPromptEvent | null>(null);
  const [showIosHint, setShowIosHint] = useState(false);
  const [dismissed, setDismissed] = useState(true);

  useEffect(() => {
    if (isStandaloneMode() || isDismissedRecently()) {
      return;
    }
    if (isIosSafari()) {
      setShowIosHint(true);
      setDismissed(false);
    }
    const onBeforeInstall = (e: Event) => {
      e.preventDefault();
      setDeferredPrompt(e as BeforeInstallPromptEvent);
      setDismissed(false);
    };
    window.addEventListener("beforeinstallprompt", onBeforeInstall);
    return () => window.removeEventListener("beforeinstallprompt", onBeforeInstall);
  }, []);

  if (dismissed || (!deferredPrompt && !showIosHint)) {
    return null;
  }

  function handleDismiss() {
    setDismissed(true);
    try {
      window.localStorage.setItem(DISMISS_KEY, String(Date.now()));
    } catch {
      // ignore
    }
  }

  async function handleInstallClick() {
    if (!deferredPrompt) return;
    await deferredPrompt.prompt();
    const choice = await deferredPrompt.userChoice;
    if (choice.outcome === "accepted") {
      setDismissed(true);
    }
    setDeferredPrompt(null);
  }

  return (
    <aside
      data-testid="pwa-install-banner"
      aria-label={isVi ? "Cài ứng dụng QTS Identity" : "Install QTS Identity app"}
      className="fixed right-3 bottom-20 left-3 z-35 mx-auto max-w-md rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-card)]/95 p-3.5 shadow-lg backdrop-blur-md lg:bottom-5 lg:left-auto lg:right-5"
    >
      <div className="flex items-start gap-3">
        <QtsBrandMark size={34} />
        <div className="min-w-0 flex-1">
          <div className="text-xs font-semibold text-[var(--text-primary)]">
            {isVi ? "Cài đặt QTS Identity như ứng dụng gốc" : "Install QTS Identity App"}
          </div>
          <p className="mt-0.5 mb-0 text-[11px] leading-relaxed text-[var(--text-secondary)]">
            {deferredPrompt
              ? isVi
                ? "Mở nhanh 1 chạm từ màn hình chính và nhận thông báo phê duyệt tức thì."
                : "Launch in one tap from your home screen with instant approval alerts."
              : isVi
                ? "Trên iPhone/iPad: chạm biểu tượng Chia sẻ (↑) rồi chọn 'Thêm vào MH chính'."
                : "On iOS Safari: tap Share (↑) then choose 'Add to Home Screen'."}
          </p>
          {deferredPrompt && (
            <button
              type="button"
              onClick={() => void handleInstallClick()}
              className="wm-btn-primary mt-2.5 h-9 px-3.5 text-xs"
            >
              {isVi ? "Cài đặt ngay" : "Install now"}
            </button>
          )}
        </div>
        <button
          type="button"
          onClick={handleDismiss}
          aria-label={isVi ? "Đóng gợi ý cài đặt" : "Dismiss install banner"}
          className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border-0 bg-transparent text-[var(--text-muted)] hover:bg-[var(--surface-hover)] hover:text-[var(--text-primary)] cursor-pointer"
        >
          <CloseMarkIcon className="h-4 w-4" />
        </button>
      </div>
    </aside>
  );
}
