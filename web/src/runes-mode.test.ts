import { describe, expect, it } from 'vitest';
import { compile } from 'svelte/compiler';

// vite.config.ts compiles everything under src/ with `runes: true`, but
// svelte-check does not apply that hook. Compile each component here the
// same way so legacy syntax (`$:`, `export let`, `on:`, `<slot>`,
// createEventDispatcher) fails the unit tests, not just `vite build`.
const sources = import.meta.glob('/src/**/*.svelte', {
    query: '?raw',
    import: 'default',
    eager: true,
}) as Record<string, string>;

describe('components compile in runes mode', () => {
    it('finds the components', () => {
        expect(Object.keys(sources).length).toBeGreaterThan(30);
    });

    for (const [filename, source] of Object.entries(sources)) {
        it(filename, () => {
            const { warnings } = compile(source, {
                filename,
                runes: true,
                generate: 'client',
            });
            expect(warnings.map((w) => `${w.code}: ${w.message}`)).toEqual([]);
        });
    }
});
