package dev.clickgui;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

public final class OutlineRenderer {
    // A short rescan also catches block entity edits in chunks that are already loaded.
    private static final long REFRESH_NANOS = 250_000_000L;
    private static final double EPSILON = 0.004;
    private static final VoxelShape BOX = Shapes.box(-EPSILON, -EPSILON, -EPSILON,
            1 + EPSILON, 1 + EPSILON, 1 + EPSILON);
    private static final VoxelShape CHUNK_BOX = Shapes.box(0.02, 0.05, 0.02, 15.98, 0.70, 15.98);
    private static final RenderStateDataKey<Frame> FRAME =
            RenderStateDataKey.create(() -> "clickgui:outline_frame");

    private static final RenderType DEPTH_TESTED = lines("outline_depth", DepthTestFunction.LEQUAL_DEPTH_TEST);
    private static final RenderType SEE_THROUGH = lines("outline_overlay", DepthTestFunction.NO_DEPTH_TEST);

    private final ModConfig config;
    private final ChunkScanner chunkScanner = new ChunkScanner();
    private List<ChunkScanner.Hit> chunkHits = List.of();
    private boolean scanningChunks;
    private ClientLevel cachedLevel;
    private ChunkBounds cachedBounds;
    private List<Marker> markers = List.of();
    private long lastRefresh;
    private boolean dirty = true;

    private ByteBufferBuilder buffer;
    private MultiBufferSource.BufferSource batches;

    private OutlineRenderer(ModConfig config) {
        this.config = config;
    }

    public static void register(ModConfig config) {
        OutlineRenderer renderer = new OutlineRenderer(config);
        ClientChunkEvents.CHUNK_LOAD.register(renderer::invalidate);
        ClientChunkEvents.CHUNK_UNLOAD.register(renderer::invalidate);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level != renderer.cachedLevel) {
                renderer.reset(client.level);
            }
            if (config.chunkFinder && client.level != null && client.player != null) {
                renderer.scanningChunks = true;
                renderer.chunkHits = renderer.chunkScanner.scan(client.level, client.player.position(),
                        config.chunkScanDistance, config.chunkSensitivity);
            } else if (renderer.scanningChunks) {
                renderer.scanningChunks = false;
                renderer.chunkScanner.reset();
                renderer.chunkHits = List.of();
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> renderer.close());
        WorldRenderEvents.END_EXTRACTION.register(renderer::extract);
        WorldRenderEvents.END_MAIN.register(renderer::draw);
    }

    private static RenderType lines(String name, DepthTestFunction depth) {
        RenderPipeline pipeline = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("clickgui", "pipeline/" + name))
                .withDepthTestFunction(depth)
                .withDepthWrite(false)
                .build());
        return RenderType.create("clickgui_" + name, RenderSetup.builder(pipeline)
                .setOutputTarget(OutputTarget.MAIN_TARGET)
                .createRenderSetup());
    }

    private void invalidate(ClientLevel level, LevelChunk chunk) {
        chunkScanner.invalidate(level, chunk);
        if (level == cachedLevel && cachedBounds != null && cachedBounds.contains(chunk.getPos().x, chunk.getPos().z)) {
            dirty = true;
        }
    }

    private void reset(ClientLevel level) {
        cachedLevel = level;
        chunkScanner.reset();
        chunkHits = List.of();
        cachedBounds = null;
        markers = List.of();
        dirty = true;
    }

    private void extract(WorldExtractionContext context) {
        ClientLevel level = context.world();
        if (cachedLevel != level) {
            reset(level);
        }

        FabricRenderState renderState = (FabricRenderState) context.worldState();
        renderState.setData(FRAME, null);
        Vec3 camera = context.camera().position();
        List<ColoredMarker> visible = new ArrayList<>();
        boolean blockOutlines = config.spawners || (config.storage && (config.chests || config.hoppers || config.shulkers));
        if (blockOutlines) {
            int range = Math.clamp(config.range, 8, 128);
            ChunkBounds bounds = ChunkBounds.around(camera, range);
            long now = System.nanoTime();
            if (dirty || !bounds.equals(cachedBounds) || now - lastRefresh >= REFRESH_NANOS) {
                rebuild(level, bounds, now);
            }
            double rangeSquared = (double) range * range;
            for (Marker marker : markers) {
                int color = color(marker.kind);
                if ((color >>> 24) == 0) continue;
                BlockPos pos = marker.position;
                double dx = pos.getX() + 0.5 - camera.x;
                double dy = pos.getY() + 0.5 - camera.y;
                double dz = pos.getZ() + 0.5 - camera.z;
                if (dx * dx + dy * dy + dz * dz <= rangeSquared && context.frustum().isVisible(marker.bounds)) {
                    visible.add(new ColoredMarker(pos, color));
                }
            }
        }
        List<ColoredMarker> visibleChunks = new ArrayList<>();
        if (config.chunkFinder) {
            for (ChunkScanner.Hit hit : chunkHits) {
                BlockPos p = hit.origin();
                AABB bounds = new AABB(p.getX(), p.getY(), p.getZ(), p.getX() + 16, p.getY() + 1, p.getZ() + 16);
                if (context.frustum().isVisible(bounds)) {
                    int color = hit.geode() && hit.activity() ? ModConfig.BOTH_MARKER
                            : hit.geode() ? ModConfig.GEODE_MARKER : ModConfig.ACTIVITY_MARKER;
                    visibleChunks.add(new ColoredMarker(p, color));
                }
            }
        }
        if (!visible.isEmpty() || !visibleChunks.isEmpty()) {
            float width = Float.isFinite(config.lineWidth) ? Math.clamp(config.lineWidth, 1f, 6f) : 2f;
            renderState.setData(FRAME, new Frame(List.copyOf(visible), List.copyOf(visibleChunks), camera,
                    config.throughWalls, width));
        }
    }

    private void rebuild(ClientLevel level, ChunkBounds bounds, long now) {
        var chunkSource = level.getChunkSource();
        List<Marker> found = new ArrayList<>();
        for (int x = bounds.minX; x <= bounds.maxX; x++) {
            for (int z = bounds.minZ; z <= bounds.maxZ; z++) {
                // false disallows placeholder chunks; no world generation or requests are made.
                LevelChunk chunk = chunkSource.getChunk(x, z, ChunkStatus.FULL, false);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity entity : chunk.getBlockEntities().values()) {
                    Kind kind = classify(entity.getType());
                    if (kind != null && !entity.isRemoved()) {
                        BlockPos pos = entity.getBlockPos().immutable();
                        found.add(new Marker(pos, kind, new AABB(pos).inflate(EPSILON)));
                    }
                }
            }
        }
        cachedBounds = bounds;
        markers = found;
        lastRefresh = now;
        dirty = false;
    }

    private void draw(WorldRenderContext context) {
        Frame frame = ((FabricRenderState) context.worldState()).getData(FRAME);
        if (frame == null) {
            return;
        }
        if (buffer == null) {
            buffer = new ByteBufferBuilder(4096);
            batches = MultiBufferSource.immediate(buffer);
        }

        PoseStack matrices = context.matrices();
        RenderType layer = frame.throughWalls ? SEE_THROUGH : DEPTH_TESTED;
        if (!frame.markers.isEmpty()) {
            emit(matrices, batches.getBuffer(layer), frame.markers, BOX, frame.camera, frame.width);
            if (layer != SEE_THROUGH) batches.endBatch(layer);
        }
        if (!frame.chunks.isEmpty()) {
            emit(matrices, batches.getBuffer(SEE_THROUGH), frame.chunks, CHUNK_BOX, frame.camera, 2f);
        }
        if (layer == SEE_THROUGH || !frame.chunks.isEmpty()) batches.endBatch(SEE_THROUGH);
    }

    private static void emit(PoseStack matrices, VertexConsumer consumer, List<ColoredMarker> markers,
                             VoxelShape shape, Vec3 camera, float width) {
        for (ColoredMarker marker : markers) {
            BlockPos pos = marker.position;
            ShapeRenderer.renderShape(matrices, consumer, shape, pos.getX() - camera.x,
                    pos.getY() - camera.y, pos.getZ() - camera.z, marker.color, width);
        }
    }

    private void close() {
        reset(null);
        if (buffer != null) {
            buffer.close();
            buffer = null;
            batches = null;
        }
    }

    private int color(Kind kind) {
        return switch (kind) {
            case CHEST -> config.storage && config.chests ? config.chestColor : 0;
            case HOPPER -> config.storage && config.hoppers ? config.hopperColor : 0;
            case SHULKER -> config.storage && config.shulkers ? config.shulkerColor : 0;
            case SPAWNER -> config.spawners ? config.spawnerColor : 0;
        };
    }

    private static Kind classify(BlockEntityType<?> type) {
        if (type == BlockEntityType.CHEST || type == BlockEntityType.TRAPPED_CHEST
                || type == BlockEntityType.ENDER_CHEST) {
            return Kind.CHEST;
        }
        if (type == BlockEntityType.HOPPER) {
            return Kind.HOPPER;
        }
        if (type == BlockEntityType.SHULKER_BOX) {
            return Kind.SHULKER;
        }
        if (type == BlockEntityType.MOB_SPAWNER || type == BlockEntityType.TRIAL_SPAWNER) {
            return Kind.SPAWNER;
        }
        return null;
    }

    private enum Kind { CHEST, HOPPER, SHULKER, SPAWNER }

    private record Marker(BlockPos position, Kind kind, AABB bounds) {}

    private record ColoredMarker(BlockPos position, int color) {}

    private record Frame(List<ColoredMarker> markers, List<ColoredMarker> chunks, Vec3 camera, boolean throughWalls, float width) {}

    private record ChunkBounds(int minX, int minZ, int maxX, int maxZ) {
        static ChunkBounds around(Vec3 center, int range) {
            return new ChunkBounds(Mth.floor(center.x - range) >> 4, Mth.floor(center.z - range) >> 4,
                    Mth.floor(center.x + range) >> 4, Mth.floor(center.z + range) >> 4);
        }

        boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }
}
