import http from 'k6/http';
import crypto from 'k6/crypto';
import { check, sleep } from 'k6';
import { Counter, Rate } from 'k6/metrics';

const PROFILE = (__ENV.K6_PROFILE || 'smoke').toLowerCase();
const ADMIN_BASE_URL = __ENV.ADMIN_BASE_URL || 'https://admin.sso.local';
const HRM_TOKEN = __ENV.HRM_TOKEN || '';
const HRM_HMAC_SECRET = __ENV.HRM_HMAC_SECRET || '';
const TENANT_SLUG = __ENV.TENANT_SLUG || 'cty-b';
const RUN_ID = __ENV.RUN_ID || 'k6run';
const EMPLOYEE_PREFIX = __ENV.EMPLOYEE_PREFIX || 'NV-P4L4';

if (!HRM_TOKEN || !HRM_HMAC_SECRET) {
  throw new Error('HRM_TOKEN and HRM_HMAC_SECRET environment variables are required');
}

const acceptedEvents = new Counter('accepted_events');
const throttled429Events = new Counter('throttled_429_events');
const throttled429RetryAfterOk = new Rate('throttled_429_retry_after_ok');
const unexpected5xx = new Counter('unexpected_5xx');

const isFull = PROFILE === 'full';

export const options = {
  insecureSkipTLSVerify: true,
  scenarios: {
    hrm_bulk_burst: {
      executor: 'per-vu-iterations',
      exec: 'hrmBulkBurst',
      vus: isFull ? 15 : 10,
      iterations: isFull ? 10 : 5, // 50 HRM events in smoke, 150 in full
      maxDuration: isFull ? '90s' : '45s',
    },
  },
  thresholds: {
    'http_req_duration{kind:hrm_sync}': ['p(95)<5000'],
    unexpected_5xx: ['count==0'],
    accepted_events: ['count>0'],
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

export function hrmBulkBurst() {
  const vuPad = String(__VU).padStart(2, '0');
  const employeeCode = `${EMPLOYEE_PREFIX}-${RUN_ID}-${vuPad}`;
  const sourceVersion = __ITER + 1;
  const eventType = __ITER === 0 ? 'USER_CREATED' : 'USER_UPDATED';
  const opId = `k6-hrm-${RUN_ID}-v${vuPad}-i${sourceVersion}`;

  const payload = JSON.stringify({
    operationId: opId,
    tenantSlug: TENANT_SLUG,
    employeeCode,
    sourceVersion,
    eventType,
    email: `${employeeCode.toLowerCase()}@cty-b.local`,
    firstName: 'Load',
    lastName: `User ${vuPad} v${sourceVersion}`,
  });

  const signature = `sha256=${crypto.hmac('sha256', HRM_HMAC_SECRET, payload, 'hex')}`;
  const url = `${ADMIN_BASE_URL}/api/v1/hrm/identity-events`;

  let res = null;
  for (let attempt = 0; attempt < 3; attempt++) {
    res = http.post(url, payload, {
      headers: {
        Authorization: `Bearer ${HRM_TOKEN}`,
        'Content-Type': 'application/json',
        'X-HRM-Signature': signature,
        'Idempotency-Key': opId,
      },
      tags: { kind: 'hrm_sync' },
      responseCallback: http.expectedStatuses(200, 429),
    });

    if (res.status === 0 || res.status >= 500) {
      unexpected5xx.add(1);
      break;
    }

    if (res.status === 429) {
      throttled429Events.add(1);
      const retryAfterRaw = getHeaderCI(res.headers, 'retry-after').trim();
      throttled429RetryAfterOk.add(retryAfterRaw.length > 0);
      const parsed = parseInt(retryAfterRaw, 10);
      const waitSec = Number.isFinite(parsed) && parsed > 0 ? Math.min(parsed, 5) : 2;
      sleep(waitSec);
      continue;
    }

    if (res.status === 200) {
      acceptedEvents.add(1);
    }
    break;
  }

  check(res, {
    'HRM event accepted (200) or cleanly throttled (429)': (r) =>
      r !== null && (r.status === 200 || r.status === 429),
  });
}
