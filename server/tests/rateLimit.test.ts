import { describe, it } from 'node:test';
import assert from 'node:assert';
import { app } from '../src/app.js';
import { resetRateLimits } from '../src/lib/rateLimit.js';

describe('Rate Limit X-Forwarded-For Trust Tests', () => {
  it('ignores rotating X-Forwarded-For when TRUST_PROXY=false and returns 429 at #61', async () => {
    const prev = process.env.TRUST_PROXY;
    process.env.TRUST_PROXY = 'false';
    resetRateLimits();
    try {
      const statuses: number[] = [];
      for (let i = 1; i <= 65; i++) {
        const res = await app.fetch(
          new Request(`http://localhost:4000/api/youtube/search?q=xff_false_${i}_${Date.now()}`, {
            headers: { 'x-forwarded-for': `203.0.113.${i}` },
          })
        );
        statuses.push(res.status);
      }
      assert.strictEqual(statuses.slice(0, 60).every((s) => s !== 429), true);
      assert.strictEqual(statuses[60], 429);
    } finally {
      if (prev === undefined) delete process.env.TRUST_PROXY;
      else process.env.TRUST_PROXY = prev;
      resetRateLimits();
    }
  });

  it('uses rightmost X-Forwarded-For when TRUST_PROXY=true and returns 429 at #61', async () => {
    const prev = process.env.TRUST_PROXY;
    process.env.TRUST_PROXY = 'true';
    resetRateLimits();
    try {
      const statuses: number[] = [];
      for (let i = 1; i <= 65; i++) {
        const res = await app.fetch(
          new Request(`http://localhost:4000/api/youtube/search?q=xff_true_${i}_${Date.now()}`, {
            headers: { 'x-forwarded-for': `198.51.100.${i}, 192.0.2.50` },
          })
        );
        statuses.push(res.status);
      }
      assert.strictEqual(statuses.slice(0, 60).every((s) => s !== 429), true);
      assert.strictEqual(statuses[60], 429);
    } finally {
      if (prev === undefined) delete process.env.TRUST_PROXY;
      else process.env.TRUST_PROXY = prev;
      resetRateLimits();
    }
  });
});
