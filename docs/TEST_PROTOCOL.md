# UCUCraft Weather test protocol

Run this on a **scratch Paper 26.4 server**, never on a played world. Every case lists steps, the expected result and a box to tick. Cases marked **(map)** need UCUCraft Natural Resources and a Sundered Sea world. Without them the plugin falls back to biome temperature, and those cases should be run on the fallback path instead (expected results noted).

The command is `/climate`. Everything except `/climate`, `guide`, `info`, `hud` and `help` needs `ucucraft.weather.admin`.

## Weather screens

| Check | Expected |
|---|---|
| Start with matching Countries and Weather builds. Accept the Countries pack and run `/climate` on solid ground. | One overlay opens. The log says Weather screens connected to Countries. The location, season and readings agree with `/climate info`. |
| Select the events and effects card during a local event. | The remaining time changes once per second. Events outside the player's area are absent. Scroll to read long lists. |
| Open Four-day outlook near a season boundary. Advance one day with `/climate season skip 1`. | The regional outlook previously shown for tomorrow moves to today in the same region. The season and day number advance together. |
| Run `/climate guide`, scroll and sneak. Press F on the dashboard. | The guide lists configured rules. Sneak returns to local weather and F releases the seat. |
| Switch between `/country` and `/climate`, then run `/climate reload` from console. | One cursor and seat remain during switches. Weather reload closes Weather screens only. Check `/country admin uitest` for leftovers. |
| Run `/climate` in a boat, while swimming and just after freeze damage in a blizzard. | A Paper dialog opens each time with the same reading and the four-day outlook on one line. No refusal appears in chat. |
| Decline the Countries pack and run `/climate`. Restart without Countries and repeat. | With the overlay enabled, Countries explains the missing pack. Without Countries, Weather opens a Paper dialog and both guide links work. |

## 0. Setup and self-test

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 0.1 | Install `UcucraftWeather.jar` (and optionally `UcucraftNaturalResources.jar`, PlaceholderAPI). Start the server. | Early in the log, before worlds load: `Fog and sky data pack ready: N fog profiles, M looks.` `/datapack list enabled` shows the plugin's `fx` pack. Then `Serving the weather resource pack on 0.0.0.0:8102` and `Weather running in world: <Season>, day N, K systems`. With Natural Resources: `Regions and climate belts come from Natural Resources.` Without: `…belts follow vanilla biome temperature.` No warnings from config parsing. | |
| 0.2 | `/climate selftest` | All lines ✔ (including `Fog and sky data pack loaded`), ending `Self-test passed.` A line says whether the weather resource pack is loaded for you. | |
| 0.2a | Join with a client: accept the weather pack prompt (it comes next to the Items pack). `/climate pack` | `You have the weather resource pack.` and `Sky look: plain` in clear weather. Declining the pack: the message says not loaded; effects fall back to particles and vanilla sounds. | |
| 0.3 | `/climate debug on` | Action bar every 0.5 s: `region · belt | °C | condition | p s f(source) | wind →dir | season dN`. A `*` after the belt means it came from the biome (no map). | |
| 0.4 | `/gamerule advance_time true` (or your server's day-cycle rule) and note `/time query daytime`. | Time advances; the HUD temperature drifts with time of day. | |
| 0.5 | Useful tools for later cases: `/climate timescale 60` speeds systems 60×; `/climate wind set <from°> <0..1.5>` holds the wind; `/climate system spawn <type> [radius] [intensity] [minutes]` puts a system on you; `/climate system clear` empties the sky; `/climate fog <profile> [density]`/`auto`; `/climate event start <key> [natural]`. | | |

Reset between sections: `/climate system clear`, `/climate wind reset`, `/climate timescale 1`, `/climate fog auto`, `/climate event stop all`.

## 1. Calendar and seasons

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 1.1 | `/climate season` | Season, day of season, seasonal swing (−1…+1) and offset. | |
| 1.2 | `/climate season set summer 4` | `Now Summer, day 4.` Every player in the world sees the title `Summer` with a subtitle and the chat line `Summer has come.` (if `announce-seasons`). Swing close to +1. | |
| 1.3 | `/climate season set winter 4`, then `/climate temp` | Swing close to −1; the `season` term is negative and equals −(belt seasonal) × ~1. | |
| 1.4 | `/climate season skip 8` from winter day 4 | Spring day 4 (the year wraps). | |
| 1.5 | `/time add 24000` | Day of season +1; at the last day of a season, the next season begins and is announced. | |
| 1.6 | Restart the server. | `/climate season` shows the same season and day (offset saved in `data.yml`). | |
| 1.7 | Stand outdoors with `/climate debug off`. | The action bar reads `Summer — Clear` (season coloured), refreshed each second. Start `/climate event start heat_wave` here: `· Heat wave 12m 3s` is appended and counts down. | |
| 1.8 | `/climate hud off`, rejoin, `/climate hud on`. | The line goes and stays gone after rejoining; it comes back with `hud on`. | |
| 1.9 | With the line showing, trigger another plugin's action bar (Skills damage meter, a ship's speed readout). | That message shows for its 3 seconds without flicker; the season line returns after. | |
| 1.10 | Set `language: uk` in config.yml and `/climate reload`. | The line, menu, season title and event lines are Ukrainian (`Літо — Ясно`). | |
| 1.7 | Edit `climate.yml`: summer `days: 2`. `/climate reload`, `/climate season` | Year length shrinks; season boundaries follow. Restore afterwards. | |
| 1.8 | PlaceholderAPI: `/papi parse me %climate_season% %climate_season_day% %climate_day%` | Matches `/climate season`. | |

## 2. Temperature

Use `/climate temp`. It prints every term: mean, season, day, altitude, weather, events, shelter or cave, fire, felt.

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 2.1 **(map)** | Stand in Heartland (temperate), summer, 14:00 (`/time set 8000`), clear sky. | Mean 12, season ≈ +10, day ≈ +5, sun ≈ +3: about 28–30 °C at sea level. | |
| 2.2 **(map)** | Same spot, winter, 02:00 (`/time set 20000`). | About −3 °C (12 − 10 − 5). | |
| 2.3 **(map)** | Teleport to Floes or Glacier (polar), winter night. | Below −25 °C; conditions include `cold`. | |
| 2.4 **(map)** | Pyre or Starfall (tropical) in winter. | Season term ≈ −2: tropics barely change. | |
| 2.5 | Climb 100 blocks straight up (pillar or `/tp ~ ~100 ~`). | Altitude term ≈ −6 more. | |
| 2.6 | `/climate system spawn thunderstorm 200 1 10` on you. | Weather term −3 (rain) −2 (storm), no sun bonus. | |
| 2.7 | Build a roof over you (any block above). | `Exposed to sky: false`; shelter term pulls 40% toward 16 °C. | |
| 2.8 **(map)** | Go down a cave more than 8 blocks below the surface. | Shelter/cave term pulls 80% toward mean + altitude; day/night no longer matters. | |
| 2.9 | In the cold (felt below about 2 °C), place a campfire within 3 blocks. | `fire +12`; felt temperature rises; `cold` condition clears. | |
| 2.10 | `/climate event start heat_wave` then `/climate temp` | Events term rises to +9 over ~1 min (ramp). `/climate event stop heat_wave` drops it. | |
| 2.11 (no map) | Without Natural Resources, stand in a desert, then snowy plains. | HUD belt shows `subtropical*`/`tropical*` and `subarctic*`/`polar*`; temperatures follow. | |

## 3. Local rain and snow

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 3.1 | `/climate system clear`, `/climate wind set 0 0`, `/climate system spawn shower 150 0.9 10` | Within 0.5 s it rains for you; HUD `p` ≥ 0.25, condition `rain`. | |
| 3.2 | Walk 200 blocks away from where you spawned it. | Rain stops when `p` drops below 0.25. Global weather stays clear (`/weather query` style checks: other players far away see no rain). | |
| 3.3 | Two players: A inside the shower, B 400 blocks away. | A sees rain, B does not (per-player weather). | |
| 3.4 | In a snowy biome (snowy plains), spawn a shower. | Client shows snow (biome precipitation), conditions `snow`. | |
| 3.5 | In a temperate biome (plains) in winter at night, temperature ≤ 0.5 °C, spawn a shower. | No rain; snowflake particles fall instead (`snow-particles`), condition `snow`. | |
| 3.6 | Desert (no precipitation biome), spawn a shower. | Client shows nothing (vanilla biome rule); condition `rain` is still reported. Expected limitation. | |
| 3.7 **(map)** | In Dunesea (wetness 0.25), spawn a shower at intensity 1. | `p` ≤ 0.25: barely or no rain. | |
| 3.8 | `/weather thunder` (vanilla). | With `control-world-weather: true`, the command is allowed but the next atmosphere tick clears it within 1 s. Natural vanilla rain never starts. | |
| 3.9 | Leave the weather world (Nether). | Your weather resets to the server's; no rain packets. | |
| 3.10 | By day, burning zombies in the open, one enderman in the open and one under a roof. Spawn a shower over them. | Within half a second the zombies go out with a hiss and don't catch fire again while it rains. The enderman in the open takes damage and teleports, the one under the roof stays. In a desert nothing changes. `rain.wets-mobs: false` turns it off. | |

## 4. Weather systems and movement

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 4.1 | `/climate system list` | Systems spread over the bounds; counts per type at or under `max × season multiplier`. | |
| 4.2 | `/climate wind set 270 1`, `/climate timescale 10`, spawn a shower; `/climate system here` every 10 s. | It moves east about 30 blocks per real second (3 b/s × 10). | |
| 4.3 | `/climate timescale 0` | Systems freeze; no new spawns. | |
| 4.4 | Spawn `cyclone 800 1 30` with wind 0. Walk out from the centre: 0, 100, 200, 600 blocks. | Centre (eye): light weather and calm. Around 100–200 blocks (eyewall): heaviest rain, storm, wind. Fading out to 800. Wind direction counter-clockwise (east of the eye it blows north). | |
| 4.5 **(map)** | Spawn a cyclone over land (`/climate system spawn cyclone` on land), `/climate timescale 60`. | `/climate system list` strength halves every 5 simulated minutes; it disappears below 5%. | |
| 4.6 **(map)** | Summer, `/climate timescale 60`, wait 2 min, `/climate system list`. | Cyclones only over open sea in subtropical or tropical belts; thunderstorms none in polar or subarctic. | |
| 4.7 | Winter: `/climate season set winter`, `/climate system clear`, `/climate timescale 60`, wait. | No (or very few) thunderstorms; more fronts. | |
| 4.8 | Unit tests: `sh gradlew test` | `ModelTest` (14) and `ConfigFilesTest` (3) pass: calendar, temperature terms, profiles, drift, cyclone spin and placement, seasons, a 24-hour stability run. | |

## 5. Wind

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 5.1 | `/climate wind set 270 1` outdoors. | Nearby players can see pale wind particles; HUD wind `1.00→E`; `windy` condition. | |
| 5.2 | Face east and walk; check speed with `/attribute @s minecraft:movement_speed get`. | About +12% while facing downwind; about −8% facing west. Under 0.45 strength no change. | |
| 5.3 | Go under a roof. | Modifier removed; no particles; no wind sound. | |
| 5.4 | Wind ≥ 0.65: listen. Then step under a roof. | A low wind ambience, renewed about every 7 s (pack: soul-sand-valley and elytra wind; without the pack: elytra flying). Under the roof it stops after about 2 s. | |
| 5.4b | Wind ≥ 0.65: sprint 200 blocks, then ride a horse or boat; walk under single trees; `/climate wind set 0 0.6`. | The wind sound never drops out while moving or passing under trees. At 0.6 it keeps playing (it stops below 0.55, starts again at 0.65). | |
| 5.5 | In a forest biome with wind ≥ 0.45. | Leaf particles fall around you. | |
| 5.6 | Creative or spectator mode. | No speed modifier; no effects. | |
| 5.7 | Quit and rejoin while a modifier is active. | `/attribute … modifier` list has no `ucucraftweather:wind`. | |

## 6. Fog

Fog is real client fog (like the nether's), per player, drawn by moving the player's clock into a range the plugin's data pack fills with that look. No resource pack is needed. While a fog shows, `/climate pack` reports a slot number; in clear weather `plain`. The time of day and moon phase must not change when fog comes and goes.

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 6.1 | Pale garden biome (`/locate biome minecraft:pale_garden`). | Thick grey fog closing in at about 10–20 blocks; distant terrain and the sky fade to grey; HUD `f0.85(biome)` × season fog. | |
| 6.2 | Snowy slopes, grove, swamp, mangrove swamp. | Persistent fog with their colours (white haze, green-grey swamp). | |
| 6.3 | Autumn vs summer in the same biome (`/climate season set`). | Fog nearer in autumn (×1.3) than summer (×0.7). | |
| 6.4 **(map)** | Stand on a beach or within 32 blocks of open sea, at 06:30 (`/time set 500`), then 18:30 (`/time set 12500`). | Sea mist thick at dawn, thin in the evening (floor 0.3). Inland 100 blocks: none. Under a roof: none. | |
| 6.5 (no map) | Beach biome. | Shore fog via the beach-biome fallback. | |
| 6.6 | `/climate system spawn fog_bank 300 1 10` | Mist with source `fog bank`. | |
| 6.7 | Spawn a thunderstorm. | Darker `storm` fog, grey sky and clouds, scaled by precipitation (0.35). | |
| 6.8 | `/climate fog ash 1`, `/climate fog sand 1`, `/climate fog mist 0.3`, `/climate fog off`, `/climate fog auto` | Ash: near-black fog at ~7 blocks, orange-lit ground, falling ash. Sand: orange fog at ~6 blocks with dust. Mist 0.3: a light haze far out. Off hides fog; auto restores. Note `/time query daytime` before and after: unchanged; the moon phase at night is unchanged. | |
| 6.9 | Fog at night: `/time set 18000`, `/climate fog mist 1`. | Fog is dark, not glowing (night still darkens it). | |
| 6.10 | Go down a cave more than 8 blocks below the surface in a foggy biome. | No fog underground. | |
| 6.11 | Set `fog.enabled: false`, `/climate reload`. | No fog anywhere; `/climate pack` shows `plain`. Restore. | |
| 6.11b **(map)** | Find a border where `/climate` shows a rainy outlook on one side and misty on the other (or `daily-weather` on, any two outlooks). Walk across slowly with the HUD on. | Over about 190 blocks `p` falls and `f` rises gradually; no jump at the border line. Rain fades out over about 5 s once `p` drops under 0.25. Fog thickens over several seconds, never at once. | |
| 6.11c | Walk from plains into a pale garden or swamp. | Haze starts thin about 24 blocks before the biome and thickens over a few seconds; leaving it, it lifts the same way. | |
| 6.12 | Change a profile colour in config.yml, `/climate reload`, then restart. | After reload: a warning only if profiles were added or renamed; the colour changes after the restart. | |

## 7. Lightning

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 7.1 | `/climate system spawn thunderstorm 250 1 10` | Strikes 40–160 blocks away, about 4 per minute at storm 1 (roughly 2 per 30 s). Thunder sound. | |
| 7.2 | `rain.real-lightning: false` (default). | Strikes set no fires and charge no creepers. | |
| 7.3 | `rain.real-lightning: true`, `/climate reload`. | Strikes can ignite grass. Restore false. | |

## 8. Buffs and debuffs

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 8.1 | Thunderstorm on you, outdoors. | Slowness I (ambient, no particles) while in it; fades within ~4 s of leaving. | |
| 8.2 | Winter night in a cold belt, shower, wind ≥ 0.6 (`/climate wind set 0 0.9`). | Conditions `snow, blizzard`; Slowness II, Mining Fatigue; freeze ticks build (frost overlay). | |
| 8.3 | Felt ≤ −8 °C indoors (cold belt, winter night). | Mining Fatigue; light freezing. A campfire nearby removes `cold`. | |
| 8.4 | Felt ≥ 33 °C outdoors (`/climate event start heat_wave` in a hot belt at noon). | Hunger effect; hunger bar drains faster (exhaustion). | |
| 8.5 | Drink a Slowness II potion, then stand in a storm. | The stronger potion is not replaced by the weather's Slowness I. | |
| 8.6 | `effects.enabled: false`, reload. | No effects, no speed modifier. Restore. | |

## 9. Temperature and plant growth

Set `/gamerule random_tick_speed 300` (or the 26.4 name of `randomTickSpeed`) on the scratch world to speed growth. Force-load the test chunks.

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 9.1 | `/climate temp` in several places. | The last line lists growth percentages for wheat, carrots, melon stem, spruce sapling and cactus. | |
| 9.2 | Plant 16 wheat at a spot at 20 °C and 16 at a spot at 5 °C (e.g. winter, or high up). Wait 2 min. | Warm plot near full growth; cold plot at roughly (5−3)/(12−3) ≈ 22% of the stages. | |
| 9.3 | Same cold plot, add a flat glass roof three blocks up and close all four walls. | `/climate temp` detects the greenhouse and growth improves. Open the door and compare with a sheltered plot in the same chunk. | |
| 9.4 | Below 3 °C (default curve min). | Wheat never grows; bone meal fails. | |
| 9.5 | Spruce sapling at −2 °C. | Grows (hardy curve min −6). Oak sapling at −2 °C: never grows. | |
| 9.6 | Cactus at 10 °C. | Never grows (heat-loving min 12). | |
| 9.7 | Bone meal on wheat at 7.5 °C, 20 tries. | About half succeed; a failed use is cancelled and keeps the bone meal. | |
| 9.8 | Amethyst buds, dripstone, grass spreading, fire. | Unaffected by temperature. | |
| 9.9 **(map)** | With Natural Resources rules: wheat outside Heartland in a kindred belt at 7.5 °C. | Growth ≈ 25% × 50%: both rules apply and multiply. | |
| 9.10 | Nether wart, chorus, mushrooms, cave vines. | Exempt; unaffected. | |

## 10. Events

For each event: start with `/climate event start <key>` (forced, at your position or world-wide), check visuals, sounds, effects and cleanup, then `/climate event stop <key>` and check the end sound and cleanup. Then test the natural start: `/climate event start <key> natural` must refuse when its conditions do not hold and start when they do. `/climate event` shows running events and time left; `/climate event list` shows weights, season multipliers and cooldowns.

| # | Event | Steps | Expected | ✓ |
|---|---|---|---|---|
| 10.1 | solar_eclipse | `/time set 0`, then `/climate event start solar_eclipse`. | Title and a falling beacon sound. With the pack, the vanilla sun and moon vanish at once and a black square sun in a square white corona stands where the sun was. No moon slides over the sun. Within 2 seconds the sky is dark (totality sound) with stars, and the land is as dark as night: monsters spawn naturally and zombies stand in the open without burning. The black sun moves with the time of day. Extra buffed hostiles come 16–32 blocks from survival players every 15 s, up to 8 near each player, including drowned in open water beside a ship. Beds refuse with "You can't sleep while the sun is dark." After 330 s (`total`) the sky clears, the vanilla sun is back and undead burn again. `/climate event list` shows `5% per day`. Preview with `/climate fog eclipse 1`, or `/climate fog eclipse 0.5` for a half-dark sky. | |
| 10.2 | solar_eclipse | `/climate event start solar_eclipse natural` at 6000 ticks, and a plain start at night. | Natural is refused (dawn only, 0–1800 ticks). The plain start at night is refused (daylight only, 0–11000). Set `daily-chance: 1`, reload and `/time set 23900`: one eclipse starts by 1800 ticks, and there is no second roll that day. | |
| 10.3 | volcanic_eruption | **(map)** `/climate volcano list` shows Pyre (built in). Stand 150 blocks from it (or `/climate volcano add` on a lava lake), start. | Warning 30 s: rumbling from the volcano's direction, smoke from the crater, camera shakes. Eruption: a blast heard from hundreds of blocks; with the pack a lava jet and a towering ash plume over the crater; lightning in the plume; large magma bombs arc out, explode at contact, excavate craters and leave hot lava. Dark ash fog and an orange-lit sky out to 600 blocks, temperature +5 near. End: bombs and models removed. | |
| 10.4 | volcanic_eruption | `natural` with no player within `trigger-distance` (600) of any volcano. | Refused. Within 600 of Pyre: starts. | |
| 10.5 | volcanic_eruption | Set `bombs.fire: true`. | Bomb explosions can ignite surrounding terrain. Restore. | |
| 10.6 | tsunami **(map)** | Stand on a beach a few blocks above sea level, drop some items and a boat nearby, start. | Message to get to high ground; bubbles and a whirlpool roar from the sea for 20 s while, with the pack, a wall of water rises ~110 blocks out. Then it rushes inland at 18 b/s with spray on the crest, crashes on the shore and shrinks as it runs up; it breaks on ground higher than its crest. Inside it: you, mobs, items and the boat are carried inland; 4 damage and Slowness II once per entity; fire put out. A player on ground above the crest is not touched. Both clients see real water moving inland. Inspect a previously dry block at the front and again after it drains. Existing ocean water remains. | |
| 10.7 | tsunami | `natural` with every player inland or more than `height` (14) above sea level. | Refused. | |
| 10.8 | heat_wave | Start in a temperate belt; `/climate temp` over 2 min; walk out past 900 blocks and back. | Events term ramps to +9 within 70% of 900 blocks, fading to the edge. It is also zero on ground of a belt not in the list, such as polar ground inside the radius. Growth curves shift; a pale warm haze on the horizon. Under open sky, drifting white ash and pale shimmer near the ground. Walking out shows "You leave the heat wave behind"; walking back in repeats the announcement. | |
| 10.9 | cold_snap | Start in a boreal belt. | Events term −12; cold effects may start; a light frost haze. Under open sky, snowflakes and a puff of frosty breath every few seconds. A leave notice at the edge or the belt border. `natural` refused in polar (not listed) and in summer by weight 0. | |
| 10.10 | sandstorm | Start in a desert. | Thick orange sand fog closing in at a few blocks, with blowing dust (0.95), strong wind along the prevailing direction, Slowness for exposed players, wind sound every 6 s. `natural` refused outside listed regions or biomes. | |
| 10.11 | aurora | Night, cold belt, start. | Stars brighten in a violet sky. 48 panels form two stationary arcs of mint and violet light at a nominal distance of 160 blocks. Decline the pack and check the translucent vanilla ribbons. Shimmering chimes every 9 s. Toward dawn it fades. `natural` refused in daytime or in warm belts. Preview: `/climate fog aurora 1`. | |
| 10.12 | meteor_shower | Night (13000–20000), start; also try by day. | Refused by day or after 20000. Glowing meteors (~1.5/s, about two blocks, a magma core in an orange glass shell) cross your sky trailing an unbroken line of sparks, with a faint whoosh. Set `impacts.chance-per-minute: 1`, reload, restart the event. A large meteor falls 36–96 blocks away over about three seconds, trailing smoke and lava drips. A sonic boom comes before it lands, then a flash, debris, an expanding dust ring and a jolt. It drops nuggets or shards and leaves a meteorite of blackstone, basalt and magma around a magma core in the crater. Set `big-chance: 1`: a bigger red-shelled meteor, a wider crater on fire and two drops. Over water: a steam and spray column, no crater. On land where a protection plugin blocks the blast: no meteorite. `/time set 22000`: the shower thins and ends by 22500. Watch from beside a second player and confirm the same high streak and impact position. | |
| 10.12a | blood_moon | `/time set 13000`, `/climate event start blood_moon`. | Title and a horn. Over ~40 s the moon (with the pack) turns from pale to blood red, the sky and fog go deep red and the ground takes red moonlight. Heartbeat ambience. Night monsters spawn with Strength and Speed, and every 20 s up to 3 more arrive near each survival player (cap 12), drowned at sea; with UCUCraft Mobs they wear blood moon variants. Beds refuse: "The blood moon keeps you awake." It ends at sunrise (23000). Preview with `/climate fog blood 1`. | |
| 10.12b | blood_moon | `/climate event list`; set `nightly-chance: 1` and reload; wait for a full moon (day number divisible by 8) at 12500 ticks. | Listed as `35% per full_moon night`. Starts on its own between 12500 and 14500 on the full moon, not on other nights; no aurora that night. | |
| 10.13 | scheduler | Set `scheduler.chance-per-check: 1`, `min-gap: 10s`, `check-interval: 10s`, reload; wait with **no player online**. | Events start on their own at map positions across the world (log line per start with coordinates), at most `max-concurrent`, respecting cooldowns and time/belt/region/coast conditions. Join and walk into one: its announcement appears on arrival. Restore defaults. | |
| 10.14 | cooldowns | Stop an event, then `/climate event list`. | That event shows its cooldown; it does not start naturally until it passes. Cooldowns survive a restart. | |
| 10.15 | Bukkit events | With a test plugin (or `/climate event start` and the console log): | `WeatherEventStartEvent` fires before start (cancel stops it: command says another plugin cancelled); `WeatherEventEndEvent` after the end; `SeasonChangeEvent` on season change. | |
| 10.16 | reload during events | `/climate reload` with events running. | Events end cleanly (skies return, bombs, waves, curtains and plumes removed), cooldowns set. | |
| 10.17 | event sounds | Stand 200 blocks from an eruption or tsunami. | You still hear it, from its direction, quieter with distance (fades out at each sound's `range`). | |
| 10.18 | crash cleanup | Kill the server (no clean stop) during an eruption, restart, visit the volcano. | No leftover plume or jet models: weather displays are not saved and strays are removed on chunk load. | |
| 10.19 | tornado | In a temperate plain, `/climate event start tornado`. Stand 40 blocks off, then walk in; drop items and leave a boat and a pig near it. | A dark rotating funnel with a dust skirt moves with the wind and roars from its direction. Items, the boat and the pig are pulled in, spun and thrown; in the core you take about 2 damage a second (sneaking pulls you 60% less). Grass, flowers and leaves are torn up and land elsewhere as blocks. Under a roof you are untouched. | |
| 10.20 | tornado and claims | Start a tornado next to a Countries claim and let it cross. | Entities are still thrown, but no block inside the claimed chunks is lifted. | |
| 10.21 | natural tornado | `/climate system spawn thunderstorm 400 1` over warm-temperate land, then `/climate event start tornado natural`. | It forms inside the storm, never at sea or in a cold belt. `/climate event list` shows its season weights (spring 1.6, winter 0). | |
| 10.22 | season colours | `/climate season set autumn`, then `spring`, `winter`, `summer`, each in an oak forest and in a jungle. | With no pack reload, within a few seconds each time, oak and dark oak leaves turn orange and red in autumn and dull brown-olive in winter, grass yellows; the jungle stays green all year. Spruce and birch leaves keep their fixed colours. `/climate season set autumn 8` at noon: the leaves are part way to winter. Night vision looks like vanilla. `resource-pack.season-colors: false` and `/climate reload` brings back vanilla colours. | |

## 10b. Season and weather items (needs UcucraftItems)

| # | Check | Steps | Expected | ✓ |
|---|-------|-------|----------|---|
| 10b.1 | cold clothing | `/climate season set winter`, stand outdoors in a cold belt at night with `/climate debug on`; put on the Fur Coat and Fur Hood (`/items give fur_coat`). | Felt temperature rises by up to 12 °C but not above 12 °C; the Cold effects stop once you are no longer below the cold threshold. | |
| 10b.2 | heat clothing | Summer, a hot belt at noon: Linen Shirt and Straw Hat, then the Fur Coat. | Shirt and hat lower the felt temperature by up to 9 °C (hat only outdoors); the coat raises it by 3 °C. | |
| 10b.3 | instruments | Hold the Thermometer, Weather Vane and Storm Glass (main and off hand), with the season line off (`/climate hud off`). | The line shows while held, with `21.4 °C`, `Wind from NE 45%` and `Tomorrow: Rainy` (matches the second day of `/climate`'s outlook). | |
| 10b.4 | footing | Snowshoes on snow and powder snow; Ice Skates on packed ice; Hobnail Boots during a slippery day. | Faster on snow (no potion particles or icon), walk on powder snow; much faster on ice; no sprint slide and no slippery effects with hobnail boots. | |
| 10b.5 | umbrella | Hold the Umbrella in rain, then jump off a 10-block ledge. | Rain effects stop as under a roof; you drift down slowly and take no fall damage. | |
| 10b.6 | waterskin | Drink 5 times in the heat, then right-click a water source. | Four sips cool you by 6 °C for 4 minutes, the fifth says it is empty; refilling gives 4 sips. | |
| 10b.7 | almanac | Right-click the Farmer's Almanac. | The weather screen opens, as with `/climate`. | |
| 10b.8 | finds | `/climate event start meteor_shower`, `volcanic_eruption`, a thunderstorm over a beach, an aurora at night. | Meteoric Iron in some craters, Pumice and Obsidian Glass beside bomb craters (never in the lava), Fulgurite where lightning hits sand, now and then an Aurora Shard drifting down with a chime. | |
| 10b.9 | food | With UCUCraft Farming dishes: eat Hot Tea and Chili Stew in snow, Iced Tea and Garden Salad in a desert at noon; watch `/climate temp` or a Thermometer. | Warming foods raise the felt temperature only while you are cold, cooling foods lower it only while you are hot, for the minutes under `gear.food`; buffs from several foods add up and expire on their own. | |

## 11. Integrations

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 11.1 | With Natural Resources: `/climate info` in several regions. | `Here: <region>, <belt>`, matching `/nres here`. | |
| 11.2 | Remove Natural Resources, restart. | Plugin still runs; belts from biome temperature (`*` in HUD); shore fog from beach biomes; tsunami direction from ocean biomes; region modifiers inactive. | |
| 11.3 | PlaceholderAPI: `%climate_temperature%`, `_temperature_int`, `_weather`, `_conditions`, `_wind`, `_wind_from`, `_region`, `_belt`, `_events`. | Match `/climate info` (values update every 0.5 s). | |
| 11.4 | API: another plugin calls `Bukkit.getServicesManager().load(WeatherApi.class)`. | Returns season, temperature, local weather and events. | |

## 12. Performance

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 12.1 | 20 players or bots in the weather world, mixed weather, `/spark profiler start`, 5 min, with a thunderstorm and an eruption running. | UcucraftWeather under 1 ms per tick on average, no spikes over 5 ms. The plugin never loads chunks: check that the chunk count does not rise from weather alone. | |
| 12.2 | `/climate timescale 60` for 5 min under spark. | Atmosphere tick stays small (systems are capped). | |
| 12.3 | Packet budget: one player in fog and wind. | At most one fog, one snow, `wind.particles.count` streaks and one leaf packet per particle interval (5 ticks). | |
| 12.4 | 2,000 crops in random-tick range at `random_tick_speed` 300. | Growth temperature is cached per chunk (30 s): no measurable cost in spark beyond the event handler. | |

## 13. Persistence and reload

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 13.1 | Change season, add a volcano, trigger an event, restart. | Day offset, volcanoes and cooldowns are kept (`data.yml`). Systems are regenerated (with random ages), not restored. | |
| 13.2 | `/climate reload` ten times. | One set of tasks (no doubled particles or effects). | |
| 13.2a | Stop the server cleanly with players online in fog. | Their time resets (no stuck fog after a plugin-less restart). | |
| 13.3 | Break a config value (e.g. `particle: NOT_A_PARTICLE`), reload. | A warning naming the key; a safe default is used; the plugin keeps running. | |
| 13.4 | Remove a world from `worlds`, reload. | Weather stops there; players get their normal weather back. | |

## 13b. Nether Rift

| # | Steps | Expected | ✓ |
|---|---|---|---|
| 13b.1 | Build an obsidian frame and light it with flint and steel; stand in a portal that was in the world before. | No portal forms; one line says portals do not light; the old portal carries no one. Items thrown into it stay. | |
| 13b.2 | `/worldevent start nether-rift 3m`. | Chat gives the rift's coordinates; a crack 38 blocks tall, rimmed with obsidian and amethyst and filled with violet particles, stands on dry land away from claims with crystal spikes around it. Its blocks can't be broken, and nobody is stuck inside them. `world-events/rift.yml` exists. | |
| 13b.2a | `/worldevent time nether-rift …` so that it opens in 11 minutes. | Chat names the coordinates 10, 5 and 1 minutes before; someone who joins in between is told too; the ground there can't be dug or built on; it opens at those coordinates. | |
| 13b.3 | Walk into the tear, then into the Nether end. | You arrive two blocks in front of the other end each time. A boss bar counts down in the Nether and near the overworld end, and goes away 48 blocks off. | |
| 13b.4 | Break, build in, pour lava into and blow up either end. | Nothing changes. | |
| 13b.5 | Stay in the Nether until it closes. | Warnings at 1 minute (with a title), 30 and 10 seconds name the way back. At the close you die "left behind in the Nether" and the names are broadcast. Both ends are as they were before; `rift.yml` is gone. | |
| 13b.6 | Log out in the Nether while a rift is open and log back in after it closed. A respawn anchor in the Nether, then die. | You die a second after logging in. You respawn at the world spawn and the anchor keeps its charges. | |
| 13b.7 | Open a rift with a player in the Nether, then `stop`, and start the server again. Open one more and kill the server process. | The player is pulled back to the overworld end before the stop; after either start both ends are restored ("Closed a Nether rift left open…" after the crash). | |

## Additional weather checks

| Case | Steps and expected result |
|---|---|
| Player panel | Open `/climate` as a non-op. Compare temperature, wind and local events with `/climate info`. Open Field guide and verify the rules match the installed configuration. |
| Snowy biomes | With drifting systems cleared, observe a snowy plains biome for six minutes. Most of the cycle has snow, with a clear break. A neighbouring ordinary plains biome receives no extra precipitation. Check the panel reports snow during a shower. |
| Earthquake | Start `/climate event start earthquake`. Two grounded survival players at different distances receive successive tremors, debris and a brief jolt. Check a flying player and a player outside the radius. |
| Volcano bounds and cooling | Run `/climate volcano add`, `/climate volcano bottom` in a lake and `/climate volcano top` at Y 124. Start an eruption. Observe the connected lake rising and widening one block per level up to Y 124. Stop the event. The raised layers drain top down. Only runoff and magma deposits cool into rock. Repeat with an unload, a restart and a player replacing a lava cell. Check adjacent natural lava and the replacement block. |
| Interrupted tsunami | Stop or reload while water is inland. Unload and revisit a wet chunk. Event water drains, with existing water and player replacements intact. |
| Event haze | Run each event alone at its centre. Compare peak fog against its `fog.density` setting, with visibly lighter haze for meteors and aurora than for a tsunami or eruption. |

## Regional weather and disaster checks

| Check | Expected result |
| --- | --- |
| Check `/climate info` and `/climate` on two clients in one region, restart, then skip a day. | Same daily outlook in the region and after restart. The next day uses a new roll. Moving systems still change local conditions. |
| On a test world, use the README earthquake schedule with the local biome and landmass, chance 1, interval 10s and min-gap 0s. | Wrong biome, season or island prevents a start. A matching player triggers one event. `/climate event list` shows that rule's timer after a restart. Verify a second island has its own cooldown. |
| In survival compare standing, crouching, jumping and flying during a quake. | After the warning, the main front deals distance-scaled damage once. Bracing reduces it. Later fronts diminish and only jolt grounded players. |
| Compare contact with natural and managed lava under identical conditions. | Extra damage applies to eruption cells. On open ground the front can move three steps per update. No global eruption appears even with old YAML. |
| Run a wave diagonally into a ridge, then stop it. | Low water covers the swept strip, higher water recedes first and broken segments stay broken. Check cleanup after chunk reload. |
| Visit a cold beach in winter, then warm the coast above 2 °C. | Exposed still water freezes offshore, then plugin ice melts. Existing ice and player replacements survive. Check unload and restart. |
| Sprint outside on slippery ground and in summer heat, then walk under cover. Set particle-density to 0 and back to 1. | Outdoor sprinting has momentum or extra exhaustion as appropriate. Seasonal accent particles toggle. |
| Start a local event and a cyclone with Dynmap enabled. Start Blight on a dedicated test save. | Check the three layers, actual Blight bounds, arrows, cyclone eye and moving weather. End events and reload. Stale markers disappear, claims remain. Repeat startup without Dynmap. |

## 14. Web map layers

Needs Dynmap with `type: ucucraftweather` under components (see the README).

| # | Step | Expected | ✓ |
|---|------|----------|---|
| 14.1 | Start the server; open the map; open the layer picker. | Wind, Fog clouds, Cyclones and Event effects are listed; Cyclones and Event effects are on. `plugins/dynmap/web/ucucraft/weather_world.json` exists, has `cyclones`, `events` and `fogThreshold`, and is rewritten every 15 s. No tick spikes in `/spark tps` while it builds. | |
| 14.2 | Turn on Wind. | A colour field with a legend (Wind %); calm air nearly clear over the terrain. Tapered white streamlines move downwind, faster and brighter in strong wind. | |
| 14.3 | Hover over a cell, then stand there and run `/climate info`. | The map's wind % and direction match the in-game reading (within smoothing). | |
| 14.4 | `/climate system spawn cyclone 600 1` and wait for the next refresh. | Spiral bands turn around a clear eye with a bright eyewall and a strength label. A forecast cone points along its motion; after a few refreshes a dotted track trails behind. The storm keeps moving between refreshes. | |
| 14.5 | Turn on Fog clouds; `/climate event start volcanic_eruption` at Pyre. | Drifting cloud banks only where fog is at least 45% (hover shows the %): dark ash around the volcano, pale sea mist offshore. No clouds where fog is light. | |
| 14.6 | With Event effects on, start each event with `/climate event start <key>`. | Eruption: amber warning pulse, then glow, lava bombs, lightning and an ash plume downwind. Tsunami: red dashed warning line, then crests moving landward. Earthquake: rings at each shock. Heat wave: shimmering rings. Cold snap: snowflakes. Sandstorm: swirling dust. Tornado: a fast dark three-armed spiral with debris circling at its reach. Aurora (night, cold belt): green and violet ribbons along the belt. Eclipse: dim map and a shadow crossing west to east, darkest at totality. Blood moon: a pulsing red wash. Meteor shower: streaks. | |
| 14.7 | Switch between the flat and surface maps, zoom and pan. | Layers stay aligned with the terrain on both projections; circles become the map's ellipses; streamlines restart after each move. | |
| 14.8 | Switch to the Nether. | No layer and no legend (no data for that world). | |
| 14.9 | Add the `ucucrafttheme` component and reload Dynmap. | UCUCraft badge top left with a Snow switch; frosted blue zoom, layer, location, clock and sidebar panels; tab titled "UCUCraft · Sundered Sea map". Snow falls over the map and stops when switched off, and stays off after a reload of the page. | |
| 14.10 | With events running, look for outlines. | No circles or rectangles around events, cyclones or Blight; only their animations. The layer picker has no World events layer. | |

