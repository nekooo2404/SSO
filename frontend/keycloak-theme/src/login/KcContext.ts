import type { ExtendKcContext } from "keycloakify/login";

export type KcContextExtension = {
  themeName: "enterprise-sso";
  properties: Record<string, string | undefined>;
};

export type KcContextExtensionPerPage = Record<string, never>;

export type KcContext = ExtendKcContext<KcContextExtension, KcContextExtensionPerPage>;
