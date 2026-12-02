# XmasEvent (Paper 1.21+, Java 21)

Build: `mvn package` -> `target/XmasEvent.jar` into `plugins/`.

## Setup
1. `/xmas dock set` - stand where the sleigh should park, look the way it should face.
2. `/xmas santa set` - stand where Santa goes. `/xmas santa skin <premium username>` gives Santa that account's equipped skin (needs Paper 1.21.9+, uses a Mannequin NPC that looks at nearby players).
3. `/xmas sleigh radius 60` (or 50/100/any), `/xmas sleigh height 25`, `/xmas sleigh speed 12`.
4. Lights: `/xmas light tool [RED,BLUE,...]` gives the Light Placer. Right-click blocks one after another - a string is made between each pair of points (chain). Left-click finishes, sneak + right-click undoes. (Manual way: `/xmas light pos1`, `pos2`, `create <id>`.)
5. Snow: stand in the middle, `/snowfall spawn`, `/snowfall radius 30`, `/snowfall start`.

Players: right/left-click Santa to ride or join the queue. `/leavequeue` leaves. Sneak = hop off.
Admin permission: `xmas.admin`; riding: `xmas.ride` (default true).
Custom songs: drop `.nbs` files in `plugins/XmasEvent/songs/` then `/xmas music set jingle-bells mysong.nbs`.
All settings live in `config.yml` (and are editable by command); locations/lights/snow/pending recoveries are in `data.yml`.

Bundled songs (copied to `songs/` on first start): `we_wish_you_a_merry_christmas.nbs`, `lastchristmas.nbs`.
Chat announcement chance: `broadcast.chance` in `config.yml` (plain text, no click action).

## Using NpcPlugin (real player NPC) for Santa
1. `/xmas santa set` where Santa stands, then set `santa.npc-type: external` in `config.yml` and `/xmas reload`.
2. With NpcPlugin: create an NPC there, set its skin to a premium name, enable look-at-player, and add a click action: run command `xmas ride` as the player.
3. Players within `santa.ride-command-radius` blocks of Santa's spot can then ride by clicking the NPC.
