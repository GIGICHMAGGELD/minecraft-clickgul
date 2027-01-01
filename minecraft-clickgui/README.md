# ClickGUI for Minecraft 1.21.11

A client-side Fabric mod with a compact red-and-charcoal ClickGUI. All modules start disabled.

## Install

1. Install **Fabric Loader 0.18.6 or newer** for **Minecraft Java Edition 1.21.11**. Minecraft 1.21.11 uses **Java 21**.
2. Put `clickgui-1.1.0.jar` and **Fabric API 0.141.7+1.21.11** (or a newer release for **1.21.11**) in the instance’s `mods` folder.
3. Launch the Fabric profile, enter a world, and press **Right Shift**. Rebind **Open ClickGUI** in Minecraft’s Controls menu.

## Use

- **Left-click** a module to toggle it. **Right-click** it or click **+** to show settings.
- **StorageESP** outlines regular, trapped, and ender chests, hoppers, and shulker boxes. Click a type name to toggle that type independently.
- **SpawnerFinder** outlines regular mob spawners and trial spawners.
- Click a color swatch to edit it. Choose a preset, drag the red, green, blue, and opacity sliders, or enter `#RRGGBB` or `#AARRGGBB` and click **Set**. Each block type has its own color.
- StorageESP and SpawnerFinder share range (8–128 blocks), line width (1–6 px), and the **Through walls** setting. The mod uses only block data in chunks your client already has loaded. Use it in single-player or on servers where the rules permit it.
- Scroll to reach lower settings on smaller screens. Press **Esc** to close. Settings are saved in `config/clickgui.json`.

## Chunk Finder

Open **Visuals → Chunk Finder**. Left-click to enable it, or right-click to open its settings. It reads only chunks already loaded on your client, starting nearby and spreading the scan across ticks.

- **Sensitivity (1–5):** lower values require stronger evidence. Higher values include partial geode signatures and fewer construction blocks, so they can produce more false positives.
- **Sim distance (2–12 chunks):** controls Chunk Finder’s scan radius around you, not Minecraft’s or the server’s simulation distance. The effective coverage is also limited by the chunks your client has loaded.
- **Outline colors:** purple = geode evidence, amber = possible activity, cyan = both. Outlines span the matching chunk at the approximate height of the evidence and are visible through terrain.

Activity matches are not proof of player activity. Naturally generated structures can use the same glass, planks, storage, or redstone blocks, and builds made from natural blocks may not be detected.

## Build from source

Use JDK 21 and run `./gradlew build` (`gradlew.bat build` on Windows). Use the remapped `build/libs/clickgui-1.1.0.jar`, not the sources JAR. For a development client, run `./gradlew runClient`.
