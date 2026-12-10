import { defineConfig } from 'vitest/config';
import { svelte, vitePreprocess } from '@sveltejs/vite-plugin-svelte';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = path.dirname(fileURLToPath(import.meta.url));

export default defineConfig({
    // Compiles .svelte for component tests; resolve the browser build of
    // svelte so mount() is available under jsdom.
    plugins: [svelte({ configFile: false, preprocess: vitePreprocess() })],
    test: {
        environment: 'jsdom',
        include: ['src/**/*.test.ts'],
        globals: false,
    },
    resolve: {
        conditions: ['browser'],
        alias: {
            $lib: path.resolve(root, 'src/lib'),
            $components: path.resolve(root, 'src/lib/components'),
            $stores: path.resolve(root, 'src/lib/stores'),
            $api: path.resolve(root, 'src/lib/api'),
            '$app/navigation': path.resolve(root, 'src/test-stubs/app-navigation.ts'),
        },
    },
});
