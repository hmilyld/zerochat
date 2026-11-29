/**
 * 进程内滑动窗口限流。
 *
 * 存在的理由不是"防刷"，而是 8 位码的安全性本身：房间码只有一个百万量级的
 * 空间，如果允许高频猜码，任何加密都白搭。见 `docs/PROTOCOL.md` §7。
 */
export class SlidingWindowLimiter {
  private readonly hits = new Map<string, number[]>();

  constructor(
    private readonly limit: number,
    private readonly windowMs: number,
  ) {}

  take(key: string): { allowed: boolean; retryAfterSec: number } {
    const now = Date.now();
    const cutoff = now - this.windowMs;
    const recent = (this.hits.get(key) ?? []).filter((t) => t > cutoff);

    if (recent.length >= this.limit) {
      const oldest = recent[0] ?? now;
      const retryAfterSec = Math.max(1, Math.ceil((oldest + this.windowMs - now) / 1000));
      this.hits.set(key, recent);
      return { allowed: false, retryAfterSec };
    }

    recent.push(now);
    this.hits.set(key, recent);
    return { allowed: true, retryAfterSec: 0 };
  }

  /** 供测试与运维使用：清空所有计数。 */
  reset(): void {
    this.hits.clear();
  }
}
