package io.github.daisycatts.punishbridge.provider.daisystaff

import cat.daisy.daisystaff.api.DaisyStaffApi
import io.github.daisycatts.punishbridge.ProviderTier
import io.github.daisycatts.punishbridge.paper.PaperProviderContext
import io.github.daisycatts.punishbridge.paper.PaperPunishmentProvider
import io.github.daisycatts.punishbridge.paper.PaperPunishmentProviderFactory
import org.bukkit.plugin.Plugin

/**
 * Makes DaisyStaff available as a punishment provider.
 *
 * DaisyStaff is a full punishment engine, so this is [ProviderTier.DEDICATED]. That means a server
 * running **both** DaisyStaff and another dedicated provider (LiteBans, AdvancedBan, LibertyBans)
 * produces a `BridgeStartResult.Conflict` rather than a guess about which one is authoritative --
 * which is correct, because guessing wrong means punishments landing in a database nobody reads.
 *
 * That is the normal state during a migration, and the consumer resolves it:
 *
 * ```kotlin
 * PaperPunishmentBridge.builder(plugin)
 *     .preferredProviders(listOf("daisystaff", "litebans"))
 *     .build()
 * ```
 */
public class DaisyStaffProviderFactory : PaperPunishmentProviderFactory {
    override val id: String = DAISYSTAFF_ID
    override val tier: ProviderTier = ProviderTier.DEDICATED

    /**
     * Whether DaisyStaff is installed **and** reachable.
     *
     * Both halves matter. The plugin can be enabled while its API is unreachable, and there is
     * essentially one cause: a consumer relocated `cat.daisy.daisystaff.api` while shading, so the
     * `Class` object looked up here is not the one DaisyStaff registered and the services manager
     * returns null.
     *
     * That failure is otherwise completely silent -- DaisyStaff simply appears absent -- so it is
     * worth spending a log line to name it rather than letting somebody spend an afternoon on it.
     */
    override fun isAvailable(plugin: Plugin): Boolean {
        val installed =
            plugin.server.pluginManager
                .getPlugin(DAISYSTAFF_PLUGIN)
                ?.isEnabled == true
        if (!installed) return false

        val api = plugin.server.servicesManager.load(DaisyStaffApi::class.java)
        if (api == null) {
            plugin.logger.warning(
                "DaisyStaff is enabled but its API could not be resolved. This almost always means " +
                    "a plugin relocated cat.daisy.daisystaff.api while shading; that package must " +
                    "not be relocated. DaisyStaff will be treated as unavailable.",
            )
            return false
        }
        return true
    }

    override fun create(context: PaperProviderContext): PaperPunishmentProvider = DaisyStaffProvider(context)

    internal companion object {
        const val DAISYSTAFF_ID: String = "daisystaff"
        const val DAISYSTAFF_PLUGIN: String = "DaisyStaff"
    }
}
