import http from 'k6/http';
import encoding from 'k6/encoding';
import { check, sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const PROFILE = (__ENV.K6_PROFILE || 'smoke').toLowerCase();
const CRM_BASE_URL = __ENV.CRM_BASE_URL || 'https://crm.sso.local';
const VALID_BEARER_TOKEN = __ENV.VALID_BEARER_TOKEN || '';
const ISSUER = __ENV.ISSUER || 'https://login.sso.local/realms/cty-b';
const AUDIENCE = __ENV.AUDIENCE || 'demo-crm';

if (!VALID_BEARER_TOKEN) {
  throw new Error('VALID_BEARER_TOKEN environment variable is required');
}

const valid200Rate = new Rate('valid_200_rate');
const storm401Rate = new Rate('storm_401_rate');
const stormTotal = new Counter('storm_total');
const unexpected5xx = new Counter('unexpected_5xx');

const isFull = PROFILE === 'full';
// Precompute a valid base64url dummy RSA-2048 signature (256 bytes of 'A')
const DUMMY_SIG = encoding.b64encode('A'.repeat(256), 'rawurl');

export const options = {
  insecureSkipTLSVerify: true,
  scenarios: {
    valid_api_traffic: {
      executor: 'constant-vus',
      exec: 'validApiTraffic',
      vus: isFull ? 15 : 10,
      duration: isFull ? '45s' : '15s',
    },
    unknown_kid_storm: {
      executor: 'per-vu-iterations',
      exec: 'unknownKidStorm',
      vus: isFull ? 20 : 10,
      iterations: isFull ? 100 : 60, // 600 distinct bogus kids in smoke, 2,000 in full
      maxDuration: isFull ? '45s' : '20s',
    },
  },
  thresholds: {
    'http_req_duration{kind:valid_api}': ['p(95)<250'],
    valid_200_rate: ['rate>=0.99'],
    storm_401_rate: ['rate==1'],
    storm_total: ['count>=500'],
    unexpected_5xx: ['count==0'],
  },
};

function buildUnknownKidJwt(kid) {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = encoding.b64encode(
    JSON.stringify({ alg: 'RS256', typ: 'JWT', kid }),
    'rawurl'
  );
  const payload = encoding.b64encode(
    JSON.stringify({
      iss: ISSUER,
      aud: AUDIENCE,
      sub: 'storm-attacker',
      iat: nowSec - 5,
      exp: nowSec + 300,
      jti: `storm-jti-${kid}`,
      typ: 'Bearer',
    }),
    'rawurl'
  );
  return `${header}.${payload}.${DUMMY_SIG}`;
}

export function validApiTraffic() {
  const res = http.get(`${CRM_BASE_URL}/api/customers`, {
    headers: {
      Authorization: `Bearer ${VALID_BEARER_TOKEN}`,
    },
    tags: { kind: 'valid_api' },
    responseCallback: http.expectedStatuses(200),
  });

  if (res.status === 0 || res.status >= 500) {
    unexpected5xx.add(1);
  }
  valid200Rate.add(res.status === 200);

  check(res, {
    'valid bearer GET /api/customers returns 200': (r) => r.status === 200,
  });

  sleep(0.05);
}

export function unknownKidStorm() {
  const randHex = Math.floor(Math.random() * 1e9).toString(16);
  const randomKid = `k6-storm-v${__VU}-i${__ITER}-${randHex}`;
  const forgedJwt = buildUnknownKidJwt(randomKid);

  const res = http.get(`${CRM_BASE_URL}/api/customers`, {
    headers: {
      Authorization: `Bearer ${forgedJwt}`,
    },
    tags: { kind: 'kid_storm' },
    responseCallback: http.expectedStatuses(401),
  });

  stormTotal.add(1);
  if (res.status === 0 || res.status >= 500) {
    unexpected5xx.add(1);
  }
  storm401Rate.add(res.status === 401);

  check(res, {
    'unknown kid JWT rejected with 401': (r) => r.status === 401,
  });
}
