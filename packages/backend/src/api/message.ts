import { Router, type Request, type Response } from 'express';
import { randomBase64Url } from '@zerochat/shared';
import type { MessageStore } from '../store.ts';

const MAX_BODY_SIZE = 5 * 1024 * 1024; // 5MB

export function createMessageRouter(store: MessageStore): Router {
  const router = Router();

  router.post('/api/message', async (req: Request, res: Response) => {
    try {
      const { ciphertext, ttl } = req.body as { ciphertext: string; ttl?: number };

      if (!ciphertext || typeof ciphertext !== 'string') {
        res.status(400).json({ error: 'Missing ciphertext' });
        return;
      }

      if (ciphertext.length > MAX_BODY_SIZE) {
        res.status(413).json({ error: 'Message too large' });
        return;
      }

      const id = randomBase64Url(16);
      await store.storeCiphertext(id, ciphertext, ttl);
      res.json({ id });
    } catch (err) {
      console.error('POST /api/message error:', err);
      res.status(500).json({ error: 'Internal server error' });
    }
  });

  router.get('/api/message/:id', async (req: Request, res: Response) => {
    try {
      const id = req.params.id;
      if (typeof id !== 'string' || id.length === 0 || id.length > 64) {
        res.status(400).json({ error: 'Invalid id' });
        return;
      }

      const ciphertext = await store.getAndDeleteCiphertext(id);
      if (!ciphertext) {
        res.status(404).json({ error: '消息已销毁或链接无效' });
        return;
      }

      res.json({ ciphertext });
    } catch (err) {
      console.error('GET /api/message/:id error:', err);
      res.status(500).json({ error: 'Internal server error' });
    }
  });

  // POST variant — immune to browser prefetch
  router.post('/api/message/:id/read', async (req: Request, res: Response) => {
    try {
      const id = req.params.id;
      if (typeof id !== 'string' || id.length === 0 || id.length > 64) {
        res.status(400).json({ error: 'Invalid id' });
        return;
      }

      const ciphertext = await store.getAndDeleteCiphertext(id);
      if (!ciphertext) {
        res.status(404).json({ error: '消息已销毁或链接无效' });
        return;
      }

      res.json({ ciphertext });
    } catch (err) {
      console.error('POST /api/message/:id/read error:', err);
      res.status(500).json({ error: 'Internal server error' });
    }
  });

  return router;
}
