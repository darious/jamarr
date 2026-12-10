<script lang="ts">
  interface Props {
    gainDb?: number | null | undefined;
    mode?: string | null | undefined;
    normalized?: boolean | null | undefined;
    targetLufs?: number | null | undefined;
    tone?: "default" | "overlay";
    compact?: boolean;
  }

  let {
    gainDb = null,
    mode = null,
    normalized = false,
    targetLufs = null,
    tone = "default",
    compact = false
  }: Props = $props();

  let hasGain = $derived(typeof gainDb === "number" && Number.isFinite(gainDb));
  let gainText = $derived(hasGain
    ? `${gainDb > 0 ? "+" : ""}${gainDb.toFixed(1)} dB`
    : "raw");
  let modeLabel = $derived(mode === "album" ? "Album" : mode === "track" ? "Track" : "Gain");
  let label = $derived(compact ? gainText : `${modeLabel} ${gainText}`);
  let title = $derived(hasGain && normalized
    ? `Loudness normalization to ${targetLufs ?? -16} LUFS`
    : "Loudness normalization is not applied");
  let classes =
    $derived(tone === "overlay"
      ? "border-white/20 bg-white/10 text-white/80"
      : "border-subtle bg-surface-2 text-muted");
</script>

<span
  class={`inline-flex h-5 items-center rounded border px-1.5 text-[11px] font-medium tabular-nums ${classes}`}
  title={title}
  aria-label={title}
>
  {label}
</span>
