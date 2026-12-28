package com.andye.warmod.fire.client.render;

import com.andye.warmod.diagnostics.client.ClientPerformanceTelemetry;
import com.andye.warmod.fire.FireRepresentationPlan;
import com.andye.warmod.fire.FireRepresentationPlan.Card;
import com.andye.warmod.fire.FireRepresentationPlan.CellPlan;
import com.andye.warmod.fire.FireVisualLodPolicy;
import com.andye.warmod.fire.client.ClientFireVisualManager;
import com.andye.warmod.fire.client.ClientFireVisualManager.VisualCell;
import com.andye.warmod.fire.client.ClientFireVisualManager.VisualEmber;
import com.andye.warmod.fire.client.ClientSmokeFlowField;
import com.andye.warmod.fire.client.ClientSmokeFlowField.SmokeFlow;
import com.andye.warmod.fire.network.FireVisualCell;
import com.andye.warmod.fire.network.FireVisualBand;
import com.andye.warmod.particle.gpu.GpuParticleEngine;
import com.andye.warmod.particle.gpu.GpuParticleEngine.FireFieldCell;
import com.andye.warmod.particle.gpu.GpuParticleEngine.FireFieldEmber;
import com.andye.warmod.particle.gpu.GpuParticleEngine.FireFieldSubmission;
import com.andye.warmod.warhead.client.render.WarheadRenderSettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.EnumMap;
import java.util.Comparator;
import com.andye.warmod.particle.WorldEffectParticles;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/** Shared coverage-plan renderer for both packed CPU and GPU fire paths. */
public final class FireWorldRenderer {
    private static final double MAX_EMBER_DISTANCE = 320.0;
    private static final int GPU_FIELD_CELL_SIZE = 64;
    private static final float EMBER_VISIBILITY_RADIUS = 0.75F;
    private static final FireOcclusionCache OCCLUSION = new FireOcclusionCache();
    private static final FireSurfaceBodies SURFACE_BODIES = new FireSurfaceBodies();
    private static volatile RenderFrame currentFrame = RenderFrame.EMPTY;
    private static volatile FireRenderStats lastStats = FireRenderStats.EMPTY;
    private static volatile FireDrawStats lastDrawStats = new FireDrawStats(0, 0, 0, 0, 0);
    private static final PoseStack.Pose PARTICLE_POSE = new PoseStack().last();
    private static boolean registered;
    private static ClientLevel planLevel;
    private static final Map<FireVisualBand, Long2ObjectOpenHashMap<CachedPlan>> PLANS =
        new EnumMap<>(FireVisualBand.class);
    private static long planPruneTick = Long.MIN_VALUE;
    private static List<VisualCell> plannedCells;
    private static CameraProjection plannedProjection;
    private static double plannedQuality;
    private static int plannedDistance;
    private static long plannedTick;

    private FireWorldRenderer() { }

    public static void register() {
        if (registered) return;
        LevelExtractionEvents.END_EXTRACTION.register(FireWorldRenderer::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(FireWorldRenderer::collectSubmits);
        registered = true;
    }

    private static void extract(final LevelExtractionContext context) {
        long extractionStarted = System.nanoTime();
        ClientLevel level = context.level();
        CameraRenderState camera = context.levelState().cameraRenderState;
        if (level == null || camera == null || camera.pos == null) {
            plannedCells = null;
            currentFrame = RenderFrame.EMPTY;
            lastStats = FireRenderStats.EMPTY;
            GpuParticleEngine.recordClientFirePatches(0);
            ClientPerformanceTelemetry.recordFireNanos(
                Math.max(0L, System.nanoTime() - extractionStarted));
            return;
        }
        Vec3 cameraPosition = camera.pos;
        if (planLevel != level) {
            plannedCells = null;
            SURFACE_BODIES.clear();
            PLANS.clear();
            for (FireVisualBand band : FireVisualBand.values())
                PLANS.put(band, new Long2ObjectOpenHashMap<>());
            planLevel = level;
            planPruneTick = Long.MIN_VALUE;
        }
        long visualTick = ClientFireVisualManager.INSTANCE.visualTick(level);
        final long tick = visualTick == Long.MIN_VALUE ? 0L : visualTick;
        if (planPruneTick == Long.MIN_VALUE || tick - planPruneTick >= 20) {
            for (var cache : PLANS.values()) cache.values().removeIf(entry -> tick - entry.lastUsed > 20);
            planPruneTick = tick;
        }
        Quaternionf orientation = camera.orientation == null
            ? new Quaternionf() : new Quaternionf(camera.orientation);
        CameraProjection projection = CameraProjection.create(camera);
        OCCLUSION.begin(level, cameraPosition, tick);
        double gameTime = ClientFireVisualManager.INSTANCE.renderTime(level,
            (float) context.deltaTracker().getGameTimeDeltaPartialTick(true));
        float cpuFlameWeight = GpuParticleEngine.cpuOpticalWeight(
            GpuParticleEngine.VisualLayer.FLAMES);
        float cpuSmokeWeight = GpuParticleEngine.cpuOpticalWeight(
            GpuParticleEngine.VisualLayer.SMOKE);
        boolean cpuFlames = cpuFlameWeight > 0.001F;
        boolean cpuSmoke = cpuSmokeWeight > 0.001F;
        boolean cpuEmbers = GpuParticleEngine.shouldRenderCpu(
            GpuParticleEngine.VisualLayer.EMBERS);
        boolean gpuFlames = GpuParticleEngine.shouldSubmitGpu(
            GpuParticleEngine.VisualLayer.FLAMES);
        boolean gpuSmoke = GpuParticleEngine.shouldSubmitGpu(
            GpuParticleEngine.VisualLayer.SMOKE);
        boolean gpuEmbers = GpuParticleEngine.shouldSubmitGpu(
            GpuParticleEngine.VisualLayer.EMBERS);
        List<VisualCell> sources = ClientFireVisualManager.INSTANCE.snapshot(level);
        GpuParticleEngine.recordClientFirePatches(sources.size());
        List<VisualCell> clientCells = SURFACE_BODIES.collect(sources);
        ArrayList<FireRenderCell> renderCells = new ArrayList<>(clientCells.size());
        Map<Long, FireFieldBuilder> gpuFields = new LinkedHashMap<>();
        int sourceHosts = 0;
        boolean constrainedCells = false;
        int representedCells = 0;
        int cpuFlameCards = 0;
        int cpuSmokeCards = 0;
        int reusedPlans = 0;
        double quality = WarheadRenderSettings.qualityScale();
        // This is the real negotiated client/server terrain distance, not a
        // projection or zoom value. Fire LOD must never make distant unloaded
        // terrain look populated with floating effects.
        int terrainRenderChunks = Math.max(2,
            Minecraft.getInstance().options.getEffectiveRenderDistance());

        // While watching a blast the camera can stay still for many frames.
        // Reuse only this tick's immutable visibility and sorted plans. Wind,
        // glow, animation time and the draw budget still advance every frame.
        RenderFrame previousFrame = currentFrame;
        boolean cpuOnly = !clientCells.isEmpty() && cpuFlames && cpuSmoke && cpuEmbers
            && !gpuFlames && !gpuSmoke && !gpuEmbers
            && cpuFlameWeight == 1.0F && cpuSmokeWeight == 1.0F;
        if (cpuOnly && previousFrame != RenderFrame.EMPTY && plannedCells == clientCells
            && plannedTick == tick && plannedQuality == quality && plannedDistance == terrainRenderChunks
            && cameraPosition.equals(plannedProjection.position())
            && orientation.equals(previousFrame.cameraOrientation())
            && projection.viewportHeight() == plannedProjection.viewportHeight()
            && java.util.Objects.equals(projection.viewProjection(), plannedProjection.viewProjection())) {
            currentFrame = new RenderFrame(gameTime, orientation, previousFrame.cells(),
                previousFrame.embers(), true, true, true,
                new FireFrameBudget(camera.projectionMatrix, camera.viewRotationMatrix, quality));
            ClientPerformanceTelemetry.recordFireNanos(System.nanoTime() - extractionStarted);
            return;
        }
        plannedCells = cpuOnly ? clientCells : null;
        plannedTick = tick;
        plannedProjection = projection;
        plannedQuality = quality;
        plannedDistance = terrainRenderChunks;

        for (VisualCell visual : clientCells) {
            FireVisualCell cell = visual.cell();
            sourceHosts += Math.max(1, cell.hostCount());
            Vec3 worldPosition = cell.centroid();
            double dx = worldPosition.x - cameraPosition.x;
            double dy = worldPosition.y - cameraPosition.y;
            double dz = worldPosition.z - cameraPosition.z;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            double distance = Math.sqrt(distanceSquared);
            float boundsRadius = cell.boundingRadius();
            double smokeHalfHeight = cell.smokeMass() > 0.012F
                ? FireParticleRenderer.smokePlumeHeight(cell) * 0.5 : 0.0;
            if (!Double.isFinite(distance)
                || !projection.visible(dx, dy + smokeHalfHeight, dz,
                    dx * dx + (dy + smokeHalfHeight) * (dy + smokeHalfHeight) + dz * dz,
                    boundsRadius + (float)smokeHalfHeight)
                || !hasVisibleTerrainSupport(level, cameraPosition, cell, terrainRenderChunks)) continue;
            double projectedCellDiameter = projection.projectedDiameter(distance,
                Math.max(0.5F, Math.max((float) cell.extents().x,
                    Math.max((float) cell.extents().y, (float) cell.extents().z))));
            double projectedHostDiameter = projection.projectedDiameter(distance, 0.5F);
            int detailLevel = ClientFireVisualManager.INSTANCE.lodLevel(level,
                cell, projectedHostDiameter);
            double continuousDetail = Math.max(0.0, Math.min(4.0,
                Math.log(FireVisualLodPolicy.FULL_DETAIL_PIXELS
                    / Math.max(0.01, projectedHostDiameter)) / Math.log(2.6)));
            float representationWeight = visual.transitionWeight()
                * FireVisualLodPolicy.representationWeight(cell.band(), distance, continuousDetail);
            if (representationWeight <= 0.001F) continue;
            // A tall smoke plume must not keep every ground flame alive behind
            // the camera or an opaque wall. Cull the two envelopes separately.
            double flameRise = Math.max(1.0, cell.flameEnvelopeHeight() * 0.70 + 2.4);
            float flameRadius = boundsRadius + (float)(flameRise * 0.5);
            boolean visibleFlames = projection.visible(dx, dy + flameRise * 0.5, dz,
                    distanceSquared, flameRadius)
                && OCCLUSION.visibleVolume(level, cameraPosition, cell, false, flameRise);
            boolean visibleSmoke = smokeHalfHeight > 0
                && OCCLUSION.visibleVolume(level, cameraPosition, cell, true,
                    smokeHalfHeight * 2.0 + 2.0);
            if (!visibleFlames && !visibleSmoke) continue;
            float closeDetail = cell.band().exactPatch() ? FireRepresentationPlan.closeDetailWeight(
                distance / projection.projectionScale()) : 0.0F;
            var cache = PLANS.get(cell.band());
            CachedPlan previous = cache.get(cell.id());
            CellPlan plan;
            if (previous != null && previous.cell == cell
                && Math.abs(previous.projected - projectedCellDiameter)
                    <= Math.max(0.5, projectedCellDiameter * 0.025)
                && previous.quality == quality
                && Math.abs(previous.weight - representationWeight) < 0.015F
                && Math.abs(previous.close - closeDetail) < 0.025F) {
                plan = previous.plan;
                previous.lastUsed = tick;
                reusedPlans++;
            } else {
                plan = SURFACE_BODIES.particlePlan(cell, projectedCellDiameter,
                    quality, representationWeight, detailLevel, closeDetail);
                if (cache.size() >= 32768) cache.clear();
                cache.put(cell.id(), new CachedPlan(cell, projectedCellDiameter, quality,
                    representationWeight, closeDetail, plan, tick));
            }
            if (plan.flames().isEmpty() && plan.smoke().isEmpty()) continue;
            visibleFlames &= !plan.flames().isEmpty();
            visibleSmoke &= !plan.smoke().isEmpty();
            if (!visibleFlames && !visibleSmoke) continue;
            representedCells++;
            SmokeFlow[] flames = visibleFlames ? ClientSmokeFlowField.INSTANCE.sample(level, plan.flames()) : null;
            SmokeFlow[] smoke = visibleSmoke ? ClientSmokeFlowField.INSTANCE.sample(level, plan.smoke()) : null;
            // GPU fields have no room bounds. Keep sheltered batches on the
            // clipped path even during a transition between particle engines.
            boolean clipped = flames != null || smoke != null;
            constrainedCells |= clipped;
            if ((cpuFlames || clipped) && visibleFlames) cpuFlameCards += plan.flames().size();
            if ((cpuSmoke || clipped) && visibleSmoke) cpuSmokeCards += plan.smoke().size();
            Vec3 wind = ClientFireVisualManager.INSTANCE.effectiveWind(worldPosition,
                cell.wind(), gameTime);
            if (!clipped && (gpuFlames || gpuSmoke)) field(gpuFields, worldPosition).cells.add(
                new FireFieldCell(cell.id(), cell.band(), worldPosition,
                    Vec3.atLowerCornerOf(cell.dominantFace().getUnitVec3i()), wind,
                    cell.averageIntensity(), cell.maximumHeat(), cell.smokeMass(),
                    cell.flameEnvelopeHeight(), boundsRadius,
                    filteredPlan(plan, gpuFlames && visibleFlames, gpuSmoke && visibleSmoke), cell.seed()));
            if (clipped || cpuFlames || cpuSmoke || cpuEmbers) {
                renderCells.add(new FireRenderCell(cell, plan,
                    new Vec3(dx, dy, dz), wind, flames, smoke,
                    distance, projectedCellDiameter, cameraPosition,
                    visibleFlames ? (clipped ? 1 : cpuFlameWeight) : 0,
                    visibleSmoke ? (clipped ? 1 : cpuSmokeWeight) : 0,
                    closeDetail, visual.windHistory()));
            }
        }

        List<FireRenderEmber> embers = new ArrayList<>();
        for (VisualEmber ember : ClientFireVisualManager.INSTANCE.emberSnapshot(level)) {
            // Fire spread uses every authoritative flight. Only a sparse,
            // stable selection needs a visible glowing head and smoke trail.
            if (stableUnit(ember.id() ^ ember.seed() ^ 0x56495349424C45L) > 0.28) continue;
            Vec3 worldPosition = ember.position();
            double dx = worldPosition.x - cameraPosition.x;
            double dy = worldPosition.y - cameraPosition.y;
            double dz = worldPosition.z - cameraPosition.z;
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            double distance = Math.sqrt(distanceSquared);
            if (!Double.isFinite(distance) || distance > MAX_EMBER_DISTANCE
                || !projection.visible(dx, dy, dz, distanceSquared, EMBER_VISIBILITY_RADIUS)
                || !hasVisibleTerrainPoint(level, cameraPosition, worldPosition,
                    EMBER_VISIBILITY_RADIUS, terrainRenderChunks)
                || (level.hasChunkAt(BlockPos.containing(worldPosition))
                    && !OCCLUSION.visible(level, cameraPosition, worldPosition, distance))) continue;
            double projectedEmberDiameter = projection.projectedDiameter(distance, 0.10F);
            if (stableUnit(ember.id() ^ ember.seed())
                > FireVisualLodPolicy.emberRetention(projectedEmberDiameter)) continue;
            float emberLodScale = FireVisualLodPolicy.emberScale(projectedEmberDiameter);
            float emberImportance = Math.max(0.1F, ember.intensity()
                * (0.85F + (float) Math.min(1.5, ember.velocity().length()) * 0.35F));
            if (gpuEmbers) field(gpuFields, worldPosition).embers.add(new FireFieldEmber(
                ember.id(), worldPosition, ember.velocity(), Math.max(0.05F, ember.intensity()),
                (0.075F + ember.intensity() * 0.035F) * emberLodScale,
                emberImportance, ember.seed()));
            if (!cpuEmbers && !cpuSmoke) continue;
            List<FireRenderEmberTrail> trail = ember.trail().stream()
                .map(sample -> new FireRenderEmberTrail(
                    sample.position().subtract(cameraPosition),
                    ClientFireVisualManager.INSTANCE.effectiveWind(sample.position(),
                        sample.wind(), gameTime), sample.gameTime()))
                .toList();
            embers.add(new FireRenderEmber(new Vec3(dx, dy, dz),
                ember.velocity(), ember.intensity(), ember.seed(), ember.startGameTime(),
                ember.lifetime(), distance, projectedEmberDiameter, emberLodScale, trail));
        }

        // Fill the screen budget with the nearest sources first. Dense foreground
        // flames hide redundant background detail, rather than losing their cores.
        renderCells.sort(Comparator.comparingDouble(FireRenderCell::distance)
            .thenComparingLong(cell -> cell.cell().id()));
        currentFrame = renderCells.isEmpty() && embers.isEmpty()
            ? RenderFrame.EMPTY : new RenderFrame(gameTime, orientation,
                List.copyOf(renderCells), List.copyOf(embers),
                cpuFlames || constrainedCells, cpuSmoke || constrainedCells, cpuEmbers,
                new FireFrameBudget(camera.projectionMatrix, camera.viewRotationMatrix, quality));
        if (currentFrame == RenderFrame.EMPTY) lastDrawStats = new FireDrawStats(0, 0, 0, 0, 0);
        for (FireFieldBuilder builder : gpuFields.values()) {
            FireFieldSubmission submission = builder.finish();
            if (submission != null) GpuParticleEngine.submitFireField(submission);
        }
        lastStats = new FireRenderStats(sourceHosts, clientCells.size(), representedCells,
            cpuFlameCards, cpuSmokeCards, reusedPlans);
        ClientPerformanceTelemetry.recordFireNanos(
            Math.max(0L, System.nanoTime() - extractionStarted));
    }

    /**
     * A smoke column may be tall, but visibility belongs to the burning ground
     * beneath it. Check horizontal support only so height never causes a
     * distant unloaded fire to survive the terrain boundary.
     */
    private static boolean hasVisibleTerrainSupport(final ClientLevel level,
        final Vec3 camera, final FireVisualCell cell, final int renderChunks) {
        double horizontalRadius = Math.hypot(cell.extents().x, cell.extents().z);
        if (!supportWithinRenderDistance(camera.x, camera.z, cell.centroid().x,
            cell.centroid().z, horizontalRadius, renderChunks)) return false;

        double subcellSize = cell.cellSize() / 8.0;
        double subcellRadius = Math.sqrt(2.0) * subcellSize * 0.5;
        long occupancy = cell.occupancyMask();
        for (int bit = 0; bit < Long.SIZE; bit++) {
            if ((occupancy & (1L << bit)) == 0L) continue;
            int subX = bit & 7;
            int subZ = bit >>> 3;
            double x = cell.cellX() * (double) cell.cellSize()
                + (subX + 0.5) * subcellSize;
            double z = cell.cellZ() * (double) cell.cellSize()
                + (subZ + 0.5) * subcellSize;
            if (hasVisibleTerrainPoint(level, camera, new Vec3(x, 0.0, z),
                subcellRadius, renderChunks)) return true;
        }
        return false;
    }

    private static boolean hasVisibleTerrainPoint(final ClientLevel level,
        final Vec3 camera, final Vec3 point, final double supportRadius,
        final int renderChunks) {
        return supportWithinRenderDistance(camera.x, camera.z, point.x, point.z,
            supportRadius, renderChunks)
            && hasLoadedTerrainChunk(level, (int)Math.floor(point.x),
                (int)Math.floor(point.z));
    }

    /** ClientLevel#hasChunk is intentionally optimistic, so query the cache itself. */
    private static boolean hasLoadedTerrainChunk(final ClientLevel level,
        final int blockX, final int blockZ) {
        return level.getChunkSource().getChunk(
            SectionPos.blockToSectionCoord(blockX),
            SectionPos.blockToSectionCoord(blockZ),
            ChunkStatus.FULL,
            false) != null;
    }

    /** Pure horizontal boundary used by the support and renderer-distance tests. */
    static boolean supportWithinRenderDistance(final double cameraX, final double cameraZ,
        final double supportX, final double supportZ, final double supportRadius,
        final int renderChunks) {
        if (renderChunks <= 0 || !Double.isFinite(cameraX) || !Double.isFinite(cameraZ)
            || !Double.isFinite(supportX) || !Double.isFinite(supportZ)
            || !Double.isFinite(supportRadius)) return false;
        double reach = renderChunks * 16.0 + 16.0;
        double horizontalDistance = Math.hypot(supportX - cameraX, supportZ - cameraZ);
        return horizontalDistance - Math.max(0.0, supportRadius) <= reach;
    }

    /** Glass, leaves and partial silhouettes must not hide an entire fire volume. */
    static boolean opaqueForFireCulling(final BlockState state) { return state.isSolidRender(); }

    private static CellPlan filteredPlan(final CellPlan source,
        final boolean flames, final boolean smoke) {
        return new CellPlan(flames ? source.flames() : List.of(),
            smoke ? source.smoke() : List.of(), source.sparkCount(),
            source.representedFlameArea(), source.representedSmokeOpticalDepth(),
            source.representationWeight());
    }

    private static void collectSubmits(final LevelRenderContext context) {
        RenderFrame frame = currentFrame;
        if (frame == RenderFrame.EMPTY || (frame.cells().isEmpty() && frame.embers().isEmpty()))
            return;
        Vec3 cameraPosition = context.levelState().cameraRenderState.pos;
        WorldEffectParticles particles = WorldEffectParticles.batch(frame.cameraOrientation(), cameraPosition);
        particles.add(PARTICLE_POSE, WorldEffectParticles.FLAME, (pose, buffer) -> {
            frame.budget().reset();
            if (frame.cpuFlames()) FireParticleRenderer.renderFlames(pose, buffer,
                frame.gameTime(), frame.cells(), frame.cameraOrientation(), frame.budget());
        });
        particles.add(PARTICLE_POSE, WorldEffectParticles.EMBER, (pose, buffer) -> {
            if (frame.cpuEmbers()) {
                FireParticleRenderer.renderFirebrands(pose, buffer, frame.gameTime(),
                    frame.embers(), frame.cameraOrientation(), frame.budget());
                FireParticleRenderer.renderEmbers(pose, buffer, frame.gameTime(),
                    frame.cells(), frame.cameraOrientation(), frame.budget());
            }
        });
        particles.add(PARTICLE_POSE, WorldEffectParticles.SMOKE, (pose, buffer) -> {
            if (frame.cpuSmoke()) {
                FireParticleRenderer.renderSmoke(pose, buffer, frame.gameTime(),
                    frame.cells(), frame.cameraOrientation(), frame.budget());
                FireParticleRenderer.renderFirebrandSmoke(pose, buffer, frame.gameTime(),
                    frame.embers(), frame.cameraOrientation(), frame.budget());
            }
            var stats = frame.budget().stats();
            lastDrawStats = new FireDrawStats(stats.flames(), stats.smoke(), stats.embers(),
                stats.offscreen(), stats.overdrawRejected());
        });
    }

    private static FireFieldBuilder field(final Map<Long, FireFieldBuilder> fields,
        final Vec3 position) {
        int cellX = Math.floorDiv((int) Math.floor(position.x), GPU_FIELD_CELL_SIZE);
        int cellZ = Math.floorDiv((int) Math.floor(position.z), GPU_FIELD_CELL_SIZE);
        long key = ((long) cellX << 32) ^ (cellZ & 0xFFFF_FFFFL);
        return fields.computeIfAbsent(key, ignored -> new FireFieldBuilder(key));
    }

    private static double stableUnit(final long value) {
        return (mix(value) >>> 11) * 0x1.0p-53;
    }

    public static FireRenderStats debugStats() { return lastStats; }
    public static FireDrawStats drawStats() { return lastDrawStats; }
    public record FireDrawStats(int flames, int smoke, int embers,
        int offscreen, int overdrawRejected) { }

    public record FireRenderStats(int sourceHosts, int aggregatedCells,
        int visibleCells, int cpuFlameCards, int cpuSmokeCards, int reusedPlans) {
        private static final FireRenderStats EMPTY = new FireRenderStats(0, 0, 0, 0, 0, 0);
    }

    private static final class CachedPlan {
        final FireVisualCell cell;
        final double projected, quality;
        final float weight, close;
        final CellPlan plan;
        long lastUsed;
        CachedPlan(FireVisualCell cell, double projected, double quality, float weight,
            float close, CellPlan plan, long tick) {
            this.cell = cell; this.projected = projected; this.quality = quality;
            this.weight = weight; this.close = close; this.plan = plan; this.lastUsed = tick;
        }
    }

    private static long mix(long value) {
        value ^= value >>> 30; value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27; value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    private static final class FireFieldBuilder {
        private final long regionId;
        private final List<FireFieldCell> cells = new ArrayList<>();
        private final List<FireFieldEmber> embers = new ArrayList<>();

        private FireFieldBuilder(final long regionId) { this.regionId = regionId; }

        private FireFieldSubmission finish() {
            if (cells.isEmpty() && embers.isEmpty()) return null;
            double x = 0.0, y = 0.0, z = 0.0;
            int count = 0;
            for (FireFieldCell cell : cells) {
                x += cell.position().x; y += cell.position().y; z += cell.position().z;
                count++;
            }
            for (FireFieldEmber ember : embers) {
                x += ember.position().x; y += ember.position().y; z += ember.position().z;
                count++;
            }
            Vec3 center = new Vec3(x / Math.max(1, count), y / Math.max(1, count),
                z / Math.max(1, count));
            double radius = 4.0;
            for (FireFieldCell cell : cells)
                radius = Math.max(radius, center.distanceTo(cell.position())
                    + cell.boundsRadius());
            for (FireFieldEmber ember : embers)
                radius = Math.max(radius, center.distanceTo(ember.position()) + 2.0);
            return new FireFieldSubmission(regionId, center, (float) radius,
                List.copyOf(cells), List.copyOf(embers));
        }
    }

    record FireRenderCell(FireVisualCell cell, CellPlan plan, Vec3 relativeCentroid,
        Vec3 wind, SmokeFlow[] flameFlows, SmokeFlow[] smokeFlows, double distance,
        double projectedCellDiameter, Vec3 cameraPosition,
        float flameWeight, float smokeWeight, float closeDetail,
        ClientFireVisualManager.WindHistory windHistory) {
        SmokeFlow flameFlow(int index) { return flow(flameFlows, index); }
        SmokeFlow smokeFlow(int index) { return flow(smokeFlows, index); }
        private static SmokeFlow flow(SmokeFlow[] flows, int index) {
            return flows == null || flows[index] == null ? SmokeFlow.OPEN : flows[index];
        }
        void windDisplacementXZ(final double from, final double to, final double[] result) {
            windHistory.displacementXZ(from, to, result);
        }
    }
    record FireRenderEmber(Vec3 relativePosition, Vec3 velocity, float intensity,
        long seed, long startGameTime, int lifetime, double distance,
        double projectedDiameter, float lodScale,
        List<FireRenderEmberTrail> trail) { }
    record FireRenderEmberTrail(Vec3 relativePosition, Vec3 wind, long gameTime) { }
    private record RenderFrame(double gameTime, Quaternionf cameraOrientation,
        List<FireRenderCell> cells, List<FireRenderEmber> embers,
        boolean cpuFlames, boolean cpuSmoke, boolean cpuEmbers, FireFrameBudget budget) {
        private static final RenderFrame EMPTY = new RenderFrame(0.0, new Quaternionf(),
            List.of(), List.of(), false, false, false, null);
    }

    private record CameraProjection(Vec3 position, Matrix4f viewProjection,
        FrustumIntersection frustum, float projectionScale, int viewportHeight) {
        private static CameraProjection create(final CameraRenderState camera) {
            Matrix4f matrix = camera.projectionMatrix == null || camera.viewRotationMatrix == null
                ? null : new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
            float scale = camera.projectionMatrix == null ? 1.0F
                : Math.max(0.01F, Math.abs(camera.projectionMatrix.m11()));
            int height = Math.max(1, Minecraft.getInstance().getWindow().getHeight());
            return new CameraProjection(camera.pos, matrix,
                matrix == null ? null : new FrustumIntersection(matrix), scale, height);
        }

        private boolean visible(final double dx, final double dy, final double dz,
            final double distanceSquared, final float radius) {
            if (viewProjection == null) return true;
            if (distanceSquared <= (double) radius * radius) return true;
            return frustum.testSphere((float)dx, (float)dy, (float)dz, radius);
        }

        private double projectedDiameter(final double cameraDistance, final float radius) {
            double distance = Math.max(0.25, cameraDistance);
            return Math.max(0.0, radius * 2.0 * projectionScale
                * viewportHeight * 0.5 / distance);
        }
    }

    /** Coarse cached world-occlusion probes; depth testing owns partial cells. */
    private static final class FireOcclusionCache {
        private static final int CELL_SIZE = 8;
        private static final int PROBES_PER_FRAME = 96;
        private static final long CACHE_TICKS = 40L;
        private final Map<Long, CachedOcclusion> cells = new HashMap<>();
        private ClientLevel cachedLevel;
        private long cameraCell = Long.MIN_VALUE;
        private long gameTick;
        private int probesRemaining;

        private void begin(final ClientLevel level, final Vec3 camera, final long now) {
            long nextCameraCell = BlockPos.asLong(
                (int)Math.floor(camera.x * 2), (int)Math.floor(camera.y * 2),
                (int)Math.floor(camera.z * 2));
            if (cachedLevel != level || cameraCell != nextCameraCell) {
                cells.clear(); cachedLevel = level; cameraCell = nextCameraCell;
            }
            gameTick = now;
            probesRemaining = PROBES_PER_FRAME;
            if (cells.size() > 2_048)
                cells.entrySet().removeIf(entry -> entry.getValue().expiresAt() < now);
        }

        private boolean visibleVolume(final ClientLevel level, final Vec3 camera,
            final FireVisualCell cell, final boolean smoke, final double rise) {
            long key = mix(cell.id() ^ ((long)cell.band().ordinal() << 48)
                ^ (smoke ? 0x534D4F4B45L : 0x464C414D45L));
            CachedOcclusion cached = cells.get(key);
            if (cached != null && cached.expiresAt() >= gameTick) return cached.visible();
            if (probesRemaining < 9) return true;
            Vec3 center = cell.centroid().add(0, rise * 0.5, 0);
            double halfX = cell.extents().x + (smoke ? 1.2 : 0.7);
            double halfZ = cell.extents().z + (smoke ? 1.2 : 0.7);
            if (Math.abs(camera.x - center.x) <= halfX
                && Math.abs(camera.z - center.z) <= halfZ
                && Math.abs(camera.y - center.y) <= rise * 0.5 + 0.5) return true;
            // Require every corner and the center to be blocked. A flame above
            // a low wall, or smoke escaping a roof, remains eligible.
            for (int sample = 0; sample < 9; sample++) {
                Vec3 point = sample == 0 ? center : new Vec3(
                    center.x + ((sample - 1 & 1) == 0 ? -halfX : halfX),
                    cell.centroid().y + ((sample - 1 & 2) == 0 ? 0.15 : rise),
                    center.z + ((sample - 1 & 4) == 0 ? -halfZ : halfZ));
                probesRemaining--;
                HitResult hit = level.clip(new ClipContext(camera, point,
                    ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty()));
                if (!opaqueHit(level, hit)
                    || camera.distanceTo(hit.getLocation()) + 0.25 >= camera.distanceTo(point)) {
                    cells.put(key, new CachedOcclusion(true, gameTick + CACHE_TICKS));
                    return true;
                }
            }
            cells.put(key, new CachedOcclusion(false, gameTick + CACHE_TICKS));
            return false;
        }

        private boolean visible(final ClientLevel level, final Vec3 camera,
            final Vec3 target, final double distance) {
            if (distance <= 1.0) return true;
            int cellX = Math.floorDiv((int) Math.floor(target.x), CELL_SIZE);
            int cellY = Math.floorDiv((int) Math.floor(target.y), CELL_SIZE);
            int cellZ = Math.floorDiv((int) Math.floor(target.z), CELL_SIZE);
            long key = BlockPos.asLong(cellX, cellY, cellZ);
            CachedOcclusion cached = cells.get(key);
            if (cached != null && cached.expiresAt() >= gameTick) return cached.visible();
            if (probesRemaining-- <= 0) return true;
            Vec3 cellCenter = new Vec3((cellX + 0.5) * CELL_SIZE,
                (cellY + 0.5) * CELL_SIZE, (cellZ + 0.5) * CELL_SIZE);
            HitResult hit = level.clip(new ClipContext(camera, cellCenter,
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
            double cellRadius = Math.sqrt(3.0) * CELL_SIZE * 0.5;
            boolean result = !opaqueHit(level, hit)
                || camera.distanceTo(hit.getLocation()) + cellRadius
                    >= camera.distanceTo(cellCenter);
            cells.put(key, new CachedOcclusion(result, gameTick + CACHE_TICKS));
            return result;
        }

        private static boolean opaqueHit(final ClientLevel level, final HitResult hit) {
            return hit instanceof BlockHitResult block && hit.getType() != HitResult.Type.MISS
                && opaqueForFireCulling(level.getBlockState(block.getBlockPos()));
        }
    }

    private record CachedOcclusion(boolean visible, long expiresAt) { }
}
