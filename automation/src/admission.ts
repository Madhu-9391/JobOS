/** Process-local admission control. Holds a slot across asynchronous browser startup and shutdown. */
export class Admission {
  private active = 0;
  constructor(private readonly limit: number) {
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 64) throw new Error('Invalid browser concurrency limit');
  }
  acquire(): (() => void) | undefined {
    if (this.active >= this.limit) return undefined;
    this.active++;
    let released = false;
    return () => { if (!released) { released = true; this.active--; } };
  }
}

/** Reject simultaneous mutations rather than queuing stale clicks or submit requests. */
export class SessionGate {
  private readonly busy = new Set<string>();
  acquire(id: string): (() => void) | undefined {
    if (this.busy.has(id)) return undefined;
    this.busy.add(id);
    let released = false;
    return () => { if (!released) { released = true; this.busy.delete(id); } };
  }
}
export class BrowserCapacityError extends Error {}
