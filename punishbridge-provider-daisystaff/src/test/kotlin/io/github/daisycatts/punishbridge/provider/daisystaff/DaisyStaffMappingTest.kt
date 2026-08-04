package io.github.daisycatts.punishbridge.provider.daisystaff

import cat.daisy.daisystaff.api.punishment.Actor
import cat.daisy.daisystaff.api.punishment.Punishment
import cat.daisy.daisystaff.api.punishment.PunishmentType
import cat.daisy.daisystaff.api.punishment.Scope
import cat.daisy.daisystaff.api.punishment.Target
import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.DataFidelity
import io.github.daisycatts.punishbridge.PunishmentActor
import io.github.daisycatts.punishbridge.PunishmentDuration
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentRequest
import io.github.daisycatts.punishbridge.PunishmentScope
import io.github.daisycatts.punishbridge.PunishmentTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The mapping between the bridge's vocabulary and DaisyStaff's.
 *
 * A mistake here does not throw. It quietly issues a different punishment than the one that was
 * asked for, or reports a ban as a mute, so every branch is checked rather than the common ones.
 */
class DaisyStaffMappingTest {
    private val victim = UUID.randomUUID()
    private val staff = UUID.randomUUID()
    private val now = Instant.parse("2026-08-04T12:00:00Z")
    private val address: InetAddress = InetAddress.getByName("203.0.113.5")

    // --- kinds ------------------------------------------------------------------------------

    @Test
    fun `a ban against a player is a ban`() {
        assertEquals(
            PunishmentType.BAN,
            PunishmentKind.BAN.toDaisyType(PunishmentTarget.Player(victim, "Alice")),
        )
    }

    @Test
    fun `a ban against an address is an ip ban`() {
        // The bridge has no IP_BAN kind; it expresses one as BAN plus an address target.
        assertEquals(
            PunishmentType.IP_BAN,
            PunishmentKind.BAN.toDaisyType(PunishmentTarget.Address(address)),
        )
    }

    @Test
    fun `every bridge kind maps to a daisystaff type`() {
        PunishmentKind.entries.forEach { kind ->
            val mapped = kind.toDaisyType(PunishmentTarget.Player(victim, "Alice"))
            assertEquals(kind, mapped.toKind(), "$kind did not round-trip")
        }
    }

    @Test
    fun `ip ban and blacklist both project onto ban`() {
        // The distinction has no representation in a neutral abstraction, which is why the records
        // this adapter emits are marked PARTIAL.
        assertEquals(PunishmentKind.BAN, PunishmentType.IP_BAN.toKind())
        assertEquals(PunishmentKind.BAN, PunishmentType.BLACKLIST.toKind())
    }

    // --- targets ----------------------------------------------------------------------------

    @Test
    fun `targets round-trip`() {
        val player = PunishmentTarget.Player(victim, "Alice")
        assertEquals(player, player.toDaisyTarget().toBridgeTarget())

        val addr = PunishmentTarget.Address(address)
        assertEquals(addr, addr.toDaisyTarget().toBridgeTarget())

        val both = PunishmentTarget.PlayerAndAddress(victim, "Alice", address)
        assertEquals(both, both.toDaisyTarget().toBridgeTarget())
    }

    @Test
    fun `a player target with a blank name still produces a valid bridge target`() {
        // The bridge validates usernames, so an empty one would throw on construction. A stored
        // punishment from before a name was recorded must not take the whole lookup down with it.
        val mapped = Target.Player(victim, "").toBridgeTarget()

        assertTrue(mapped is PunishmentTarget.Player)
        assertTrue((mapped as PunishmentTarget.Player).username.isNotBlank())
    }

    @Test
    fun `an unparseable address maps to null rather than throwing`() {
        assertNull(Target.Address("not an address at all").toBridgeTarget())
    }

    // --- actors -----------------------------------------------------------------------------

    @Test
    fun `console stays console`() {
        assertEquals(PunishmentActor.Console, Actor.Console.toBridgeActor())
        assertEquals(Actor.Console, PunishmentActor.Console.toDaisyActor())
    }

    @Test
    fun `a system component stays a system component`() {
        // Collapsing this into a fake console player is exactly what the bridge's own design notes
        // warn against: "DaisyFilter did it" is a real answer and "console did it" is not.
        val mapped = Actor.System("DaisyFilter").toBridgeActor()

        assertEquals(PunishmentActor.System("DaisyFilter"), mapped)
        assertNotEquals(PunishmentActor.Console, mapped)
    }

    @Test
    fun `a player actor round-trips with its uuid`() {
        val actor = Actor.Player(staff, "Daisy")

        assertEquals(actor, actor.toBridgeActor().toDaisyActor())
    }

    // --- scope ------------------------------------------------------------------------------

    @Test
    fun `current server scope resolves to the named server`() {
        assertEquals(Scope.Server("survival"), PunishmentScope.CurrentServer.toDaisyScope("survival"))
    }

    @Test
    fun `global scope stays global`() {
        assertEquals(Scope.Global, PunishmentScope.Global.toDaisyScope("survival"))
        assertEquals(PunishmentScope.Global, Scope.Global.toBridgeScope())
    }

    @Test
    fun `a named server survives both directions`() {
        assertEquals(Scope.Server("skyblock"), PunishmentScope.NamedServer("skyblock").toDaisyScope("survival"))
        assertEquals(PunishmentScope.NamedServer("skyblock"), Scope.Server("skyblock").toBridgeScope())
    }

    // --- requests ---------------------------------------------------------------------------

    @Test
    fun `a permanent request has no duration`() {
        val request =
            PunishmentRequest(
                kind = PunishmentKind.BAN,
                target = PunishmentTarget.Player(victim, "Alice"),
                reason = "Cheating",
                duration = PunishmentDuration.Permanent,
            )

        // null is DaisyStaff's only representation of permanent; a sentinel here would become a
        // ban that expired in the past.
        assertNull(request.toDaisyRequest("survival").duration)
    }

    @Test
    fun `a temporary request keeps its duration`() {
        val request =
            PunishmentRequest(
                kind = PunishmentKind.MUTE,
                target = PunishmentTarget.Player(victim, "Alice"),
                reason = "Spam",
                duration = PunishmentDuration.Temporary(Duration.ofHours(2)),
            )

        assertEquals(Duration.ofHours(2), request.toDaisyRequest("survival").duration)
    }

    @Test
    fun `a silent request stays silent`() {
        val request =
            PunishmentRequest(
                kind = PunishmentKind.BAN,
                target = PunishmentTarget.Player(victim, "Alice"),
                reason = "Cheating",
                broadcast = BroadcastPolicy.SILENT,
            )

        // The bridge refuses rather than downgrades a silent request, so losing the flag here would
        // turn "could not do it quietly" into "did it loudly".
        assertTrue(request.toDaisyRequest("survival").silent)
    }

    @Test
    fun `a normal request is not silent`() {
        val request =
            PunishmentRequest(
                kind = PunishmentKind.BAN,
                target = PunishmentTarget.Player(victim, "Alice"),
                reason = "Cheating",
            )

        assertTrue(!request.toDaisyRequest("survival").silent)
    }

    // --- records ----------------------------------------------------------------------------

    private fun punishment(
        type: PunishmentType = PunishmentType.BAN,
        target: Target = Target.Player(victim, "Alice"),
        expiresAt: Instant? = null,
    ) = Punishment(
        id = UUID.randomUUID(),
        type = type,
        target = target,
        actor = Actor.Player(staff, "Daisy"),
        reason = "Cheating",
        issuedAt = now,
        expiresAt = expiresAt,
        scope = Scope.Global,
        serverIssuedOn = "survival",
    )

    @Test
    fun `a record carries a reference whose external id is the punishment id`() {
        val p = punishment()

        val record = p.toRecord("daisystaff")

        assertEquals(p.id.toString(), record?.reference?.externalId)
        assertEquals("daisystaff", record?.reference?.providerId)
    }

    @Test
    fun `records are marked partial`() {
        // Evidence, escalation points, appeals and the blacklist distinction have no representation
        // here. Claiming COMPLETE would tell a consumer it was seeing everything.
        assertEquals(DataFidelity.PARTIAL, punishment().toRecord("daisystaff")?.fidelity)
    }

    @Test
    fun `a permanent punishment has no expiry in its record`() {
        assertNull(punishment(expiresAt = null).toRecord("daisystaff")?.expiresAt)
    }

    @Test
    fun `a temporary punishment keeps its expiry`() {
        val expiry = now.plusSeconds(3600)

        assertEquals(expiry, punishment(expiresAt = expiry).toRecord("daisystaff")?.expiresAt)
    }

    @Test
    fun `a punishment whose target cannot be expressed produces no record`() {
        val broken = punishment(target = Target.Address("not an address"))

        // Better to omit one row than to fail an entire lookup.
        assertNull(broken.toRecord("daisystaff"))
    }

    // --- correlation ------------------------------------------------------------------------

    @Test
    fun `a fingerprint is stable for the same kind and target`() {
        val target = PunishmentTarget.Player(victim, "Alice")

        assertEquals(
            fingerprintOf(PunishmentKind.BAN, target),
            fingerprintOf(PunishmentKind.BAN, target),
        )
    }

    @Test
    fun `fingerprints differ by kind and by target`() {
        val alice = PunishmentTarget.Player(victim, "Alice")
        val bob = PunishmentTarget.Player(UUID.randomUUID(), "Bob")

        assertNotEquals(fingerprintOf(PunishmentKind.BAN, alice), fingerprintOf(PunishmentKind.MUTE, alice))
        assertNotEquals(fingerprintOf(PunishmentKind.BAN, alice), fingerprintOf(PunishmentKind.BAN, bob))
    }
}
