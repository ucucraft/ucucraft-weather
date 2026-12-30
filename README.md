# UCUCraft Weather

Paper plugin (Paper 26.4 build 61, Java 25) for regional seasons and weather on the Sundered Sea. Each place has its own temperature, rain, fog and wind. Weather systems drift across the map with the wind, and seasons change what forms. The plugin adds world events such as eclipses, blood moons, eruptions and tsunamis, buffs and debuffs, and growth limits from temperature.

The test protocol is [docs/TEST_PROTOCOL.md](docs/TEST_PROTOCOL.md).

## Weather menu

Run `/climate` to see local weather, the season, felt temperature, shelter, wind, precipitation, cloud cover and visibility. Select the events and effects card for full details and live countdowns. **Four-day outlook** shows today and the next three in-game days for the current region. It follows the season calendar, including day skips. A passing storm or local event can still change actual conditions. The forecast button disappears when daily weather is disabled.

Open **Field guide** or run `/climate guide` for weather systems, enabled events, greenhouse instructions and climate effects. Scroll with the mouse wheel, click to select, sneak to go back and press F to close. `/climate info` still prints a reading in chat.

Install the matching Countries and Weather builds together for the shared overlay. Countries supplies the cursor, screen size, theme and UI pack. Its pack prompt, combat restrictions and interruption settings apply to Weather too. Weather's separate effects pack controls sky, sound and event visuals. Weather uses Paper dialogs for local conditions and the guide when Countries is absent, and also while the overlay cannot open: aboard a ship or other vehicle, in water, gliding, on fire or just after taking damage.

## Regional weather and Dynmap

Use `/climate` to see today's regional outlook alongside the current weather. At dawn the calendar picks a new outlook from the world seed, day and region. Open water and unmapped terrain use 768-block sectors. The outlook survives a restart and follows calendar skips. A rainy day supplies baseline precipitation, a windy day strengthens light winds, and a misty day adds fog. Hot and frosty days shift temperatures by +4 and −5 °C. Fair days leave moving weather systems in control. Outlooks don't switch at a region's border: within `blend-distance` blocks (96) of it, each side's outlook is mixed with the neighbour's by how much of the surrounding area each covers. Walking from a rainy region into a misty one, the rain thins and the fog thickens across a band about 190 blocks wide. Region wetness, fog and wind, and each belt's prevailing wind, blend the same way. Set `blend-distance: 0` for hard edges.

Spring rain and winter snow can make exposed ground slippery. Sprinting adds momentum on slippery ground. Walking or sneaking avoids it. Summer heat costs extra exhaustion while sprinting outside. Autumn favours stronger winds. Watch for spring petals, summer fireflies, autumn leaves and winter flurries. Tune `particle-density` from 0 to 3 for ambient weather, wave spray and quake debris.

In cold belts, exposed coastal source water near players freezes at −3 °C and thaws at +2 °C. Only ice created by Weather is tracked in the chunk. Disabling `shore-ice` thaws tracked ice gradually as chunks load. The `daily-weather`, `greenhouses` and `shore-ice` switches default to true.

**Greenhouses** work with a flat glass or stained glass ceiling 2–6 blocks above the crop. Enclose a rectangular interior up to 11 × 11 with solid opaque blocks, glass, panes or closed doors from crop height to the roof. Run `/climate temp` inside at crop height to check the enclosure. Weather pulls the growth temperature 80% toward 22 °C. The separate Natural Resources plant rules still apply.

**Dynmap** is optional. Events, cyclones and Blight appear as animations without outlines (below), and the hover readout names them with the time left. Blight uses its affected chunk bounds. Regional weather (hidden by default) shades each cell with an outdoor sample and its wind. The grid is capped at 20 × 20 cells per world. Change `dynmap.grid-spacing` (896 blocks), `dynmap.refresh-seconds` (10) or `dynmap.enabled` in config.yml and run `/climate reload`.

**Animated layers.** A map script adds four layers. Hover over any of them for the wind, fog, cyclone and events under the pointer.

- **Wind** works like Windy. Wind speed is a colour field from blue (calm) through green and yellow to red and purple (gales). Calm air stays nearly clear so the terrain shows through. Tapered white streamlines drift downwind, longer, brighter and faster where the wind is stronger.
- **Fog clouds** draws drifting cloud banks only where fog reaches `thresholds.fog` (45%), the level at which players get fog in game. Clouds take each fog profile's colour, blend between kinds, cast a soft shadow, and move with the local wind.
- **Cyclones** (on by default) draws spiral cloud bands around a clear eye and a bright eyewall. The bands turn in the storm's direction and fade with its strength. Each cyclone has a dotted past track, a short forecast cone along its motion and a strength label. Between refreshes it keeps moving at its last speed.
- **Event effects** (on by default) has one animation per event. Eruptions pulse amber in the warning, then glow and throw lava bombs, lightning and an ash plume that drifts downwind. A tsunami sends crests landward from the sea at the wave's real speed. An earthquake sends rings out at each shock, fading with the aftershocks. Heat waves shimmer, cold snaps snow, sandstorms swirl dust along their wind, and a tornado spins a dark spiral with debris at its reach. Auroras hang as curtains along their belt: a bright green lower edge, rays that shimmer and slide, fading poleward into violet. An eclipse dims the map while the moon's shadow crosses it, and a blood moon washes it red. Meteor showers streak across the screen, and a Blight rectangle pulses with spores. The plugin samples wind and weather fog every `dynmap.field.spacing` blocks (80) across the weather bounds. It spreads the work over a few milliseconds per tick and writes `ucucraft/weather_<world>.json` into Dynmap's web folder every `dynmap.field.refresh-seconds` (15). It also installs `js/ucucraftweather.js` there. Add the script to `plugins/dynmap/configuration.txt` under `components:` and run `/dynmap reload`:

```yaml
  - class: org.dynmap.ClientComponent
    type: ucucraftweather
    show-wind: false   # true turns the layer on when the map opens
    show-fog: false
    show-cyclones: true
    show-events: true
```

**UCUCraft theme.** The plugin also installs `js/ucucrafttheme.js`, a winter look for the whole map page: a UCUCraft title badge, frosted ice-blue panels for every control and the sidebar, a night-blue backdrop, the tab title and icon, and light snowfall with an on/off switch (remembered per visitor, off for visitors who ask for reduced motion). Enable it with another component:

```yaml
  - class: org.dynmap.ClientComponent
    type: ucucrafttheme
    title: UCUCraft
    subtitle: Sundered Sea
    snow: true
```

Weather layer keys: `refresh` (seconds), `opacity` (wind colour, 0.55), `fog-opacity` (0.85) and `particles` (density, 1). Set `dynmap.web-dir` when Dynmap's web files are not in `plugins/dynmap/<webpath>`. `dynmap.field.smoothing` (3) softens what is left of the edges between regions on the map.

**One weather state for everyone.** Weather systems, daily outlooks, fog and events run across the whole map whether or not anyone is there. The map, the Wind and Fog layers and each player see the same state. Natural starts choose a place from the climate map: earthquakes anywhere on land, sandstorms in their regions, heat waves and cold snaps in their belts, tsunamis on low coasts, and eruptions at any volcano. Sky events (eclipse, blood moon, aurora) have their own roll per day or night instead. A volcano whose crater no one has loaded needs the lake surveyed by an earlier eruption (`lower`/`upper` in data.yml). Its lake then fills from existing chunks loaded in the background, without generating new ones. Eclipses roll once a day as the day begins, blood moons and auroras once a night; sky events are checked every second, so they start right at sunrise or nightfall. Block changes, mobs, sounds and visuals happen only in loaded chunks and for players in range. A player who walks into a running event gets its announcement. Biome haze (pale gardens, swamps, snowy peaks) and the underground cut-off are added per player because they belong to the place rather than the weather. Biome-keyed schedules and sandstorm biomes can only be checked in loaded chunks, so they still start around players.

### Scheduling by biome and landmass

Run `/climate info` at the destination for its biome and landmass ID. In events.yml, add named schedules under the event you want to control. For example, replace the example island ID with your own.

```yaml
events:
  earthquake:
    schedules:
      northern_fault:
        landmasses: [land_-236_-1492]
        biomes: [minecraft:stony_shore, minecraft:snowy_beach]
        seasons: [winter, autumn]
        interval: 10m
        chance: 0.1
        cooldown: 2h
```

Each rule gets one roll per eligible interval, independent of player count. All supplied filters must match the same player. Omitted lists match everything. Use separate rule names for independent clocks. The next roll and cooldown persist per world, event and rule. `/climate event list` shows their timers. A named schedule replaces that event's weighted or nightly roll. Other events keep their normal rolls. The world concurrency limit, minimum gap, event-specific targeting and one active instance per event type still apply. Global sky events retain their normal reach. Volcanoes need a matching player near a usable vent. Manual starts bypass schedule filters.

Landmasses come from connected dry terrain sampled every 32 blocks on the default Natural Resources map. Narrow channels and small islands may merge or disappear. IDs use the first dry sample and can change with map bounds or terrain data. A nearby shoreline shares the island ID. Other areas report `sea` or `unmapped`. Without Natural Resources, use biome filters.

## How it works

**Regions and belts.** When [UCUCraft Natural Resources](../ucucraft-natural-resources/README.md) is installed, the plugin reads each column's region, climate belt and surface height from that plugin's map raster through its `ClimateMap` service. Without it, belts come from vanilla biome temperature, and the region and shore features fall back to biomes.

**Calendar.** Four seasons of 8 Minecraft days each by default (`climate.yml` → `seasons`). The season follows the world's full time plus a saved day offset, so `/time` and sleeping move it. The hottest point is the middle of the season keyed `summer`.

**Atmosphere.** There is no grid. Each world holds a few dozen weather systems: circles with a position, radius, intensity, lifetime and velocity. Types are showers, fronts, thunderstorms, cyclones and fog banks. The weather at a point is computed from the systems that cover it:

- precipitation `1 − Π(1 − pᵢ)`, scaled by the region's wetness;
- storm, fog and cloud as maxima;
- wind as the prevailing wind, plus the systems' motion, plus cyclone rotation.

Systems ride the prevailing wind (belt direction with a slow swing and gusts). Cyclones form only over warm open sea, drift poleward, have a calm eye and an eyewall, and weaken over land. How many of each type form depends on the season and the belt or region climate.

**Temperature (°C)**

```
belt mean + region offset + seasonal swing × cos(year) + daily swing × cos(day)
− altitude lapse − rain and storm cooling + sun (day, open sky, no cloud) + events
```

A roof pulls the result toward the shelter temperature. Enclosed greenhouses give crops a further bonus. Deep underground it settles near the annual mean. Players also feel nearby fire, lava and campfires when it is cold.

**What players get.** Updates run per player every 10 ticks (0.5 s); particles every 5 ticks.

- **Rain and snow** are sent only to that player (`setPlayerWeather`), so neighbours can have different weather. Real world weather stays clear. Where the client would draw rain but the plugin's temperature says snow, shared snowflake particles fall instead. Snowy biomes get additional showers for roughly 72% of each six-minute local cycle with the default settings. Set the biomes and coverage under `rain.snowy-biomes` and `rain.snow-coverage`. Thunderstorms add lightning effects nearby.
- **Fog** is real client fog, like the nether's: it thickens with distance, tints the sky and darkens at night. Each player gets their own (see "Fog and sky" below). Fog sources:
  - persistent biome fog (pale garden, snowy slopes, swamps and more, scaled by season);
  - sea mist near any coast, strongest at dawn;
  - fog banks;
  - rain mist;
  - events (ash, sand).
- **Wind** shows as streak particles, falling leaves in forests and a wind sound. Walking with it under open sky is faster, and against it slower.
- **Buffs and debuffs** are configured rules on conditions (`clear cloudy rain snow storm blizzard fog windy heat cold day night`). For example, storms slow you, a blizzard freezes, cold slows mining, a felt −20 °C or less also freezes, and heat drains hunger.
- **Plant growth** follows per-plant temperature curves: below `min` or above `max` nothing grows, and between them growth rises to full at the optimum. Bone meal follows the same chance. This multiplies with Natural Resources' regional rules.

**Events** (`events.yml`). By default a scheduler rolls every minute and picks by weight × season multiplier. It respects cooldowns, a minimum gap between events and a concurrency limit. Every event has announcements, start, loop and end sounds, and duration and cooldown settings.

**Sky events** (solar eclipse, blood moon, aurora) work differently. Each gets one roll per eligible day or night with its own chance (`daily-chance` or `nightly-chance`). An eclipse rolls as the day begins. A blood moon rolls at nightfall and lasts until sunrise. An aurora rolls once a night and runs for its `duration`. Sky events take no event slot, don't delay other events, and only one runs at a time. The blood moon rolls before the aurora.

| Event | What happens |
|---|---|
| `solar_eclipse` | Starts at sunrise, world-wide (5% of days by default), and lasts `total` (330 s). At once the vanilla sun and moon are gone and a black square sun with a white corona stands in the sun's place. The sky falls dark within 2 seconds, with stars and a cold dip, and stays so until the end. The server is as dark as night, so monsters spawn naturally and the undead stop burning. Extra buffed mobs come for players near the surface, with drowned at sea. Beds don't work. |
| `blood_moon` | A whole night, world-wide, on full moons (35% of them by default). The moon turns from pale to blood red, with a red night sky and moonlight. Night spawns are buffed, and extra monsters arrive around players as natural spawns, so UCUCraft Mobs dresses them from its `blood_moon` pool. Nobody can sleep. |
| `volcanic_eruption` | At a registered volcano: warning tremors, then a lava and smoke column, ash fog and heat. Lava rises through the vent and spills down the slopes in up to 12 streams at three steps per update. Eruption lava deals 1.75× normal contact damage. Large magma bombs excavate craters and leave lava that cools to basalt and blackstone. |
| `tsunami` | On a coast with a player near sea level: receding-water warning, then a wall of water rushes inland, knocks back entities and floods low ground. The crest sweeps intervening blocks, breaks against high ground and leaves a receding current. Higher water drains first. |
| `heat_wave` / `cold_snap` | Local temperature anomaly with a ramp, affecting growth and effects. It covers a 900-block radius and only ground in its belts, so it stops at a climate border. Players get a notice when they walk in and out. Inside, under open sky, a heat wave shows shimmer and drifting ash, and a cold snap snowflakes and frosty breath (`particles`, 0–3). |
| `sandstorm` | Desert regions: dense sand fog, strong wind, slowness. Some storms (`music.chance`, 15%) bring an original dance tune on note blocks for the players in the thick of it, on the music slider. `music.sound` plays a sound from a resource pack instead. |
| `aurora` | Night, cold belts: violet and green curtains in the northern sky. |
| `meteor_shower` | Night only: it starts between 13000 and 20000 ticks and ends by dawn. Large glowing meteors (a magma core in a fiery shell) leave continuous spark trails. Impacts come with a smoke trail and a sonic boom, then a blast, shockwave, debris, loot and a crater holding a meteorite of real rock (blackstone, basalt and magma around a magma core). Rare great meteors (`big-chance`) hit harder and set the crater on fire. Meteors that land in water burst into steam. The meteorite is only placed where the blast carved the ground, so protected land stays untouched. |
| `tornado` | Drops out of a strong thunderstorm or cyclone over land in the temperate, warm-temperate and subtropical belts, mostly in spring and summer, and travels with the wind for 3 to 6 minutes. A dark rotating funnel with a dust skirt, a roar heard 160 blocks off. Exposed players, mobs, items and boats within 16 blocks are pulled in, spun and thrown; the core deals 2 damage a second. Sneaking cuts the pull by 60%, and anything under a roof is left alone. Grass, flowers, saplings, leaves and snow are torn up and thrown as falling blocks, never inside a Countries claim. |
| `earthquake` | A three-second warning precedes an outward main shock and weaker aftershocks. Grounded players take up to 4 damage once. Crouch to reduce damage and knockback by 60%. |

Each event has a fog profile and peak density in `events.yml`. Eruption ash peaks at 50% and leaves about 200 blocks of sight, sand at 90%, tsunami mist at 60%, earthquake dust at 42%, eclipse mist at 36%, heat haze at 35%, cold haze at 30%, blood mist at 22%, meteor mist at 16% and aurora haze at 10%. A regional event fades with distance. Eclipse, blood moon and aurora include their mist distances in the generated sky timelines, so restart after changing those sky profiles. The blood moon uses the `blood` fog profile. In an existing config.yml, add it under `fog.profiles` (copy it from the bundled file). Without it the red sky still shows, but without the red mist.

Other plugins can listen to `WeatherEventStartEvent` (cancellable), `WeatherEventEndEvent` and `SeasonChangeEvent`. Eclipse mobs carry the PDC tag `ucucraftweather:eclipse_mob`, and extra blood moon mobs carry `ucucraftweather:blood_moon_mob`.

## Season and weather items

With UCUCraft Items installed, its season and weather items work here by id (`gear` in config.yml):

- **Clothing** changes the felt temperature, which drives the cold and heat effects and the readings. Warm pieces help only below the comfort range (12 to 24 °C felt) and never push you past it; light pieces cool only above it. Fur Coat +8 °C in the cold but +3 °C in the heat, Fur Hood +4, Christmas Hat +2, Linen Shirt −5 in the heat, Straw Hat −4 outdoors by day, Hand Warmer +6 in either hand.
- **Instruments** in either hand add a reading to the season line, and show it even when the line is off: the Thermometer shows the felt temperature, the Weather Vane the wind and the Storm Glass tomorrow's regional outlook.
- **Footing.** Snowshoes walk on powder snow and give hidden Speed I on snow; Ice Skates Speed II on ice; Hobnail Boots ignore slippery ground (no slippery effects and no sprint slide).
- **Umbrella** in either hand counts as a roof for the outdoor effect rules (rain, snow, sun) and slows a fall.
- **Wings** from Items fold in the weather listed for them in `gear.wings`: they won't open, and close
  in mid-flight. Wasp Wings fold in rain, snow and storms, Dusk Wings in daylight, Ember Wings in the cold,
  Rime Wings in the heat. Rain, snow, storms and daylight count only under open sky; heat and cold are felt.
- **Waterskin.** Right-click to drink: 6 °C cooler for 4 minutes and no hunger exhaustion, 4 sips; right-click water to refill.
- **Food.** Dishes from UCUCraft Farming (`gear.food`): Hot Tea +5 °C for 5 minutes, Coffee +3 for 4, Chili +4 for 2 and Chili Stew +8 for 6 in the cold; Iced Tea −5 and Garden Salad −4 for 5 minutes in the heat. Like clothing, they act only outside the comfort range, and several add up.
- **Farmer's Almanac.** Right-click opens the weather screen: season, days left, outlook and events.
- **Finds.** Meteors that land leave Meteoric Iron (35%), lava bombs throw Pumice (25%) and Obsidian Glass (8%) clear of their lava, lightning on sand or gravel leaves Fulgurite (60%), and under an aurora at night a shard may drift down to each player outdoors once a minute (4%). Chances are under `gear.drops`.

## Fog and sky

The 26.x client takes fog colour and distance, sky colour, sky light and the sun and moon angles from datapack timelines that follow the overworld clock. The plugin's bootstrap (`paper-plugin.yml` → `WeatherBootstrap`) generates two timelines from `fog.profiles` before the server loads data packs. They change nothing in normal clock time and give every look (each fog profile at 32 densities, 10 eclipse levels, 6 aurora levels, 6 blood moon levels) its own range far in the future. `SkyFx` shifts each player's clock (`setPlayerTime`, relative) into the range of their look by a multiple of the moon cycle, so time of day and moon phase are unchanged. Fog rolls in and lifts one density step at a time: `fog.fade-seconds` (8) is the time from clear to full density. A change of profile thins the old fog before the new one thickens, and brief changes under tree cover are ignored. Biome haze thickens over `fog.biome-blend` blocks (24) into its biome instead of starting at the first block. Rain itself fades in and out over about 5 seconds: the server ramps per-player rain at a fixed rate. Coast mist thins inland and thickens offshore. The Heartland gets lighter daytime haze. Profile colours and the profile list apply after a restart.

- **Eclipse.** All ten eclipse levels of the timeline turn the vanilla sun and moon straight down, out of sight, and drop the sunrise glow. The pack draws the black sun with its corona 64 blocks out where the sun would be. It is moved every 2 ticks and glides to where the sun will be, so it keeps pace with it. Players without the pack see the dark sky without a sun. The ordinary eight moon phases keep their vanilla textures and timing.
- **Server darkness.** The 26.x server reads its sky light level and whether undead burn from timelines too. The data pack adds a world clock, `ucucraft_weather:events`, and a third timeline, `fx_server`, on that clock. The plugin pauses the clock at the running eclipse's level. At totality the server's sky light falls to its night value, so natural spawning works and the undead stop burning from level 6 of 10. The clock returns to 0 when the eclipse ends, and on every plugin start in case the server stopped during one.
- **Blood moon.** The red sky, fog and moonlight come from timeline slots after `day`. With the pack, a square red moon is drawn over the vanilla full moon. Its item tint deepens from pale to blood red as the event strengthens.
- **Aurora.** Each world rolls once per night (85% by default) unless a blood moon is already up. The lights cover the polar, subarctic and boreal belts and end by dawn. Snow and rain pause across these belts while the lights are visible. Look north for a continuous arc of green rays, a faint pink fringe and a higher violet veil. The 48 panels form two arcs around fixed anchors, with a nominal distance of 160 blocks. Short client render distances scale the arcs down. On long trips each arc fades out and reappears at a fresh anchor in turn. Without the pack, players see tapered translucent ribbons. Restart after changing `curtains.count` so the generated pack matches the number of panels.
- **Eruption.** Run `/climate volcano add` at the volcano, then `/climate volcano bottom` in or directly above lava. Check the count of connected lava blocks at that Y. Run `/climate volcano top` at the desired final height. Each eruption rescans the connected lake, raises it one level, and spreads into the four side neighbours of each rising block. Each new edge can spread again on the next level. Walls block growth. The lake drains from the top down when the event ends or is stopped. Old radius values are ignored. Without explicit bounds, the plugin looks for surface lava at the registered point and a spillway in loaded terrain.
- **Tsunami.** A wave rises offshore and carries players, mobs, items and boats inland. A shallow surge with taller channels puts real water on low ground as the crest passes. Water recedes behind it, including after an interrupted event.

- **Season colours.** Grass, leaves and leaf litter take the colours of the first weather world's season: fresher and lighter in spring, deeper in summer, orange and red leaves and straw grass in autumn, dull olive and bare brown in winter. Over the last `resource-pack.season-fade-days` (2) of a season they fade into the next. The hottest biomes (jungles, deserts) keep their colours, and so do biomes with fixed colours (swamps, badlands, cherry groves) and the fixed spruce and birch leaves. Colours the map's data pack gives its own biomes (the orange dappled forest, cherry groves, leaf litter in dark forests and swamps), and their blends with the neighbouring biomes, keep their colours too: the shader repaints only tints within a few steps of vanilla's colour maps, which the season colours were fitted on, and fades out beyond (further away the fit turned them magenta, purple or bright green). The pack's shaders do the repainting, so the season changes with no pack reload: the data pack's season clock sets the night vision colour to a marked value, the lightmap shader passes the season on to the terrain shader and keeps vanilla night vision, and the terrain shader repaints each grass and leaf tint. The shaders sit in a pack overlay for resource format 104 only, so other client versions skip them. Sodium draws chunks with its own shaders, so the overlay also replaces Sodium 0.9's terrain shaders (`assets/sodium/shaders/blocks/block_layer_opaque.*`, adapted from Sodium under the PolyForm Shield License 1.0.0) and tells Sodium not to warn about the vanilla one. Sodium bakes face shading and ambient occlusion into the vertex colour, which vanilla applies afterwards, so for each of the four face shades the vertex shader finds the occlusion step (0.2 apart) that brings the colour nearest the brightness a map colour of its hue has, and the fragment shader picks the face's from its direction; on every map colour that finds the exact factor. Sodium Extra patches its fog varyings into the same shaders at locations 4 and 5, so the season varyings sit at 8 to 12. Iris without a shader pack draws with Sodium's shaders; Iris shader packs replace them and show vanilla colours. A new Sodium version may change its shaders: if it does, Sodium players can get errors or wrong terrain until the copy is updated. There is no second colour pack: resending one at each season change reloaded every client's resources, even mid-fight. To change the looks, edit `tools/season_colormaps.py`, run it and then `tools/season_shader.py` (both take a client jar), which fits the shader to the maps in `tools/seasons/`.
- **Resource pack:** built at startup, served on port 8102 next to the items pack (`resource-pack` in config.yml), copied to `UcucraftWeather-Pack.zip`. Players without it get real fog and skies, particles instead of models, and the vanilla `fallback` sounds.
- **Sounds:** pack sound events (`ucucraft_weather:*`) built from vanilla files. Event sounds come from the event's direction and fade over `range` blocks, so they carry past vanilla's 16 blocks.

## World events, the Nether Rift and the Enderstone Blight

Weather also runs scheduled world events, which used to be the separate UcucraftWorldEvents plugin: the **Nether Rift** and the **Enderstone Blight**.

### Nether Rift

Players cannot open the Nether themselves. Lighting an obsidian frame does nothing but put out a line (`event.rift.portal-blocked`), portals that were already in the world carry no one, and mobs and items do not travel through portals at all. Instead the **Nether Rift** opens every 3 hours, give or take 30 minutes, for 20 minutes:

- It tears open on dry, nearly flat ground 400 to 3,000 blocks from the world spawn, at least 4 chunks from any Countries claim, in chunks that are already generated. Its other end is near the matching Nether position (overworld ÷ 8). It stands on solid ground with headroom when there is some, and otherwise in a chamber carved at y 70. Lava around that end is turned to blackstone. The gate is a pointed crack in the air, 38 blocks tall in the overworld and 13 in the Nether, rimmed with crying obsidian and amethyst. Crystal spikes lean around it and crystal spreads over the ground (`RiftShape`). Of the places it tries, it takes the first one on open, even ground, or else the most open one. There are no portal blocks: `RiftLight` fills the crack with a thick violet swirl of particles that turns red in the last minute, and invisible light blocks give the glow. None of it needs the weather pack. Anyone standing where crystal grows is moved to the front of the gate. Neither end goes where it would cut through a chest or other block entity.
- Everyone is told 10 minutes, 5 minutes and 1 minute before a scheduled rift opens, with its coordinates (`notices`, in seconds; `[]` for none). Its place is picked at the first notice and can't be built on or dug up from then on; if a country claims land there first, it moves and the opening line gives the new place. A rift started by command opens at once.
- Its coordinates are broadcast again when it opens, and players who join before or while it is open are told. The overworld end is a landmark for its size (`beam: false` makes it as small as the Nether end), and the map shows it like other events. Set `hint-radius` to give only a point within that many blocks.
- Walking into the foot of the tear at either end takes you to just in front of the other end. Players cannot break, build in, flood or blow up either end.
- A boss bar counts down for everyone in the Nether and within 48 blocks of the overworld end. Players in the Nether are also warned 5 minutes, 1 minute, 30 seconds and 10 seconds before it closes, with the coordinates of the way back, and get a title for the last minute.
- When it closes, everyone still in the Nether dies ("was left behind in the Nether"), and the names are broadcast. A player who logged out in the Nether dies when they next log in while no rift is open. Creative and spectator players and holders of `ucucraft.worldevents.rift.bypass` are spared. While no rift is open, a respawn anchor in the Nether sends you to the world spawn instead.
- A restart or `/worldevent reload` while it is open brings players in the Nether back to the overworld end instead (`rescue-on-restart`). Then both ends are put back as they were. The replaced blocks are kept in `world-events/rift.yml`, so a crash is cleaned up on the next start.

The portal ban holds as long as a `nether-rift` entry exists in `world-events/config.yml`, even with `enabled: false`; set `ban-player-portals: false` to give portals back. A server whose config predates the rift gets the entry added on its next start. To turn the rift off, set `enabled: false` instead of deleting the entry, because a deleted one is added again. Change how often it opens with `/worldevent time nether-rift …`, and open one now with `/worldevent start nether-rift [duration]`.

### Enderstone Blight

The **Enderstone Blight** It turns a patch of wilderness far from claims into Enderstone with the five Enderstone ores from UcucraftItems, then restores the chunks from a backup when it ends. It needs Countries, for the claims, and is off by default. World event files live in `plugins/UcucraftWeather/world-events/`: `config.yml` holds the events, their schedules and settings, `lang/en.yml` and `lang/uk.yml` the text, `blight/` the Blight's chunk backups and `rift.yml` the blocks under an open rift.

**Moving from the old plugin:** remove `UcucraftWorldEvents.jar` from `plugins/`. On the next start Weather copies the old `plugins/UcucraftWorldEvents/` folder, Blight backups included, to `world-events/`; the old folder can then be deleted. While the old jar is still installed, Weather leaves world events to it and logs a warning.

`/worldevent` (alias `/wevent`) is admin only. With no arguments it shows the help.

| Command | Effect |
|---|---|
| `/worldevent list` | Every event and whether it is running |
| `/worldevent info <event>` | Schedule and state of one event |
| `/worldevent start <event> [duration]` | Start an event now |
| `/worldevent stop <event>` | Stop a running event |
| `/worldevent schedule <event> in <delay>` or `… at <time>` | Plan the next run |
| `/worldevent cancel <event>` | Cancel the planned run |
| `/worldevent time <event> manual\|periodic <interval>\|fixed <times>\|random <min> <max>` | Change how often it runs |
| `/worldevent time <event> jitter none\|uniform\|normal <before> <after>` | Move each run by a random amount, up to `before` earlier and `after` later |
| `/worldevent reload` | Reload `world-events/config.yml` and its language file |

Starts, ends, the rift's location and Blight progress are broadcast in chat under the `[Events]` prefix in dark purple (`[Події]`), and players who join during an event get a notice. A running Blight near a player also shows in the season line, and on Dynmap as a pulsing rectangle. `messages.language` in `world-events/config.yml` picks the language. Schedules use real-world time in `core.timezone`.

[Event implementations](src/main/java/net/ucucraft/weather/worldevents/events)

## Commands

`/climate` (no alias). `/climate help` lists the commands you may use.

| Command | Purpose |
|---|---|
| `/climate` · `/climate guide` | Local weather panel and a field guide to the enabled weather systems, events and climate effects |
| `/climate info` | Season, region, belt, temperature, conditions, precipitation, wind, fog, events here |
| `/climate hud [on\|off]` | Turn your season line above the hotbar off or on (kept across restarts) |
| `/climate temp` | Temperature broken into its terms, plus growth percentages here |
| `/climate debug [on\|off]` | Live HUD in the action bar |
| `/climate season [set <season> [day] \| skip [days]]` | Show or move the calendar (saved) |
| `/climate system [here\|list\|spawn <type> [radius] [intensity] [minutes]\|clear]` | Inspect or place weather systems |
| `/climate wind [set <from°> <strength>\|reset]` | Hold the prevailing wind |
| `/climate fog <profile\|eclipse\|aurora\|blood> [density] \| off \| auto` | Preview a fog profile or event sky for yourself |
| `/climate pack` | Your pack status and sky look; resends the pack |
| `/climate event [list\|start <key> [natural]\|stop [key\|all]]` | Run events. A forced start uses your position; `natural` uses the scheduler's own target rules |
| `/climate volcano [add\|bottom\|top\|remove\|list]` | Register a volcano and mark its lava lake and top height |
| `/climate timescale <x>` | Speed up system motion and lifetime for testing (0 freezes) |
| `/climate selftest` | In-game consistency checks |
| `/climate reload` | Reload all three files and the language file; running events end cleanly |

## Permissions

| Permission | Default | Grants |
|---|---|---|
| `ucucraft.weather.use` | everyone | `/climate`, `guide`, `info`, `hud`, `help` |
| `ucucraft.weather.admin` | op | Every other `/climate` command |
| `ucucraft.worldevents.admin` | op | Every `/worldevent` command (parent of the nodes below) |
| `ucucraft.worldevents.admin.<subcommand>` | op | One subcommand: `list`, `info`, `start`, `stop`, `schedule`, `cancel`, `time`, `reload` |
| `ucucraft.worldevents.rift.bypass` | nobody | Not killed when the Nether Rift closes or on logging in to a closed Nether. Not granted to operators |

## Messages

Player text is in `lang/en.yml` and `lang/uk.yml` (`language:` in config.yml): chat lines under the `[Weather]` prefix (`[Погода]`), the menu, event lines, and the names of seasons, belts, conditions, outlooks, events, weather systems, fog profiles, effects and compass points (`names.*`; a missing name shows its config key). Admin test output stays English. New keys are added to the server's file on start.

| Where | What |
|---|---|
| Action bar | The season line: `Season — weather`, then the name of any event where you stand, without a countdown (weather events and [world events](#world-events-the-nether-rift-and-the-enderstone-blight) such as the Blight and the rift). Set the text with `hud.line`, `hud.event-open` and `hud.separator`; `<day>`, `<days>` and `<temperature>` are also available. It waits while another UCUCraft plugin's action bar message shows (`ucucraft-actionbar` player metadata) and while the debug HUD is on. `hud:` in config.yml turns it off server-wide, sets the default for new players, the refresh interval and the season colours. Event lines (entering, leaving a heat wave or cold snap, being kept awake) also use the action bar and hold it for 3 seconds. |
| Title | A new season: `season.title.*` and `season.subtitle.*` (one subtitle per season), with a chat line (`season.chat`). `announce-seasons: false` turns both off. |
| Menu | `/climate` opens the Countries overlay when Countries and its pack are present, else a Paper dialog. |
| Chat | Command replies and `/climate info`. |

## Placeholders

PlaceholderAPI id `climate` (the command's name), for the player's own location:

- `%climate_season%` (key), `_season_name` (translated), `_season_day`, `_day`;
- `_temperature`, `_temperature_int`;
- `_weather`, `_conditions`, `_wind`, `_wind_from`;
- `_region`, `_belt`, `_events`.

## Configuration

| File | Contents |
|---|---|
| `config.yml` | Worlds and map bounds, performance intervals, temperature model, condition thresholds, lightning, wind visuals, fog profiles and biome fog, effect rules, growth curves |
| `climate.yml` | Seasons (length, fog, system and event multipliers), belt and region climate, prevailing wind, weather system types |
| `events.yml` | Scheduler and every event's settings and sounds (event text is in `lang/`) |
| `lang/en.yml`, `lang/uk.yml` | Every player-facing line and name |
| `data.yml` | Written by the plugin: calendar offset, volcanoes, event cooldowns |
| `world-events/` | World events: `config.yml`, `lang/`, Blight backups in `blight/`, the blocks under an open rift in `rift.yml` |

Durations are written like `90s`, `30m` or `1h30m`. Particles, sounds and effects use their Minecraft names.

## Integrations

- **UCUCraft Natural Resources** (soft dependency): regions, belts, surface height and coastline. It also keeps growth rules: both plugins' factors multiply.
- **PlaceholderAPI** (soft dependency): see [Placeholders](#placeholders).
- **API**: `Bukkit.getServicesManager().load(net.ucucraft.weather.api.WeatherApi.class)` gives the season, day, temperature, local weather and active events. Mobs could scale difficulty during an eclipse with it, or by temperature.

## Limits and choices

- **Fog uses the player clock.** Another plugin setting player time would fight it. Worlds must stay below about 1.5 billion ticks of full time (years of uptime); the plugin warns near it. The data pack replaces the `minecraft:in_overworld` timeline tag to put its timeline before `day`.
- **Rain is on or off per player.** The client has no rain intensity per player, and it decides rain or snow by biome. Deserts and savannas never show rain, though the plugin still reports it.
- **Terrain changes.** Meteor and magma-bomb explosions leave permanent craters. Crater lava recedes after the event ends. Runoff and magma deposits cool into rock. A chunk stores its own fluid cleanup records so pending cooling and drainage resume when it loads. Natural lava, existing water and blocks placed by players during cleanup keep their state.
- **Few server-side rain effects.** Real weather stays clear. `rain.wets-mobs` makes local rain put out burning mobs and players, keep the undead from burning by day, and hurt endermen (which teleport away), blazes, striders and snow golems. Other vanilla rain effects (crop hydration, putting out fire blocks, tridents' Riptide, fishing speed) do not follow local rain.
- **Performance.** Work is per player and analytical: a dozen systems sampled per update, a cached shore scan and temperatures cached per chunk for growth. Fluid fronts and impact checks visit loaded chunks. Expired fluid cells are processed in batches.

## Build

```
sh gradlew build
```

Use Java 25. The Weather wrapper also builds the shared UI from the sibling `../ucucraft-countries` checkout. For a standalone build place a Countries jar providing `com.ucucraft.ui.paper.MenuHost` at `libs/countries-1.3.0.jar`. Weather does not bundle Countries classes. Screen tests use the framework's visual lint and write panel previews to `build/ui-previews`.

The build includes the sibling `../ucucraft-natural-resources` when present (else `libs/ucucraft-natural-resources-0.1.0.jar`). Output: `build/libs/UcucraftWeather-0.1.0.jar`. Unit tests cover the calendar, temperature, atmosphere (sampling, drift, cyclones, seasons, a 24-hour stability run) and the bundled YAML files.
