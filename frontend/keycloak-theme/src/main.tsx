import { createRoot } from "react-dom/client";
import { StrictMode } from "react";
import { KcPage } from "./kc.gen";
import "./index.css";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    {window.kcContext ? (
      <KcPage kcContext={window.kcContext} />
    ) : (
      <div className="min-h-screen flex items-center justify-center text-slate-600">
        Enterprise SSO Keycloakify Theme — run inside Keycloak or Vitest.
      </div>
    )}
  </StrictMode>
);
