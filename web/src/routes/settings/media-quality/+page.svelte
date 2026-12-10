<script lang="ts">
  import { onMount } from "svelte";
  import type { MediaQualitySummary, EntityItem } from "$lib/api";
  import { fetchMediaQualitySummary, fetchMediaQualityItems } from "$lib/api";
  import TabButton from "$lib/components/TabButton.svelte";
  import IconButton from "$lib/components/IconButton.svelte";

  let summary: MediaQualitySummary | null = $state(null);
  let loading = $state(true);
  let error = $state("");

  // Modal State
  let showModal = $state(false);
  let modalTitle = $state("");
  let modalItems: EntityItem[] = $state([]);
  let modalLoading = $state(false);

  async function load() {
    loading = true;
    error = "";
    try {
      summary = await fetchMediaQualitySummary();
    } catch (e: any) {
      error = e?.message || "Failed to load statistics.";
    } finally {
      loading = false;
    }
  }

  async function drillDown(
    category: string,
    filterType: string,
    filterValue?: string,
  ) {
    showModal = true;
    modalLoading = true;
    modalItems = [];

    // Construct title
    let catStr = "";
    if (category === "all") catStr = "All Artists";
    else if (category === "primary") catStr = "Primary Artists";
    else if (category === "album") catStr = "Albums";

    if (filterType === "total") {
      modalTitle = `${catStr} (Total)`;
    } else if (filterType === "background") {
      modalTitle = `${catStr} with Background Art`;
    } else if (filterType === "source") {
      modalTitle = `${catStr} - Source: ${filterValue}`;
    } else if (filterType === "link_type") {
      modalTitle = `${catStr} - Link: ${filterValue}`;
    } else if (filterType === "missing_link_type") {
      modalTitle = `${catStr} - Missing Link: ${filterValue}`;
    }

    try {
      modalItems = await fetchMediaQualityItems(
        category,
        filterType,
        filterValue,
      );
    } catch (e) {
      console.error(e);
      modalTitle += " (Error loading items)";
    } finally {
      modalLoading = false;
    }
  }

  function closeModal() {
    showModal = false;
  }

  onMount(load);
</script>

<div class="min-h-screen bg-surface-1 text-default relative">
  <div class="mx-auto max-w-6xl px-6 py-10 space-y-6">
    <div
      class="flex flex-col gap-3 md:flex-row md:items-center md:justify-between"
    >
      <div>
        <p class="text-sm text-muted">Settings</p>
        <h1 class="text-3xl font-semibold text-default">Library Statistics</h1>
        <p class="text-sm text-subtle">
          Overview of your library metadata and media sources.
        </p>
      </div>
      <div class="flex flex-col items-start gap-3 md:flex-row md:items-center">
        <TabButton onClick={load} disabled={loading}>
          {#if loading}Refreshing...{:else}Refresh{/if}
        </TabButton>
      </div>
    </div>

    {#if error}
      <div
        class="rounded-xl border border-red-500/30 bg-red-500/10 px-4 py-3 text-sm text-red-100"
      >
        {error}
      </div>
    {/if}

    {#if summary}
      <div class="grid gap-6 md:grid-cols-2 lg:grid-cols-3">
        <!-- Artists Stats -->
        <div
          class="md:col-span-2 lg:col-span-2 rounded-2xl border border-subtle bg-surface-2 p-6 backdrop-blur-sm"
        >
          <div class="flex items-center justify-between mb-6">
            <h2 class="text-lg font-semibold text-default">
              Artist Statistics
            </h2>
          </div>

          <div class="grid md:grid-cols-2 gap-8">
            <!-- All Artists Column -->
            <div class="space-y-4">
              <h3
                class="text-sm font-medium text-muted uppercase tracking-wider"
              >
                All Artists
              </h3>
              <div class="flex items-baseline gap-2">
                <button
                  class="text-3xl font-bold text-primary hover:underline"
                  onclick={() => drillDown("all", "total")}
                >
                  {summary.artist_stats.all.total}
                </button>
                <span class="text-sm text-subtle">total</span>
              </div>

              <div class="space-y-2">
                <div
                  class="flex items-center justify-between text-sm text-muted"
                >
                  <span>With background art</span>
                  <button
                    class="font-medium text-default hover:text-primary hover:underline"
                    onclick={() => drillDown("all", "background")}
                  >
                    {summary.artist_stats.all.with_background}
                  </button>
                </div>
              </div>

              <div class="pt-4 border-t border-subtle">
                <p class="text-xs font-medium text-muted mb-3 uppercase">
                  Artwork Source
                </p>
                <div class="space-y-2">
                  {#each Object.entries(summary.artist_stats.all.sources) as [source, count]}
                    <div class="flex items-center justify-between text-sm">
                      <span class="text-muted capitalize">{source}</span>
                      <button
                        class="font-medium bg-surface-3 px-2 py-0.5 rounded-sm text-default hover:bg-primary/20 hover:text-primary transition-colors"
                        onclick={() => drillDown("all", "source", source)}
                      >
                        {count}
                      </button>
                    </div>
                  {/each}
                </div>
              </div>

              <div class="pt-4 border-t border-subtle">
                <p class="text-xs font-medium text-muted mb-3 uppercase">
                  External Links
                </p>
                <div class="space-y-2">
                  {#each Object.entries(summary.artist_stats.all.link_stats) as [type, count]}
                    <div class="flex items-center justify-between text-sm">
                      <span class="text-muted capitalize">{type}</span>
                      <div class="flex gap-2">
                        <button
                          class="font-medium bg-surface-3 px-2 py-0.5 rounded-sm text-default hover:bg-primary/20 hover:text-primary transition-colors"
                          onclick={() => drillDown("all", "link_type", type)}
                          title="View Artists with this link"
                        >
                          {count}
                        </button>
                        <button
                          class="font-medium bg-red-500/10 px-2 py-0.5 rounded-sm text-red-200 hover:bg-red-500/20 hover:text-red-100 transition-colors"
                          onclick={() =>
                            drillDown("all", "missing_link_type", type)}
                          title="View Artists missing this link"
                        >
                          Missing: {summary.artist_stats.all.total - count}
                        </button>
                      </div>
                    </div>
                  {/each}
                </div>
              </div>
            </div>

            <!-- Primary Artists Column -->
            <div class="space-y-4 border-l border-subtle pl-8">
              <h3
                class="text-sm font-medium text-muted uppercase tracking-wider"
              >
                Primary Artists
              </h3>

              <div class="flex items-baseline gap-2">
                <button
                  class="text-3xl font-bold text-primary hover:underline"
                  onclick={() => drillDown("primary", "total")}
                >
                  {summary.artist_stats.primary.total}
                </button>
                <span class="text-sm text-subtle">total</span>
              </div>

              <div class="space-y-2">
                <div
                  class="flex items-center justify-between text-sm text-muted"
                >
                  <span>With background art</span>
                  <button
                    class="font-medium text-default hover:text-primary hover:underline"
                    onclick={() => drillDown("primary", "background")}
                  >
                    {summary.artist_stats.primary.with_background}
                  </button>
                </div>
              </div>

              <div class="pt-4 border-t border-subtle">
                <p class="text-xs font-medium text-muted mb-3 uppercase">
                  Artwork Source
                </p>
                <div class="space-y-2">
                  {#each Object.entries(summary.artist_stats.primary.sources) as [source, count]}
                    <div class="flex items-center justify-between text-sm">
                      <span class="text-muted capitalize">{source}</span>
                      <button
                        class="font-medium bg-surface-3 px-2 py-0.5 rounded-sm text-default hover:bg-primary/20 hover:text-primary transition-colors"
                        onclick={() => drillDown("primary", "source", source)}
                      >
                        {count}
                      </button>
                    </div>
                  {/each}
                </div>
              </div>

              <div class="pt-4 border-t border-subtle">
                <p class="text-xs font-medium text-muted mb-3 uppercase">
                  External Links
                </p>
                <div class="space-y-2">
                  {#each Object.entries(summary.artist_stats.primary.link_stats) as [type, count]}
                    <div class="flex items-center justify-between text-sm">
                      <span class="text-muted capitalize">{type}</span>
                      <div class="flex gap-2">
                        <button
                          class="font-medium bg-surface-3 px-2 py-0.5 rounded-sm text-default hover:bg-primary/20 hover:text-primary transition-colors"
                          onclick={() =>
                            drillDown("primary", "link_type", type)}
                          title="View Artists with this link"
                        >
                          {count}
                        </button>
                        <button
                          class="font-medium bg-red-500/10 px-2 py-0.5 rounded-sm text-red-200 hover:bg-red-500/20 hover:text-red-100 transition-colors"
                          onclick={() =>
                            drillDown("primary", "missing_link_type", type)}
                          title="View Artists missing this link"
                        >
                          Missing: {summary.artist_stats.primary.total - count}
                        </button>
                      </div>
                    </div>
                  {/each}
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- Album Stats -->
        <div
          class="rounded-2xl border border-subtle bg-surface-2 p-6 backdrop-blur-sm space-y-6"
        >
          <div class="flex items-center gap-3 mb-6">
            <div
              class="w-10 h-10 rounded-xl bg-purple-500/20 flex items-center justify-center text-purple-400"
            >
              <svg
                xmlns="http://www.w3.org/2000/svg"
                width="20"
                height="20"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
                ><rect
                  width="18"
                  height="18"
                  x="3"
                  y="3"
                  rx="2"
                  ry="2"
                /><circle cx="12" cy="12" r="5" /><line
                  x1="12"
                  x2="12"
                  y1="12"
                  y2="12.01"
                /></svg
              >
            </div>
            <div>
              <h3 class="font-medium text-default">Album Statistics</h3>
              <p class="text-sm text-muted">Collection quality</p>
            </div>
          </div>

          <div class="space-y-4">
            <div class="flex items-center justify-between">
              <div>
                <div class="text-3xl font-bold text-default">
                  {summary.album_stats.total}
                </div>
                <div class="text-xs text-subtle font-medium uppercase mt-1">
                  Total Albums
                </div>
              </div>
              <TabButton onClick={() => drillDown("album", "total")}>
                View All
              </TabButton>
            </div>

            <div class="h-1 w-full bg-surface-3 rounded-full overflow-hidden">
              <div class="h-full bg-purple-500/50 w-full"></div>
            </div>

            <div class="space-y-2">
              <div class="flex items-center justify-between text-sm text-muted">
                <span>With artwork</span>
                <button
                  class="font-medium text-default hover:text-purple-400 hover:underline"
                  onclick={() => drillDown("album", "artwork", "present")}
                >
                  {summary.album_stats.with_artwork}
                </button>
              </div>
              <div class="flex items-center justify-between text-sm text-muted">
                <span>Missing artwork</span>
                <button
                  class="font-medium text-red-400 hover:text-red-500 hover:underline"
                  onclick={() => drillDown("album", "artwork", "missing")}
                >
                  {summary.album_stats.total - summary.album_stats.with_artwork}
                </button>
              </div>
            </div>

            <div class="pt-4 border-t border-subtle">
              <p class="text-xs font-medium text-muted mb-3 uppercase">
                External Links
              </p>
              <div class="space-y-2">
                {#each Object.entries(summary.album_stats.link_stats) as [type, count]}
                  <div class="flex items-center justify-between text-sm">
                    <span class="text-muted capitalize">{type}</span>
                    <div class="flex gap-2">
                      <button
                        class="font-medium bg-surface-3 px-2 py-0.5 rounded-sm text-default hover:bg-purple-500/20 hover:text-purple-400 transition-colors"
                        onclick={() => drillDown("album", "link_type", type)}
                        title="View Albums with this link"
                      >
                        {count}
                      </button>
                      <button
                        class="font-medium bg-red-500/10 px-2 py-0.5 rounded-sm text-red-200 hover:bg-red-500/20 hover:text-red-100 transition-colors"
                        onclick={() =>
                          drillDown("album", "missing_link_type", type)}
                        title="View Albums missing this link"
                      >
                        Missing: {summary.album_stats.total - count}
                      </button>
                    </div>
                  </div>
                {/each}
              </div>
            </div>
          </div>
        </div>
      </div>
    {:else if !loading}
      <div class="py-12 text-center text-muted">
        <p>No statistics available.</p>
      </div>
    {/if}
  </div>

  <!-- Drill Down Modal -->
  {#if showModal}
    <div
      role="button"
      tabindex="0"
      class="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-xs p-4"
      onclick={closeModal}
      onkeydown={(e) => {
        if (e.target !== e.currentTarget) return;
        if (e.key === "Escape") closeModal();
      }}
    >
      <div
        role="button"
        tabindex="0"
        class="w-full max-w-lg max-h-[80vh] flex flex-col rounded-2xl border border-subtle surface-glass-popover shadow-2xl cursor-default"
        onclick={(e) => e.stopPropagation()}
        onkeydown={(e) => e.stopPropagation()}
      >
        <div
          class="flex items-center justify-between p-4 border-b border-subtle text-default"
        >
          <h3 class="text-lg font-semibold text-default">{modalTitle}</h3>
          <IconButton variant="ghost" onClick={closeModal} title="Close">
            <svg
              xmlns="http://www.w3.org/2000/svg"
              fill="none"
              viewBox="0 0 24 24"
              stroke-width="1.5"
              stroke="currentColor"
              class="w-5 h-5"
            >
              <path
                stroke-linecap="round"
                stroke-linejoin="round"
                d="M6 18L18 6M6 6l12 12"
              />
            </svg>
          </IconButton>
        </div>

        <div class="flex-1 overflow-y-auto p-2">
          {#if modalLoading}
            <div class="p-8 text-center text-muted">Loading items...</div>
          {:else if modalItems.length === 0}
            <div class="p-8 text-center text-muted">No items found.</div>
          {:else}
            <div class="divide-y divide-subtle">
              {#each modalItems as item}
                <a
                  href={item.artist_name
                    ? `/album/${encodeURIComponent(item.artist_name)}/${encodeURIComponent(item.name)}`
                    : `/artist/${encodeURIComponent(item.name)}`}
                  class="flex items-center gap-3 p-2 hover:bg-surface-2 rounded-lg transition-colors group"
                >
                  {#if item.image_url}
                    <img
                      src={item.image_url}
                      alt=""
                      class="w-10 h-10 rounded-full object-cover bg-surface-3"
                    />
                  {:else}
                    <div
                      class="w-10 h-10 rounded-full bg-surface-3 flex items-center justify-center text-xm text-subtle"
                    >
                      ?
                    </div>
                  {/if}
                  <div class="flex flex-col overflow-hidden">
                    <span
                      class="font-medium text-default group-hover:text-primary transition-colors truncate"
                      >{item.name}</span
                    >
                    {#if item.artist_name && item.artist_name !== item.name}
                      <span class="text-xs text-muted truncate"
                        >{item.artist_name}</span
                      >
                    {/if}
                  </div>
                </a>
              {/each}
            </div>
          {/if}
        </div>
        <div class="p-2 border-t border-subtle text-center text-xs text-subtle">
          Showing {modalItems.length} items
        </div>
      </div>
    </div>
  {/if}
</div>
