package com.andye.warmod.warhead;

import com.andye.warmod.WarMod;
import com.andye.warmod.diagnostics.WarModPerformanceDiagnostics;
import com.andye.warmod.diagnostics.WarheadLifecycleDiagnostics;
import com.andye.warmod.icbm.IcbmConstants;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/**
 * Owns load-only preparation leases, server-thread snapshots, worker compilation,
 * immutable per-chunk publication, impact sealing and deterministic cleanup.
 */
public final class WarheadPreparationCoordinator {
    private static final int MAX_SNAPSHOTS_PER_LEVEL_TICK = 96;
    private static final long SNAPSHOT_BUDGET_NANOS = 4_000_000L;
    private static final int MAX_COMPILED_RESULTS_PER_LEVEL_TICK = 256;
    private static final int FINAL_ACTIVATION_TICK = 15;
    private static final long MINIMUM_LIFETIME_TICKS = 1_200L;
    private static final long CACHE_LIFETIME_TICKS = 1_600L;
    /** Collision coordinates, rather than an earlier predicted terrain surface, own impact. */
    private static final double TARGET_COMPATIBILITY_SQR = 1.0E-6;
    private static final Map<ServerLevel, LevelState> LEVELS = new IdentityHashMap<>();
    private static final ExecutorService COMPILER = Executors.newFixedThreadPool(
        Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 2)),
        runnable -> {
            Thread thread = new Thread(runnable, "war-mod-impact-plan");
            thread.setDaemon(true);
            return thread;
        });
    private static boolean registered;

    private WarheadPreparationCoordinator() { }

    public static synchronized void registerLifecycle() {
        if (registered) return;
        WarheadPreparationLeaseManager.registerLifecycle();
        ServerTickEvents.END_LEVEL_TICK.register(WarheadPreparationCoordinator::tick);
        ServerLevelEvents.UNLOAD.register((server, level) -> clearLevel(level,
            CancellationReason.DIMENSION_UNLOAD));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clearAll());
        registered = true;
    }

    public static synchronized WarheadPreparationHandle request(final ServerLevel level,
        final WarheadPreparationRequest request) {
        validate(level, request);
        registerLifecycle();
        LevelState levelState = LEVELS.computeIfAbsent(level, LevelState::new);
        Preparation existing = levelState.preparations.get(request.preparationId());
        if (existing != null && existing.matches(request)) {
            existing.expectedImpactTick = Math.max(existing.expectedImpactTick,
                request.expectedImpactTick());
            existing.expiresAt = expiry(level, existing.expectedImpactTick);
            WarheadPreparationLeaseManager.extend(level, existing.id, existing.expiresAt);
            return existing.handle;
        }

        for (PreparedImpactSpec impact : request.impacts()) {
            Preparation owner = levelState.byImpact.get(impact.impactId());
            if (owner != null && owner != existing) {
                cancelPreparation(level, levelState, owner, CancellationReason.RETARGETED);
            }
        }
        if (existing != null) {
            detachImpactMappings(levelState, existing);
            boolean reused = existing.transferReadyTerminal(level, request);
            if (!reused) existing.retarget(request);
            attachImpactMappings(levelState, existing);
            if (reused) WarheadPreparationLeaseManager.extend(level, existing.id, existing.expiresAt);
            else acquireLease(level, existing);
            recordRequest(level, existing);
            if (reused) {
                PreparedImpactSpec terminal = request.impacts().getFirst();
                recordProgress(level, existing);
                WarheadLifecycleDiagnostics.planReady(level, existing.id, terminal.impactId(),
                    existing.compiles.get(terminal.impactId()).statistics.snapshot(), 0);
            }
            return existing.handle;
        }

        Preparation preparation = new Preparation(level, request, levelState.metadata);
        levelState.preparations.put(preparation.id, preparation);
        attachImpactMappings(levelState, preparation);
        acquireLease(level, preparation);
        recordRequest(level, preparation);
        return preparation.handle;
    }

    public static synchronized boolean ensureImpact(final ServerLevel level,
        final UUID preparationId, final UUID impactId, final UUID radarRootTrackId,
        final Vec3 requestedCenter, final WarheadYield yield, final long seed,
        final boolean customFire, final long expectedImpactTick) {
        if (level == null || preparationId == null || impactId == null
            || radarRootTrackId == null || requestedCenter == null
            || !requestedCenter.isFinite() || yield == null) return false;
        LevelState state = LEVELS.get(level);
        Preparation owner = state == null ? null : state.byImpact.get(impactId);
        if (owner != null) {
            PreparedImpactSpec current = owner.spec(impactId);
            if (current != null && compatible(current, requestedCenter, yield, seed, customFire)) {
                owner.expectedImpactTick = Math.max(owner.expectedImpactTick, expectedImpactTick);
                owner.expiresAt = expiry(level, owner.expectedImpactTick);
                WarheadPreparationLeaseManager.extend(level, owner.id, owner.expiresAt);
                return owner.readyPlans.containsKey(impactId);
            }
            ImpactCompile currentCompile = owner.compiles.get(impactId);
            if (currentCompile != null && currentCompile.sealed) return true;
            /* A cluster impact may arrive after one of its siblings has already sealed.
             * Retargeting the shared preparation here would discard the sibling's live
             * compiler stream. Detach only this impact and prepare its corrected target
             * under its own id instead. */
            if (owner.activeCommits > 0) {
                state.byImpact.remove(impactId);
                owner.cancelledImpacts.add(impactId);
                owner.readyPlans.remove(impactId);
                request(level, new WarheadPreparationRequest(impactId, radarRootTrackId,
                    level.dimension(), List.of(new PreparedImpactSpec(impactId,
                        requestedCenter, yield.payloadType(), yield, seed, customFire)),
                    expectedImpactTick, WarheadDeliveryMode.SINGLE));
                return false;
            }
            ArrayList<PreparedImpactSpec> revised = new ArrayList<>(owner.request.impacts());
            revised.removeIf(spec -> spec.impactId().equals(impactId));
            revised.add(new PreparedImpactSpec(impactId, requestedCenter,
                yield.payloadType(), yield, seed, customFire));
            request(level, new WarheadPreparationRequest(owner.id,
                owner.request.radarRootTrackId(), level.dimension(), revised,
                expectedImpactTick, owner.request.deliveryMode()));
            return false;
        }
        Preparation requestedPreparation = state == null ? null
            : state.preparations.get(preparationId);
        /* An unmapped cluster sibling must not retarget a shared preparation once
         * another sibling has sealed it. Give only that sibling a new stream. */
        UUID effectivePreparationId = requestedPreparation != null
            && requestedPreparation.activeCommits > 0 ? impactId : preparationId;
        request(level, new WarheadPreparationRequest(effectivePreparationId, radarRootTrackId,
            level.dimension(), List.of(new PreparedImpactSpec(impactId, requestedCenter,
            yield.payloadType(), yield, seed, customFire)), expectedImpactTick,
            WarheadDeliveryMode.SINGLE));
        return false;
    }

    public static synchronized double readinessPercent(final ServerLevel level,
        final UUID impactId) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.byImpact.get(impactId);
        if (preparation == null) return 0.0;
        if (preparation.readyPlans.containsKey(impactId)) return 100.0;
        PreparedImpactSpec spec = preparation.spec(impactId);
        ImpactCompile compile = preparation.compiles.get(impactId);
        WarheadSnapshotRequirement requirement = null;
        for (WarheadSnapshotRequirement candidate : preparation.requirements) {
            if (candidate.impact().impactId().equals(impactId)) {
                requirement = candidate;
                break;
            }
        }
        if (spec == null || compile == null || requirement == null) return 0.0;
        int required = Math.max(1, requirement.footprint().requiredChunkCount());
        WarheadPreparationLeaseManager.LeaseSnapshot lease =
            WarheadPreparationLeaseManager.snapshot(level, preparation.id);
        int impactSnapshots = 0;
        for (long packed : requirement.footprint().requiredChunks()) {
            if (preparation.snapshots.containsKey(packed)) impactSnapshots++;
        }
        double ready = Math.min(1.0, lease.readyChunks()
            / (double)Math.max(1, lease.requiredChunks()));
        double snapshotted = Math.min(1.0, impactSnapshots / (double)required);
        double compiled = Math.min(1.0,
            (compile.chunks.size() + compile.fallbackChunks.size()) / (double)required);
        return (ready * 0.30 + snapshotted * 0.30 + compiled * 0.40) * 100.0;
    }

    public static synchronized PreparationProgress progress(final ServerLevel level,
        final UUID preparationId) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.preparations.get(preparationId);
        return preparation == null ? new PreparationProgress(PreparationState.CANCELLED,
            0, 0, 0, 0, 0, 0) : preparation.progress(level);
    }

    public static synchronized ConsumedPreparedImpact consumeReadyImpact(
        final ServerLevel level, final UUID impactId, final Vec3 actualCenter,
        final WarheadYield yield, final long seed) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.byImpact.get(impactId);
        if (preparation == null) return null;
        PreparedImpactSpec spec = preparation.spec(impactId);
        if (spec == null || spec.yield() != yield || spec.seed() != seed
            || spec.target().distanceToSqr(actualCenter) > TARGET_COMPATIBILITY_SQR) return null;
        PreparedImpactPlan plan = preparation.readyPlans.remove(impactId);
        if (plan == null) return null;
        ImpactCompile compile = preparation.compiles.get(impactId);
        if (compile != null) compile.sealed = true;
        state.byImpact.remove(impactId);
        preparation.consumedImpacts.add(impactId);
        preparation.activeCommits++;
        preparation.state = PreparationState.COMMITTING;
        return new ConsumedPreparedImpact(preparation.id, plan);
    }

    /** Obtain nearby thermal surfaces from the immutable work already done in flight.
     * Do not seal, force-load, or wait for the terrain compiler here. */
    static synchronized void collectNearbyFlash(ServerLevel level, UUID impactId,
        Vec3 center, WarheadYield yield, long seed, boolean customFire, FlashIgnition flash) {
        LevelState state = LEVELS.get(level);
        Preparation owner = state == null ? null : state.byImpact.get(impactId);
        if (owner == null) return;
        PreparedImpactSpec spec = owner.spec(impactId);
        ImpactCompile compile = owner.compiles.get(impactId);
        if (spec == null || compile == null || compile.sealed
            || !compatible(spec, center, yield, seed, customFire)) return;
        for (int ring = 0; ring <= 2; ring++) {
            for (var viewer : level.players()) {
                if (viewer.distanceToSqr(center) > 1024 * 1024) continue;
                var pos = viewer.chunkPosition();
                for (int x = -ring; x <= ring; x++) for (int z = -ring; z <= ring; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring) continue;
                    flash.enqueue(compile.chunks.get(ChunkPos.pack(pos.x() + x, pos.z() + z)));
                }
            }
        }
    }

    /**
     * Seals the physical impact without waiting for terrain preparation. Any chunks
     * already compiled are handed to the committer immediately; remaining chunks
     * keep streaming through the same preparation after impact.
     */
    public static synchronized ConsumedPreparedImpact sealImpact(
        final ServerLevel level, final UUID preparationId, final UUID impactId,
        final UUID radarRootTrackId, final Vec3 actualCenter,
        final WarheadYield yield, final long seed, final boolean customFire) {
        if (level == null || preparationId == null || impactId == null
            || radarRootTrackId == null || actualCenter == null
            || !actualCenter.isFinite() || yield == null || !yield.nuclear()) return null;
        ensureImpact(level, preparationId, impactId, radarRootTrackId, actualCenter,
            yield, seed, customFire, level.getGameTime());
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.byImpact.get(impactId);
        if (preparation == null) return null;
        PreparedImpactSpec spec = preparation.spec(impactId);
        ImpactCompile compile = preparation.compiles.get(impactId);
        WarheadSnapshotRequirement requirement = preparation.requirement(impactId);
        if (spec == null || compile == null || requirement == null
            || spec.yield() != yield || spec.seed() != seed) return null;
        if (!compile.sealed) {
            compile.sealed = true;
            preparation.consumedImpacts.add(impactId);
            preparation.activeCommits++;
        }
        PreparedImpactPlan complete = preparation.readyPlans.remove(impactId);
        preparation.state = PreparationState.IMPACT_SEALED;
        if (complete != null) {
            compile.deliveredChunks.addAll(compile.chunks.keySet());
            WarheadLifecycleDiagnostics.impactSealed(level, impactId, compile.chunks.size(),
                0, requirement.footprint().requiredChunkCount());
            return new ConsumedPreparedImpact(preparation.id, complete);
        }
        Long2ObjectOpenHashMap<PreparedChunkPlan> available =
            new Long2ObjectOpenHashMap<>();
        for (PreparedChunkPlan chunk : compile.chunks.values()) {
            long packed = chunk.chunk().pack();
            if (compile.deliveredChunks.add(packed)) available.put(packed, chunk);
        }
        WarheadLifecycleDiagnostics.impactSealed(level, impactId, compile.chunks.size(),
            compile.inFlightChunks.size(), requirement.footprint().requiredChunkCount());
        return new ConsumedPreparedImpact(preparation.id,
            new PreparedImpactPlan(impactId, spec.target(), requirement.footprint(),
                available, FINAL_ACTIVATION_TICK, compile.statistics.snapshot()));
    }

    record PreparedBatch(List<PreparedChunkPlan> chunks, PlanStatistics statistics) {
        private static final PreparedBatch EMPTY = new PreparedBatch(List.of(), PlanStatistics.empty());
    }

    public static synchronized List<PreparedChunkPlan> drainPreparedChunks(
        final ServerLevel level, final UUID preparationId, final UUID impactId) {
        return drainPreparedBatch(level, preparationId, impactId).chunks();
    }

    /** Drain the sealed stream and its cumulative worker statistics atomically. */
    static synchronized PreparedBatch drainPreparedBatch(
        final ServerLevel level, final UUID preparationId, final UUID impactId) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null
            : state.preparations.get(preparationId);
        ImpactCompile compile = preparation == null ? null
            : preparation.compiles.get(impactId);
        if (compile == null || !compile.sealed || compile.pendingDelivery.isEmpty()) return PreparedBatch.EMPTY;
        ArrayList<PreparedChunkPlan> drained = new ArrayList<>(compile.pendingDelivery.size());
        for (PreparedChunkPlan chunk : compile.pendingDelivery) {
            if (compile.deliveredChunks.add(chunk.chunk().pack())) drained.add(chunk);
        }
        compile.pendingDelivery.clear();
        drained.sort(Comparator.comparingInt(PreparedChunkPlan::activationTick)
            .thenComparingLong(chunk -> chunk.chunk().pack()));
        return new PreparedBatch(List.copyOf(drained), compile.statistics.snapshot());
    }

    /**
     * Compiles terminal fallback-owned chunks from current live state on the server
     * thread. The caller supplies both a chunk and wall-clock bound; successful
     * chunks move atomically from fallback ownership into the normal prepared stream.
     */
    static synchronized List<PreparedChunkPlan> compileFallbackChunks(
        final ServerLevel level, final UUID preparationId, final UUID impactId,
        final int maximumChunks, final long budgetNanos) {
        if (maximumChunks <= 0 || budgetNanos <= 0L) return List.of();
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null
            : state.preparations.get(preparationId);
        ImpactCompile compile = preparation == null ? null
            : preparation.compiles.get(impactId);
        WarheadSnapshotRequirement requirement = preparation == null ? null
            : preparation.requirement(impactId);
        if (compile == null || requirement == null || !compile.sealed
            || compile.fallbackChunks.isEmpty()) return List.of();

        ArrayList<Long> ordered = new ArrayList<>(compile.fallbackChunks.size());
        for (long packed : compile.fallbackChunks) ordered.add(packed);
        ordered.sort(Comparator.comparingInt((Long packed) ->
            WarheadPlanCompiler.radialActivationTick(requirement.impact().target(),
                requirement.footprint().maximumMutationRadius(),
                ChunkPos.unpack(packed.longValue())))
            .thenComparingLong(Long::longValue));
        ArrayList<PreparedChunkPlan> completed = new ArrayList<>();
        long deadline = System.nanoTime() + budgetNanos;
        for (long packed : ordered) {
            if (completed.size() >= maximumChunks || System.nanoTime() >= deadline) break;
            WarheadChunkSnapshot snapshot = WarheadWorldSnapshotter.captureFallback(level,
                ChunkPos.unpack(packed), preparation.requirements, preparation.metadata);
            if (snapshot == null) continue; // Section revision raced this attempt.
            try {
                snapshot.preflight();
                PreparedChunkPlan plan = WarheadPlanCompiler.compile(requirement.impact(),
                    requirement.footprint(), snapshot, preparation.palette);
                compile.fallbackChunks.remove(packed);
                compile.fallbackAttempts.remove(packed);
                compile.chunks.put(packed, plan);
                compile.statistics.add(
                    WarheadPlanCompiler.statistics(plan));
                if (compile.deliveredChunks.add(packed)) completed.add(plan);
                WarheadLifecycleDiagnostics.chunkPrepared(level, impactId);
                WarMod.LOGGER.info("Warhead impact {} live-fallback compiled chunk {} "
                    + "({} fallback chunks remain)", impactId, ChunkPos.unpack(packed),
                    compile.fallbackChunks.size());
            } catch (Throwable failure) {
                int attempts = compile.fallbackAttempts.addTo(packed, 1) + 1;
                if (attempts == 1 || attempts == 8 || attempts % 32 == 0) {
                    WarMod.LOGGER.error("Warhead impact {} live-fallback compile attempt {} "
                        + "failed for chunk {}", impactId, attempts,
                        ChunkPos.unpack(packed), failure);
                }
            }
        }
        return List.copyOf(completed);
    }

    /** True when no further prepared chunks can arrive for this sealed impact. */
    public static synchronized boolean impactStreamClosed(final ServerLevel level,
        final UUID preparationId, final UUID impactId) {
        return impactStreamState(level, preparationId, impactId)
            == ImpactStreamState.COMPLETE;
    }

    static synchronized ImpactStreamState impactStreamState(final ServerLevel level,
        final UUID preparationId, final UUID impactId) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null
            : state.preparations.get(preparationId);
        ImpactCompile compile = preparation == null ? null
            : preparation.compiles.get(impactId);
        WarheadSnapshotRequirement requirement = preparation == null ? null
            : preparation.requirement(impactId);
        return ImpactStreamPolicy.state(preparation != null,
            preparation != null && preparation.cancelled,
            compile != null && requirement != null,
            compile != null && compile.failed,
            requirement == null ? null : requirement.footprint().requiredChunks(),
            compile == null ? null : compile.chunks.keySet(),
            compile == null ? null : compile.inFlightChunks);
    }

    public static synchronized void completeCommit(final ServerLevel level,
        final UUID preparationId, final UUID impactId) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.preparations.get(preparationId);
        if (preparation == null) return;
        preparation.activeCommits = Math.max(0, preparation.activeCommits - 1);
        preparation.completedImpacts.add(impactId);
        cleanupIfTerminal(level, state, preparation);
    }

    public static synchronized void cancelImpact(final ServerLevel level,
        final UUID impactId, final CancellationReason reason) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.byImpact.get(impactId);
        if (preparation == null) return;
        state.byImpact.remove(impactId);
        preparation.cancelledImpacts.add(impactId);
        preparation.readyPlans.remove(impactId);
        WarheadLifecycleDiagnostics.impactCancelled(level, impactId, reason.name());
        cleanupIfTerminal(level, state, preparation);
    }

    public static synchronized void cancelPreparation(final ServerLevel level,
        final UUID preparationId, final CancellationReason reason) {
        LevelState state = LEVELS.get(level);
        Preparation preparation = state == null ? null : state.preparations.get(preparationId);
        if (preparation != null) cancelPreparation(level, state, preparation, reason);
    }

    static synchronized int activePreparationCount(final ServerLevel level) {
        LevelState state = LEVELS.get(level);
        return state == null ? 0 : state.preparations.size();
    }

    private static synchronized void tick(final ServerLevel level) {
        LevelState levelState = LEVELS.get(level);
        if (levelState == null) return;
        long now = level.getGameTime();
        List<Preparation> scheduled = orderedPreparations(levelState);
        drainCompiled(level, levelState, scheduled);
        if ((now & 31L) == 0) evictCache(level, levelState, now);
        int snapshotsRemaining = MAX_SNAPSHOTS_PER_LEVEL_TICK;
        long deadline = System.nanoTime() + SNAPSHOT_BUDGET_NANOS;
        for (Preparation preparation : scheduled) {
            if (preparation.cancelled) continue;
            if (preparation.activeCommits > 0) {
                // A sealed impact still owns its unfinished chunks. Do not let
                // the launch-time lease expire underneath a large aftermath.
                preparation.expiresAt = Math.max(preparation.expiresAt, now + MINIMUM_LIFETIME_TICKS);
                WarheadPreparationLeaseManager.extend(level, preparation.id, preparation.expiresAt);
            }
            // This is telemetry, not a readiness gate. Do not walk the whole
            // read halo and all snapshot payloads on every flight tick.
            if (!preparation.published && now % 10L == 0) recordProgress(level, preparation);
            if (preparation.activeCommits == 0 && now >= preparation.expiresAt) {
                cancelPreparation(level, levelState, preparation, CancellationReason.TIMEOUT);
                continue;
            }
            if (preparation.published) continue;
            if (snapshotsRemaining <= 0 || System.nanoTime() >= deadline) continue;
            if (preparation.activeCommits == 0) {
                preparation.state = preparation.snapshots.isEmpty()
                    ? PreparationState.ACQUIRING_CHUNKS : PreparationState.SNAPSHOTTING;
            }
            int used = captureReadySnapshots(level, levelState, preparation,
                snapshotsRemaining, deadline);
            snapshotsRemaining -= used;
            publishIfComplete(level, levelState, preparation);
        }
        if (levelState.preparations.isEmpty()) LEVELS.remove(level);
    }

    private static int captureReadySnapshots(final ServerLevel level,
        final LevelState levelState, final Preparation preparation,
        final int budget, final long deadline) {
        int captured = 0;
        int inspected = 0;
        while (captured < budget && inspected < preparation.snapshotOrder.size()
            && System.nanoTime() < deadline) {
            if (preparation.snapshotCursor >= preparation.snapshotOrder.size()) {
                preparation.snapshotCursor = 0;
            }
            long packed = preparation.snapshotOrder.getLong(preparation.snapshotCursor++);
            inspected++;
            if (preparation.snapshots.containsKey(packed)
                || preparation.publishedRevisions.containsKey(packed)
                || preparation.coverageFailureChunks.contains(packed)
                || !WarheadPreparationLeaseManager.chunkReady(level, preparation.id, packed)) continue;
            WarheadChunkSnapshot snapshot = cachedSnapshot(level, levelState, preparation, packed);
            if (snapshot == null) {
                long snapshotStarted = WarModPerformanceDiagnostics.begin();
                snapshot = WarheadWorldSnapshotter.capture(level, ChunkPos.unpack(packed),
                    preparation.requirements, preparation.metadata);
                WarModPerformanceDiagnostics.record(
                    WarModPerformanceDiagnostics.Subsystem.WARHEAD_SNAPSHOT_CAPTURE,
                    snapshotStarted);
                if (snapshot == null) continue;
                try {
                    snapshot.preflightCoverage();
                } catch (WarheadSnapshotIncompleteException failure) {
                    WarMod.LOGGER.error("Warhead snapshot deterministic coverage violation for "
                        + "chunk {} domain={} section={} coverage={}",
                        ChunkPos.unpack(packed), failure.feature(), failure.sectionY(),
                        failure.coverage(), failure);
                    markCoverageFailure(preparation, packed, failure);
                    continue;
                }
                levelState.snapshotCache.put(packed,
                    new CachedSnapshot(snapshot, level.getGameTime() + CACHE_LIFETIME_TICKS));
                WarModPerformanceDiagnostics.add(
                    WarModPerformanceDiagnostics.Gauge.WARHEAD_SNAPSHOTS_CAPTURED, 1L);
                WarModPerformanceDiagnostics.add(
                    WarModPerformanceDiagnostics.Gauge.WARHEAD_SNAPSHOT_BYTES_COPIED,
                    snapshot.estimatedBytes());
                WarModPerformanceDiagnostics.add(
                    WarModPerformanceDiagnostics.Gauge.WARHEAD_SNAPSHOT_SECTIONS_COPIED,
                    snapshot.copiedSectionCount());
                WarModPerformanceDiagnostics.add(
                    WarModPerformanceDiagnostics.Gauge.WARHEAD_SNAPSHOT_BLOCK_IDS_COPIED,
                    snapshot.copiedBlockStateIdCount());
            }
            captured++;
            preparation.snapshots.put(packed, snapshot);
            scheduleCompiles(preparation, snapshot);
        }
        if (preparation.activeCommits == 0
            && preparation.snapshots.size() + preparation.publishedRevisions.size()
                == preparation.snapshotOrder.size()
            && preparation.inFlight > 0) preparation.state = PreparationState.COMPILING;
        return captured;
    }

    private static WarheadChunkSnapshot cachedSnapshot(final ServerLevel level,
        final LevelState state, final Preparation preparation, final long packed) {
        CachedSnapshot cached = state.snapshotCache.get(packed);
        if (cached == null || cached.expiresAt < level.getGameTime()) return null;
        LevelChunk chunk = level.getChunkSource().getChunkNow(
            ChunkPos.getX(packed), ChunkPos.getZ(packed));
        if (chunk == null || ((WarheadChunkRevisionAccess)(Object)chunk)
            .war_mod$getChunkRevision() != cached.snapshot.chunkRevision()) return null;
        ChunkPos chunkPosition = ChunkPos.unpack(packed);
        int[] band = requiredCraterBand(preparation, chunkPosition);
        int features = WarheadWorldSnapshotter.requiredFeatures(chunkPosition,
            preparation.requirements);
        if (!cached.snapshot.covers(features, band[0], band[1])) return null;
        cached.snapshot.preflightCoverage();
        return cached.snapshot;
    }

    private static void markCoverageFailure(final Preparation preparation,
        final long packed, final WarheadSnapshotIncompleteException failure) {
        preparation.coverageFailureChunks.add(packed);
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            if (!requirement.footprint().requiredChunks().contains(packed)) continue;
            ImpactCompile compile = preparation.compiles.get(requirement.impact().impactId());
            if (compile == null) continue;
            compile.fallbackChunks.add(packed);
            compile.failure = failure;
            WarheadLifecycleDiagnostics.snapshotDomainFailure(
                requirement.impact().impactId(),
                WarheadSnapshotFeatures.name(failure.feature()), failure.sectionY(),
                failure.coverage().name());
        }
    }

    private static void scheduleCompiles(final Preparation preparation,
        final WarheadChunkSnapshot snapshot) {
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            if (!requirement.footprint().requiredChunks().contains(snapshot.chunk().pack())) continue;
            ImpactCompile compile = preparation.compiles.get(requirement.impact().impactId());
            if (compile.failed || compile.fallbackChunks.contains(snapshot.chunk().pack())
                || compile.chunks.containsKey(snapshot.chunk().pack())
                || compile.inFlightChunks.contains(snapshot.chunk().pack())) continue;
            compile.inFlightChunks.add(snapshot.chunk().pack());
            preparation.inFlight++;
            long generation = preparation.generation;
            COMPILER.execute(() -> {
                if (generation != preparation.generation) return;
                long compileStarted = WarModPerformanceDiagnostics.begin();
                try {
                    snapshot.preflight();
                    PreparedChunkPlan plan = WarheadPlanCompiler.compile(requirement.impact(),
                        requirement.footprint(), snapshot, preparation.palette);
                    preparation.results.add(new CompileResult(generation,
                        requirement.impact().impactId(), snapshot.chunk().pack(), plan, WarheadPlanCompiler.statistics(plan), null));
                } catch (Throwable failure) {
                    preparation.results.add(new CompileResult(generation,
                        requirement.impact().impactId(), snapshot.chunk().pack(), null, null, failure));
                } finally {
                    WarModPerformanceDiagnostics.record(
                        WarModPerformanceDiagnostics.Subsystem.WARHEAD_WORKER_COMPILE,
                        compileStarted);
                }
            });
        }
    }

    private static void drainCompiled(final ServerLevel level, final LevelState state,
        final List<Preparation> scheduled) {
        int remaining = MAX_COMPILED_RESULTS_PER_LEVEL_TICK;
        for (Preparation preparation : scheduled) {
            CompileResult result;
            while (remaining-- > 0 && (result = preparation.results.poll()) != null) {
                if (result.generation != preparation.generation) continue;
                preparation.inFlight = Math.max(0, preparation.inFlight - 1);
                ImpactCompile compile = preparation.compiles.get(result.impactId);
                if (compile == null) continue;
                compile.inFlightChunks.remove(result.packedChunk);
                if (result.failure != null) {
                    if (result.failure instanceof WarheadSnapshotIncompleteException) {
                        compile.fallbackChunks.add(result.packedChunk);
                        compile.failure = result.failure;
                        WarMod.LOGGER.error("Warhead preparation deterministic snapshot "
                            + "coverage violation for {} chunk {}; no identical resnapshot retry",
                            result.impactId, ChunkPos.unpack(result.packedChunk), result.failure);
                        continue;
                    }
                    compile.fallbackChunks.add(result.packedChunk);
                    compile.failure = result.failure;
                    WarMod.LOGGER.error("Warhead preparation compiler assigned {} chunk {} "
                        + "to live fallback without repeating a deterministic snapshot",
                        result.impactId, ChunkPos.unpack(result.packedChunk), result.failure);
                    continue;
                }
                compile.chunks.put(result.packedChunk, result.plan);
                if (compile.sealed) compile.pendingDelivery.add(result.plan);
                WarheadLifecycleDiagnostics.chunkPrepared(level, result.impactId);
                compile.statistics.add(result.statistics);
            }
            publishIfComplete(level, state, preparation);
        }
    }

    /**
     * Once a physical impact has sealed, its detached terrain stream owns the
     * shared snapshot/compiler budget.  Launch-time preparations can continue
     * with the remainder, but must never sit ahead of an already-visible impact
     * merely because they were inserted into the level map first.
     */
    private static List<Preparation> orderedPreparations(final LevelState state) {
        ArrayList<Preparation> ordered = new ArrayList<>(state.preparations.values());
        ordered.sort(Comparator.comparingInt(preparation ->
            WarheadPreparationSchedulingPolicy.priority(
                preparation.state, preparation.activeCommits)));
        int urgent = 0;
        while (urgent < ordered.size() && WarheadPreparationSchedulingPolicy.priority(
            ordered.get(urgent).state, ordered.get(urgent).activeCommits) == 0) urgent++;
        int rotatingGroup = urgent > 0 ? urgent : ordered.size();
        int start = WarheadPreparationSchedulingPolicy.startIndex(
            rotatingGroup, state.schedulingTurn++);
        if (start > 0) Collections.rotate(ordered.subList(0, rotatingGroup), -start);
        return ordered;
    }

    private static void publishIfComplete(final ServerLevel level,
        final LevelState state, final Preparation preparation) {
        if (preparation.cancelled || preparation.published) return;
        boolean allComplete = true;
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            ImpactCompile compile = preparation.compiles.get(requirement.impact().impactId());
            boolean complete = !compile.failed && compile.inFlightChunks.isEmpty()
                && containsAllOwnedChunks(compile, requirement);
            allComplete &= complete;
            if (complete && !compile.readyReported) {
                compile.readyReported = true;
                WarheadLifecycleDiagnostics.planReady(level, preparation.id,
                    requirement.impact().impactId(), compile.statistics.snapshot(),
                    snapshotBytes(preparation));
            }
            if (!complete || compile.sealed
                || preparation.readyPlans.containsKey(requirement.impact().impactId())) continue;
            preparation.readyPlans.put(requirement.impact().impactId(), new PreparedImpactPlan(
                requirement.impact().impactId(), requirement.impact().target(),
                requirement.footprint(), compile.chunks, FINAL_ACTIVATION_TICK,
                compile.statistics.snapshot()));
        }
        if (!allComplete) return;
        preparation.published = true;
        recordProgress(level, preparation);
        for (long packed : preparation.snapshotOrder) {
            WarheadChunkSnapshot snapshot = preparation.snapshots.get(packed);
            if (snapshot != null) {
                preparation.publishedRevisions.put(packed, snapshot.chunkRevision());
            }
        }
        /* Plans own only primitive mutation arrays and source revisions. The large
         * per-preparation world snapshots are no longer retained after publication. */
        preparation.snapshots.clear();
        preparation.state = preparation.activeCommits > 0
            ? PreparationState.IMPACT_SEALED : PreparationState.READY;
    }

    private static int[] requiredCraterBand(final Preparation preparation,
        final ChunkPos chunk) {
        int minimum = Integer.MAX_VALUE;
        int maximum = Integer.MIN_VALUE;
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            PreparedImpactSpec impact = requirement.impact();
            NuclearTerrainProfile profile = requirement.footprint().terrainProfile();
            if (!WarheadFootprintCalculator.chunkIntersectsCircle(chunk.x(), chunk.z(),
                impact.target().x, impact.target().z, profile.horizontalRadius() + 1.0)) continue;
            int centerY = (int)Math.floor(impact.target().y);
            minimum = Math.min(minimum, centerY - Mth.ceil(profile.downwardRadius()) - 1);
            maximum = Math.max(maximum, centerY + Mth.ceil(profile.upwardRadius()) + 1);
        }
        return new int[] {minimum, maximum};
    }

    private static boolean containsAllRequiredChunks(final ImpactCompile compile,
        final WarheadSnapshotRequirement requirement) {
        return ImpactStreamPolicy.containsAllRequiredChunks(
            requirement.footprint().requiredChunks(), compile.chunks.keySet());
    }

    private static boolean containsAllOwnedChunks(final ImpactCompile compile,
        final WarheadSnapshotRequirement requirement) {
        return ImpactStreamPolicy.containsAllOwnedChunks(
            requirement.footprint().requiredChunks(), compile.chunks.keySet(),
            compile.fallbackChunks);
    }

    private static void acquireLease(final ServerLevel level,
        final Preparation preparation) {
        ArrayList<WarheadPreparationLeaseTarget> targets = new ArrayList<>();
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            targets.add(new WarheadPreparationLeaseTarget(requirement.impact().target(),
                requirement.footprint()));
        }
        WarheadPreparationLeaseManager.acquireOrReplace(level, preparation.id,
            targets, preparation.expiresAt);
    }

    private static void recordRequest(final ServerLevel level,
        final Preparation preparation) {
        ArrayList<PreparedImpactSpec> impacts = new ArrayList<>();
        ArrayList<WarheadFootprint> footprints = new ArrayList<>();
        LongOpenHashSet union = new LongOpenHashSet();
        for (WarheadSnapshotRequirement requirement : preparation.requirements) {
            impacts.add(requirement.impact());
            footprints.add(requirement.footprint());
            union.addAll(requirement.footprint().requiredChunks());
        }
        WarheadLifecycleDiagnostics.requested(level, preparation.id,
            preparation.request.radarRootTrackId(), impacts, footprints,
            preparation.request.deliveryMode(), preparation.expectedImpactTick,
            union.size());
    }

    private static void recordProgress(final ServerLevel level,
        final Preparation preparation) {
        PreparationProgress progress = preparation.progress(level);
        WarheadLifecycleDiagnostics.progress(level, preparation.id, progress,
            snapshotBytes(preparation));
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_REQUIRED_CHUNKS,
            progress.requiredChunks());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_TICKETED_CHUNKS,
            progress.ticketedChunks());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_READY_CHUNKS,
            progress.readyChunks());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_SNAPSHOTTED_CHUNKS,
            progress.snapshottedChunks());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_COMPILED_CHUNKS,
            progress.compiledChunks());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_READY_PLANS,
            progress.publishedImpactPlans());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_GLOBAL_PLAN_INVALIDATIONS, 0L);
    }

    private static long snapshotBytes(final Preparation preparation) {
        long total = 0L;
        for (WarheadChunkSnapshot snapshot : preparation.snapshots.values()) {
            total += snapshot.estimatedBytes();
        }
        return total;
    }

    private static void cleanupIfTerminal(final ServerLevel level, final LevelState state,
        final Preparation preparation) {
        int accounted = preparation.cancelledImpacts.size()
            + preparation.consumedImpacts.size();
        if (preparation.activeCommits > 0 || accounted < preparation.request.impacts().size()) return;
        preparation.state = PreparationState.COMPLETE;
        detachImpactMappings(state, preparation);
        state.preparations.remove(preparation.id);
        WarheadPreparationLeaseManager.release(level, preparation.id);
    }

    private static void cancelPreparation(final ServerLevel level, final LevelState state,
        final Preparation preparation, final CancellationReason reason) {
        if (preparation.cancelled) return;
        preparation.cancelled = true;
        preparation.state = PreparationState.CANCELLED;
        preparation.generation++;
        detachImpactMappings(state, preparation);
        state.preparations.remove(preparation.id);
        WarheadLifecycleDiagnostics.cancelled(level, preparation.id, reason.name());
        WarheadPreparationLeaseManager.release(level, preparation.id);
        WarMod.LOGGER.debug("Cancelled warhead preparation {}: {}", preparation.id, reason);
    }

    private static void attachImpactMappings(final LevelState state,
        final Preparation preparation) {
        for (PreparedImpactSpec impact : preparation.request.impacts()) {
            state.byImpact.put(impact.impactId(), preparation);
        }
    }

    private static void detachImpactMappings(final LevelState state,
        final Preparation preparation) {
        state.byImpact.entrySet().removeIf(entry -> entry.getValue() == preparation);
    }

    private static void evictCache(final ServerLevel level, final LevelState state,
        final long now) {
        Iterator<Long2ObjectOpenHashMap.Entry<CachedSnapshot>> iterator =
            state.snapshotCache.long2ObjectEntrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().expiresAt < now) iterator.remove();
        }
    }

    private static void clearLevel(final ServerLevel level, final CancellationReason reason) {
        LevelState state = LEVELS.remove(level);
        if (state == null) return;
        for (Preparation preparation : List.copyOf(state.preparations.values())) {
            preparation.cancelled = true;
            preparation.state = PreparationState.CANCELLED;
            preparation.generation++;
            WarheadLifecycleDiagnostics.cancelled(level, preparation.id, reason.name());
            WarheadPreparationLeaseManager.release(level, preparation.id);
        }
        state.clear();
    }

    private static synchronized void clearAll() {
        for (ServerLevel level : List.copyOf(LEVELS.keySet())) {
            clearLevel(level, CancellationReason.SERVER_STOP);
        }
        LEVELS.clear();
    }

    private static void validate(final ServerLevel level,
        final WarheadPreparationRequest request) {
        if (level == null || request == null || request.dimension() != level.dimension()) {
            throw new IllegalArgumentException("Preparation dimension mismatch");
        }
        for (PreparedImpactSpec impact : request.impacts()) {
            if (!impact.yield().nuclear()) {
                throw new IllegalArgumentException("Prepared terrain pipeline is nuclear-only");
            }
        }
    }

    private static long expiry(final ServerLevel level, final long expectedImpactTick) {
        return Math.max(level.getGameTime() + MINIMUM_LIFETIME_TICKS,
            expectedImpactTick + IcbmConstants.IMPACT_CHUNK_TAIL_TICKS);
    }

    private static boolean compatible(final PreparedImpactSpec current,
        final Vec3 target, final WarheadYield yield, final long seed,
        final boolean customFire) {
        return current.yield() == yield && current.seed() == seed
            && current.customFire() == customFire
            && current.target().distanceToSqr(target) <= TARGET_COMPATIBILITY_SQR;
    }

    private static final class LevelState {
        private final Map<UUID, Preparation> preparations = new LinkedHashMap<>();
        private final Map<UUID, Preparation> byImpact = new HashMap<>();
        private final Long2ObjectOpenHashMap<CachedSnapshot> snapshotCache =
            new Long2ObjectOpenHashMap<>();
        private final WarheadStateMetadata metadata;
        private long schedulingTurn;

        private LevelState(final ServerLevel level) {
            metadata = WarheadStateMetadata.capture(level);
        }

        private void clear() {
            preparations.clear();
            byImpact.clear();
            snapshotCache.clear();
        }
    }

    private static final class Preparation {
        private final UUID id;
        private final Handle handle;
        private final WarheadStatePalette palette;
        private final WarheadStateMetadata metadata;
        private final ConcurrentLinkedQueue<CompileResult> results =
            new ConcurrentLinkedQueue<>();
        private final Long2ObjectOpenHashMap<WarheadChunkSnapshot> snapshots =
            new Long2ObjectOpenHashMap<>();
        private final Long2LongOpenHashMap publishedRevisions =
            new Long2LongOpenHashMap();
        private final LongOpenHashSet coverageFailureChunks = new LongOpenHashSet();
        private final Map<UUID, ImpactCompile> compiles = new HashMap<>();
        private final Map<UUID, PreparedImpactPlan> readyPlans = new HashMap<>();
        private final Set<UUID> consumedImpacts = new java.util.HashSet<>();
        private final Set<UUID> completedImpacts = new java.util.HashSet<>();
        private final Set<UUID> cancelledImpacts = new java.util.HashSet<>();
        private WarheadPreparationRequest request;
        private List<WarheadSnapshotRequirement> requirements;
        private LongArrayList snapshotOrder;
        private PreparationState state = PreparationState.REQUESTED;
        private long expectedImpactTick;
        private long expiresAt;
        private volatile long generation;
        private int snapshotCursor;
        private int inFlight;
        private int activeCommits;
        private boolean cancelled;
        private boolean published;

        private Preparation(final ServerLevel level, final WarheadPreparationRequest request,
            final WarheadStateMetadata metadata) {
            this.id = request.preparationId();
            this.handle = new Handle(level, id);
            this.palette = WarheadStatePalette.capture();
            this.metadata = metadata;
            retarget(request);
        }

        /** Chunk plans contain terrain and source revisions, never a missile UUID.
         * Transfer only an exact, fully published single-payload plan. The normal
         * revision checks at application still protect later player/world edits. */
        private boolean transferReadyTerminal(final ServerLevel level,
            final WarheadPreparationRequest revised) {
            if (!published || activeCommits != 0 || requirements.size() != 1
                || request.deliveryMode() != WarheadDeliveryMode.SINGLE
                || revised.deliveryMode() != WarheadDeliveryMode.SINGLE
                || revised.impacts().size() != 1
                || !request.radarRootTrackId().equals(revised.radarRootTrackId())) return false;
            WarheadSnapshotRequirement previous = requirements.getFirst();
            PreparedImpactSpec old = previous.impact();
            PreparedImpactSpec next = revised.impacts().getFirst();
            if (!old.target().equals(next.target()) || old.payload() != next.payload()
                || !compatible(old, next.target(), next.yield(), next.seed(), next.customFire())
                || !readyPlans.containsKey(old.impactId())) return false;

            ImpactCompile compiled = compiles.remove(old.impactId());
            compiles.put(next.impactId(), compiled);
            readyPlans.remove(old.impactId());
            readyPlans.put(next.impactId(), new PreparedImpactPlan(next.impactId(),
                next.target(), previous.footprint(), compiled.chunks, FINAL_ACTIVATION_TICK,
                compiled.statistics.snapshot()));
            requirements = List.of(new WarheadSnapshotRequirement(next, previous.footprint()));
            request = revised;
            expectedImpactTick = revised.expectedImpactTick();
            expiresAt = expiry(level, expectedImpactTick);
            return true;
        }

        private void retarget(final WarheadPreparationRequest revised) {
            published = false;
            generation++;
            request = revised;
            expectedImpactTick = revised.expectedImpactTick();
            expiresAt = expiry(handle.level, expectedImpactTick);
            requirements = revised.impacts().stream().map(impact ->
                new WarheadSnapshotRequirement(impact,
                    WarheadFootprintCalculator.calculate(impact.payload(),
                        impact.yield(), impact.target()))).toList();
            LongOpenHashSet union = new LongOpenHashSet();
            for (WarheadSnapshotRequirement requirement : requirements) {
                union.addAll(requirement.footprint().requiredChunks());
            }
            record Priority(long packed, int activation, double distance) {}
            var ordered = new ArrayList<Priority>(union.size());
            for (long packed : union) {
                ChunkPos pos = ChunkPos.unpack(packed);
                ordered.add(new Priority(packed, minimumActivationTick(requirements, pos),
                    minimumDistanceSqr(requirements, pos)));
            }
            ordered.sort(Comparator.comparingInt(Priority::activation)
                .thenComparingDouble(Priority::distance).thenComparingLong(Priority::packed));
            snapshotOrder = new LongArrayList(ordered.size());
            for (Priority chunk : ordered) snapshotOrder.add(chunk.packed());
            snapshots.keySet().removeIf(packed -> {
                if (!union.contains((long)packed)) return true;
                WarheadChunkSnapshot snapshot = snapshots.get((long)packed);
                int[] band = requiredCraterBand(this, ChunkPos.unpack((long)packed));
                return band[1] >= band[0] && (snapshot.craterMinimumY() > band[0]
                    || snapshot.craterMaximumY() < band[1]);
            });
            publishedRevisions.clear();
            coverageFailureChunks.clear();
            compiles.clear();
            for (WarheadSnapshotRequirement requirement : requirements) {
                compiles.put(requirement.impact().impactId(), new ImpactCompile());
            }
            readyPlans.clear();
            results.clear();
            inFlight = 0;
            snapshotCursor = 0;
            cancelled = false;
            state = PreparationState.REQUESTED;
            for (WarheadChunkSnapshot snapshot : snapshots.values()) scheduleCompiles(this, snapshot);
        }

        private boolean matches(final WarheadPreparationRequest candidate) {
            return request.dimension() == candidate.dimension()
                && request.radarRootTrackId().equals(candidate.radarRootTrackId())
                && request.deliveryMode() == candidate.deliveryMode()
                && request.impacts().equals(candidate.impacts());
        }

        private PreparedImpactSpec spec(final UUID impactId) {
            for (PreparedImpactSpec spec : request.impacts()) {
                if (spec.impactId().equals(impactId)) return spec;
            }
            return null;
        }

        private WarheadSnapshotRequirement requirement(final UUID impactId) {
            for (WarheadSnapshotRequirement requirement : requirements) {
                if (requirement.impact().impactId().equals(impactId)) return requirement;
            }
            return null;
        }

        private PreparationProgress progress(final ServerLevel level) {
            WarheadPreparationLeaseManager.LeaseSnapshot lease =
                WarheadPreparationLeaseManager.snapshot(level, id);
            int compiled = 0;
            for (long packed : snapshotOrder) {
                boolean ready = true;
                for (WarheadSnapshotRequirement requirement : requirements) {
                    if (!requirement.footprint().requiredChunks().contains(packed)) continue;
                    ImpactCompile compile = compiles.get(requirement.impact().impactId());
                    if (!compile.chunks.containsKey(packed)
                        && !compile.fallbackChunks.contains(packed)) {
                        ready = false;
                        break;
                    }
                }
                if (ready) compiled++;
            }
            int snapshotted = snapshots.size() + publishedRevisions.size()
                + coverageFailureChunks.size();
            return new PreparationProgress(state, snapshotOrder.size(),
                lease.ticketedChunks(), lease.readyChunks(), snapshotted, compiled,
                readyPlans.size());
        }
    }

    private static double minimumDistanceSqr(
        final List<WarheadSnapshotRequirement> requirements, final ChunkPos chunk) {
        double minimum = Double.POSITIVE_INFINITY;
        for (WarheadSnapshotRequirement requirement : requirements) {
            Vec3 center = requirement.impact().target();
            double dx = chunk.getMiddleBlockX() + 0.5 - center.x;
            double dz = chunk.getMiddleBlockZ() + 0.5 - center.z;
            minimum = Math.min(minimum, dx * dx + dz * dz);
        }
        return minimum;
    }

    private static int minimumActivationTick(
        final List<WarheadSnapshotRequirement> requirements, final ChunkPos chunk) {
        int earliest = FINAL_ACTIVATION_TICK;
        for (WarheadSnapshotRequirement requirement : requirements) {
            if (!requirement.footprint().requiredChunks().contains(chunk.pack())) continue;
            PreparedImpactSpec impact = requirement.impact();
            if (WarheadFootprintCalculator.chunkIntersectsCircle(chunk.x(), chunk.z(),
                impact.target().x, impact.target().z,
                requirement.footprint().craterRadius() + 1.0)) return -1;
            earliest = Math.min(earliest, WarheadPlanCompiler.radialActivationTick(
                impact.target(), requirement.footprint().maximumMutationRadius(), chunk));
        }
        return earliest;
    }

    private static final class ImpactCompile {
        private final Long2ObjectOpenHashMap<PreparedChunkPlan> chunks =
            new Long2ObjectOpenHashMap<>();
        private final LongOpenHashSet inFlightChunks = new LongOpenHashSet();
        private final LongOpenHashSet deliveredChunks = new LongOpenHashSet();
        private final LongOpenHashSet fallbackChunks = new LongOpenHashSet();
        private final Long2IntOpenHashMap fallbackAttempts = new Long2IntOpenHashMap();
        private final PlanStatistics.Accumulator statistics = new PlanStatistics.Accumulator();
        private final ArrayList<PreparedChunkPlan> pendingDelivery = new ArrayList<>();
        private boolean sealed;
        private boolean readyReported;
        private boolean failed;
        private Throwable failure;

    }

    private static final class Handle implements WarheadPreparationHandle {
        private final ServerLevel level;
        private final UUID id;

        private Handle(final ServerLevel level, final UUID id) {
            this.level = level;
            this.id = id;
        }

        @Override public UUID id() { return id; }
        @Override public PreparationState state() { return progress().state(); }
        @Override public PreparationProgress progress() {
            return WarheadPreparationCoordinator.progress(level, id);
        }
        @Override public boolean ready() { return state() == PreparationState.READY; }
        @Override public void retarget(final List<PreparedImpactSpec> impacts,
            final long expectedImpactTick) {
            synchronized (WarheadPreparationCoordinator.class) {
                LevelState state = LEVELS.get(level);
                Preparation preparation = state == null ? null : state.preparations.get(id);
                if (preparation == null) return;
                request(level, new WarheadPreparationRequest(id,
                    preparation.request.radarRootTrackId(), level.dimension(), impacts,
                    expectedImpactTick, preparation.request.deliveryMode()));
            }
        }
        @Override public PreparedImpactPlan consumeReadyPlan(final UUID impactId) {
            synchronized (WarheadPreparationCoordinator.class) {
                LevelState state = LEVELS.get(level);
                Preparation preparation = state == null ? null : state.preparations.get(id);
                if (preparation == null) return null;
                PreparedImpactPlan plan = preparation.readyPlans.remove(impactId);
                if (plan == null) return null;
                state.byImpact.remove(impactId);
                preparation.consumedImpacts.add(impactId);
                preparation.activeCommits++;
                preparation.state = PreparationState.COMMITTING;
                return plan;
            }
        }
        @Override public void cancel(final CancellationReason reason) {
            WarheadPreparationCoordinator.cancelPreparation(level, id, reason);
        }
    }

    private record CachedSnapshot(WarheadChunkSnapshot snapshot, long expiresAt) { }
    private record CompileResult(long generation, UUID impactId, long packedChunk,
        PreparedChunkPlan plan, PlanStatistics statistics, Throwable failure) { }
}
