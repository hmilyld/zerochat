import express, { type Express } from 'express';
import helmet from 'helmet';
import cors from 'cors';
import rateLimit from 'express-rate-limit';
import { createMessageRouter } from './api/message.ts';
import { createRoomRouter } from './api/room.ts';
import type { Store } from './store.ts';

export interface AppOptions {
  corsOrigin?: string;
  /** 部署在反向代理之后时置 true，限流才能拿到真实客户端 IP。 */
  trustProxy?: boolean;
}

export function createApp(store: Store, options: AppOptions = {}): Express {
  const app = express();

  if (options.trustProxy) {
    app.set('trust proxy', 1);
  }

  const corsOrigin = options.corsOrigin ?? process.env.CORS_ORIGIN ?? 'http://localhost:5173';

  app.use(
    helmet({
      contentSecurityPolicy: false, // CSP belongs on frontend nginx, not JSON API
    }),
  );
  app.use(cors({ origin: corsOrigin }));
  app.use(express.json({ limit: '5mb' }));

  // Rate limiting for read-and-destroy (both GET and POST variants)
  const readLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: 10,
    standardHeaders: true,
    legacyHeaders: false,
    message: { error: '请求过于频繁，请稍后再试' },
    keyGenerator: (req) => req.ip || 'unknown',
  });
  app.use('/api/message/:id', readLimiter);

  // Global rate limit for message/room creation
  const createLimiter = rateLimit({
    windowMs: 60 * 1000,
    max: 30,
    standardHeaders: true,
    legacyHeaders: false,
    message: { error: '请求过于频繁，请稍后再试' },
    keyGenerator: (req) => req.ip || 'unknown',
  });
  app.use('/api/message', createLimiter);
  app.use('/api/room', createLimiter);

  app.use(createRoomRouter(store));
  app.use(createMessageRouter(store));

  app.get('/health', (_req, res) => {
    res.json({ status: 'ok' });
  });

  return app;
}
