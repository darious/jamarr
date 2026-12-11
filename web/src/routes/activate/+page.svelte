<script lang="ts">
  // Approve a device (the TV app) that is signing in with a device code.
  // The TV shows a short code and links here as /activate?c=CODE; whoever is
  // signed in on this browser decides whether that device signs in as them.
  import { page } from "$app/state";
  import { untrack } from "svelte";
  import {
    decideDeviceCode,
    lookupDeviceCode,
    type DeviceCodeInfo,
  } from "$lib/api";
  import TabButton from "$lib/components/TabButton.svelte";
  import { currentUser } from "$stores/user";

  type Step = "enter" | "confirm" | "approved" | "denied";

  let code = $state(untrack(() => page.url.searchParams.get("c") ?? ""));
  let step: Step = $state("enter");
  let device: DeviceCodeInfo | null = $state(null);
  let error = $state("");
  let busy = $state(false);
  let looked = false;

  async function lookUp() {
    if (!code.trim()) return;
    busy = true;
    error = "";
    try {
      device = await lookupDeviceCode(code);
      step = "confirm";
    } catch (e: any) {
      error = e?.message || "That code is wrong or has expired.";
    } finally {
      busy = false;
    }
  }

  async function decide(approve: boolean) {
    if (!device) return;
    busy = true;
    error = "";
    try {
      await decideDeviceCode(device.user_code, approve);
      step = approve ? "approved" : "denied";
    } catch (e: any) {
      error = e?.message || "That code is wrong or has expired.";
      step = "enter";
    } finally {
      busy = false;
    }
  }

  // A code in the link (the TV's QR code) is looked up once the user is known.
  $effect(() => {
    if ($currentUser && code && !looked) {
      looked = true;
      untrack(lookUp);
    }
  });

  function since(iso: string): string {
    const seconds = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 1000));
    if (seconds < 60) return "just now";
    const minutes = Math.round(seconds / 60);
    return `${minutes} minute${minutes === 1 ? "" : "s"} ago`;
  }
</script>

<svelte:head>
  <title>Sign in a device · Jamarr</title>
</svelte:head>

<section class="mx-auto flex w-full max-w-lg flex-col gap-6 px-4 py-12">
  <div>
    <p class="text-sm uppercase tracking-wide text-subtle">Devices</p>
    <h1 class="text-3xl font-bold text-default">Sign in a device</h1>
  </div>

  <div class="surface-glass-panel rounded-2xl p-6">
    {#if error}
      <div class="mb-4 rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-sm text-red-100" role="alert">
        {error}
      </div>
    {/if}

    {#if step === "enter"}
      <form class="space-y-4" onsubmit={(e) => { e.preventDefault(); lookUp(); }}>
        <label class="block text-sm text-muted" for="device-code">
          Enter the code shown on your TV
        </label>
        <input
          id="device-code"
          class="input input-bordered w-full bg-white/5 text-center font-mono text-3xl uppercase tracking-[0.3em] text-default"
          autocomplete="off"
          autocapitalize="characters"
          spellcheck="false"
          maxlength="9"
          placeholder="ABC-123"
          bind:value={code}
        />
        <TabButton type="submit" disabled={busy || !code.trim()} className="w-full justify-center">
          {busy ? "Checking…" : "Continue"}
        </TabButton>
      </form>
    {:else if step === "confirm" && device}
      <div class="space-y-5">
        <p class="text-default">
          Sign in this device as
          <strong>{$currentUser?.display_name || $currentUser?.username}</strong>?
        </p>
        {#if !device.same_network}
          <div class="rounded-lg border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-sm text-amber-100" role="alert">
            This code was requested from a different network than this browser
            ({device.ip || "unknown address"}). Don't approve it unless you are
            signing in a device there yourself: someone may have sent you this link
            to get into your account.
          </div>
        {/if}
        <dl class="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
          <dt class="text-subtle">Code</dt>
          <dd class="font-mono text-default">{device.user_code}</dd>
          <dt class="text-subtle">Device says</dt>
          <dd class="text-default">{device.client_name || "(no name)"}</dd>
          {#if device.ip}
            <dt class="text-subtle">Address</dt>
            <dd class="text-default">{device.ip}</dd>
          {/if}
          <dt class="text-subtle">Asked</dt>
          <dd class="text-default">{since(device.created_at)}</dd>
        </dl>
        <p class="text-sm text-muted">
          Approve only if a device in front of you is showing this code right
          now. It gets the same access to your library and history as this
          browser.
        </p>
        <div class="flex gap-3">
          <TabButton active onClick={() => decide(true)} disabled={busy} className="flex-1 justify-center">
            Approve
          </TabButton>
          <TabButton onClick={() => decide(false)} disabled={busy} className="flex-1 justify-center">
            Deny
          </TabButton>
        </div>
      </div>
    {:else if step === "approved"}
      <p class="text-default" role="status">
        Done. {device?.client_name || "Your device"} signs in by itself in a few seconds.
      </p>
    {:else if step === "denied"}
      <p class="text-default" role="status">
        Denied. {device?.client_name || "The device"} was not signed in.
      </p>
    {/if}
  </div>
</section>
