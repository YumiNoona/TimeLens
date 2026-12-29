import { getCache } from '@vercel/functions';
import { exchange } from '../server/family-relay.js';

export default async function handler(req, res) {
  res.setHeader('Cache-Control', 'private, no-store');
  if (req.method !== 'POST') return res.status(405).end();
  if (!req.headers['content-type']?.startsWith('application/json')) return res.status(415).end();
  if (Number(req.headers['content-length']) > 26000) return res.status(413).end();
  try {
    const [status, body] = await exchange(getCache({ namespace: 'family-v1' }),
      req.headers.authorization, req.body, req.headers['x-vercel-forwarded-for'] || req.socket?.remoteAddress || 'unknown');
    return res.status(status).json(body);
  } catch {
    return res.status(503).json({ error: 'Sync unavailable' });
  }
}
