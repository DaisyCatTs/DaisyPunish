package io.github.daisycatts.punishbridge.provider.daisystaff

import cat.daisy.daisystaff.api.punishment.Actor
import cat.daisy.daisystaff.api.punishment.Punishment
import cat.daisy.daisystaff.api.punishment.PunishmentRequest
import cat.daisy.daisystaff.api.punishment.PunishmentType
import cat.daisy.daisystaff.api.punishment.Scope
import cat.daisy.daisystaff.api.punishment.Target
import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.DataFidelity
import io.github.daisycatts.punishbridge.PunishmentActor
import io.github.daisycatts.punishbridge.PunishmentDuration
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentRecord
import io.github.daisycatts.punishbridge.PunishmentReference
import io.github.daisycatts.punishbridge.PunishmentScope
import io.github.daisycatts.punishbridge.PunishmentTarget
import java.net.InetAddress

// Translation between the bridge's vocabulary and DaisyStaff's.
//
// Top-level functions rather than methods on the provider, so they can be unit-tested without a
// server -- which is the only way this mapping gets tested at all.
//
// The projection is lossy, deliberately. The bridge has four kinds and no metadata map; DaisyStaff
// has six punishment types, evidence, escalation points, appeals and full history. Nothing here
// tries to smuggle the difference through: records are marked PARTIAL so a consumer knows it is
// seeing a projection, and anyone who wants the whole thing uses daisystaff-api directly.

/**
 * The DaisyStaff type a bridge request means.
 *
 * `BAN` becomes an IP ban when the target carries an address and no player, which is how the bridge
 * expresses one -- there is no `IP_BAN` kind.
 */
internal fun PunishmentKind.toDaisyType(target: PunishmentTarget): PunishmentType =
    when (this) {
        PunishmentKind.BAN -> if (target is PunishmentTarget.Address) PunishmentType.IP_BAN else PunishmentType.BAN
        PunishmentKind.MUTE -> PunishmentType.MUTE
        PunishmentKind.WARNING -> PunishmentType.WARNING
        PunishmentKind.KICK -> PunishmentType.KICK
    }

/**
 * The bridge kind a DaisyStaff punishment projects onto.
 *
 * `IP_BAN` and `BLACKLIST` both surface as `BAN`: the bridge distinguishes them by target rather
 * than by kind, and a blacklist has no equivalent at all. The distinction is lost on purpose, and
 * the record is marked partial because of it.
 */
internal fun PunishmentType.toKind(): PunishmentKind =
    when (this) {
        PunishmentType.BAN, PunishmentType.IP_BAN, PunishmentType.BLACKLIST -> PunishmentKind.BAN
        PunishmentType.MUTE -> PunishmentKind.MUTE
        PunishmentType.WARNING -> PunishmentKind.WARNING
        PunishmentType.KICK -> PunishmentKind.KICK
    }

internal fun PunishmentTarget.toDaisyTarget(): Target =
    when (this) {
        is PunishmentTarget.Player -> Target.Player(uuid, username)
        is PunishmentTarget.Address -> Target.Address(address.hostAddress)
        is PunishmentTarget.PlayerAndAddress -> Target.PlayerAndAddress(uuid, username, address.hostAddress)
    }

internal fun Target.toBridgeTarget(): PunishmentTarget? =
    when (this) {
        is Target.Player -> PunishmentTarget.Player(uuid, username = name.ifBlank { UNKNOWN_NAME })
        is Target.Address -> runCatching { PunishmentTarget.Address(InetAddress.getByName(address)) }.getOrNull()
        is Target.PlayerAndAddress ->
            runCatching {
                PunishmentTarget.PlayerAndAddress(uuid, name.ifBlank { UNKNOWN_NAME }, InetAddress.getByName(address))
            }.getOrNull()
    }

/**
 * The bridge actor a DaisyStaff actor projects onto.
 *
 * Console stays console and a system component stays a system component: the bridge has explicit
 * types for both, and collapsing them into a fake console player is the thing its own design notes
 * warn against.
 */
internal fun Actor.toBridgeActor(): PunishmentActor =
    when (this) {
        is Actor.Console -> PunishmentActor.Console
        is Actor.Player -> PunishmentActor.Player(uuid, name)
        is Actor.System -> PunishmentActor.System(componentName)
    }

internal fun PunishmentActor.toDaisyActor(): Actor =
    when (this) {
        is PunishmentActor.Console -> Actor.Console
        is PunishmentActor.Player -> Actor.Player(uuid, username)
        is PunishmentActor.System -> Actor.System(componentName)
    }

internal fun PunishmentScope.toDaisyScope(currentServer: String): Scope =
    when (this) {
        is PunishmentScope.Global -> Scope.Global
        is PunishmentScope.CurrentServer -> Scope.Server(currentServer)
        is PunishmentScope.NamedServer -> Scope.Server(name)
    }

internal fun Scope.toBridgeScope(): PunishmentScope =
    when (this) {
        is Scope.Global -> PunishmentScope.Global
        is Scope.Server -> PunishmentScope.NamedServer(name)
    }

/** Builds the DaisyStaff request a bridge request means. */
internal fun io.github.daisycatts.punishbridge.PunishmentRequest.toDaisyRequest(currentServer: String): PunishmentRequest =
    PunishmentRequest(
        type = kind.toDaisyType(target),
        target = target.toDaisyTarget(),
        actor = actor.toDaisyActor(),
        reason = reason,
        duration = (duration as? PunishmentDuration.Temporary)?.duration,
        scope = scope.toDaisyScope(currentServer),
        silent = broadcast == BroadcastPolicy.SILENT,
    )

/**
 * Projects a DaisyStaff punishment onto a bridge record.
 *
 * Always [DataFidelity.PARTIAL]. Evidence, escalation points, appeals and the blacklist/IP-ban
 * distinction have no representation here, and claiming COMPLETE would tell a consumer it was
 * seeing everything.
 */
internal fun Punishment.toRecord(providerId: String): PunishmentRecord? {
    val bridgeTarget = target.toBridgeTarget() ?: return null
    return PunishmentRecord(
        providerId = providerId,
        reference = PunishmentReference(providerId, id.toString()),
        kind = type.toKind(),
        target = bridgeTarget,
        actor = actor.toBridgeActor(),
        reason = reason,
        startsAt = issuedAt,
        expiresAt = expiresAt,
        scope = scope.toBridgeScope(),
        fidelity = DataFidelity.PARTIAL,
    )
}

/**
 * A stable string identifying an operation, so an event arriving back from DaisyStaff can be
 * recognised as one the bridge caused rather than one a staff member issued directly.
 */
internal fun fingerprintOf(
    kind: PunishmentKind,
    target: PunishmentTarget,
): String {
    val targetPart =
        when (target) {
            is PunishmentTarget.Player -> target.uuid.toString()
            is PunishmentTarget.Address -> target.address.hostAddress
            is PunishmentTarget.PlayerAndAddress -> "${target.uuid}|${target.address.hostAddress}"
        }
    return "${kind.name}:$targetPart"
}

private const val UNKNOWN_NAME = "unknown"
