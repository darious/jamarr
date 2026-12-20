import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushSync, mount, unmount } from 'svelte';

// /api/history/stats returns one row per artist MBID, so two artists that
// share a name can both be in the top ten. Keyed by name, they threw
// each_key_duplicate and took the whole page down.

vi.mock('$app/navigation', () => ({ goto: vi.fn(), refreshAll: vi.fn(async () => {}) }));
vi.mock('$stores/player', () => ({ setQueue: vi.fn() }));
vi.mock('$lib/stores/user', async () => {
    const { writable } = await import('svelte/store');
    return { currentUser: writable(null) };
});
vi.mock('$lib/api', () => ({ getArtUrl: (sha1: string) => `/art/${sha1}` }));

import HistoryPage from './+page.svelte';

const artist = (name: string, mbid: string, plays: number) => ({
    artist: name,
    mbid,
    art_sha1: null,
    plays,
});

let target: HTMLElement;

beforeEach(() => {
    vi.stubGlobal(
        'EventSource',
        class {
            addEventListener() {}
            removeEventListener() {}
            close() {}
        },
    );
    vi.stubGlobal(
        'ResizeObserver',
        class {
            observe() {}
            unobserve() {}
            disconnect() {}
        },
    );
    target = document.createElement('div');
    document.body.appendChild(target);
});

afterEach(() => {
    target.remove();
    vi.unstubAllGlobals();
});

describe('history page', () => {
    it('lists two top artists that share a name', async () => {
        const page = mount(HistoryPage, {
            target,
            props: {
                data: {
                    history: [],
                    scope: 'all',
                    source: 'all',
                    range: 'custom',
                    dateFrom: '2026-01-01',
                    dateTo: '2026-01-01',
                    page: 1,
                    stats: {
                        daily: [],
                        artists: [artist('Same Name', 'mbid-a', 47), artist('Same Name', 'mbid-b', 1)],
                        albums: [],
                        tracks: [],
                    },
                },
            },
        });
        flushSync();
        const links = [...target.querySelectorAll('a[href="/artist/Same%20Name"]')];
        expect(links).toHaveLength(2);
        await unmount(page);
    });
});
