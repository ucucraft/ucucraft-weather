# Testing and known bugs

This file feeds the repo's GitHub issues. Each `###` entry under **Known bugs** becomes a Bug issue, and each one under **To test** a Testing issue. After adding entries, run `python3 scripts/sync_issues.py <path to this checkout>` from [ucucraft/.github](https://github.com/ucucraft/.github). It opens the missing issues and writes their numbers after the headings. When an issue is closed, remove its entry.

## Known bugs

### Fog fights other plugins that set player time · #2

Fog is drawn with the player clock. Another plugin that sets a player's time would fight it, and worlds past about 1.5 billion ticks of full time are not supported (the plugin warns near it).

- Check whether any plugin on the live server sets player time. If one does, decide which wins.

## To test

### Season colours on custom biomes · #14

**Kind:** Needs testing · **Environment:** real client, vanilla renderer and Sodium

In autumn the orange dappled forest's grass came out magenta and swamp vines purple and cyan: the season shader repainted colours far from vanilla's colour maps. It now fades out there. Checked by evaluating the shader on the datapack's biome colours and their blends, and by compiling it with macOS OpenGL; not yet seen in a client.

- [ ] Dappled forest in autumn: orange grass and leaves, no magenta, including where it meets plains
- [ ] Swamps and mangroves in autumn and winter: vines and leaves olive, no purple or cyan
- [ ] Cherry groves keep their own grass in every season
- [ ] Ordinary forests and plains still turn orange in autumn and dull in winter, with Sodium too

### Eclipse at sunrise, sandstorm music and the plain season line · #13

**Kind:** Needs testing · **Environment:** staging server with a real client and the weather pack

- With `daily-chance: 1` on solar_eclipse, the eclipse starts within a second of sunrise (`time set 0`), the moon slides onto the sun in about 90 s, totality lasts about 150 s, and the event ends when the sun is clear.
- The moon and corona glide with the sun, with no jumps or lag, also while walking; the sky does not step darker the moment the moon touches the sun.
- With `music.chance: 1` on sandstorm, a forced sandstorm plays the note block tune to players inside it, on the music slider, and stops when the storm ends.
- The season line above the hotbar names a running event without a countdown.

Every section below is a part of [docs/TEST_PROTOCOL.md](docs/TEST_PROTOCOL.md). Tick its rows in the issue.

### Weather screens with Countries · #3

**Kind:** Needs testing · **Environment:** scratch Paper 26.4 server with matching Countries and Weather builds, real client

- [ ] Protocol section "Weather screens": the overlay, the events card, the four-day outlook, the guide, switching with `/country`, the Paper dialog fallback with and without Countries

### Calendar, temperature, rain, systems, wind and fog · #4

**Kind:** Needs testing · **Environment:** scratch server on the Sundered Sea world with Natural Resources (map cases), real client

- [ ] Sections 0 to 6: setup, calendar and seasons, temperature, local rain and snow, weather systems and movement, wind, fog

### Soft weather borders and steady wind sound · #15

**Kind:** Needs testing · **Environment:** scratch server on the Sundered Sea world with Natural Resources, real client

- [ ] Protocol rows 6.11b and 6.11c: rain and fog fade across region and biome borders, with no jump at the border line
- [ ] Protocol rows 5.4 and 5.4b: the wind sound follows a running or riding player, survives brief cover and gusts, and stops about 2 s after going indoors
- [ ] Watch tick time with several players near region borders: each weather sample now makes up to 17 map lookups there (9 elsewhere)

### Lightning, buffs and plant growth · #5

**Kind:** Needs testing

- [ ] Sections 7 to 9: lightning, buffs and debuffs, temperature and plant growth (greenhouses included)

### Weather events and season items · #6

**Kind:** Needs testing · **Environment:** as above, with UcucraftItems

- [ ] Section 10: every event, including meteor showers, eruptions, tsunamis and sandstorms
- [ ] Section 10b: season and weather items and their effects

### Disasters on the real coast · #7

**Kind:** Needs testing · **Environment:** scratch server on the Sundered Sea world

Validated on 2026-12-14 only in a flat test area.

- [ ] "Regional weather and disaster checks": a tsunami on the authored coast drains, eruption runoff cools, craters stay
- [ ] Seasonal shore ice forms and melts on the authored coast
- [ ] Cleanup resumes after a chunk unloads mid-event and after a restart

### Dynmap layers in the browser · #8

**Kind:** Needs testing · **Environment:** scratch server with real Dynmap and Countries

Only a stand-in for the Dynmap API was used.

- [ ] Section 14: the three layers show in the web map, move with weather systems and disappear when stale
- [ ] A running Blight shows as a rectangle

### Season shader on other machines · #10

**Kind:** Needs testing · **Environment:** live server, real clients on Windows and Linux, low and high graphics settings

The season shaders were checked on one Mac (Metal through Vulkan) on a flat test world, on vanilla and on Sodium 0.9.4, and with a 26-mod Fabric pack (Sodium Extra 0.9.9, Iris 1.12.4, Distant Horizons 3.4.1).

- [ ] Grass and leaves change colour on other GPUs and drivers, with no black or missing chunks
- [ ] Autumn and winter look right in the real Sundered Sea biomes, and jungles and deserts keep their colours
- [ ] The colours fade over the last two days of a season
- [ ] Night vision and the lightmap look like vanilla (no purple tint, no banding)
- [ ] A player on Sodium (Fabric) on Windows or Linux sees the season colours with no errors, black chunks or seams (checked on the Mac with Sodium 0.9.4)
- [ ] Iris without a shader pack shows the season colours; with a shader pack the world still renders

### Integrations, performance, persistence and multiplayer · #9

**Kind:** Needs testing · **Environment:** scratch server with the other UCUCraft plugins, several clients

- [ ] Sections 11 to 13: integrations, performance, persistence and reload
- [ ] Several players in different regions see their own weather; damage balance from cold and heat feels fair
- [ ] Particles look right on low and high graphics settings

### World events after the move from UcucraftWorldEvents · #11

**Kind:** Needs testing · **Environment:** scratch Paper 26.4 server with a copy of the live `plugins/UcucraftWorldEvents/` folder, then the live server

- [ ] With the old jar still installed, Weather logs the warning and the old plugin keeps running events
- [ ] After removing it, the folder is copied to `plugins/UcucraftWeather/world-events/` once and edited config and language values are kept
- [ ] `list`, `info`, `start` with and without a duration, `stop`
- [ ] `schedule … in <delay>` and `… at <time>`, `cancel`
- [ ] `time` with manual, periodic, fixed and random, with and without jitter
- [ ] Schedules survive a restart and `/worldevent reload`; `/climate reload` leaves running world events alone

### Enderstone Blight on a real world · #12

**Kind:** Needs testing · **Environment:** scratch server on the Sundered Sea world with Countries, Items, Weather and Dynmap

- [ ] A Blight places the five Enderstone ores and skips claimed land
- [ ] Progress is broadcast; a player who joins during it gets the notice; the season line shows it nearby
- [ ] The Dynmap rectangle matches the affected area
- [ ] After the event, chunks are restored from backup, including chunks that were unloaded; a broken backup is quarantined
- [ ] Stopping the server mid-Blight and starting again resumes or restores cleanly

### Relic temper · #16

**Kind:** Needs testing · **Environment:** real client with Countries and a Hearth Ember or Sun Urn in a country shrine

- [ ] In own claims the felt temperature moves up to 6 °C (3 °C at half strength) towards the comfort band in the cold and in the heat, never past it
- [ ] Outside the claims, or without the relic, nothing changes

### Wings that fold in the weather

**Kind:** Needs testing · **Environment:** real client with Items, survival

- [ ] Wasp Wings won't open in rain or snow under open sky, and close mid-flight when you glide into it; they work under a roof and in clear weather
- [ ] Dusk Wings won't open in daylight under open sky; they open at night and underground
- [ ] Ember Wings won't open where it feels cold; a fur coat or a fire nearby can lift the felt temperature enough
- [ ] Rime Wings won't open where it feels hot
- [ ] Each fold shows its action bar message; a Hang Glider never folds
- [ ] Outside weather worlds (the Nether, the End) nothing folds

### Nether Rift on the Sundered Sea

**Kind:** Needs testing · **Environment:** scratch server on a copy of the live world with Countries, Weather and Dynmap

Tested on a flat scratch world on 2026-12-23: lighting refused, old portals inert, travel both ways, boss bar, warnings, death at the close and on a later login, the respawn anchor, protection against TNT, the rescue on a clean stop and the restore after a crash.

- [ ] Rifts open on island land 400 to 3,000 blocks out and never in the sea, on claims or within 4 chunks of them; how long the search takes (it reads generated chunks on the main thread)
- [ ] The Nether end on real terrain near the scaled position: on a ledge when there is one, a carved chamber otherwise, never in lava
- [ ] The Dynmap marker and the season line near the portal
- [ ] Players who were in the Nether before the update die on their first login while no rift is open: tell players before deploying

