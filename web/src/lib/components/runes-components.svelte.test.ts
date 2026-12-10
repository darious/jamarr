import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushSync, mount, tick, unmount } from 'svelte';
import { writable } from 'svelte/store';

// Behaviour checks for the components whose legacy `$:` blocks became
// effects in the runes migration (#391).

const api = vi.hoisted(() => ({
    fetchPlaylists: vi.fn(),
    addTracksToPlaylist: vi.fn(),
    createPlaylist: vi.fn(),
    setChartOverride: vi.fn(),
    deleteChartOverride: vi.fn(),
}));
vi.mock('$lib/api', () => api);

const player = vi.hoisted(() => ({ playerState: null as any, setVolume: vi.fn() }));
vi.mock('$stores/player', () => player);

import Checkbox from './Checkbox.svelte';
import ChartOverrideModal from './ChartOverrideModal.svelte';
import AddToPlaylistModal from './AddToPlaylistModal.svelte';
import VolumeControl from './VolumeControl.svelte';

let target: HTMLElement;
let component: Record<string, any> | null = null;

function render(Component: any, props: Record<string, any>) {
    component = mount(Component, { target, props });
    flushSync();
    return component;
}

beforeAll(() => {
    // jsdom has no Web Animations API; transitions only need a stub.
    if (!Element.prototype.animate) {
        Element.prototype.animate = function () {
            const animation = {
                cancel() {},
                finished: Promise.resolve(),
                onfinish: null as null | (() => void),
                currentTime: 0,
                playState: 'finished',
            };
            queueMicrotask(() => animation.onfinish?.());
            return animation as unknown as Animation;
        };
    }
});

beforeEach(() => {
    target = document.createElement('div');
    document.body.appendChild(target);
    for (const fn of Object.values(api)) fn.mockReset();
    player.setVolume.mockReset();
});

afterEach(() => {
    if (component) unmount(component);
    component = null;
    target.remove();
});

describe('Checkbox', () => {
    it('toggles, then reports through onclick and onchange', () => {
        const props = $state({ checked: false, label: 'Scan all', onclick: vi.fn(), onchange: vi.fn() });
        const seenAtClick: boolean[] = [];
        props.onclick.mockImplementation(() => seenAtClick.push(props.checked));
        render(Checkbox, props);

        target.querySelector('button')!.click();
        flushSync();

        expect(props.onchange).toHaveBeenCalledWith(true);
        expect(props.onclick).toHaveBeenCalledTimes(1);
        // The callback sees the new value, as the old dispatch("click") did.
        expect(seenAtClick).toEqual([true]);
    });

    it('does nothing when disabled', () => {
        const onchange = vi.fn();
        render(Checkbox, { checked: false, disabled: true, onchange });
        target.querySelector('button')!.click();
        flushSync();
        expect(onchange).not.toHaveBeenCalled();
    });
});

describe('ChartOverrideModal', () => {
    const entry = (overrides: Record<string, unknown> = {}) => ({
        artist: 'A',
        title: 'T',
        overridden: true,
        release_group_mbid: 'rg-1',
        ...overrides,
    });

    it('resets the input to the entry each time it opens', () => {
        const props = $state({ visible: false, entry: entry() as any });
        render(ChartOverrideModal, props);
        expect(target.querySelector('input')).toBeNull();

        props.visible = true;
        flushSync();
        const input = () => target.querySelector('input') as HTMLInputElement;
        expect(input().value).toBe('rg-1');

        input().value = 'typed';
        input().dispatchEvent(new Event('input'));
        flushSync();
        expect(input().value).toBe('typed');

        // A different entry while open resets the field again.
        props.entry = entry({ overridden: false });
        flushSync();
        expect(input().value).toBe('');
    });

    it('calls onsaved and onclose after a successful save', async () => {
        api.setChartOverride.mockResolvedValue(undefined);
        const onsaved = vi.fn();
        const onclose = vi.fn();
        const props = $state({ visible: true, entry: entry() as any, onsaved, onclose });
        render(ChartOverrideModal, props);

        const save = [...target.querySelectorAll('button')].find((b) => b.textContent?.includes('Save'))!;
        save.click();
        await vi.waitFor(() => expect(onsaved).toHaveBeenCalledTimes(1));
        expect(api.setChartOverride).toHaveBeenCalledWith('A', 'T', 'rg-1');
        expect(onclose).toHaveBeenCalledTimes(1);
    });
});

describe('AddToPlaylistModal', () => {
    it('loads playlists once, on first open', async () => {
        api.fetchPlaylists.mockResolvedValue([{ id: 1, name: 'Mix' }]);
        const props = $state({ visible: false, trackIds: [5] });
        render(AddToPlaylistModal, props);
        expect(api.fetchPlaylists).not.toHaveBeenCalled();

        props.visible = true;
        flushSync();
        await vi.waitFor(() => expect(target.textContent).toContain('Mix'));
        expect(api.fetchPlaylists).toHaveBeenCalledTimes(1);

        props.visible = false;
        flushSync();
        props.visible = true;
        flushSync();
        await tick();
        expect(api.fetchPlaylists).toHaveBeenCalledTimes(1);
    });

    it('adds the tracks and reports through onadded/onclose', async () => {
        api.fetchPlaylists.mockResolvedValue([{ id: 7, name: 'Mix' }]);
        api.addTracksToPlaylist.mockResolvedValue(undefined);
        const onadded = vi.fn();
        const onclose = vi.fn();
        const props = $state({ visible: true, trackIds: [5, 6], onadded, onclose });
        render(AddToPlaylistModal, props);

        await vi.waitFor(() => expect(target.textContent).toContain('Mix'));
        const row = [...target.querySelectorAll('button')].find((b) => b.textContent?.includes('Mix'))!;
        row.click();
        await vi.waitFor(() => expect(onadded).toHaveBeenCalledTimes(1));
        expect(api.addTracksToPlaylist).toHaveBeenCalledWith(7, [5, 6]);
        expect(onadded.mock.calls[0][0].playlist.id).toBe(7);
        expect(onclose).toHaveBeenCalledTimes(1);
        // bind:visible is written back.
        expect(props.visible).toBe(false);
    });
});

describe('VolumeControl', () => {
    it('follows the store, ignoring 1% jitter, and falls back to 1% when unknown', () => {
        player.playerState = writable({ volume: 40 });
        render(VolumeControl, {});
        const slider = () => target.querySelector('input[type="range"]') as HTMLInputElement;
        expect(Number(slider().value)).toBeCloseTo(0.4);

        player.playerState.set({ volume: 41 });
        flushSync();
        expect(Number(slider().value)).toBeCloseTo(0.4);

        player.playerState.set({ volume: 70 });
        flushSync();
        expect(Number(slider().value)).toBeCloseTo(0.7);

        player.playerState.set({ volume: null });
        flushSync();
        expect(Number(slider().value)).toBeCloseTo(0.01);
    });

    it('pushes slider input to the store and the API', () => {
        player.playerState = writable({ volume: 20 });
        render(VolumeControl, {});
        const slider = target.querySelector('input[type="range"]') as HTMLInputElement;
        slider.value = '0.55';
        slider.dispatchEvent(new Event('input', { bubbles: true }));
        flushSync();
        expect(player.setVolume).toHaveBeenCalledWith(55);
        let current: any;
        player.playerState.subscribe((s: any) => (current = s))();
        expect(current.volume).toBe(55);
        expect(Number(slider.value)).toBeCloseTo(0.55);
    });
});
