package io.github.daisycatts.punishbridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class BroadcastPolicyTest {
    private val target: PunishmentTarget.Player = PunishmentTarget.Player(UUID.randomUUID(), "Daisy")

    private val loudOnly: ProviderCapabilities =
        ProviderCapabilities(
            setOf(
                capability(PunishmentOperation.ISSUE, setOf(BroadcastPolicy.NORMAL)),
                capability(PunishmentOperation.REVOKE, setOf(BroadcastPolicy.NORMAL)),
            ),
        )

    private val silenceable: ProviderCapabilities =
        ProviderCapabilities(
            setOf(
                capability(PunishmentOperation.ISSUE, setOf(BroadcastPolicy.NORMAL, BroadcastPolicy.SILENT)),
                capability(PunishmentOperation.REVOKE, setOf(BroadcastPolicy.NORMAL, BroadcastPolicy.SILENT)),
            ),
        )

    @Test
    fun `a request announces normally unless silence is asked for`() {
        assertEquals(BroadcastPolicy.NORMAL, banRequest().broadcast)
        assertEquals(BroadcastPolicy.NORMAL, banRequest().capabilityRequest().broadcast)
        assertEquals(BroadcastPolicy.SILENT, silentBanRequest().capabilityRequest().broadcast)
    }

    @Test
    fun `a provider that cannot suppress the broadcast refuses a silent request`() {
        assertTrue(loudOnly.supports(banRequest()))
        assertFalse(loudOnly.supports(silentBanRequest()))
    }

    @Test
    fun `a provider that can suppress the broadcast accepts both policies`() {
        assertTrue(silenceable.supports(banRequest()))
        assertTrue(silenceable.supports(silentBanRequest()))
    }

    @Test
    fun `a silent by-target revocation is checked against the revoke capability`() {
        val selector = RevocationSelector.ByTarget(target, PunishmentKind.BAN)

        assertTrue(loudOnly.supports(RevocationRequest(selector)))
        assertFalse(loudOnly.supports(RevocationRequest(selector, broadcast = BroadcastPolicy.SILENT)))
        assertTrue(silenceable.supports(RevocationRequest(selector, broadcast = BroadcastPolicy.SILENT)))
    }

    @Test
    fun `a silent by-reference revocation is not waved through`() {
        val selector = RevocationSelector.ByReference(PunishmentReference("fake", "ban:1"))

        assertTrue(loudOnly.supports(RevocationRequest(selector)))
        assertFalse(loudOnly.supports(RevocationRequest(selector, broadcast = BroadcastPolicy.SILENT)))
        assertTrue(silenceable.supports(RevocationRequest(selector, broadcast = BroadcastPolicy.SILENT)))
    }

    @Test
    fun `a reference revocation derives no capability but a by-target one carries the policy`() {
        val byReference = RevocationRequest(RevocationSelector.ByReference(PunishmentReference("fake", "ban:1")))
        val byTarget =
            RevocationRequest(
                RevocationSelector.ByTarget(target, PunishmentKind.BAN),
                broadcast = BroadcastPolicy.SILENT,
            )

        assertNull(byReference.capabilityRequest())
        assertEquals(BroadcastPolicy.SILENT, byTarget.capabilityRequest()?.broadcast)
    }

    @Test
    fun `supportsSilent says whether a silent toggle may be offered at all`() {
        assertFalse(loudOnly.supportsSilent(PunishmentOperation.ISSUE))
        assertTrue(silenceable.supportsSilent(PunishmentOperation.ISSUE))
        assertFalse(silenceable.supportsSilent(PunishmentOperation.QUERY))
        assertFalse(ProviderCapabilities.NONE.supportsSilent(PunishmentOperation.ISSUE))
    }

    private fun banRequest(): PunishmentRequest = PunishmentRequest(PunishmentKind.BAN, target, reason = "Automated test")

    private fun silentBanRequest(): PunishmentRequest = banRequest().copy(broadcast = BroadcastPolicy.SILENT)

    private fun capability(
        operation: PunishmentOperation,
        broadcastPolicies: Set<BroadcastPolicy>,
    ): Capability =
        Capability(
            operation,
            PunishmentKind.BAN,
            setOf(TargetKind.PLAYER),
            setOf(DurationMode.PERMANENT),
            setOf(ScopeMode.CURRENT_SERVER),
            EventFidelity.BRIDGE_ONLY,
            broadcastPolicies,
        )
}
