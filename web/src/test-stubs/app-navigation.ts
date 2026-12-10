// Vitest stand-in for SvelteKit's $app/navigation (wired in vitest.config.ts);
// tests vi.mock() it when they need to observe calls.
export async function goto(_url: string | URL, _opts?: unknown): Promise<void> {}
export async function invalidate(_resource: unknown): Promise<void> {}
export async function invalidateAll(): Promise<void> {}
export async function refreshAll(): Promise<void> {}
