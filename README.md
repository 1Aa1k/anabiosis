# Anabiosis

*Greek: return to life after suspended animation.*

A server-side Fabric mod that makes unloaded chunks **catch up on the time they missed** when they reload — crops grow, furnaces finish, and marked farms genuinely run — without chunk loaders and without keeping anything ticking while you're away.

Requires Fabric API. Server-side only: vanilla clients can connect.

## Three engines

### 1. Growth catch-up

When a chunk reloads after being unloaded, every growable block receives the random ticks it statistically missed, drawn from the same distribution vanilla would have produced (Poisson over `randomTickSpeed / 4096` per tick) and applied through each block's own `randomTick` — so light, hydration, and spacing rules are honored, never reimplemented.

Covers crops, stems, saplings, sugar cane, cactus, bamboo, kelp, cave vines, nether wart, sweet berries, cocoa, and budding amethyst. Copper oxidation is supported but off by default (it changes how builds look). Work is queued and throttled: a few chunks per tick, less when the server is busy.

### 2. Machine catch-up

Furnaces, blast furnaces, smokers, and brewing stands advance **arithmetically** over the elapsed time — fuel consumption, cook progress, and brew cycles computed per event, not per tick, so a full super-smelter backlog costs microseconds. Smelting XP is banked in `RecipesUsed` exactly as vanilla does; collecting the output pays the same experience.

Only what is already inside the machine advances. Hopper refill chains belong to engine 3.

### 3. Sim regions (opt-in)

Mob farms can't be computed lazily — spawning, pathfinding, and water streams need real simulation. So Anabiosis replays them.

Stand at your farm's AFK spot and run:

```
/anabiosis sim add
```

Nothing stays loaded and nothing ticks while you're away. When the area reloads, the missed time is **replayed as real simulation** — genuine spawn attempts (vanilla's own spawner code and mob caps), real entity AI and physics, real hoppers and monster spawners — fast-forwarded within a per-tick compute budget, so the server holds 20 TPS while your farm visibly blurs through hours of catch-up in under a minute or two.

The marker acts as the phantom AFK player: vanilla's 24–128 block spawn ring, spawner activation range, and despawn rules all evaluate against where you placed it. Loot is never extrapolated or estimated — every drop comes from a mob that actually spawned, wandered, fell, and died during the replay.

`/anabiosis sim remove` and `/anabiosis sim list` manage regions.

**Deliberately excluded from replay:** scheduled ticks and redstone. Clocks, pistons, and observers never run faster than realtime — replay is for farm mechanics only. Also excluded: random ticks and furnaces (engines 1 and 2 already cover them; nothing is counted twice).

## Configuration

`config/anabiosis.properties` is generated on first run:

| Key | Default | Meaning |
|---|---|---|
| `max-ticks-per-block` | 96 | Cap on catch-up random ticks per block |
| `min-elapsed-ticks` | 1200 | Absences shorter than this (1 min) are ignored |
| `chunks-per-tick` | 4 | Catch-up queue throughput |
| `crops`, `saplings`, `canes`, `kelp`, `berries`, `nether-wart`, `cocoa`, `amethyst` | true | Per-category growth toggles |
| `copper` | false | Copper oxidation catch-up |
| `furnaces`, `brewing` | true | Machine catch-up toggles |
| `sim-regions-enabled` | true | Master switch for replay |
| `max-sim-regions` | 8 | Per dimension |
| `sim-radius-chunks` | 2 | 5×5 chunks replayed per region |
| `replay-max-ticks` | 432000 | Absences beyond this (6 h) are truncated, never scaled |
| `replay-ms-per-tick` | 30 | Compute budget per server tick during replay |

There is also an experimental hopper throughput recorder (`farm-recorder`, off by default) that extrapolates observed farm output instead of simulating it. It is exploitable by design-aware players; sim regions are the honest mechanism and the recommended one.

## Notes

- If your server sets `pause-when-empty-seconds` (the modern default), game time freezes when the server is empty — nothing accrues for anyone. Set it to `-1` if you want time to pass while everyone is offline.
- A mob's idle AI normally freezes without a nearby player; replays handle this, so farm mobs really do wander, get shoved, and fall.

## Building

Requires JDK 25 (Minecraft 26.2's requirement).

```
./gradlew build
```

The jar lands in `build/libs/`.

## License

MIT
