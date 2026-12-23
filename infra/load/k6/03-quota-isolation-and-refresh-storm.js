import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const PROFILE = (__ENV.K6_PROFILE || 'smoke').toLowerCase();
const KC_BASE_URL = __ENV.KC_BASE_URL || 'https://login.sso.local';
const REALM = __ENV.REALM || 'cty-b';
const LOGIN_CLIENT_ID = __ENV.LOGIN_CLIENT_ID || 'demo-crm';
const LOGIN_REDIRECT_URI = __ENV.LOGIN_REDIRECT_URI || 'https://crm.sso.local/login/oauth2/code/sso';
const TOKEN_CLIENT_ID = __ENV.TOKEN_CLIENT_ID || '';
const TOKEN_CLIENT_SECRET = __ENV.TOKEN_CLIENT_SECRET || '';

if (!TOKEN_CLIENT_ID || !TOKEN_CLIENT_SECRET) {
  throw new Error('TOKEN_CLIENT_ID and TOKEN_CLIENT_SECRET environment variables are required');
}

const login429Count = new Counter('login_429_count');
const login429RetryAfterRate = new Rate('login_429_retry_after_rate');
const jwks200Rate = new Rate('jwks_200_rate');
const token200Rate = new Rate('token_200_rate');
const sibling200Rate = new Rate('sibling_200_rate');
const unexpected5xx = new Counter('unexpected_5xx');

const isFull = PROFILE === 'full';

// Keep total concurrent connections (login_flood + protected_sibling_zones) strictly < Nginx addr_conn (50)
// so this test cleanly isolates per-zone rate limiting (login_zone vs jwks_zone & refresh_zone).
export const options = {
  insecureSkipTLSVerify: true,
  scenarios: {
    login_flood: {
      executor: 'constant-vus',
      exec: 'loginFlood',
      vus: isFull ? 20 : 15,
      duration: isFull ? '40s' : '15s',
    },
    protected_sibling_zones: {
      executor: 'constant-vus',
      exec: 'protectedSiblingZones',
      startTime: '2s',
      vus: isFull ? 6 : 4,
      duration: isFull ? '38s' : '13s',
    },
  },
  thresholds: {
    login_429_count: ['count>0'],
    login_429_retry_after_rate: ['rate==1'],
    jwks_200_rate: ['rate>=0.98'],
    token_200_rate: ['rate>=0.98'],
    sibling_200_rate: ['rate>=0.98'],
    unexpected_5xx: ['count==0'],
  },
};

function getHeaderCI(headers, name) {
  if (!headers) return '';
  const target = name.toLowerCase();
  for (const key of Object.keys(headers)) {
    if (key.toLowerCase() === target) {
      return String(headers[key] || '');
    }
  }
  return '';
}

export function loginFlood() {
  const authUrl =
    `${KC_BASE_URL}/realms/${REALM}/protocol/openid-connect/auth` +
    `?client_id=${encodeURIComponent(LOGIN_CLIENT_ID)}` +
    `&response_type=code` +
    `&redirect_uri=${encodeURIComponent(LOGIN_REDIRECT_URI)}` +
    `&scope=openid`;

  const res = http.get(authUrl, {
    redirects: 0,
    tags: { kind: 'login_flood' },
    responseCallback: http.expectedStatuses(200, 302, 429),
  });

  if (res.status === 0 || res.status >= 500) {
    unexpected5xx.add(1);
  }
  if (res.status === 429) {
    login429Count.add(1);
    const retryAfter = getHeaderCI(res.headers, 'retry-after').trim();
    login429RetryAfterRate.add(retryAfter.length > 0);
  }
}

export function protectedSiblingZones() {
  const jwksUrl = `${KC_BASE_URL}/realms/${REALM}/protocol/openid-connect/certs`;
  const jwksRes = http.get(jwksUrl, {
    tags: { kind: 'jwks_zone' },
    responseCallback: http.expectedStatuses(200),
  });

  if (jwksRes.status === 0 || jwksRes.status >= 500) {
    unexpected5xx.add(1);
  }
  const jwksOk = jwksRes.status === 200;
  jwks200Rate.add(jwksOk);
  sibling200Rate.add(jwksOk);

  check(jwksRes, {
    'jwks_zone unaffected by login_zone flood (200)': (r) => r.status === 200,
  });

  const tokenUrl = `${KC_BASE_URL}/realms/${REALM}/protocol/openid-connect/token`;
  const tokenRes = http.post(
    tokenUrl,
    {
      grant_type: 'client_credentials',
      client_id: TOKEN_CLIENT_ID,
      client_secret: TOKEN_CLIENT_SECRET,
    },
    {
      tags: { kind: 'refresh_zone' },
      responseCallback: http.expectedStatuses(200),
    }
  );

  if (tokenRes.status === 0 || tokenRes.status >= 500) {
    unexpected5xx.add(1);
  }
  const tokenOk = tokenRes.status === 200;
  token200Rate.add(tokenOk);
  sibling200Rate.add(tokenOk);

  check(tokenRes, {
    'refresh_zone unaffected by login_zone flood (200)': (r) => r.status === 200,
  });

  sleep(0.25);
}
