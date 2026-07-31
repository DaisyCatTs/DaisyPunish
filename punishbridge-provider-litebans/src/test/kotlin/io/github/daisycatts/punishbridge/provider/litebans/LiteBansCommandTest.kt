package io.github.daisycatts.punishbridge.provider.litebans

import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.PunishmentDuration
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentReference
import io.github.daisycatts.punishbridge.PunishmentRequest
import io.github.daisycatts.punishbridge.PunishmentTarget
import io.github.daisycatts.punishbridge.RequestValidator
import io.github.daisycatts.punishbridge.RevocationRequest
import io.github.daisycatts.punishbridge.RevocationSelector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.time.Duration
import java.util.UUID

class LiteBansCommandTest {
    @Test
    fun `uses a canonical IP without InetAddress slash prefix`() {
        val request =
            PunishmentRequest(
                PunishmentKind.BAN,
                PunishmentTarget.Address(InetAddress.getByName("192.0.2.25")),
                reason = "Automated abuse",
            )

        assertEquals("ipban 192.0.2.25 perm Automated abuse", request.toLiteBansCommand())
    }

    @Test
    fun `serializes temporary mute duration in seconds`() {
        val request =
            PunishmentRequest(
                PunishmentKind.MUTE,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "Spam",
                duration = PunishmentDuration.Temporary(Duration.ofMinutes(5)),
            )

        assertEquals("mute Daisy 300s Spam", request.toLiteBansCommand())
    }

    @Test
    fun `a warning with no duration omits it so LiteBans applies its own default`() {
        // Passing "perm" here made LiteBans announce "you have been warned permanently", which is not
        // what issuing a plain warning means. Duration is optional on /warn; absent means default.
        val request =
            PunishmentRequest(
                PunishmentKind.WARNING,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "Filtered content",
            )

        assertEquals("warn Daisy Filtered content", request.toLiteBansCommand())
    }

    @Test
    fun `a warning with an explicit duration still carries it`() {
        val request =
            PunishmentRequest(
                PunishmentKind.WARNING,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "Filtered content",
                duration = PunishmentDuration.Temporary(Duration.ofHours(1)),
            )

        assertEquals("warn Daisy 3600s Filtered content", request.toLiteBansCommand())
    }

    @Test
    fun `a silent warning keeps the flag and still omits the duration`() {
        val request =
            PunishmentRequest(
                PunishmentKind.WARNING,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "Filtered content",
                broadcast = BroadcastPolicy.SILENT,
            )

        assertEquals("warn -s Daisy Filtered content", request.toLiteBansCommand())
    }

    @Test
    fun `a silent mute carries the flag directly after the command word`() {
        val request =
            PunishmentRequest(
                PunishmentKind.MUTE,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "Filtered content",
                broadcast = BroadcastPolicy.SILENT,
            )

        assertEquals("mute -s Daisy perm Filtered content", request.toLiteBansCommand())
    }

    @Test
    fun `a silent address ban keeps the ipban form`() {
        val request =
            PunishmentRequest(
                PunishmentKind.BAN,
                PunishmentTarget.Address(InetAddress.getByName("192.0.2.25")),
                reason = "Automated abuse",
                broadcast = BroadcastPolicy.SILENT,
            )

        assertEquals("ipban -s 192.0.2.25 perm Automated abuse", request.toLiteBansCommand())
    }

    @Test
    fun `revocations carry the flag for both selector shapes`() {
        val target = PunishmentTarget.Player(UUID.randomUUID(), "Daisy")
        val byTarget = RevocationRequest(RevocationSelector.ByTarget(target, PunishmentKind.MUTE))
        val byReference = RevocationRequest(RevocationSelector.ByReference(PunishmentReference("litebans", "ban:42")))

        assertEquals("unmute Daisy", byTarget.toCommand())
        assertEquals("unmute -s Daisy", byTarget.copy(broadcast = BroadcastPolicy.SILENT).toCommand())
        assertEquals("unban --id 42", byReference.toCommand())
        assertEquals("unban -s --id 42", byReference.copy(broadcast = BroadcastPolicy.SILENT).toCommand())
    }

    @Test
    fun `control characters are rejected before command construction`() {
        val request =
            PunishmentRequest(
                PunishmentKind.BAN,
                PunishmentTarget.Player(UUID.randomUUID(), "Daisy"),
                reason = "bad\ncommand",
            )

        assertNotNull(RequestValidator.validate(request))
    }
}
