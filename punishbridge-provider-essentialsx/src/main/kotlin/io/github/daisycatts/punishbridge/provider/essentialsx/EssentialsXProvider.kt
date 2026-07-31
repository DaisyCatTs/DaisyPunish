package io.github.daisycatts.punishbridge.provider.essentialsx

import com.earth2me.essentials.Essentials
import com.earth2me.essentials.User
import io.github.daisycatts.punishbridge.BridgeOutcome
import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.Capability
import io.github.daisycatts.punishbridge.DataFidelity
import io.github.daisycatts.punishbridge.DurationMode
import io.github.daisycatts.punishbridge.EventFidelity
import io.github.daisycatts.punishbridge.OperationReceipt
import io.github.daisycatts.punishbridge.ProviderCapabilities
import io.github.daisycatts.punishbridge.ProviderDescriptor
import io.github.daisycatts.punishbridge.ProviderTier
import io.github.daisycatts.punishbridge.PunishmentActor
import io.github.daisycatts.punishbridge.PunishmentDuration
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentOperation
import io.github.daisycatts.punishbridge.PunishmentQuery
import io.github.daisycatts.punishbridge.PunishmentRecord
import io.github.daisycatts.punishbridge.PunishmentReference
import io.github.daisycatts.punishbridge.PunishmentRequest
import io.github.daisycatts.punishbridge.PunishmentScope
import io.github.daisycatts.punishbridge.PunishmentTarget
import io.github.daisycatts.punishbridge.ReceiptStatus
import io.github.daisycatts.punishbridge.RevocationReceipt
import io.github.daisycatts.punishbridge.RevocationRequest
import io.github.daisycatts.punishbridge.RevocationSelector
import io.github.daisycatts.punishbridge.ScopeMode
import io.github.daisycatts.punishbridge.TargetKind
import io.github.daisycatts.punishbridge.paper.AbstractPaperProvider
import io.github.daisycatts.punishbridge.paper.PaperProviderContext
import io.github.daisycatts.punishbridge.paper.ProviderIds
import io.github.daisycatts.punishbridge.paper.vanilla.VanillaProvider
import net.ess3.api.IUser
import net.ess3.api.events.MuteStatusChangeEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import java.time.Instant
import java.util.UUID

public class EssentialsXProvider(
    context: PaperProviderContext,
) : AbstractPaperProvider(context),
    Listener {
    private val essentials: Essentials =
        context.plugin.server.pluginManager
            .getPlugin("Essentials") as? Essentials
            ?: error("EssentialsX plugin is not available")
    private val vanilla: VanillaProvider =
        VanillaProvider(
            context,
            providerId = ProviderIds.ESSENTIALSX,
            providerDisplayName = "EssentialsX",
            providerTier = ProviderTier.FALLBACK,
            providerVersion = essentials.pluginMeta.version,
        )

    override val descriptor: ProviderDescriptor =
        ProviderDescriptor(
            ProviderIds.ESSENTIALSX,
            "EssentialsX",
            EssentialsXProvider::class.java.`package`.implementationVersion ?: "development",
            essentials.pluginMeta.version,
            ProviderTier.FALLBACK,
        )

    override val capabilities: ProviderCapabilities =
        ProviderCapabilities(
            vanilla.capabilities.entries + muteCapabilities(),
        )

    init {
        context.plugin.server.pluginManager
            .registerEvents(this, context.plugin)
    }

    override suspend fun issue(request: PunishmentRequest): BridgeOutcome<OperationReceipt> {
        if (request.kind != PunishmentKind.MUTE) return vanilla.issue(request)
        return runProviderOperation("mute player") {
            val target =
                request.target as? PunishmentTarget.Player
                    ?: return@runProviderOperation BridgeOutcome.Rejected("EssentialsX mutes require a player target")
            val correlationId = correlations.begin(target.uuid.toString())
            val outcome =
                context.onServerThread {
                    // Essentials' user map loads from disk and is not safe to touch off the main thread.
                    val user = essentials.getUser(target.uuid)
                    val timeout =
                        when (val duration = request.duration) {
                            PunishmentDuration.Permanent -> 0L
                            is PunishmentDuration.Temporary ->
                                context.clock
                                    .instant()
                                    .plus(duration.duration)
                                    .toEpochMilli()
                        }
                    val event = MuteStatusChangeEvent(user, request.actor.controller(), true, timeout, request.reason)
                    context.plugin.server.pluginManager
                        .callEvent(event)
                    if (event.isCancelled) return@onServerThread false
                    user.muteReason = request.reason
                    user.isMuted = true
                    user.muteTimeout = timeout
                    true
                }
            if (!outcome) {
                correlations.discard(target.uuid.toString(), correlationId)
                BridgeOutcome.Rejected("EssentialsX mute event was cancelled")
            } else {
                BridgeOutcome.Success(OperationReceipt(descriptor.id, correlationId, ReceiptStatus.APPLIED))
            }
        }
    }

    override suspend fun revoke(request: RevocationRequest): BridgeOutcome<RevocationReceipt> {
        val muteUuid = request.muteTargetUuid() ?: return vanilla.revoke(request)
        return runProviderOperation("unmute player") {
            val correlationId = correlations.begin(muteUuid.toString())
            val outcome =
                context.onServerThread {
                    val user = essentials.getUser(muteUuid)
                    val event =
                        MuteStatusChangeEvent(
                            user,
                            request.actor.controller(),
                            false,
                            user.muteTimeout,
                            request.reason ?: user.muteReason,
                        )
                    context.plugin.server.pluginManager
                        .callEvent(event)
                    if (event.isCancelled) return@onServerThread false
                    user.isMuted = false
                    user.muteTimeout = 0L
                    user.muteReason = null
                    true
                }
            if (!outcome) {
                correlations.discard(muteUuid.toString(), correlationId)
                BridgeOutcome.Rejected("EssentialsX unmute event was cancelled")
            } else {
                BridgeOutcome.Success(RevocationReceipt(descriptor.id, correlationId, 1))
            }
        }
    }

    override suspend fun findActive(query: PunishmentQuery): BridgeOutcome<List<PunishmentRecord>> {
        val wantsMute = PunishmentKind.MUTE in query.kinds
        val otherKinds = query.kinds - PunishmentKind.MUTE
        val records = mutableListOf<PunishmentRecord>()
        if (otherKinds.isNotEmpty()) {
            when (val outcome = vanilla.findActive(query.copy(kinds = otherKinds))) {
                is BridgeOutcome.Success -> records += outcome.value
                else -> return outcome
            }
        }
        if (wantsMute) {
            val target =
                query.target as? PunishmentTarget.Player
                    ?: return BridgeOutcome.Rejected("EssentialsX mute queries require a player target")
            context
                .onServerThread {
                    val user = essentials.getUser(target.uuid)
                    val timeout = user.muteTimeout
                    if (user.isMuted && (timeout <= 0L || timeout > context.clock.millis())) user.toMuteRecord(target) else null
                }?.let { records += it }
        }
        return BridgeOutcome.Success(records)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun onMuteChange(event: MuteStatusChangeEvent) {
        val affected = event.affected
        val target = PunishmentTarget.Player(affected.getUUID(), affected.name)
        val correlationKey = affected.getUUID().toString()
        val record =
            PunishmentRecord(
                descriptor.id,
                PunishmentReference(descriptor.id, "mute:${affected.getUUID()}"),
                PunishmentKind.MUTE,
                target,
                event.controller?.toActor(),
                event.reason,
                null,
                event.timestamp.orElse(null)?.let(Instant::ofEpochMilli),
                PunishmentScope.CurrentServer,
                DataFidelity.PARTIAL,
            )
        if (event.value) {
            emitApplied(record, EventFidelity.AUTHORITATIVE_LOCAL, correlationKey)
        } else {
            emitRevoked(record, EventFidelity.AUTHORITATIVE_LOCAL, correlationKey)
        }
    }

    private fun PunishmentActor.controller(): User? =
        when (this) {
            PunishmentActor.Console -> null
            is PunishmentActor.Player -> essentials.getUser(uuid)
            is PunishmentActor.System -> null
        }

    private fun User.toMuteRecord(target: PunishmentTarget.Player): PunishmentRecord =
        PunishmentRecord(
            descriptor.id,
            PunishmentReference(descriptor.id, "mute:${target.uuid}"),
            PunishmentKind.MUTE,
            target,
            null,
            muteReason,
            null,
            muteTimeout.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            PunishmentScope.CurrentServer,
            DataFidelity.PARTIAL,
        )

    /** The player to unmute, or `null` when the selector is not one of ours and should go to [vanilla]. */
    private fun RevocationRequest.muteTargetUuid(): UUID? =
        when (val selector = selector) {
            is RevocationSelector.ByReference ->
                selector.reference.externalId
                    .takeIf { it.startsWith("mute:") }
                    ?.substringAfter("mute:")
                    ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            is RevocationSelector.ByTarget ->
                if (selector.kind == PunishmentKind.MUTE) (selector.target as? PunishmentTarget.Player)?.uuid else null
        }

    override fun close() {
        HandlerList.unregisterAll(this)
        correlations.clear()
        vanilla.close()
    }

    private companion object {
        /**
         * EssentialsX has no silent flag: the mute broadcast lives in `Commandmute`, which sends it to
         * holders of `essentials.mute.notify`. This adapter never runs that command — it drives the
         * user state and `MuteStatusChangeEvent` directly — so no Essentials announcement is produced
         * either way, and the same holds for the bans and kicks it hands to the vanilla adapter.
         * The flip side is that this adapter cannot announce a mute when [BroadcastPolicy.NORMAL] is
         * asked for; anything a third-party listener chooses to broadcast off that event is its own.
         */
        val eitherPolicy: Set<BroadcastPolicy> = setOf(BroadcastPolicy.NORMAL, BroadcastPolicy.SILENT)

        fun muteCapabilities(): Set<Capability> {
            val durations = setOf(DurationMode.PERMANENT, DurationMode.TEMPORARY)
            return PunishmentOperation.entries
                .map { operation ->
                    Capability(
                        operation,
                        PunishmentKind.MUTE,
                        setOf(TargetKind.PLAYER),
                        durations,
                        setOf(ScopeMode.CURRENT_SERVER),
                        EventFidelity.AUTHORITATIVE_LOCAL,
                        eitherPolicy,
                    )
                }.toSet()
        }
    }
}

private fun IUser.toActor(): PunishmentActor = PunishmentActor.Player(getUUID(), name)
