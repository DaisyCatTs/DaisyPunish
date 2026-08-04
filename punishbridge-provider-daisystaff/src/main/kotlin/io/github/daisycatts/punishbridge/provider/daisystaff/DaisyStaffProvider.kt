package io.github.daisycatts.punishbridge.provider.daisystaff

import cat.daisy.daisystaff.api.DaisyResult
import cat.daisy.daisystaff.api.DaisyStaffApi
import cat.daisy.daisystaff.api.PunishmentResult
import io.github.daisycatts.punishbridge.BridgeOutcome
import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.Capability
import io.github.daisycatts.punishbridge.DurationMode
import io.github.daisycatts.punishbridge.EventFidelity
import io.github.daisycatts.punishbridge.OperationReceipt
import io.github.daisycatts.punishbridge.ProviderCapabilities
import io.github.daisycatts.punishbridge.ProviderDescriptor
import io.github.daisycatts.punishbridge.ProviderTier
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentOperation
import io.github.daisycatts.punishbridge.PunishmentQuery
import io.github.daisycatts.punishbridge.PunishmentRecord
import io.github.daisycatts.punishbridge.PunishmentReference
import io.github.daisycatts.punishbridge.PunishmentRequest
import io.github.daisycatts.punishbridge.ReceiptStatus
import io.github.daisycatts.punishbridge.RevocationReceipt
import io.github.daisycatts.punishbridge.RevocationRequest
import io.github.daisycatts.punishbridge.RevocationSelector
import io.github.daisycatts.punishbridge.ScopeMode
import io.github.daisycatts.punishbridge.TargetKind
import io.github.daisycatts.punishbridge.paper.AbstractPaperProvider
import io.github.daisycatts.punishbridge.paper.PaperProviderContext
import java.util.UUID

/**
 * Drives DaisyStaff through its published API.
 *
 * Unlike the LiteBans adapter, which dispatches console commands and can only ever report
 * `Accepted`, DaisyStaff owns its engine and answers synchronously -- so this returns `Success`
 * with [ReceiptStatus.APPLIED] and a real [PunishmentReference] whose external id is DaisyStaff's
 * own punishment UUID, which means a reference round-trips exactly.
 *
 * Everything here goes through `daisystaff-api` and nothing else. That is a constraint worth
 * stating: this module is Apache-2.0 and public, while DaisyStaff is proprietary, so the adapter
 * holds no engine logic and reading it teaches you how to *call* DaisyStaff and nothing about how
 * it works. It also means the API has to be genuinely sufficient for an outside caller, because
 * this one cannot cheat.
 */
public class DaisyStaffProvider(
    context: PaperProviderContext,
) : AbstractPaperProvider(context) {
    override val descriptor: ProviderDescriptor =
        ProviderDescriptor(
            DaisyStaffProviderFactory.DAISYSTAFF_ID,
            "DaisyStaff",
            DaisyStaffProvider::class.java.`package`.implementationVersion ?: "development",
            context.plugin.server.pluginManager
                .getPlugin(DaisyStaffProviderFactory.DAISYSTAFF_PLUGIN)
                ?.pluginMeta
                ?.version,
            ProviderTier.DEDICATED,
        )

    override val capabilities: ProviderCapabilities = ProviderCapabilities(buildCapabilities())

    /**
     * Resolved per call rather than cached.
     *
     * DaisyStaff can be disabled and re-enabled while the consumer stays loaded, and a cached
     * reference would then point at a dead instance whose every call fails for reasons that look
     * nothing like "the plugin restarted".
     */
    private fun api(): DaisyStaffApi? =
        context.plugin.server.servicesManager
            .load(DaisyStaffApi::class.java)

    override suspend fun issue(request: PunishmentRequest): BridgeOutcome<OperationReceipt> =
        runProviderOperation("issue a ${request.kind.name.lowercase()}") {
            val api = api() ?: return@runProviderOperation unavailable()

            // The key is what links a later event back to this request. It is registered before
            // the call and dropped if the call does not take effect, so an event arriving from a
            // staff member acting directly in DaisyStaff is still recognised as EXTERNAL_PROVIDER
            // rather than being mistaken for this one.
            val key = fingerprintOf(request.kind, request.target)
            val correlationId = correlations.begin(key)
            val daisyRequest = request.toDaisyRequest(context.currentServerName)

            when (val result = api.punishments.issue(daisyRequest)) {
                is DaisyResult.Failure -> {
                    correlations.discard(key, correlationId)
                    BridgeOutcome.Failed(descriptor.id, result.message, result.cause)
                }

                is DaisyResult.Success ->
                    when (val outcome = result.value) {
                        // A refusal is an answer, not a failure: DaisyStaff understood the request and
                        // declined it, usually on a permission or a duration ceiling. Reporting it as
                        // Failed would tell the consumer to retry something that will never succeed.
                        is PunishmentResult.Refused -> {
                            correlations.discard(key, correlationId)
                            BridgeOutcome.Rejected(outcome.reason)
                        }

                        is PunishmentResult.Issued -> {
                            val punishment = outcome.punishment
                            val reference = PunishmentReference(descriptor.id, punishment.id.toString())
                            val record = punishment.toRecord(descriptor.id)
                            if (record != null) {
                                emitApplied(record, EventFidelity.AUTHORITATIVE_LOCAL, key)
                            } else {
                                // Nothing will consume the correlation, so leaving it pending would
                                // make the next matching external event look bridge-caused.
                                correlations.discard(key, correlationId)
                            }
                            BridgeOutcome.Success(
                                OperationReceipt(
                                    providerId = descriptor.id,
                                    correlationId = correlationId,
                                    status = ReceiptStatus.APPLIED,
                                    reference = reference,
                                ),
                            )
                        }
                    }
            }
        }

    override suspend fun revoke(request: RevocationRequest): BridgeOutcome<RevocationReceipt> =
        runProviderOperation("revoke a punishment") {
            val api = api() ?: return@runProviderOperation unavailable()

            when (val selector = request.selector) {
                is RevocationSelector.ByReference -> revokeByReference(api, selector, request)
                is RevocationSelector.ByTarget -> revokeByTarget(api, selector, request)
            }
        }

    private suspend fun revokeByReference(
        api: DaisyStaffApi,
        selector: RevocationSelector.ByReference,
        request: RevocationRequest,
    ): BridgeOutcome<RevocationReceipt> {
        val id =
            runCatching { UUID.fromString(selector.reference.externalId) }.getOrNull()
                ?: return BridgeOutcome.Rejected("'${selector.reference.externalId}' is not a DaisyStaff punishment id.")

        return when (val result = api.punishments.revoke(id, request.actor.toDaisyActor(), request.reason)) {
            is DaisyResult.Failure -> BridgeOutcome.Failed(descriptor.id, result.message, result.cause)
            is DaisyResult.Success ->
                when (val outcome = result.value) {
                    is PunishmentResult.Refused -> BridgeOutcome.Rejected(outcome.reason)
                    is PunishmentResult.Issued -> {
                        outcome.punishment.toRecord(descriptor.id)?.let {
                            emitRevoked(it, EventFidelity.AUTHORITATIVE_LOCAL, selector = selector)
                        }
                        BridgeOutcome.Success(
                            RevocationReceipt(descriptor.id, UUID.randomUUID(), revokedCount = 1),
                        )
                    }
                }
        }
    }

    /**
     * Revokes everything of one kind currently in force against a target.
     *
     * The bridge has no by-target revoke in DaisyStaff's API, so this resolves the active set and
     * revokes each. A partial failure reports how many actually went rather than claiming the whole
     * batch succeeded -- `revokedCount` exists precisely so that is expressible.
     */
    private suspend fun revokeByTarget(
        api: DaisyStaffApi,
        selector: RevocationSelector.ByTarget,
        request: RevocationRequest,
    ): BridgeOutcome<RevocationReceipt> {
        val active =
            when (val result = api.punishments.active(selector.target.toDaisyTarget())) {
                is DaisyResult.Failure -> return BridgeOutcome.Failed(descriptor.id, result.message, result.cause)
                is DaisyResult.Success -> result.value.filter { it.type.toKind() == selector.kind }
            }

        if (active.isEmpty()) {
            return BridgeOutcome.Success(RevocationReceipt(descriptor.id, UUID.randomUUID(), revokedCount = 0))
        }

        val actor = request.actor.toDaisyActor()
        var revoked = 0
        active.forEach { punishment ->
            val result = api.punishments.revoke(punishment.id, actor, request.reason)
            if (result is DaisyResult.Success && result.value is PunishmentResult.Issued) {
                revoked++
                punishment.toRecord(descriptor.id)?.let {
                    emitRevoked(it, EventFidelity.AUTHORITATIVE_LOCAL, selector = selector)
                }
            }
        }

        return BridgeOutcome.Success(RevocationReceipt(descriptor.id, UUID.randomUUID(), revokedCount = revoked))
    }

    override suspend fun findActive(query: PunishmentQuery): BridgeOutcome<List<PunishmentRecord>> =
        runProviderOperation("look up active punishments") {
            val api = api() ?: return@runProviderOperation unavailable()

            when (val result = api.punishments.active(query.target.toDaisyTarget())) {
                is DaisyResult.Failure -> BridgeOutcome.Failed(descriptor.id, result.message, result.cause)
                is DaisyResult.Success ->
                    BridgeOutcome.Success(
                        result.value
                            .filter { query.kinds.isEmpty() || it.type.toKind() in query.kinds }
                            .mapNotNull { it.toRecord(descriptor.id) },
                    )
            }
        }

    override fun close() {
        correlations.clear()
    }

    private fun <T> unavailable(): BridgeOutcome<T> =
        BridgeOutcome.Unavailable(
            "DaisyStaff's API is not registered. If DaisyStaff is installed, check that no plugin " +
                "relocated cat.daisy.daisystaff.api while shading.",
        )

    private companion object {
        /**
         * What this provider can do.
         *
         * DaisyStaff supports every operation on every kind, which no other adapter does -- but the
         * declarations are still deliberate rather than blanket:
         *
         * - `KICK` publishes no REVOKE or QUERY: a kick is instantaneous, so there is nothing to
         *   revoke and nothing to find later.
         * - `ADDRESS` targets are published for BAN only. DaisyStaff supports IP-scoped mutes, but
         *   an address-targeted mute means different things to different providers, so promising it
         *   through a neutral abstraction would be promising something inconsistent.
         * - `SILENT` is published because DaisyStaff genuinely suppresses announcements. The bridge
         *   **refuses** rather than downgrades a silent request, so over-declaring here would turn
         *   "could not do it quietly" into "did not do it at all".
         * - Fidelity is AUTHORITATIVE_LOCAL: DaisyStaff owns the data, so its events are the truth
         *   rather than an observation of somebody else's truth.
         */
        fun buildCapabilities(): Set<Capability> {
            val allScopes = setOf(ScopeMode.CURRENT_SERVER, ScopeMode.GLOBAL, ScopeMode.NAMED_SERVER)
            val allBroadcasts = setOf(BroadcastPolicy.NORMAL, BroadcastPolicy.SILENT)
            val bothDurations = setOf(DurationMode.PERMANENT, DurationMode.TEMPORARY)
            val playerTargets = setOf(TargetKind.PLAYER, TargetKind.PLAYER_AND_ADDRESS)
            val banTargets = playerTargets + TargetKind.ADDRESS

            fun capability(
                operation: PunishmentOperation,
                kind: PunishmentKind,
                targets: Set<TargetKind>,
                durations: Set<DurationMode>,
            ) = Capability(
                operation = operation,
                kind = kind,
                targetKinds = targets,
                durationModes = durations,
                scopeModes = allScopes,
                eventFidelity = EventFidelity.AUTHORITATIVE_LOCAL,
                broadcastPolicies = allBroadcasts,
            )

            return buildSet {
                listOf(
                    PunishmentOperation.ISSUE,
                    PunishmentOperation.REVOKE,
                    PunishmentOperation.QUERY,
                    PunishmentOperation.OBSERVE_EXTERNAL,
                ).forEach { operation ->
                    add(capability(operation, PunishmentKind.BAN, banTargets, bothDurations))
                    add(capability(operation, PunishmentKind.MUTE, playerTargets, bothDurations))
                    add(capability(operation, PunishmentKind.WARNING, playerTargets, bothDurations))
                }

                // A kick can be issued and observed, never revoked or queried.
                add(
                    capability(
                        PunishmentOperation.ISSUE,
                        PunishmentKind.KICK,
                        playerTargets,
                        setOf(DurationMode.PERMANENT),
                    ),
                )
                add(
                    capability(
                        PunishmentOperation.OBSERVE_EXTERNAL,
                        PunishmentKind.KICK,
                        playerTargets,
                        setOf(DurationMode.PERMANENT),
                    ),
                )
            }
        }
    }
}
