# CopperGolemFarms

A lag-free Minecraft Paper **1.21.11** plugin that replaces redstone-heavy farms with tangible **Copper Golem** bots featuring Bloons TD-style crosspathing, spatial optimization metas, physical Copper Chest storage, and Shard-gated Overclock gambling.

## Features
- **Zero-Tick Core:** `O(1)` timestamp production math, chunk-indexed debounced plot scanning, lazy re-validation, SQLite WAL persistence, and self-healing startup.
- **Physical Copper Chests + Virtual Buffer:** Single & Double Copper Chests, Multi-Chest Linking (up to 16 chests scaling horizontally & vertically with Logistics), anti-hopper-pull, live trickle while open, and a dupe-proof 24-slot virtual buffer screen.
- **Bloons TD 3-Path Upgrades:**
  - **Harvest Speed** (1.35x → 4.05x)
  - **Plot Mastery** (5x5 → 13x13, ±2 Y at T4, ±4 Y at T5, +12% tile yield/tier)
  - **Logistics** (buffer 9 → 24 slots, horizontal chest range 5x5 → 15x15, vertical ±2 Y at T4 / ±4 Y at T5, Block Compactor, Super Compactor, Overflow → Shards)
- **Overclocking Past the Cap:** Exponential Shard gambling with decreasing odds, `-1 OC` on fail (base tiers & buffer items safe), and continuous campfire smoke plumes.
- **Spatial Optimization Meta:** Harvester Overlap Penalty (`1 / N^1.25`), Dedicated Support Golems (`/golem give support`), and 1-click 10s Radius Particle Preview.
- **Server-Wide Boosts:** `/golem boost <multiplier> <minutes>` integrated into the `O(1)` timestamp timeline.
- **Full Customization:** `config.yml`, `items.yml` (`/golem item save <id>`), `messages.yml` (including holograms), `gui.yml`, and `/golem reload`.

## Building
Requires **Java 21** and Gradle 8.12+:
```bash
gradle test jar
```
Output JAR: `build/libs/CopperGolemFarms-0.1.0-SNAPSHOT.jar`
