package io.github.daisycatts.punishbridge.paper.vanilla

import com.destroystokyo.paper.profile.PlayerProfile
import io.github.daisycatts.punishbridge.BridgeEvent
import io.github.daisycatts.punishbridge.BridgeOutcome
import io.github.daisycatts.punishbridge.BroadcastPolicy
import io.github.daisycatts.punishbridge.PunishmentKind
import io.github.daisycatts.punishbridge.PunishmentOperation
import io.github.daisycatts.punishbridge.PunishmentReference
import io.github.daisycatts.punishbridge.PunishmentRequest
import io.github.daisycatts.punishbridge.PunishmentTarget
import io.github.daisycatts.punishbridge.RevocationReceipt
import io.github.daisycatts.punishbridge.RevocationRequest
import io.github.daisycatts.punishbridge.RevocationSelector
import io.github.daisycatts.punishbridge.paper.PaperProviderContext
import io.papermc.paper.ban.BanListType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.bukkit.BanEntry
import org.bukkit.Server
import org.bukkit.ban.IpBanList
import org.bukkit.ban.ProfileBanList
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Duration
import java.util.UUID

class VanillaProviderTest {
    private val profileBans: ProfileBanList = mock(ProfileBanList::class.java)
    private val ipBans: IpBanList = mock(IpBanList::class.java)
    private val profile: PlayerProfile = mock(PlayerProfile::class.java)

    private val server: Server =
        mock(Server::class.java).also {
            `when`(it.isPrimaryThread).thenReturn(true)
            `when`(it.bukkitVersion).thenReturn("test")
            `when`(it.getBanList(BanListType.PROFILE)).thenReturn(profileBans)
            `when`(it.getBanList(BanListType.IP)).thenReturn(ipBans)
            `when`(it.createProfile(any(UUID::class.java), anyString())).thenReturn(profile)
        }

    private val events: MutableList<BridgeEvent> = mutableListOf()

    private val provider: VanillaProvider =
        VanillaProvider(
            PaperProviderContext(
                mock(Plugin::class.java).also { `when`(it.server).thenReturn(server) },
                "test",
                Duration.ofSeconds(5),
                Clock.systemUTC(),
                Dispatchers.Unconfined,
                events::add,
            ),
        )

    @Test
    fun `mute and warning are absent from the declared capabilities`() {
        assertEquals(
            setOf(PunishmentKind.BAN, PunishmentKind.KICK),
            provider.capabilities.supportedKinds(PunishmentOperation.ISSUE),
        )
        assertFalse(PunishmentKind.MUTE in provider.capabilities.supportedKinds(PunishmentOperation.REVOKE))
    }

    @Test
    fun `paper has no punishment broadcast to suppress, so silence is offered rather than refused`() {
        val silentBan =
            PunishmentRequest(PunishmentKind.BAN, player(), reason = "Automated test", broadcast = BroadcastPolicy.SILENT)

        assertTrue(provider.capabilities.supports(silentBan))
        assertTrue(provider.capabilities.supportsSilent(PunishmentOperation.ISSUE))
        assertTrue(provider.capabilities.supportsSilent(PunishmentOperation.REVOKE))
    }

    @Test
    fun `a silent revocation still pardons the ban`() =
        runBlocking {
            @Suppress("UNCHECKED_CAST")
            val entry = mock(BanEntry::class.java) as BanEntry<PlayerProfile>
            `when`(profileBans.getBanEntry(profile)).thenReturn(entry)
            val selector = RevocationSelector.ByTarget(player(), PunishmentKind.BAN)

            val request = RevocationRequest(selector, broadcast = BroadcastPolicy.SILENT)

            assertEquals(1, provider.revoke(request).receipt().revokedCount)
            verify(profileBans).pardon(profile)
        }

    @Test
    fun `a mute that reaches the provider is reported unsupported, not failed`() =
        runBlocking {
            val outcome = provider.issue(PunishmentRequest(PunishmentKind.MUTE, player(), reason = "Automated test"))

            val unsupported = assertInstanceOf(BridgeOutcome.Unsupported::class.java, outcome)
            assertEquals(PunishmentKind.MUTE, unsupported.capability.kind)
            assertEquals(emptyList<BridgeEvent>(), events)
        }

    @Test
    fun `a reference Paper does not own is rejected instead of silently doing nothing`() {
        runBlocking {
            val selector = RevocationSelector.ByReference(PunishmentReference("vanilla", "mute:${UUID.randomUUID()}"))

            assertInstanceOf(BridgeOutcome.Rejected::class.java, provider.revoke(RevocationRequest(selector)))
            assertEquals(emptyList<BridgeEvent>(), events)
        }
    }

    @Test
    fun `revoking a kind Paper cannot revoke is rejected`() {
        runBlocking {
            val selector = RevocationSelector.ByTarget(player(), PunishmentKind.MUTE)

            assertInstanceOf(BridgeOutcome.Rejected::class.java, provider.revoke(RevocationRequest(selector)))
        }
    }

    @Test
    fun `revoking an absent ban reports zero and does not pardon`() =
        runBlocking {
            val selector = RevocationSelector.ByTarget(player(), PunishmentKind.BAN)

            assertEquals(0, provider.revoke(RevocationRequest(selector)).receipt().revokedCount)
            verify(profileBans, never()).pardon(profile)
        }

    @Test
    fun `revoking a present ban reports one and pardons it`() =
        runBlocking {
            @Suppress("UNCHECKED_CAST")
            val entry = mock(BanEntry::class.java) as BanEntry<PlayerProfile>
            `when`(profileBans.getBanEntry(profile)).thenReturn(entry)
            val selector = RevocationSelector.ByTarget(player(), PunishmentKind.BAN)

            assertEquals(1, provider.revoke(RevocationRequest(selector)).receipt().revokedCount)
            verify(profileBans).pardon(profile)
        }

    private fun BridgeOutcome<RevocationReceipt>.receipt(): RevocationReceipt =
        assertInstanceOf(BridgeOutcome.Success::class.java, this).value as RevocationReceipt

    private fun player(): PunishmentTarget.Player = PunishmentTarget.Player(UUID.randomUUID(), "Daisy")
}
