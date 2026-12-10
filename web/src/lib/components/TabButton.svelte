<script lang="ts">
    import type { Snippet } from "svelte";

    interface Props {
        active?: boolean;
        onClick?: ((e: MouseEvent) => void | Promise<void>) | undefined;
        title?: string;
        className?: string;
        disabled?: boolean;
        type?: "button" | "submit" | "reset";
        children?: Snippet;
        [key: string]: any
    }

    let {
        active = false,
        onClick = undefined,
        title = "",
        className = "",
        disabled = false,
        type = "button",
        children,
        ...rest
    }: Props = $props();

    function handleClick(e: MouseEvent) {
        if (disabled) return;
        if (onClick) {
            onClick(e);
        }
    }
</script>

<button
    {type}
    {disabled}
    class={`px-4 py-2 text-sm font-normal transition-all border-b-2 flex items-center ${
        active
            ? "text-default border-accent"
            : disabled
              ? "text-subtle border-transparent cursor-not-allowed"
              : "text-muted border-transparent hover:text-default hover:border-accent"
    } ${className}`}
    onclick={handleClick}
    {title}
    {...rest}
>
    {@render children?.()}
</button>
