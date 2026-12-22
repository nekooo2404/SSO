import { i18nBuilder } from "keycloakify/login/i18n";

export const { useI18n } = i18nBuilder
  .withExtraLanguages({
    vi: {
      label: "Tiếng Việt",
      getMessages: () => import("./i18nVi")
    }
  })
  .build();
