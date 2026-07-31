# Changelog

## Unreleased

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
