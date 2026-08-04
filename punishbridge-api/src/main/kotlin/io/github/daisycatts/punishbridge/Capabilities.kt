package io.github.daisycatts.punishbridge

public enum class PunishmentOperation {
    ISSUE,
    REVOKE,
    QUERY,
    OBSERVE_EXTERNAL,
}

public enum class TargetKind {
    PLAYER,
    ADDRESS,
    PLAYER_AND_ADDRESS,
}

public enum class DurationMode {
    PERMANENT,
    TEMPORARY,
}

public enum class ScopeMode {
    CURRENT_SERVER,
    GLOBAL,
    NAMED_SERVER,
}

public enum class EventFidelity {
    AUTHORITATIVE_LOCAL,
    PARTIAL_LOCAL,
    BRIDGE_ONLY,
}

public enum class ProviderTier {
    DEDICATED,
    FALLBACK,
    SYSTEM,
}

/**
 * Whether the backing punishment plugin announces the operation to the server.
 *
 * [NORMAL] leaves the announcement to the provider's own configuration, which for every dedicated
 * provider means a public broadcast. [SILENT] asks the provider to suppress that public broadcast;
 * staff-only notifications and the provider's own logs are unaffected.
 *
 * A [SILENT] request is never quietly downgraded. When the selected provider cannot suppress the
 * broadcast the request is refused before it reaches the provider, so an automated moderator that
 * must not republish an incident to the players who witnessed it can tell the difference between
 * "punished quietly" and "cannot punish quietly".
 */
public enum class BroadcastPolicy {
    NORMAL,
    SILENT,
}

public data class CapabilityRequest(
    public val operation: PunishmentOperation,
    public val kind: PunishmentKind,
    public val targetKind: TargetKind,
    public val durationMode: DurationMode? = null,
    public val scopeMode: ScopeMode = ScopeMode.CURRENT_SERVER,
    public val broadcast: BroadcastPolicy = BroadcastPolicy.NORMAL,
)

public data class Capability(
    public val operation: PunishmentOperation,
    public val kind: PunishmentKind,
    public val targetKinds: Set<TargetKind>,
    public val durationModes: Set<DurationMode>,
    public val scopeModes: Set<ScopeMode>,
    public val eventFidelity: EventFidelity,
    public val broadcastPolicies: Set<BroadcastPolicy> = setOf(BroadcastPolicy.NORMAL),
) {
    public fun supports(request: CapabilityRequest): Boolean =
        operation == request.operation &&
            kind == request.kind &&
            request.targetKind in targetKinds &&
            (request.durationMode == null || request.durationMode in durationModes) &&
            request.scopeMode in scopeModes &&
            request.broadcast in broadcastPolicies
}

public data class ProviderCapabilities(
    public val entries: Set<Capability>,
) {
    public fun supports(request: CapabilityRequest): Boolean = entries.any { it.supports(request) }

    /**
     * Answers the same question the bridge asks before it delegates [request], so a consumer can
     * decide whether to offer the action at all instead of discovering [BridgeOutcome.Unsupported]
     * after the fact.
     */
    public fun supports(request: PunishmentRequest): Boolean = supports(request.capabilityRequest())

    /**
     * As [supports], for a revocation. Which punishment a reference selector names is only knowable
     * at the provider, so those report `true` — except for a [BroadcastPolicy.SILENT] revocation,
     * where the provider either has a way to suppress the broadcast or it does not.
     */
    public fun supports(request: RevocationRequest): Boolean =
        when (val selector = request.selector) {
            is RevocationSelector.ByReference ->
                request.broadcast == BroadcastPolicy.NORMAL || supportsSilent(PunishmentOperation.REVOKE)
            is RevocationSelector.ByTarget -> supports(selector.capabilityRequest(request.broadcast))
        }

    /** As [supports], for a query. A query is only supported when *every* requested kind is. */
    public fun supports(query: PunishmentQuery): Boolean = query.capabilityRequests().all(::supports)

    /**
     * The punishment kinds this provider can handle for [operation], ignoring target/duration/scope.
     * Intended for building a moderation UI; confirm the exact action with [supports] before acting.
     */
    public fun supportedKinds(operation: PunishmentOperation): Set<PunishmentKind> =
        entries.filter { it.operation == operation }.mapTo(mutableSetOf()) { it.kind }

    /**
     * Whether [operation] can be carried out without a public broadcast for at least one punishment
     * kind. Intended for deciding whether to offer a "silent" toggle at all; confirm the exact
     * action with [supports] before acting.
     */
    public fun supportsSilent(operation: PunishmentOperation): Boolean =
        entries.any { it.operation == operation && BroadcastPolicy.SILENT in it.broadcastPolicies }

    public companion object {
        @JvmField
        public val NONE: ProviderCapabilities = ProviderCapabilities(emptySet())
    }
}

public data class ProviderDescriptor(
    public val id: String,
    public val displayName: String,
    public val bridgeVersion: String,
    public val providerVersion: String?,
    public val tier: ProviderTier,
)

public fun PunishmentTarget.kind(): TargetKind =
    when (this) {
        is PunishmentTarget.Player -> TargetKind.PLAYER
        is PunishmentTarget.Address -> TargetKind.ADDRESS
        is PunishmentTarget.PlayerAndAddress -> TargetKind.PLAYER_AND_ADDRESS
    }

public fun PunishmentDuration.mode(): DurationMode =
    when (this) {
        PunishmentDuration.Permanent -> DurationMode.PERMANENT
        is PunishmentDuration.Temporary -> DurationMode.TEMPORARY
    }

public fun PunishmentScope.mode(): ScopeMode =
    when (this) {
        PunishmentScope.CurrentServer -> ScopeMode.CURRENT_SERVER
        PunishmentScope.Global -> ScopeMode.GLOBAL
        is PunishmentScope.NamedServer -> ScopeMode.NAMED_SERVER
    }

/**
 * The capability this request needs. The bridge gates on exactly this value, so a consumer that
 * pre-checks with it can never be surprised by [BridgeOutcome.Unsupported] at call time.
 */
public fun PunishmentRequest.capabilityRequest(): CapabilityRequest =
    CapabilityRequest(PunishmentOperation.ISSUE, kind, target.kind(), duration.mode(), scope.mode(), broadcast)

/** The capability a by-target revocation needs. Duration is irrelevant when undoing a punishment. */
public fun RevocationSelector.ByTarget.capabilityRequest(broadcast: BroadcastPolicy = BroadcastPolicy.NORMAL): CapabilityRequest =
    CapabilityRequest(PunishmentOperation.REVOKE, kind, target.kind(), null, scope.mode(), broadcast)

/**
 * The capability a revocation needs, or `null` when the selector is a reference only the provider
 * can resolve. Pair a `null` with [ProviderCapabilities.supportsSilent] to gate a silent revocation.
 */
public fun RevocationRequest.capabilityRequest(): CapabilityRequest? =
    when (val value = selector) {
        is RevocationSelector.ByReference -> null
        is RevocationSelector.ByTarget -> value.capabilityRequest(broadcast)
    }

/** The capabilities a query needs — one per requested kind, all of which must be supported. */
public fun PunishmentQuery.capabilityRequests(): Set<CapabilityRequest> =
    kinds.mapTo(mutableSetOf()) { CapabilityRequest(PunishmentOperation.QUERY, it, target.kind(), null, scope.mode()) }
