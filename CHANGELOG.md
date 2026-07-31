# Changelog

## Unreleased

- Punishments and revocations can be requested silently: `PunishmentRequest` and `RevocationRequest`
  take a `broadcast: BroadcastPolicy` (`NORMAL` by default, `SILENT` to suppress the provider's
  public announcement). `Capability` gained a matching `broadcastPolicies` set, so
  `capabilities.supports(request)` and the new `capabilities.supportsSilent(operation)` answer
  whether the active provider can honour it before anything is issued.
- **A silent request is never downgraded into a broadcast.** A provider that cannot suppress its
  announcement reports `Unsupported` (or `Rejected` for a by-reference revocation, which derives no
  capability) and is never called. `ProviderCapabilities.supports(RevocationRequest)` no longer waves
  every by-reference selector through — a silent one is checked against the revoke capability.
- LiteBans issues and undoes silently with the `-s` command flag; AdvancedBan uses the `silent`
  argument of `Punishment.create` and omits the operator on `Punishment#delete`, which is what
  suppresses its un-punish notification; LibertyBans passes `Broadcasting.SILENT` enforcement options
  to both `enactPunishment` and `undoAndGetPunishment`.
- The vanilla and EssentialsX adapters report silence as supported because they never reach a
  broadcasting command path — they write ban lists and Essentials user state directly. Neither can
  produce a public announcement for `NORMAL` either; see `docs/COMPATIBILITY.md`.
- Capability introspection now covers whole requests: `ProviderCapabilities.supports` accepts a
  `PunishmentRequest`, `RevocationRequest`, or `PunishmentQuery`, and `supportedKinds(operation)`
  summarises what a moderation UI may offer. The bridge gates on the same derivation, so a
  pre-check can no longer disagree with the outcome.
- `PaperPunishmentBridge.Builder.preferredProviders(ids)` sets an ordered preference that resolves a
  dedicated-provider conflict without failing when none of the named providers are installed.
- Provider selection no longer depends on `ServiceLoader` order when two adapters share a tier, and
  startup logs name the adapters that were available and the ones skipped as missing or disabled.
- The vanilla adapter reports `Unsupported` for mutes and warnings, rejects revocation selectors
  Paper does not own instead of silently succeeding, and reports revocation counts that reflect the
  bans it actually pardoned.
- The EssentialsX adapter reads and writes Essentials user state on the main thread.

## 2.0.0

- Clean Kotlin rewrite with Java 21 and Paper 1.21.11.
- Typed issue, revoke, query, capability, result, and event APIs.
- LiteBans, AdvancedBan, LibertyBans, EssentialsX, and vanilla adapters.
- Deterministic provider selection and managed lifecycle.
- Kotlin coroutine API plus Java `CompletionStage` facade.
