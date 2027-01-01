package dev.clickgui;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Incremental heuristic scan of the chunk data already present on the client thread. */
final class ChunkScanner {
    private static final int MAX_RADIUS = 16;
    private static final long CALLBACK_NANOS = 2_000_000L;
    private static final long RECHECK_NANOS = 12_000_000_000L;
    private static final long MISSING_NANOS = 1_500_000_000L;
    private static final int MAX_CHUNK_PROBES = 64;
    private static final int MAX_BLOCKS = 16_384;
    private static final int BLOCK_BATCH = 128;
    private static final int SECTION_VOLUME = 16 * 16 * 16;

    private static final int NONE = 0;
    private static final int BUDDING = 1;
    private static final int CRYSTAL = 2;
    private static final int CALCITE = 3;
    private static final int BASALT = 4;
    private static final int COMMON_BUILD = 5;
    private static final int GLASS = 6;
    private static final int STORAGE = 7;
    private static final int REDSTONE = 8;
    private static final int UTILITY = 9;

    private final Map<Long, CachedChunk> evidence = new HashMap<>();
    private final Map<BlockState, Integer> classifications = new IdentityHashMap<>();
    private ClientLevel level;
    private Window window;
    private long[] order = new long[0];
    private int next;
    private Job job;
    private int lastSensitivity;
    private boolean dirty = true;
    private List<Hit> hits = List.of();

    record Hit(BlockPos origin, boolean geode, boolean activity) {}

    List<Hit> scan(ClientLevel level, Vec3 camera, int radiusChunks, int sensitivity) {
        if (this.level != level) {
            reset();
            this.level = level;
        }
        if (level == null) return List.of();

        long deadline = System.nanoTime() + CALLBACK_NANOS;
        Window view = new Window(Mth.floor(camera.x) >> 4, Mth.floor(camera.z) >> 4,
                Math.clamp(radiusChunks, 1, MAX_RADIUS));
        if (!view.equals(window)) setWindow(view);

        int probes = 0;
        int remainingBlocks = MAX_BLOCKS;
        while (System.nanoTime() - deadline < 0 && remainingBlocks > 0) {
            if (job == null) {
                if (probes++ >= Math.min(MAX_CHUNK_PROBES, order.length)) break;
                long key = order[next];
                next = (next + 1) % order.length;
                CachedChunk previous = evidence.get(key);
                if (previous != null && System.nanoTime() - previous.nextScan < 0) continue;

                LevelChunk chunk = loadedChunk(key);
                if (chunk == null) {
                    cache(key, null, MISSING_NANOS);
                    continue;
                }
                job = new Job(key, chunk);
            }

            LevelChunkSection[] sections = job.chunk.getSections();
            if (job.section >= sections.length) {
                // A source replacement or unload between slices must not publish stale evidence.
                if (loadedChunk(job.key) == job.chunk) cache(job.key, job.stats, RECHECK_NANOS);
                else cache(job.key, null, MISSING_NANOS);
                job = null;
                continue;
            }

            LevelChunkSection section = sections[job.section];
            if (job.offset == 0 && (section.hasOnlyAir()
                    || !section.maybeHas(state -> classification(state) != NONE))) {
                ++job.section;
                continue;
            }

            int yBase = level.getSectionYFromSectionIndex(job.section) << 4;
            int end = Math.min(SECTION_VOLUME, job.offset + Math.min(BLOCK_BATCH, remainingBlocks));
            for (int i = job.offset; i < end; i++) {
                int localY = i >>> 8;
                BlockState state = section.getBlockState(i & 15, localY, (i >>> 4) & 15);
                job.stats.record(classification(state), yBase + localY);
            }
            remainingBlocks -= end - job.offset;
            if (end >= SECTION_VOLUME) {
                job.offset = 0;
                ++job.section;
            } else {
                job.offset = end;
            }
        }

        int effectiveSensitivity = Math.clamp(sensitivity, 1, 5);
        if (dirty || effectiveSensitivity != lastSensitivity) {
            lastSensitivity = effectiveSensitivity;
            List<Hit> result = new ArrayList<>();
            for (long key : order) {
                CachedChunk entry = evidence.get(key);
                if (entry == null || entry.stats == null) continue;
                Stats stats = entry.stats;
                boolean geode = stats.geode(effectiveSensitivity);
                boolean activity = stats.activity(effectiveSensitivity);
                if (geode || activity) {
                    int y = geode ? stats.geodeY() : stats.activityY();
                    result.add(new Hit(new BlockPos(ChunkPos.getX(key) << 4, y, ChunkPos.getZ(key) << 4),
                            geode, activity));
                }
            }
            hits = List.copyOf(result);
            dirty = false;
        }
        return hits;
    }

    /** Register for both client chunk load and unload notifications. */
    void invalidate(ClientLevel level, LevelChunk chunk) {
        if (this.level != level || window == null) return;
        ChunkPos pos = chunk.getPos();
        if (!window.contains(pos.x, pos.z)) return;
        long key = pos.toLong();
        if (evidence.remove(key) != null) dirty = true;
        if (job != null && job.key == key) job = null;
    }

    void reset() {
        level = null;
        window = null;
        order = new long[0];
        next = 0;
        job = null;
        evidence.clear();
        classifications.clear();
        hits = List.of();
        dirty = true;
    }

    private LevelChunk loadedChunk(long key) {
        return level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), ChunkStatus.FULL, false);
    }

    private void setWindow(Window view) {
        window = view;
        evidence.keySet().removeIf(key -> !view.contains(ChunkPos.getX(key), ChunkPos.getZ(key)));
        if (job != null && !view.contains(ChunkPos.getX(job.key), ChunkPos.getZ(job.key))) job = null;

        int diameter = 2 * view.radius + 1;
        order = new long[diameter * diameter];
        int i = 0;
        order[i++] = ChunkPos.asLong(view.x, view.z);
        for (int ring = 1; ring <= view.radius; ring++) {
            for (int x = -ring; x <= ring; x++) {
                order[i++] = ChunkPos.asLong(view.x + x, view.z - ring);
                order[i++] = ChunkPos.asLong(view.x + x, view.z + ring);
            }
            for (int z = 1 - ring; z < ring; z++) {
                order[i++] = ChunkPos.asLong(view.x - ring, view.z + z);
                order[i++] = ChunkPos.asLong(view.x + ring, view.z + z);
            }
        }
        next = 0;
        dirty = true;
    }

    private void cache(long key, Stats stats, long delay) {
        CachedChunk previous = evidence.put(key, new CachedChunk(stats, System.nanoTime() + delay));
        if ((stats != null && stats.couldMatch()) ||
                (previous != null && previous.stats != null && previous.stats.couldMatch())) dirty = true;
    }

    private int classification(BlockState state) {
        return classifications.computeIfAbsent(state, ChunkScanner::classify);
    }

    private static int classify(BlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.BUDDING_AMETHYST) return BUDDING;
        if (block == Blocks.AMETHYST_BLOCK || block == Blocks.AMETHYST_CLUSTER
                || block == Blocks.LARGE_AMETHYST_BUD || block == Blocks.MEDIUM_AMETHYST_BUD
                || block == Blocks.SMALL_AMETHYST_BUD) return CRYSTAL;
        if (block == Blocks.CALCITE) return CALCITE;
        if (block == Blocks.SMOOTH_BASALT) return BASALT;
        if (block == Blocks.GLASS || block == Blocks.GLASS_PANE || block == Blocks.TINTED_GLASS
                || block instanceof StainedGlassBlock || block instanceof StainedGlassPaneBlock) return GLASS;
        if (block == Blocks.ENDER_CHEST || block == Blocks.HOPPER
                || block == Blocks.TRAPPED_CHEST || block instanceof ShulkerBoxBlock) return STORAGE;
        if (block == Blocks.REDSTONE_WIRE || block == Blocks.REPEATER || block == Blocks.COMPARATOR
                || block == Blocks.PISTON || block == Blocks.STICKY_PISTON
                || block == Blocks.OBSERVER || block == Blocks.DROPPER) return REDSTONE;
        if (block == Blocks.BEACON || block == Blocks.SCAFFOLDING || block == Blocks.ENCHANTING_TABLE
                || block == Blocks.CRAFTING_TABLE || block == Blocks.FURNACE || block == Blocks.ANVIL
                || block == Blocks.BREWING_STAND || state.is(BlockTags.ALL_SIGNS)) return UTILITY;
        if (block == Blocks.CHEST || block == Blocks.BARREL || block == Blocks.BRICKS
                || state.is(BlockTags.PLANKS) || state.is(BlockTags.DOORS)
                || state.is(BlockTags.RAILS) || state.is(BlockTags.WOOL_CARPETS)) return COMMON_BUILD;
        return NONE;
    }

    private record Window(int x, int z, int radius) {
        boolean contains(int chunkX, int chunkZ) {
            return Math.abs(x - chunkX) <= radius && Math.abs(z - chunkZ) <= radius;
        }
    }

    private record CachedChunk(Stats stats, long nextScan) {}

    private static final class Job {
        final long key;
        final LevelChunk chunk;
        final Stats stats = new Stats();
        int section;
        int offset;

        Job(long key, LevelChunk chunk) {
            this.key = key;
            this.chunk = chunk;
        }
    }

    private static final class Stats {
        int budding, crystal, calcite, basalt;
        int common, strong, kinds;
        long crystalHeight, commonHeight, strongHeight;

        void record(int kind, int y) {
            switch (kind) {
                case NONE -> { }
                case BUDDING -> { ++budding; crystalHeight += y; }
                case CRYSTAL -> { ++crystal; crystalHeight += y; }
                case CALCITE -> ++calcite;
                case BASALT -> ++basalt;
                case COMMON_BUILD -> { ++common; commonHeight += y; }
                default -> {
                    ++strong;
                    strongHeight += y;
                    kinds |= 1 << (kind - GLASS);
                }
            }
        }

        boolean couldMatch() {
            return geode(5) || activity(5);
        }

        boolean geode(int sensitivity) {
            return switch (sensitivity) {
                case 1 -> budding >= 2 && crystal >= 12 && calcite >= 8 && basalt >= 8;
                case 2 -> budding >= 1 && crystal >= 8 && calcite >= 5 && basalt >= 5;
                case 3 -> budding >= 1 && crystal >= 6 && (calcite >= 3 || basalt >= 3);
                case 4 -> budding >= 1 && crystal >= 3;
                default -> budding >= 1 || (crystal >= 6 && calcite >= 4 && basalt >= 4);
            };
        }

        boolean activity(int sensitivity) {
            int variety = Integer.bitCount(kinds);
            return switch (sensitivity) {
                case 1 -> strong >= 4 && variety >= 2 && (strong >= 10 || common >= 8);
                case 2 -> (strong >= 4 && variety >= 2) || (strong >= 8 && common >= 8);
                case 3 -> strong >= 4 || (strong >= 2 && common >= 8);
                case 4 -> strong >= 2 || common >= 20;
                default -> strong >= 1 || common >= 6;
            };
        }

        int geodeY() {
            return (int) Math.round((double) crystalHeight / (budding + crystal));
        }

        int activityY() {
            return strong > 0 ? (int) Math.round((double) strongHeight / strong)
                    : (int) Math.round((double) commonHeight / common);
        }
    }
}
