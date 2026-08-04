package io.github.daisycatts.punishbridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID

class CapabilityIntrospectionTest {
    private val capabilities: ProviderCapabilities =
        ProviderCapabilities(
            setOf(
                capability(PunishmentOperation.ISSUE, PunishmentKind.BAN, setOf(DurationMode.PERMANENT)),
                capability(PunishmentOperation.REVOKE, PunishmentKind.BAN, setOf(DurationMode.PERMANENT)),
                capability(PunishmentOperation.QUERY, PunishmentKind.BAN, setOf(DurationMode.PERMANENT)),
            ),
        )

    @Test
    fun `request introspection agrees with the capability it derives`() {
        val request = banRequest()

        assertEquals(
            CapabilityRequest(
                PunishmentOperation.ISSUE,
                PunishmentKind.BAN,
                TargetKind.PLAYER,
                DurationMode.PERMANENT,
                ScopeMode.CURRENT_SERVER,
            ),
            request.capabilityRequest(),
        )
        assertTrue(capabilities.supports(request))
    }

    @Test
    fun `an unsupported kind is visible before the request is made`() {
        assertFalse(capabilities.supports(banRequest().copy(kind = PunishmentKind.WARNING)))
    }

    @Test
    fun `an unsupported duration on a supported kind is still refused`() {
        assertFalse(capabilities.supports(banRequest().copy(duration = PunishmentDuration.Temporary(Duration.ofMinutes(5)))))
    }

    @Test
    fun `by-target revocations are checked and reference revocations are deferred`() {
        val target = PunishmentTarget.Player(UUID.randomUUID(), "Daisy")

        assertTrue(capabilities.supports(RevocationRequest(RevocationSelector.ByTarget(target, PunishmentKind.BAN))))
        assertFalse(capabilities.supports(RevocationRequest(RevocationSelector.ByTarget(target, PunishmentKind.MUTE))))
        assertTrue(
            capabilities.supports(
                RevocationRequest(RevocationSelector.ByReference(PunishmentReference("vanilla", "profile:$target"))),
            ),
        )
    }

    @Test
    fun `a query is supported only when every kind is`() {
        val target = PunishmentTarget.Player(UUID.randomUUID(), "Daisy")

        assertTrue(capabilities.supports(PunishmentQuery(target, setOf(PunishmentKind.BAN))))
        assertFalse(capabilities.supports(PunishmentQuery(target, setOf(PunishmentKind.BAN, PunishmentKind.MUTE))))
        assertEquals(2, PunishmentQuery(target, setOf(PunishmentKind.BAN, PunishmentKind.MUTE)).capabilityRequests().size)
    }

    @Test
    fun `supported kinds summarise what a UI may offer`() {
        assertEquals(setOf(PunishmentKind.BAN), capabilities.supportedKinds(PunishmentOperation.ISSUE))
        assertEquals(emptySet<PunishmentKind>(), capabilities.supportedKinds(PunishmentOperation.OBSERVE_EXTERNAL))
    }

    @Test
    fun `no capabilities supports nothing`() {
        assertFalse(ProviderCapabilities.NONE.supports(banRequest()))
        assertEquals(emptySet<PunishmentKind>(), ProviderCapabilities.NONE.supportedKinds(PunishmentOperation.ISSUE))
    }

    private fun banRequest(): PunishmentRequest =
        PunishmentRequest(PunishmentKind.BAN, PunishmentTarget.Player(UUID.randomUUID(), "Daisy"), reason = "Automated test")

    private fun capability(
        operation: PunishmentOperation,
        kind: PunishmentKind,
        durationModes: Set<DurationMode>,
    ): Capability =
        Capability(
            operation,
            kind,
            setOf(TargetKind.PLAYER),
            durationModes,
            setOf(ScopeMode.CURRENT_SERVER),
            EventFidelity.BRIDGE_ONLY,
        )
}
