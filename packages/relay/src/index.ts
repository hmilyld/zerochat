import { createRelay } from './app.ts';

const port = Number(process.env.PORT ?? 3002);
const trustProxy = process.env.TRUST_PROXY === '1';

const relay = createRelay({ trustProxy });

relay.server.listen(port, () => {
  console.log(`[relay] ZC/1 listening on :${port} (trustProxy=${trustProxy})`);
});

const shutdown = (signal: string) => {
  console.log(`[relay] ${signal} received, shutting down`);
  relay
    .close()
    .then(() => process.exit(0))
    .catch((error: unknown) => {
      console.error('[relay] shutdown failed', error);
      process.exit(1);
    });
};

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));
