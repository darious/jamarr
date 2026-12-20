import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushSync, mount, unmount } from 'svelte';

// After a metadata scan /api/library/status returns per-stage categories.
// Sorting them in place in the template threw state_unsafe_mutation, which
// replaced the whole page with "Internal Error (500)".

const categories = ['MusicBrainz Core', 'Bio', 'Album Metadata'].map((name) => ({
    name,
    missing: 3,
    searched: 2,
    hits: 1,
    misses: 1,
    success_rate: '33%',
}));

vi.mock('$lib/stores/auth', () => ({ refreshAccessToken: vi.fn(async () => true) }));
vi.mock('$lib/api', () => ({
    fetchWithAuth: vi.fn(async () => ({
        ok: true,
        status: 200,
        json: async () => ({ status: 'Idle', is_running: false, music_path: '/app/music', categories }),
    })),
    fetchArtists: vi.fn(async () => [{ name: 'Cast' }, { name: 'Cast' }]),
    triggerFilesystemScan: vi.fn(),
    triggerMetadataScan: vi.fn(),
    triggerFullScan: vi.fn(),
    triggerPrune: vi.fn(),
    cancelScan: vi.fn(),
    triggerMissingAlbumsScan: vi.fn(),
    triggerOptimize: vi.fn(),
    syncListenbrainz: vi.fn(),
}));

import LibraryPage from './+page.svelte';

let target: HTMLElement;

beforeEach(() => {
    vi.stubGlobal('EventSource', class { close() {} });
    target = document.createElement('div');
    document.body.appendChild(target);
});

afterEach(() => {
    target.remove();
    vi.unstubAllGlobals();
});

describe('library management page', () => {
    it('renders scan categories sorted by name', async () => {
        const page = mount(LibraryPage, { target });
        await vi.waitFor(() => {
            flushSync();
            const names = [...target.querySelectorAll('tbody tr td:first-child')].map((td) =>
                td.textContent?.trim(),
            );
            expect(names).toEqual(['Album Metadata', 'Bio', 'MusicBrainz Core']);
        });
        await unmount(page);
    });
});
