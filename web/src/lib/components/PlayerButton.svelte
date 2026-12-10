<script lang="ts">
    import type { Snippet } from "svelte";

    import IconButton from "./IconButton.svelte";

    interface Props {
        onClick?: ((e: MouseEvent) => void | Promise<void>) | undefined;
        variant?: "primary" | "outline";
        size?: "sm" | "md";
        disabled?: boolean;
        title?: string;
        className?: string;
        children?: Snippet;
        [key: string]: any
    }

    let {
        onClick = undefined,
        variant = "outline",
        size = "md",
        disabled = false,
        title = "",
        className = "",
        children,
        ...rest
    }: Props = $props();

    // Map variants to IconButton variants
    const variantMap = {
        primary: "primary" as const,
        outline: "outline" as const,
    };
</script>

<IconButton
    {onClick}
    variant={variantMap[variant]}
    {title}
    className="transition-all {size === 'sm'
        ? 'h-8 w-8'
        : 'h-10 w-10'} {disabled
        ? 'opacity-50 pointer-events-none'
        : ''} {className}"
    {...rest}
>
    {@render children?.()}
</IconButton>
