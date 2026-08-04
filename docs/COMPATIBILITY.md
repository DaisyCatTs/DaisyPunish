# Compatibility and operational contract

PunishBridge 2.0 compiles against Paper 1.21.11 on Java 21 and these provider APIs: LiteBans API 0.6.1, AdvancedBan 2.3.0, LibertyBans 1.1.3, and EssentialsX 2.22.0.

Provider APIs are `compileOnly`. Server owners must install the actual provider plugin. PunishBridge performs no database migration and stores no moderation data.

All database-backed work runs outside the Paper main thread. Paper mutations and console-command dispatch return to the main thread. Operations for the same target are serialized and have a five-second default timeout.

The bridge queries fresh provider state rather than maintaining a cache. Address logs are avoided by default. LiteBans commands are constructed only after request validation and do not accept control characters.

## Silent punishments

`BroadcastPolicy.SILENT` asks the provider to suppress its public announcement. It is never
downgraded: a provider that cannot suppress it is not called at all, and the operation comes back
`Unsupported` (`Rejected` for a by-reference revocation, which derives no capability to report).
Check `capabilities.supports(request)` or `capabilities.supportsSilent(operation)` first.

| Provider | Silent issue | Silent revoke | Mechanism |
| --- | --- | --- | --- |
| LiteBans | yes | yes | the `-s` command flag; the broadcast is limited to `litebans.notify.silent` holders |
| AdvancedBan | yes | yes | the `silent` argument of `Punishment.create`; the undo notification is emitted only for a non-null operator, so a silent undo omits it |
| LibertyBans | yes | yes | `EnforcementOptions.Broadcasting.SILENT` on `enactPunishment` and `undoAndGetPunishment` |
| EssentialsX | yes (structurally) | yes (structurally) | no silent concept exists; the mute broadcast lives in `Commandmute`, and this adapter drives Essentials user state and `MuteStatusChangeEvent` directly instead |
| Vanilla Paper | yes (structurally) | yes (structurally) | no silent concept exists; the adapter writes `BanList` and calls `Player#kick` rather than `/ban` or `/kick`, so nothing is announced |

"Structurally" silent means the adapter has no announcement to suppress — and equally cannot produce
one when `NORMAL` is requested. A kick still emits the ordinary "left the game" quit message on every
provider; it names no reason. What a third-party plugin chooses to broadcast off a provider's own
events is outside PunishBridge's control.

Reasons are interpolated into LiteBans console commands verbatim. A reason containing a LiteBans
command flag token (`-s`, `-p`, …) can therefore influence that command's flag parsing; PunishBridge
validates reasons but does not rewrite them.

Folia, Velocity, BungeeCord, runtime provider switching, and bridge-owned mute enforcement are not supported in 2.0.
