import { test } from 'node:test';
import assert from 'node:assert/strict';
import { exchange } from '../server/family-relay.js';

test('family relay isolates profiles, expires locations and forgets both sides', async () => {
  const cache = new Map();
  const send = (id, side, packet, now = 0) => exchange(cache, 'Bearer ' + id.repeat(43), { side, packet }, 'test', now);
  const status = 'x'.repeat(60), command = 'y'.repeat(80);
  assert.equal((await send('a','child', status))[1].packet, null);
  assert.equal((await send('b','parent',command))[1].packet, null);
  assert.equal((await send('a','parent',command))[1].packet, status);
  assert.equal((await send('a','child', status))[1].packet, command);
  assert.equal((await send('a','parent',command,120001))[1].packet, null);
  await exchange(cache, 'Bearer ' + 'a'.repeat(43), {side:'child',clear:true}, 'test');
  assert.equal((await send('a','child',status))[1].packet, null);
  assert.equal((await send('a','parent','bad'))[0], 400);
  assert.equal((await exchange(cache,'',{},'test'))[0], 401);
});
