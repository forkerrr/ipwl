# IPWL (fork) - IP-Based Whitelist for Minecraft Fabric

**Minecraft:** 26.3 (26.4 / 26.4.1 in progress) &nbsp;|&nbsp; **Loader:** Fabric &nbsp;|&nbsp; **Java:** 25 &nbsp;|&nbsp; **License:** GPL-3.0 &nbsp;|&nbsp; **[Full documentation](docs.md)**

A server-side mod that adds a second security layer on top of login. Every player name is bound to one or more approved IP addresses: even with the right name (or a valid account), nobody can join from an IP that is not approved. Connections are checked at the very first packet, before authentication, so rejected players cost the server almost nothing.

This is a fork of [Dany0443/ipwl](https://github.com/Dany0443/ipwl), built for **small private servers where friends connect over a VPN** (Radmin VPN, Tailscale, ZeroTier...) and often run in **offline mode**, where anyone can type any name and impersonate someone else. The fork keeps everything the original does and adds the features below, so you rarely need to touch the whitelist by hand.

> The fork builds from **one source tree, one jar per Minecraft version**. **26.3** is supported. **26.4 / 26.4.1** has a build target that is still being brought up (see [Supported versions](#supported-versions)). Older versions live in the [upstream repository](https://github.com/Dany0443/ipwl).

---

## What the fork adds

| Feature | What it does |
|---|---|
| **Auto-learn** | A new name is bound to the IP it first joins from, if that IP is inside a trusted range (Radmin `26.0.0.0/8` and Tailscale `100.64.0.0/10` by default). No `/ipwl add` needed. Whoever arrives first owns the name. |
| **Open mode** | `allowUnlistedNames`: names that are not on the list can join from trusted ranges without being bound to an IP. Used only when auto-learn is off. |
| **Self-service `/lockip`** | Every player can lock their own name to their current IP, and add, list and remove their own IPs (`/lockip list\|add\|remove`). Limited to trusted ranges and `maxIpsPerPlayer`. Never touches other people's names. |
| **Personal kick message `/lockmsg`** | The owner of a locked name chooses what an impostor sees when they try to join as them. |
| **Custom kick messages** | Separate, editable texts for: name not on the list, locked name from the wrong IP, too many connections. |
| **Live config by command** | `/ipwl config`, `/ipwl range`, `/ipwl msg` change settings, trusted ranges and messages while the server runs. No restart, no editing JSON. |
| **Intruder alert with [Accept]** | When a locked name tries to join from another IP, admins get a chat and console alert with a one-click **[Accept]** that adds that IP. |
| **Blocked-attempts history** | `/ipwl blocked [count]` shows the latest blocked attempts (time, name, IP, reason). Everything is also written to `config/ipwl_blocked.log`. |
| **Numbered list and Tab-complete** | `/ipwl list` shows one player per block with numbered IPs; `removeip` accepts the number; names and IPs complete with Tab. |
| **Connection-slot fix** | Fixes a bug in the original where logins that never reached the game (timeouts, crashes) kept a connection slot forever and locked an IP out until restart. Slots now expire. |
| **Saner defaults** | `maxConnectionsPerIp` 2 -> 5 (old configs are migrated once), brute-force threshold 3 -> 5 names per minute, both configurable. |
| **Hardened config** | An empty or corrupt `ipwl.json` no longer stops the server (it is kept as `.broken` and defaults are used); saving is atomic. |

---

## Recommended setup (friends over a VPN)

1. Write every friend, operator and admin in the whitelist with an IP: `/ipwl add <name> <ip>`.
   Never leave the IP out: that allows **any** IP.
2. `/ipwl config autoLearn false`
3. Only if strangers should be able to visit: `/ipwl config allowUnlistedNames true`.
4. Approve who may play: `/ipwl approve <player>`, then `/ipwl config visitorMode true`.
5. Each friend joins and clicks **[Set password]** (or runs `/senha`), using a password used nowhere else.
   Operators should pick a long one: the password gives their name, powers included, from any IP.

## Known limits

- A name that is **not** in the whitelist can be used by anyone in a trusted range, including its saved
  position and inventory. Visitor mode stops them interacting, not walking that character somewhere dangerous.
- A stranger can `/lockip` a name that is not listed yet. List your friends first.
- On a shared IP, whoever joins first under a locked name can create its password (`/ipwl password reset`).
- Visitors can still pick up stuck arrows and use `/me` and `/msg`.

## Visitor IPs

`/ipwl visitorip add <ip>` makes anyone from that IP a visitor, **even on an approved name**, and even with
`visitorMode` off. They cannot use admin or operator accounts, set a password, or use `/lockip` and `/lockmsg`.
Undo with `/ipwl visitorip remove <ip>`; see them with `/ipwl visitorip list`.

## Safety rules

- Open mode and auto-learn never accept the name of a game operator or IPWL admin: write it in the
  whitelist with its IP (`/ipwl add <name> <ip>`).
- If `ipwl_whitelist.json` cannot be read, nobody can join until it is fixed and `/ipwl reload` is run.

## Password for new IPs

A player whose name is locked to an IP gets a **[Set password]** button on every join (or runs `/senha`) until
a password exists. Joining that name from another IP then opens a password screen **before** entering the world.
The right password adds the new IP (and keeps visitor-mode approval). Banned IPs never see the screen.

```
/senha                          Create or change your password
/ipwl password list             Who has a password
/ipwl password reset <player>   Forget a password
```

Options: `passwordLogin` (default `true`), `passwordMaxAttempts` (5), `passwordLockMinutes` (15),
`passwordTimeoutSeconds` (90). Only salted PBKDF2 hashes are stored. The password field is not masked, and an
offline-mode server does not encrypt the connection, so do not reuse a real password.

## Visitor mode (optional, off by default)

Visitors can join and walk around, but cannot break, place or use blocks (chests, buttons; doors open with empty hands), use items,
attack or use entities, pick up or drop items, click in inventories or collect XP. They do not trigger pressure plates or tripwire, do not trample farmland or turtle eggs, and take no damage.

Only players approved by an admin are exempt, by **name + IP**. A `/lockip` lock does **not** count as approval.

```
/ipwl approve <player>          Approve an online player with the IP they are on
/ipwl approve <player> <ip>     Approve a name for an IP, CIDR range or a.b.c.*
/ipwl unapprove <player>        Back to visitor
/ipwl approved                  List approved players
/ipwl config visitorMode true   Turn it on (approve yourself first)
```

Options: `visitorDoors` (default `true`), `visitorChat` (default `true`), `visitorInvulnerable` (default `true`).

Visitor mode does not decide who may join: to let unlisted names in, use `autoLearn false` and
`allowUnlistedNames true`. It does not stop picking up stuck arrows. Portals and commands work normally.

## Quick start

1. Put the `.jar` in the server `mods/` folder and start the server. `config/ipwl.json` is created.
2. Make yourself an IPWL admin from the console: `ipwl admin add <your name>` (server operators also have access).
3. Pick how players get in:
   - **Everything automatic:** `ipwl config autoLearn true`
   - **Open for the VPN ranges, no binding:** `ipwl config allowUnlistedNames true`
   - **Manual, strict:** leave both off and use `/ipwl add <player> <ip>`.
4. Check the trusted ranges with `/ipwl range list` and adjust with `/ipwl range add|remove <cidr>`. If the host plays from the same machine as the server, add them with `/ipwl add <name> 127.0.0.1`.

> Auto-learn and open mode only trust IPs inside `autoLearnRanges`. Keep the server reachable only through the VPN: an IP outside those ranges is never trusted and stays blocked.

---

## Commands

### For every player

```
/lockip                  Lock your name to the IP you are connected from
/lockip list             Show the IPs your name is locked to (numbered)
/lockip add <ip>         Add another IP (plain IPv4, inside a trusted range)
/lockip remove <n|ip>    Remove an IP by number or address (never your current one, never the last one)
/lockmsg <text>          Set the message an impostor sees (max 100 characters, & colour codes)
/lockmsg clear           Go back to the server's default message
```

### For admins (OP or IPWL admin; the console always works)

```
/ipwl add <player> [ip]            Allow a player (any IP if omitted)
/ipwl addip <player> <ip>          Add one more allowed IP
/ipwl removeip <player> <n|ip>     Remove an IP by list number or address
/ipwl remove <player>              Remove the player entirely and kick them
/ipwl list                         Numbered list of players and IPs
/ipwl tempadd <player> <ip> <dur>  Temporary access (30m, 2h, 1d)
/ipwl banip <ip> | unbanip <ip>    Permanent IP ban / unban
/ipwl blocked [count]              Latest blocked attempts (default 10, max 50)
/ipwl config [option] [value]      List or change any numeric/boolean option live
/ipwl range list|add|remove <cidr> Trusted ranges for auto-learn and open mode
/ipwl msg list|show|set|reset <key> [text]   Edit kick/alert messages live
/ipwl admin add|remove|list        Manage IPWL admins
/ipwl reload                       Reload files from disk
/lockdown on|off                   Block all new connections except admins
/seen <player>                     Last IP and time of a player
/connections                       Active connections
/security status                   Live security statistics
```

**IP formats:** exact `192.168.1.5`, wildcard `192.168.1.*`, CIDR `192.168.1.0/24` (IPv4 and IPv6), any `*`. Players using `/lockip add` are limited to plain IPv4 addresses.

---

## Messages

Each block has its own text, editable in-game with `/ipwl msg set <key> <text>` (use `&c` style colour codes) and stored in `config/ipwl-lang.json`:

| Key | When it is shown |
|---|---|
| `ipwl.disconnect.not_whitelisted` | The name is not allowed (default) |
| `ipwl.disconnect.wrong_ip` | The name is locked to other IPs (only used if you customise it) |
| `ipwl.disconnect.max_connections` | The IP reached `maxConnectionsPerIp` |

For a locked name, the owner's `/lockmsg` wins over the server texts. Use `/ipwl msg list` to see all keys and `/ipwl msg reset <key>` to restore a default.

---

## Protection pipeline

Every login is checked at `ServerboundHelloPacket`, before authentication:

1. Lockdown mode
2. Permanent IP ban
3. Temporary ban
4. Brute force: `bruteForceNameThreshold` different names from one IP within a minute -> ban for `bruteForceBanMs` (default 5 names, 1 hour)
5. Rate limit
6. Duplicate login of the same name
7. Whitelist check (including auto-learn, open mode and the intruder alert)
8. Max connections per IP (`maxConnectionsPerIp`, 0 = unlimited)

Every block from these steps is recorded in the blocked-attempts history.

---

## Configuration

`config/ipwl.json`, created on first run. Most options can be changed live with `/ipwl config`.

| Option | Default | Description |
|---|---|---|
| `autoLearn` | `false` | Bind new names to their first IP when it is in a trusted range |
| `autoLearnRanges` | `26.0.0.0/8`, `100.64.0.0/10` | Trusted CIDR ranges |
| `autoLearnMaxNamesPerIp` | `1` | Max names per IP for learning and `/lockip add` |
| `allowUnlistedNames` | `false` | Open mode (only when `autoLearn` is off) |
| `allowSelfLock` | `true` | Players may use `/lockip` |
| `maxIpsPerPlayer` | `5` | IPs a player may hold through `/lockip add` |
| `allowPlayerMessages` | `true` | Players may use `/lockmsg` |
| `maxConnectionsPerIp` | `5` | Players in game plus logins in progress per IP; `0` = no limit |
| `loginPendingTimeoutMs` | `60000` | A login that never reaches the game frees its slot after this |
| `bruteForceNameThreshold` | `5` | Different names per minute before a ban |
| `bruteForceBanMs` | `3600000` | Length of that ban |
| `logBlockedToFile` | `true` | Write blocked attempts to `config/ipwl_blocked.log` (rotates at about 1 MB) |
| `blockedHistorySize` | `100` | Attempts kept for `/ipwl blocked` (10-1000) |
| `rateLimitWindowMs`, `maxFailuresBeforeTempBan`, `tempBanDurationMs`, `enableRateLimit`, `enableDuplicateCheck` | see docs | Original rate-limit and duplicate-login settings |
| `enableJoinAlerts`, `alertCooldownMs` | `true`, `30000` | Admin alerts |
| `admins`, `bannedIps`, `verboseLogging` | | IPWL admins, permanent bans, extra logging |

The full table is in [docs.md](docs.md).

## Data files

| File | Contents |
|---|---|
| `config/ipwl.json` | Settings, IPWL admins, permanent IP bans |
| `config/ipwl_whitelist.json` | Player -> IP mappings |
| `config/ipwl_blocked.log` | Blocked attempts: `time \| name \| ip \| reason` |
| `config/ipwl_player_messages.json` | Personal `/lockmsg` texts |
| `config/ipwl-approved.json` | Players approved for visitor mode |
| `config/ipwl-passwords.json` | Password hashes |
| `config/ipwl-lang.json` | Message overrides |
| `config/ipwl-stats.json`, `config/ipwl-seen.json` | Statistics and last-seen data |

---

## Supported versions

| Minecraft | Jar | Status |
|---|---|---|
| **26.3** | `ipwhitelist-<version>-mc26.3.jar` | Supported |
| **26.4 / 26.4.1** | `ipwhitelist-<version>-mc26.4.jar` | Target added; its compatibility layer is written from the Fabric porting notes and is not yet confirmed to compile. One jar is meant to cover 26.4 and the 26.4.1 hotfix |

How it works: everything that does not depend on the Minecraft version (whitelist, auto-learn, alerts, block log, config, messages, login mixin) is shared. The few things that differ between versions (command argument types, permission checks, tab-completion plumbing) live in one small class per version, `src/mc<version>/java/com/danz/ipwl/compat/Cmd.java`. Versions of Minecraft, Loader and Fabric API are in `versions/<version>.properties`.

To support a new Minecraft version: add `versions/<mc>.properties`, add `src/mc<mc>/java/com/danz/ipwl/compat/Cmd.java`, and add a line to the matrix in `.github/workflows/build.yml`.

## Building

GitHub Actions (`.github/workflows/build.yml`) builds every version on each push, as separate jobs: a failing version never blocks the others. Open the run and download the artifact of the version you need (`ipwl-mc26.3-...`).

To build locally (JDK 25; Gradle 9.5.1 for 26.3, 9.8.0 for 26.4):

```bash
git clone https://github.com/forkerrr/ipwl.git
cd ipwl
./gradlew build                # 26.3 (default)
gradle build -Pmc=26.4         # 26.4, with Gradle 9.8.0 installed
```

The jar ends up in `build/libs/`.

## Credits and license

Original mod by [Dany0443](https://github.com/Dany0443/ipwl). This fork adds the features above and is distributed under the same **GPL-3.0** license. See [CONTRIBUTING.md](CONTRIBUTING.md) for the commit convention.
