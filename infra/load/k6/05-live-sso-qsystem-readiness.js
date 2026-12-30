import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Rate, Trend } from "k6/metrics";

/**
 * QTS SSO + QSystem Live Production Readiness Stress & Shedding Benchmark.
 *
 * Scenario A (steady_peak):
 *   Measures steady-state p50/p95/p99 latency and throughput across real SSO
 *   (OIDC discovery, Trust Center, Org Discovery, optional client_credentials
 *   RS256 token minting) and QSystem (/api/auth/sso/providers, web edge).
 *
 * Scenario B (edge_overload_shedding):
 *   Deliberately exceeds Nginx login_zone (20r/s burst=40) to prove graceful
 *   HTTP 429 shedding with Retry-After and ZERO HTTP 5xx server failures.
 */

const SSO_BASE = (__ENV.SSO_BASE_URL || "https://sso.qtsgroup.vn").replace(/\/+$/, "");
const QSYSTEM_BASE = (__ENV.QSYSTEM_BASE_URL || "https://qsystem.is-local.org").replace(/\/+$/, "");
const REALM = __ENV.SSO_REALM || "qts";
const DISCOVER_EMAIL = __ENV.DISCOVER_EMAIL || "hoabd@qtsgroup.vn";
const TOKEN_CLIENT_ID = __ENV.TOKEN_CLIENT_ID || "";
const TOKEN_CLIENT_SECRET = __ENV.TOKEN_CLIENT_SECRET || "";
const TOKEN_REALM = __ENV.TOKEN_REALM || "platform";

const unexpected5xx = new Counter("unexpected_5xx_total");
const steadyErrors = new Rate("steady_error_rate");
const ssoDiscoveryMs = new Trend("sso_discovery_ms", true);
const ssoTrustMs = new Trend("sso_trust_status_ms", true);
const ssoTokenMs = new Trend("sso_token_mint_ms", true);
const qsystemProvidersMs = new Trend("qsystem_providers_ms", true);
const shed429Count = new Counter("edge_shed_429_total");
const shedRetryAfterOk = new Rate("edge_shed_retry_after_rate");

export const options = {
  insecureSkipTLSVerify: __ENV.INSECURE_TLS === "true",
  scenarios: {
    steady_peak: {
      executor: "constant-vus",
      vus: Number(__ENV.STEADY_VUS || 12),
      duration: __ENV.STEADY_DURATION || "30s",
      exec: "steadyPeakFlow",
      tags: { scenario: "steady_peak" },
    },
    edge_overload_shedding: {
      executor: "ramping-arrival-rate",
      startTime: __ENV.SPIKE_START_TIME || "33s",
      startRate: 25,
      timeUnit: "1s",
      preAllocatedVUs: 25,
      maxVUs: 60,
      stages: [
        { target: 70, duration: "6s" },
        { target: 90, duration: "9s" },
        { target: 0, duration: "2s" },
      ],
      exec: "edgeOverloadFlow",
      tags: { scenario: "edge_overload_shedding" },
    },
  },
  thresholds: {
    unexpected_5xx_total: ["count==0"],
    steady_error_rate: ["rate<0.01"],
    sso_discovery_ms: ["p(95)<500"],
    sso_trust_status_ms: ["p(95)<500"],
    qsystem_providers_ms: ["p(95)<500"],
    edge_shed_429_total: ["count>0"],
    edge_shed_retry_after_rate: ["rate>0.95"],
  },
};

function track5xx(res) {
  if (res.status >= 500 || res.status === 0) {
    unexpected5xx.add(1);
    return true;
  }
  return false;
}

export function steadyPeakFlow() {
  // 1. OIDC Well-Known Discovery (Keycloak)
  const oidcRes = http.get(
    `${SSO_BASE}/realms/${REALM}/.well-known/openid-configuration`,
    { tags: { endpoint: "sso_oidc_wellknown" } }
  );
  const oidcBad = track5xx(oidcRes) || oidcRes.status !== 200;
  steadyErrors.add(oidcBad ? 1 : 0);
  check(oidcRes, { "oidc well-known 200": (r) => r.status === 200 });

  // 2. SSO Trust Center Public Status (Management API + DB health)
  const trustRes = http.get(`${SSO_BASE}/api/v1/public/trust-status`, {
    tags: { endpoint: "sso_trust_status" },
  });
  ssoTrustMs.add(trustRes.timings.duration);
  const trustBad = track5xx(trustRes) || trustRes.status !== 200;
  steadyErrors.add(trustBad ? 1 : 0);
  check(trustRes, { "trust-status 200": (r) => r.status === 200 });

  // 3. SSO Email/Enterprise Discovery (Management API)
  const discRes = http.post(
    `${SSO_BASE}/api/v1/auth/discover`,
    JSON.stringify({ email: DISCOVER_EMAIL }),
    {
      headers: { "Content-Type": "application/json" },
      tags: { endpoint: "sso_discover" },
    }
  );
  ssoDiscoveryMs.add(discRes.timings.duration);
  const discBad = track5xx(discRes) || discRes.status !== 200;
  steadyErrors.add(discBad ? 1 : 0);
  check(discRes, { "auth discover 200": (r) => r.status === 200 });

  // 4. QSystem SSO Providers API (Caddy -> QSystem API)
  const qsRes = http.get(`${QSYSTEM_BASE}/api/auth/sso/providers`, {
    tags: { endpoint: "qsystem_sso_providers" },
  });
  qsystemProvidersMs.add(qsRes.timings.duration);
  const qsBad = track5xx(qsRes) || qsRes.status !== 200;
  steadyErrors.add(qsBad ? 1 : 0);
  check(qsRes, { "qsystem providers 200": (r) => r.status === 200 });

  // 5. Optional: Real RS256 OIDC Token Minting (Keycloak client_credentials)
  if (TOKEN_CLIENT_ID && TOKEN_CLIENT_SECRET) {
    const tokRes = http.post(
      `${SSO_BASE}/realms/${TOKEN_REALM}/protocol/openid-connect/token`,
      {
        grant_type: "client_credentials",
        client_id: TOKEN_CLIENT_ID,
        client_secret: TOKEN_CLIENT_SECRET,
      },
      { tags: { endpoint: "sso_token_mint" } }
    );
    ssoTokenMs.add(tokRes.timings.duration);
    const tokBad = track5xx(tokRes) || tokRes.status !== 200;
    steadyErrors.add(tokBad ? 1 : 0);
    check(tokRes, { "token mint 200": (r) => r.status === 200 });
  }

  // Pace each VU to stay safely under per-IP Nginx anti-DDoS thresholds during steady_peak
  sleep(0.75);
}

export function edgeOverloadFlow() {
  const res = http.get(
    `${SSO_BASE}/realms/${REALM}/protocol/openid-connect/auth?client_id=qsystem-pilot&response_type=code&scope=openid&code_challenge_method=S256&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&redirect_uri=${encodeURIComponent(
      `${QSYSTEM_BASE}/api/auth/sso/callback`
    )}`,
    {
      redirects: 0,
      tags: { endpoint: "sso_auth_burst" },
    }
  );
  track5xx(res);

  if (res.status === 429) {
    shed429Count.add(1);
    const retryAfter = res.headers["Retry-After"] || res.headers["retry-after"];
    shedRetryAfterOk.add(retryAfter ? 1 : 0);
  }

  check(res, {
    "edge overload returns 200/302/429 (never 5xx)": (r) =>
      r.status === 200 || r.status === 302 || r.status === 429,
  });
}
