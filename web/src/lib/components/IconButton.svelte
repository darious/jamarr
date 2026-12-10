<script lang="ts">
    import type { Snippet } from "svelte";

    interface Props {
        variant?: "primary" | "outline" | "ghost";
        title?: string;
        onClick?: ((e: MouseEvent) => void | Promise<void>) | undefined;
        size?: "sm" | "md";
        stopPropagation?: boolean;
        className?: string;
        children?: Snippet;
    }

    let {
        variant = "outline",
        title = "",
        onClick = undefined,
        size = "md",
        stopPropagation = false,
        className = "",
        children
    }: Props = $props();

    function handleClick(e: MouseEvent) {
        if (stopPropagation) {
            e.stopPropagation();
        }
        onClick?.(e);
    }
</script>

<button
    class="btn btn-{variant} {size === 'sm'
        ? 'btn-sm'
        : ''} pointer-events-auto {className}"
    {title}
    onclick={handleClick}
>
    {@render children?.()}
</button>
