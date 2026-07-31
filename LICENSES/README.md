# Module licensing

PunishBridge uses separate adapter artifacts so provider-license obligations are visible.

| Module | License |
| --- | --- |
| `punishbridge-api`, `punishbridge-paper`, `punishbridge-testkit`, `punishbridge-provider-litebans` | Apache-2.0 |
| `punishbridge-provider-advancedban`, `punishbridge-provider-essentialsx` | Apache-2.0 |
| `punishbridge-provider-libertybans` | Apache-2.0 |

The LiteBans API is MIT licensed; its notice is retained in [LiteBans-MIT.txt](LiteBans-MIT.txt).
Every module is Apache-2.0. Each adapter is entirely this project's own code and depends on the
target plugin's API as `compileOnly`, so no upstream code is copied into or shipped by any
artifact here — an adapter is a caller of a published API, not a derivative of it.

The plugins themselves remain under their own licences (EssentialsX and AdvancedBan GPL-3.0,
LibertyBans AGPL-3.0). Those apply to the plugins a server operator installs, not to these
adapters. Consult them yourself before distribution:

- [GPL-3.0](https://www.gnu.org/licenses/gpl-3.0.txt)
- [AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.txt)

This file describes the project layout and is not legal advice.
