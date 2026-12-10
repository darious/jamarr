import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushSync, mount, unmount } from 'svelte';

// Smoke test for the two player components, whose many `$:` blocks became
// effects in the runes migration (#391): they mount, follow store changes
// and unmount without throwing or looping.

vi.mock('$app/navigation', () => ({ goto: vi.fn() }));
vi.mock('$lib/api', () => ({
    fetchWithAuth: vi.fn(async () => ({ ok: true, status: 200, json: async () => ({}) })),
    getStreamUrlInfo: vi.fn(async () => ({ url: 'about:blank', stream_quality: 'original' })),
    getArtUrl: (sha1: string, size?: number) => `/art/${sha1}${size ? `?s=${size}` : ''}`,
    fetchPlaylists: vi.fn(async () => []),
    addTracksToPlaylist: vi.fn(),
    createPlaylist: vi.fn(),
}));

import type { Track } from '$lib/api';
import { nowPlayingVisible, playerState } from '$stores/player';
import PlayerBar from './PlayerBar.svelte';
import NowPlayingOverlay from './NowPlayingOverlay.svelte';

const track = (id: number): Track => ({
    id,
    path: `/music/${id}.flac`,
    title: `Track ${id}`,
    artist: 'Artist',
    album: 'Album',
    album_artist: null,
    track_no: id,
    disc_no: 1,
    date: null,
    duration_seconds: 200,
    art_sha1: null,
    codec: null,
    bitrate: null,
    sample_rate_hz: null,
    bit_depth: null,
});

let target: HTMLElement;
let errors: unknown[];

beforeAll(() => {
    // jsdom implements neither media playback nor Web Animations.
    HTMLMediaElement.prototype.play = vi.fn(async () => {});
    HTMLMediaElement.prototype.pause = vi.fn();
    HTMLMediaElement.prototype.load = vi.fn();
    if (!Element.prototype.animate) {
        Element.prototype.animate = function () {
            const animation = { cancel() {}, finished: Promise.resolve(), onfinish: null as null | (() => void) };
            queueMicrotask(() => animation.onfinish?.());
            return animation as unknown as Animation;
        };
    }
});

beforeEach(() => {
    target = document.createElement('div');
    document.body.appendChild(target);
    errors = [];
    vi.spyOn(console, 'error').mockImplementation((...args) => errors.push(args));
    playerState.set({
        renderers: [{ udn: 'local:web', name: 'Browser', type: 'local' }],
        renderer: 'upnp:remote',
        queue: [],
        current_index: -1,
        is_playing: false,
        position_seconds: 0,
        volume: 30,
        repeatMode: 'off',
    });
    nowPlayingVisible.set(false);
});

afterEach(() => {
    vi.restoreAllMocks();
    target.remove();
});

function exercise() {
    playerState.update((s) => ({ ...s, queue: [track(1), track(2), track(3)], current_index: 0 }));
    flushSync();
    playerState.update((s) => ({ ...s, is_playing: true, position_seconds: 12 }));
    flushSync();
    nowPlayingVisible.set(true);
    flushSync();
    playerState.update((s) => ({ ...s, current_index: 1, position_seconds: 0, volume: 55 }));
    flushSync();
    playerState.update((s) => ({ ...s, current_index: 2, position_seconds: 199, is_playing: true }));
    flushSync();
    playerState.update((s) => ({ ...s, is_playing: false, position_seconds: 199.5 }));
    flushSync();
    playerState.update((s) => ({ ...s, queue: [], current_index: -1 }));
    flushSync();
}

describe('player components under runes', () => {
    // First: PlayerBar never removes its window listeners, so a later
    // jamarr:play-local would also reach the instances unmounted before it.
    it('PlayerBar on the local renderer auto-resumes and arms without errors', async () => {
        playerState.update((s) => ({ ...s, renderer: 'local:web' }));
        const component = mount(PlayerBar, { target });
        flushSync();
        exercise();
        await new Promise((resolve) => setTimeout(resolve, 0));
        flushSync();
        unmount(component);
        expect(errors).toEqual([]);
    });

    it('PlayerBar follows the store without errors', () => {
        const component = mount(PlayerBar, { target });
        flushSync();
        exercise();
        expect(target.textContent).toBeTruthy();
        unmount(component);
        expect(errors).toEqual([]);
    });

    it('NowPlayingOverlay follows the store and auto-closes after the last track', () => {
        const component = mount(NowPlayingOverlay, { target });
        flushSync();
        exercise();
        // is_playing went false within 2 s of the end of the last track.
        let visible = true;
        nowPlayingVisible.subscribe((v) => (visible = v))();
        expect(visible).toBe(false);
        unmount(component);
        expect(errors).toEqual([]);
    });
});
