import { describe, it } from 'node:test';
import assert from 'node:assert';
import { app } from '../src/app.js';

describe('Health Endpoint Verification Tests', () => {
  it('GET /health returns 200 with ok true', async () => {
    const res = await app.fetch(new Request('http://localhost:4000/health'));
    assert.strictEqual(res.status, 200);

    const data = await res.json() as any;
    assert.strictEqual(data.ok, true);
  });
});
