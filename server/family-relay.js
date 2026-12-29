import { createHash } from 'node:crypto';

const hash = value => createHash('sha256').update(value).digest('hex');
const lifetime = { child: 120, parent: 1800 };

// A bounded last-value relay. Devices own durable state and authenticate the
// encrypted envelopes. No account search, inbox enumeration or history API.
export async function exchange(cache, authorization, body, ip, now = Date.now()) {
  if (typeof authorization !== 'string' || !/^Bearer [A-Za-z0-9_-]{43}$/.test(authorization))
    return [401, { error: 'Pairing required' }];
  const { side, packet, clear } = body || {};
  if (!['parent', 'child'].includes(side) ||
      (clear !== true && (typeof packet !== 'string' || !/^[A-Za-z0-9_-]{40,24000}$/.test(packet))))
    return [400, { error: 'Invalid envelope' }];

  const key = hash(authorization);
  const own = key + side;
  const peer = key + (side === 'parent' ? 'child' : 'parent');
  // Per-IP burst control is best effort. Cache entries may be evicted.
  const bucket = 'rate' + hash(ip + ':' + Math.floor(now / 60000));
  const count = Number(await cache.get(bucket) || 0);
  if (count >= 180) return [429, { error: 'Retry later' }];
  await cache.set(bucket, count + 1, { ttl: 65, name: '' });
  if (clear === true) {
    await Promise.all([cache.delete(own), cache.delete(peer)]);
    return [200, { cleared: true }];
  }
  const [other] = await Promise.all([
    cache.get(peer),
    cache.set(own, { packet, expires: now + lifetime[side] * 1000 }, { ttl: lifetime[side], name: '' })
  ]);
  return [200, { packet: other?.expires > now ? other.packet : null }];
}
