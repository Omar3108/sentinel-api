import http from 'k6/http';
import { check } from 'k6';
import { Trend } from 'k6/metrics';

/**
 * Benchmarks GET /api/v1/alerts/digest comparing:
 *  1) cache_miss: varies (hours, limit) so requests bypass Redis and hit PostgreSQL.
 *  2) cache_hit:  fixed (hours=24, limit=20) after warmup so requests hit Redis Cache-Aside.
 *
 * Run with Docker (no local k6 required):
 *   docker run --rm -i --add-host=host.docker.internal:host-gateway \
 *     -e BASE_URL=http://host.docker.internal:8081 \
 *     grafana/k6 run - < load-tests/digest-cache-benchmark.js
 */

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';

const cacheMissDuration = new Trend('digest_cache_miss_duration', true);
const cacheHitDuration = new Trend('digest_cache_hit_duration', true);

export const options = {
  scenarios: {
    cache_miss: {
      executor: 'constant-vus',
      vus: 15,
      duration: '15s',
      exec: 'runCacheMiss',
      startTime: '0s',
    },
    cache_hit: {
      executor: 'constant-vus',
      vus: 25,
      duration: '15s',
      exec: 'runCacheHit',
      startTime: '17s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    digest_cache_hit_duration: ['p(95)<50'],
    checks: ['rate>0.99'],
  },
};

export function setup() {
  // Warm up the fixed Redis key (hours=24, limit=20) before cache_hit runs
  const warm = http.get(`${BASE_URL}/api/v1/alerts/digest?hours=24&limit=20`);
  check(warm, {
    'warmup digest returned 200': (r) => r.status === 200,
  });
}

export function runCacheMiss() {
  // Unique (hours, limit) combinations within valid bounds [1..168] x [1..100]
  // to force PostgreSQL reads instead of hitting a single cached key.
  const hours = ((__VU * 31 + __ITER) % 167) + 1;
  const limit = ((__VU * 17 + __ITER) % 99) + 1;
  const res = http.get(`${BASE_URL}/api/v1/alerts/digest?hours=${hours}&limit=${limit}`, {
    tags: { name: 'GET /api/v1/alerts/digest', mode: 'cache_miss' },
  });

  cacheMissDuration.add(res.timings.duration);
  check(res, {
    'cache_miss status is 200': (r) => r.status === 200,
  });
}

export function runCacheHit() {
  const res = http.get(`${BASE_URL}/api/v1/alerts/digest?hours=24&limit=20`, {
    tags: { mode: 'cache_hit' },
  });

  cacheHitDuration.add(res.timings.duration);
  check(res, {
    'cache_hit status is 200': (r) => r.status === 200,
  });
}
