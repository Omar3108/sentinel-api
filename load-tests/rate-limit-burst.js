import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

/**
 * Verifies distributed Rate Limiting (Bucket4j + Redis Lettuce) on POST /api/v1/sources/{id}/scan.
 * Default capacity: 5 tokens / 60s per (clientIp, URI).
 *
 * Fires a burst of 15 requests from a fresh synthetic IP (X-Forwarded-For):
 *  - Expects 5 responses with 202 Accepted (+ X-Rate-Limit-Remaining header)
 *  - Expects 10 responses with 429 Too Many Requests (+ Retry-After + RFC 7807 ProblemDetail)
 *
 * Run with Docker (no local k6 required):
 *   docker run --rm -i --add-host=host.docker.internal:host-gateway \
 *     -e BASE_URL=http://host.docker.internal:8081 \
 *     grafana/k6 run - < load-tests/rate-limit-burst.js
 */

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const EXPECTED_CAPACITY = Number(__ENV.SCAN_CAPACITY || 5);
const BURST_TOTAL = Number(__ENV.BURST_TOTAL || 15);

const acceptedCount = new Counter('scan_accepted_202');
const rateLimitedCount = new Counter('scan_rate_limited_429');

export const options = {
  scenarios: {
    burst: {
      executor: 'shared-iterations',
      vus: 5,
      iterations: BURST_TOTAL,
      maxDuration: '30s',
    },
  },
  thresholds: {
    scan_accepted_202: [`count==${EXPECTED_CAPACITY}`],
    scan_rate_limited_429: [`count==${BURST_TOTAL - EXPECTED_CAPACITY}`],
    checks: ['rate==1.0'],
  },
};

export function setup() {
  const payload = JSON.stringify({
    name: `k6-rate-limit-source-${Date.now()}`,
    url: 'https://example.com',
    checkIntervalMinutes: 60,
    filterCriteria: 'Benchmark test source for Bucket4j rate limit verification',
    maxAgeDays: 7,
  });

  const res = http.post(`${BASE_URL}/api/v1/sources`, payload, {
    headers: { 'Content-Type': 'application/json' },
  });

  if (res.status !== 201) {
    throw new Error(`Failed to create test source: HTTP ${res.status} — ${res.body}`);
  }

  const body = res.json();
  // Unique synthetic IP per run so every execution starts with a full Bucket4j bucket
  const oct3 = Math.floor(Math.random() * 200) + 1;
  const oct4 = Math.floor(Math.random() * 200) + 1;
  return {
    sourceId: body.id,
    clientIp: `10.250.${oct3}.${oct4}`,
  };
}

export default function (data) {
  const res = http.post(`${BASE_URL}/api/v1/sources/${data.sourceId}/scan`, null, {
    headers: { 'X-Forwarded-For': data.clientIp },
  });

  if (res.status === 202) {
    acceptedCount.add(1);
    check(res, {
      '202 has X-Rate-Limit-Remaining header': (r) => r.headers['X-Rate-Limit-Remaining'] !== undefined,
    });
  } else if (res.status === 429) {
    rateLimitedCount.add(1);
    check(res, {
      '429 has Retry-After header': (r) => r.headers['Retry-After'] !== undefined,
      '429 returns ProblemDetail JSON': (r) =>
        (r.headers['Content-Type'] || '').includes('application/problem+json'),
    });
  } else {
    check(res, {
      'status is either 202 or 429': () => false,
    });
  }
}
