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

const unexpected5xx = new Counter('unexpected_5xx');
const login429Total = new Counter('login_429_total');
const login429RetryAfterOk = new Rate('login_429_retry_after_ok');
const token200Rate = new Rate('token_200_rate');

const isFull = PROFILE === 'full';

export const options = {
  insecureSkipTLSVerify: true,
  scenarios: {
    login_burst: {
      executor: 'ramping-vus',
      exec: 'loginBurst',
      startVUs: 0,
      stages: isFull
        ? [
            { duration: '10s', target: 30 },
            { duration: '30s', target: 30 },
            { duration: '5s', target: 0 },
          ]
        : [
            { duration: '4s', target: 20 },
            { duration: '8s', target: 20 },
            { duration: '3s', target: 0 },
          ],
      gracefulRampDown: '2s',
    },
    token_spike: {
      executor: 'ramping-vus',
      exec: 'tokenSpike',
      startVUs: 0,
      stages: isFull
        ? [
            { duration: '10s', target: 8 },
            { duration: '30s', target: 8 },
            { duration: '5s', target: 0 },
          ]
        : [
            { duration: '4s', target: 5 },
            { duration: '8s', target: 5 },
            { duration: '3s', target: 0 },
          ],
      gracefulRampDown: '2s',
    },
  },
  thresholds: {
    'http_req_duration{kind:token}': ['p(95)<1500'],
    unexpected_5xx: ['count==0'],
    login_429_total: ['count>0'],
    login_429_retry_after_ok: ['rate==1'],
    token_200_rate: ['rate>=0.98'],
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

export function loginBurst() {
  const authUrl =
    `${KC_BASE_URL}/realms/${REALM}/protocol/openid-connect/auth` +
    `?client_id=${encodeURIComponent(LOGIN_CLIENT_ID)}` +
    `&response_type=code` +
    `&redirect_uri=${encodeURIComponent(LOGIN_REDIRECT_URI)}` +
    `&scope=openid`;

  const res = http.get(authUrl, {
    redirects: 0,
    tags: { kind: 'login' },
    responseCallback: http.expectedStatuses(200, 302, 429),
  });

  if (res.status === 0 || res.status >= 500) {
    unexpected5xx.add(1);
  }
  if (res.status === 429) {
    login429Total.add(1);
    const retryAfter = getHeaderCI(res.headers, 'retry-after').trim();
    login429RetryAfterOk.add(retryAfter.length > 0);
  }

  check(res, {
    'login returns 200/302 or 429 shed': (r) => r.status === 200 || r.status === 302 || r.status === 429,
  });
}

export function tokenSpike() {
  const tokenUrl = `${KC_BASE_URL}/realms/${REALM}/protocol/openid-connect/token`;
  const res = http.post(
    tokenUrl,
    {
      grant_type: 'client_credentials',
      client_id: TOKEN_CLIENT_ID,
      client_secret: TOKEN_CLIENT_SECRET,
    },
    {
      tags: { kind: 'token' },
      responseCallback: http.expectedStatuses(200),
    }
  );

  if (res.status === 0 || res.status >= 500) {
    unexpected5xx.add(1);
  }
  token200Rate.add(res.status === 200);

  check(res, {
    'token endpoint returns 200 with access_token': (r) =>
      r.status === 200 && r.body && r.body.indexOf('access_token') !== -1,
  });

  sleep(0.2);
}
