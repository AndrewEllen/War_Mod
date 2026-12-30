package com.andye.warmod.warhead;

import com.andye.warmod.scheduler.WarModServerWorkScheduler;
import java.util.PriorityQueue;
import com.andye.warmod.WarMod;
import com.andye.warmod.diagnostics.WarModPerformanceDiagnostics;
import com.andye.warmod.diagnostics.WarModPerformanceDiagnostics.Gauge;
import com.andye.warmod.diagnostics.WarModPerformanceDiagnostics.Subsystem;
import com.andye.warmod.diagnostics.WarheadLifecycleDiagnostics;
import com.andye.warmod.warhead.network.ClientboundWarheadTerrainCommitPayload;
import com.andye.warmod.warhead.network.ClientboundBlastBiomes;
import com.andye.warmod.warhead.network.ClientboundBlastDelta;
import com.andye.warmod.warhead.obscuration.NuclearTerrainObscurationEmitter;
import com.andye.warmod.worldgen.ModBiomes;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Wave-ordered terrain commits with a shared server tick budget and tracked sync. */
public final class WarheadPreparedCommitManager {
    @FunctionalInterface
    public interface TerrainListener {
        void relit(ServerLevel level, LevelChunk chunk, Set<Integer> sections, boolean biomeChanged);
        default void releasing(ServerLevel level, long chunk) { }
    }

    private static volatile TerrainListener terrainListener;

    static void releasing(ServerLevel level, long packed) {
        TerrainListener listener = terrainListener;
        if (listener != null) listener.releasing(level, packed);
    }

    public static void setTerrainListener(TerrainListener listener) {
        terrainListener = listener;
    }

    private static final byte IMMEDIATE_APPLIED = 1;
    private static final byte RADIAL_APPLIED = 2;
    private static final int MAX_CHUNKS_PER_TICK = 32;

    // Biome-only updates need replication but no block, height or light repair.
    // The same wall-clock deadline applies to every attempt, including repeats.
    enum CommitCost { UNCHANGED, BIOME_ONLY, FULL }

    // Apply each impact in order. Share only derived work on the final live
    // chunk for this tick. Each owner still waits for its own light fence.
    private static final class PendingSync {
        final LevelChunk chunk;
        final List<Commit> owners = new ArrayList<>(1);
        final BitSet biomes = new BitSet();
        final Map<Integer, ShortOpenHashSet> blocks = new HashMap<>();
        final Map<Integer, ShortOpenHashSet> checks = new HashMap<>();
        boolean full, relight;

        PendingSync(LevelChunk chunk) { this.chunk = chunk; }

        void completed(ServerLevel level, int sent) {
            for (Commit owner : owners) {
                WarheadLifecycleDiagnostics.lightingCompleted(level, owner.plan.impactId(), sent);
                sent = 0; // Count shared packets once.
            }
        }
    }

    static void mergeSections(Map<Integer, ShortOpenHashSet> destination,
                              Map<Integer, ShortOpenHashSet> source) {
        source.forEach((y, cells) -> {
            var existing = destination.putIfAbsent(y, cells);
            if (existing != null) existing.addAll(cells);
        });
    }

    static final class TickBudget {
        private final Map<LevelChunk, PendingSync> dirty = new java.util.LinkedHashMap<>();

        private void enqueue(ServerLevel level, Commit owner, LevelChunk chunk, boolean relight,
                             BitSet biomes, Map<Integer, ShortOpenHashSet> blocks,
                             Map<Integer, ShortOpenHashSet> checks, boolean full) {
            var batch = dirty.computeIfAbsent(chunk, PendingSync::new);
            if (!batch.owners.contains(owner)) {
                batch.owners.add(owner);
                owner.pendingSync++;
                owner.chunkSyncs++;
                owner.changedChunkIds.add(chunk.getPos().pack());
                WarheadLifecycleDiagnostics.lightingQueued(level, owner.plan.impactId());
            }
            batch.biomes.or(biomes);
            batch.relight |= relight;
            batch.full |= full;
            mergeSections(batch.blocks, blocks);
            mergeSections(batch.checks, checks);
        }

        private void flush(ServerLevel level) {
            for (var batch : dirty.values()) batch.owners.getFirst().sync(level, batch);
        }

        private int credits = MAX_CHUNKS_PER_TICK * 2;
        private int attempts = 4 * MAX_CHUNKS_PER_TICK;

        boolean available() { return credits >= 2 && attempts > 0; }

        void charge(CommitCost cost) {
            attempts--;
            credits -= switch (cost) {
                case UNCHANGED -> 0;
                case BIOME_ONLY -> 1;
                case FULL -> 2;
            };
        }
    }
    private static final int FINAL_APPLICATION_TICK = 15;
    private static final int MAX_FALLBACK_COMPILES_PER_TICK = 2;
    private static final long FALLBACK_COMPILE_BUDGET_NANOS = 3_000_000L;
    private static final int CLIENT_ACK_TIMEOUT_TICKS = 40;
    private static final int MAX_CRATER_FIRE = 2_048;
    private static final int MAX_TREE_FIRE = 2_048;
    private static final int MAX_GROUND_FIRE = 2_048;
    /* ThreadedLevelLightEngine exposes exact block checks but no safe live
     * section-data reset in 26.2. Keep sparse surface damage section-local and
     * retain the cheaper full rebuild for densely rewritten crater chunks. */
    private static final int MAX_EXACT_LIGHT_CHECKS = 512;
    private static final int UPDATE_FLAGS = Block.UPDATE_KNOWN_SHAPE
        | Block.UPDATE_SUPPRESS_DROPS;
    private static final Heightmap.Types[] LIVE_HEIGHTMAPS = {
        Heightmap.Types.WORLD_SURFACE, Heightmap.Types.OCEAN_FLOOR,
        Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES};
    private static final Map<ServerLevel, ArrayDeque<Commit>> COMMITS =
        new IdentityHashMap<>();
    private static boolean registered;

    private WarheadPreparedCommitManager() { }

    // Leave a regular slice for fire replication even while a crater is late.
    static long commitBudgetNanos(long tick, long elapsedNanos) {
        if (elapsedNanos >= 40_000_000L) return 3_000_000L;
        if (elapsedNanos >= 24_000_000L || (tick & 3L) == 0L) return 6_000_000L;
        return 10_500_000L;
    }

    public static synchronized void registerLifecycle() {
        if (registered) return;
        ServerTickEvents.END_LEVEL_TICK.register(WarheadPreparedCommitManager::tick);
        ServerLevelEvents.UNLOAD.register((server, level) -> clearLevel(level));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clearAll());
        registered = true;
    }

    public static synchronized boolean begin(final ServerLevel level,
        final UUID preparationId, final PreparedImpactPlan plan,
        final @Nullable ServerPlayer source, final WarheadYield yield,
        final long visualSeed) {
        return begin(level, preparationId, plan, source, yield, visualSeed, false);
    }

    public static synchronized boolean begin(final ServerLevel level,
        final UUID preparationId, final PreparedImpactPlan plan,
        final @Nullable ServerPlayer source, final WarheadYield yield,
        final long visualSeed, final boolean customFire) {
        return begin(level, preparationId, plan, source, yield, visualSeed,
            customFire, false, new FlashIgnition());
    }

    /**
     * Last-resort entry when no detachable preparation survived until impact. The
     * commit still uses the detached snapshot/compiler policy and the normal
     * radial/category application path; only ownership and snapshot capture move
     * to the bounded server-thread fallback.
     */
    public static synchronized boolean beginLiveFallback(final ServerLevel level,
        final UUID impactId, final Vec3 center, final @Nullable ServerPlayer source,
        final WarheadYield yield, final long visualSeed, final boolean customFire) {
        if (level == null || impactId == null || center == null || !center.isFinite()
            || yield == null || !yield.nuclear()) return false;
        if (active(level, impactId)) return true;
        WarheadFootprint footprint = WarheadFootprintCalculator.calculate(
            yield.payloadType(), yield, center);
        PreparedImpactPlan plan = new PreparedImpactPlan(impactId, center, footprint,
            new Long2ObjectOpenHashMap<>(), FINAL_APPLICATION_TICK,
            PlanStatistics.empty());
        return begin(level, UUID.randomUUID(), plan, source, yield, visualSeed,
            customFire, true, new FlashIgnition());
    }

    static synchronized int activeCount(ServerLevel level) {
        var commits = COMMITS.get(level);
        return commits == null ? 0 : commits.size();
    }

    /** Only the owner thread asks this, after normal terrain and light processing.
     * Acknowledgements are independent of background LOD work. */
    public static synchronized boolean writingChunk(ServerLevel level, long packed) {
        var commits = COMMITS.get(level);
        if (commits == null) return false;
        for (Commit commit : commits) {
            if (!commit.markerSent && commit.plan.footprint().requiredChunks().contains(packed)) return true;
        }
        return false;
    }

    public static synchronized boolean active(final ServerLevel level,
        final UUID impactId) {
        ArrayDeque<Commit> commits = COMMITS.get(level);
        if (commits == null || impactId == null) return false;
        for (Commit commit : commits) {
            if (commit.plan.impactId().equals(impactId)) return true;
        }
        return false;
    }

    static synchronized boolean begin(final ServerLevel level,
        final UUID preparationId, final PreparedImpactPlan plan,
        final @Nullable ServerPlayer source, final WarheadYield yield,
        final long visualSeed, final boolean customFire,
        final boolean detachedFallback, FlashIgnition flash) {
        if (level == null || preparationId == null || plan == null || yield == null) return false;
        registerLifecycle();
        ArrayDeque<Commit> commits = COMMITS.computeIfAbsent(level,
            ignored -> new ArrayDeque<>());
        for (Commit active : commits) {
            if (active.plan.impactId().equals(plan.impactId())) return false;
        }
        Commit commit = new Commit(preparationId, plan,
            source == null ? null : source.getUUID(), yield, visualSeed,
            customFire, level.getGameTime(), flash);
        commit.plannedStatistics = plan.statistics();
        commit.plannedCells = (int)Math.min(Integer.MAX_VALUE, plan.statistics().changedBlocks());
        // An overloaded crater can have hundreds of due chunks. Keep the
        // original arrival gate, but service the visible foreground first.
        for (var viewer : level.players()) {
            var pos = viewer.chunkPosition();
            if (viewer.distanceToSqr(plan.center()) > 1024 * 1024) continue;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                commit.foreground.add(ChunkPos.pack(pos.x() + dx, pos.z() + dz));
            }
        }
        commit.addChunks(plan.chunks().values(), false);
        commits.addLast(commit);
        WarheadLifecycleDiagnostics.commitStarted(level, plan.impactId());
        if (detachedFallback) commit.startFallback(level, "preparation_unavailable");
        // Even the first crater ring goes through the end-of-tick budget.
        return true;
    }

    public static synchronized void ack(final ServerPlayer player, final UUID impactId,
        final long sequence) {
        if (player == null || impactId == null) return;
        ArrayDeque<Commit> commits = COMMITS.get(player.level());
        if (commits == null) return;
        for (Commit commit : commits) {
            if (commit.plan.impactId().equals(impactId)
                && commit.markerSequence == sequence) {
                commit.pendingAcknowledgements.remove(player.getUUID());
                WarheadLifecycleDiagnostics.acknowledged(player.level(), impactId);
                return;
            }
        }
    }

    public static synchronized CommitSnapshot snapshot(final ServerLevel level,
        final UUID impactId) {
        ArrayDeque<Commit> commits = COMMITS.get(level);
        if (commits != null) {
            for (Commit commit : commits) {
                if (commit.plan.impactId().equals(impactId)) return commit.snapshot(level);
            }
        }
        return new CommitSnapshot(false, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0);
    }

    private static synchronized void tick(final ServerLevel level) {
        BlastTreeFall.tick(level);
        ArrayDeque<Commit> commits = COMMITS.get(level);
        if (commits == null || commits.isEmpty()) return;
        try (var permit = WarModServerWorkScheduler.acquire(level,
            WarModServerWorkScheduler.WorkClass.CRATER_COMMIT, commitBudgetNanos(
                level.getGameTime(), WarModServerWorkScheduler.elapsedTickNanos(level)))) {
            if (!permit.available()) return;
            TickBudget budget = new TickBudget();
            int scheduled = commits.size();
            // Rotate even when the first large impact consumes the whole slice.
            while (scheduled-- > 0 && budget.available() && System.nanoTime() < permit.deadlineNanos()) {
                Commit commit = commits.removeFirst();
                commit.advance(level, permit.deadlineNanos(), budget);
                if (commit.complete(level)) {
                    commit.releaseFallbackLease(level);
                    WarheadLifecycleDiagnostics.completed(level, commit.plan.impactId());
                    WarheadPreparationCoordinator.completeCommit(level,
                        commit.preparationId, commit.plan.impactId());
                } else {
                    commits.addLast(commit);
                }
            }
            budget.flush(level);
        }
        updateGauges(commits);
        if (commits.isEmpty()) COMMITS.remove(level);
    }

    private static void updateGauges(final ArrayDeque<Commit> commits) {
        long pendingSync = 0L;
        long pendingAcks = 0L;
        long conflicts = 0L;
        for (Commit commit : commits) {
            pendingSync += commit.pendingSync;
            pendingAcks += commit.pendingAcknowledgements.size();
            conflicts += commit.conflictedCells;
        }
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.ACTIVE_PREPARED_COMMITS,
            commits.size());
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.PENDING_WARHEAD_RELIGHT_SYNCS,
            pendingSync);
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.PENDING_WARHEAD_ACKS,
            pendingAcks);
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_REVISION_CONFLICTS,
            conflicts);
        WarModPerformanceDiagnostics.gauge(
            WarModPerformanceDiagnostics.Gauge.WARHEAD_SLA_VIOLATIONS,
            WarheadLifecycleDiagnostics.slaViolationCount());
    }

    private static void clearLevel(final ServerLevel level) {
        BlastTreeFall.clear(level);
        ArrayDeque<Commit> commits = COMMITS.remove(level);
        if (commits == null) return;
        for (Commit commit : commits) {
            commit.releaseFallbackLease(level);
            WarheadLifecycleDiagnostics.impactCancelled(level, commit.plan.impactId(),
                "dimension_unload_during_commit");
            WarheadPreparationCoordinator.completeCommit(level,
                commit.preparationId, commit.plan.impactId());
        }
        commits.clear();
    }

    private static synchronized void clearAll() {
        for (ServerLevel level : List.copyOf(COMMITS.keySet())) clearLevel(level);
        COMMITS.clear();
    }

    private static boolean hasImmediate(final PreparedChunkPlan plan) {
        if (plan.fireMutations().stream().anyMatch(PreparedFireMutation::crater)) return true;
        return plan.blockSections().stream()
            .anyMatch(section -> section.phase() == PreparedMutationPhase.IMMEDIATE_CRATER
                && section.mutationCount() > 0);
    }

    private static boolean hasRadial(final PreparedChunkPlan plan) {
        if (!plan.trees().isEmpty() || !plan.biomeSections().isEmpty()
            || plan.fireMutations().stream().anyMatch(fire -> !fire.crater())) return true;
        return plan.blockSections().stream()
            .anyMatch(section -> section.phase() == PreparedMutationPhase.RADIAL_AFTERMATH
                && section.mutationCount() > 0);
    }

    static int applicationTick(final int plannedTick) {
        return Math.min(FINAL_APPLICATION_TICK, Math.max(0, plannedTick));
    }

    static boolean usesExactLightChecks(final int changedBlocks,
        final int changedSections) {
        return changedBlocks > 0 && (changedSections == 1
            || changedBlocks <= MAX_EXACT_LIGHT_CHECKS);
    }

    /**
     * Neighbour updates may change a block property between capture and commit
     * without changing the physical crater material (snowy grass is the common
     * case). Crater-owned cells may accept that property-only drift; every other
     * mutation retains exact snapshot conflict protection.
     */
    static boolean matchesExpectedState(final BlockState live, final int expectedStateId,
        final byte categoryId) {
        if (live == null) return false;
        if (Block.getId(live) == expectedStateId) return true;
        WarheadMutationCategory category = WarheadMutationCategory.fromWireId(categoryId);
        if (category != WarheadMutationCategory.CRATER_EXCAVATION
            && category != WarheadMutationCategory.CRATER_SHELL
            && category != WarheadMutationCategory.CRATER_CLEANUP) return false;
        return live.getBlock() == Block.stateById(expectedStateId).getBlock();
    }

    public record CommitSnapshot(boolean active, int ageTicks, int plannedChunks,
        int appliedChunks, int pendingLightAndPackets, int pendingAcknowledgements,
        int plannedCells, int changedBlocks, int conflictedCells,
        int survivalRejections, int semanticRejections, int alreadyEqualCells) { }

    private static final class Commit {
        private final UUID preparationId;
        private final PreparedImpactPlan plan;
        private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<PreparedChunkPlan>
            chunks = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
        private final UUID sourcePlayerId;
        private final WarheadYield yield;
        private final long visualSeed;
        private final boolean customFire;
        private final long startedAt;
        private final Long2ByteOpenHashMap appliedPhases = new Long2ByteOpenHashMap();
        private final Set<UUID> recipients = new HashSet<>();
        private final Set<UUID> pendingAcknowledgements = new HashSet<>();
        private final Set<Long> changedChunkIds = new HashSet<>();
        private final Set<Long> changedSectionIds = new HashSet<>();
        private int pendingSync;
        private int chunkSyncs;
        private int conflictedCells;
        private int plannedCells;
        private int survivalRejections;
        private int semanticRejections;
        private int alreadyEqualCells;
        private record Pending(PreparedChunkPlan chunk, int due, int radial) { }
        private final Set<Long> foreground = new HashSet<>();
        private final TerrainProgress progress;
        private final long startNanos = System.nanoTime();
        private boolean craterReported;
        private final PriorityQueue<Pending> nearby = new PriorityQueue<>(java.util.Comparator
            .comparingInt(Pending::due).thenComparingLong(entry -> entry.chunk().chunk().pack()));
        private final PriorityQueue<Pending> pending = new PriorityQueue<>(
            java.util.Comparator.comparingInt(Pending::due).thenComparingInt(Pending::radial)
                .thenComparingLong(entry -> entry.chunk().chunk().pack()));
        private boolean streamClosed;
        private final long[] appliedByCategory =
            new long[WarheadMutationCategory.values().length];
        private int changedBlocks;
        private int changedSections;
        private int changedBiomeQuarts;
        private int bulkSafeMutations;
        private int specialPathMutations;
        private final FlashIgnition flash;
        private int craterFire;
        private int treeFire;
        private int groundFire;
        private long markerSequence;
        private long markerSentAt = Long.MIN_VALUE;
        private boolean markerSent;
        private boolean sentFinalBand;
        private boolean deadlineWarning;
        private boolean fallbackStarted;
        private UUID fallbackLeaseId;
        private ArrayDeque<Long> fallbackQueue;
        private List<WarheadSnapshotRequirement> fallbackRequirements = List.of();
        private WarheadStateMetadata fallbackMetadata;
        private WarheadStatePalette fallbackPalette;
        private final Set<Long> preparedOwners = new HashSet<>();
        private final Set<Long> fallbackOwners = new HashSet<>();
        private PlanStatistics plannedStatistics = PlanStatistics.empty();

        private Commit(final UUID preparationId, final PreparedImpactPlan plan,
            final UUID sourcePlayerId, final WarheadYield yield, final long visualSeed,
            final boolean customFire, final long startedAt, final FlashIgnition flash) {
            this.flash = flash;
            this.preparationId = preparationId;
            this.plan = plan;
            this.sourcePlayerId = sourcePlayerId;
            this.yield = yield;
            this.visualSeed = visualSeed;
            this.customFire = customFire;
            this.startedAt = startedAt;
            progress = new TerrainProgress(plan.center(), plan.footprint());
        }

        private void addChunks(final Iterable<PreparedChunkPlan> additions,
            final boolean fallbackOwner) {
            boolean changed = false;
            for (PreparedChunkPlan chunkPlan : additions) {
                long packed = chunkPlan.chunk().pack();
                if (!plan.footprint().requiredChunks().contains(packed)
                    || chunks.putIfAbsent(packed, chunkPlan) != null) continue;
                // Sealed and streamed plans carry cumulative worker statistics.
                if (fallbackOwner) {
                    PlanStatistics statistics = WarheadPlanCompiler.statistics(chunkPlan);
                    plannedStatistics = plannedStatistics.add(statistics);
                    plannedCells += Math.toIntExact(Math.min(Integer.MAX_VALUE,
                        statistics.changedBlocks()));
                }
                flash.enqueue(chunkPlan);
                byte initial = 0;
                if (!hasImmediate(chunkPlan)) initial |= IMMEDIATE_APPLIED;
                if (!hasRadial(chunkPlan)) initial |= RADIAL_APPLIED;
                appliedPhases.put(packed, initial);
                if ((initial & IMMEDIATE_APPLIED) != 0) progress.craterDone(packed);
                if (initial == (IMMEDIATE_APPLIED | RADIAL_APPLIED)) {
                    progress.finished(packed);
                } else {
                    int radial = WarheadVisualMath.nuclearArrivalTick(
                        WarheadPlanCompiler.nearestDistance(plan.center(), chunkPlan.chunk()));
                    var queue = foreground.contains(packed) ? nearby : pending;
                    queue.add(new Pending(chunkPlan, (initial & IMMEDIATE_APPLIED) == 0 ? 0 : radial, radial));
                }
                (fallbackOwner ? fallbackOwners : preparedOwners).add(packed);
                WarheadLifecycleDiagnostics.chunkOwnership(plan.impactId(), packed,
                    fallbackOwner);
                changed = true;
            }
            if (changed) WarheadLifecycleDiagnostics.planExtended(plan.impactId(),
                plannedStatistics);
        }

        private void advance(final ServerLevel level, final long deadline, final TickBudget budget) {
            int age = (int)Math.max(0L, level.getGameTime() - startedAt);
            // Process already prepared thermal candidates before fallback
            // compilation can use up this tick's work allowance.
            boolean hadFlash = !flash.finished();
            if (hadFlash) flash.advance(level, plan.center(), plan.footprint().craterRadius(),
                visualSeed, age, deadline);
            if (fallbackLeaseId != null) {
                WarheadPreparationLeaseManager.extend(level, fallbackLeaseId,
                    level.getGameTime() + 1_200L);
            }
            if (!streamClosed) {
                ImpactStreamState streamState = WarheadPreparationCoordinator.impactStreamState(
                    level, preparationId, plan.impactId());
                if (fallbackStarted || streamState == ImpactStreamState.FAILED) {
                    startFallback(level, "prepared_stream_detached_complete_fallback");
                    compileDetachedFallback(level, deadline);
                    streamClosed = fallbackQueue.isEmpty();
                } else {
                    var batch = WarheadPreparationCoordinator.drainPreparedBatch(level,
                        preparationId, plan.impactId());
                    if (!batch.chunks().isEmpty()) {
                        plannedStatistics = batch.statistics();
                        plannedCells = (int)Math.min(Integer.MAX_VALUE, plannedStatistics.changedBlocks());
                        addChunks(batch.chunks(), false);
                    }
                    if (streamState == ImpactStreamState.COMPLETE) {
                        streamClosed = true;
                    } else if (System.nanoTime() < deadline) {
                        addChunks(WarheadPreparationCoordinator.compileFallbackChunks(level,
                            preparationId, plan.impactId(), MAX_FALLBACK_COMPILES_PER_TICK,
                            Math.min(FALLBACK_COMPILE_BUDGET_NANOS, deadline - System.nanoTime())), true);
                    }
                }
            }
            if (!hadFlash) flash.advance(level, plan.center(), plan.footprint().craterRadius(),
                visualSeed, age, deadline);
            applyAvailable(level, age, deadline, budget);
            double reach = plan.footprint().maximumMutationRadius();
            double radius = Math.min(reach, age * WarheadVisualMath.NUCLEAR_BLOCKS_PER_TICK);
            boolean applied = allPhasesApplied();
            if (!craterReported && progress.excavated()) {
                craterReported = true;
                if (Boolean.getBoolean("war_mod.terrainStats"))
                    WarMod.LOGGER.info("Blast excavation {} ticks={} ms={}", plan.impactId(), age,
                        (System.nanoTime() - startNanos) / 1_000_000);
            }
            if (!sentFinalBand) {
                double completed = applied ? reach : progress.completedInterior(radius);
                NuclearTerrainObscurationEmitter.mutationProgress(level, plan.impactId(),
                    plan.center(), visualSeed, yield.visualScale(), reach, applied ? reach : radius, completed, applied);
                sentFinalBand = applied;
            }
            if (applied && pendingSync == 0 && !markerSent) sendMarkers(level);
            int target = WarheadVisualMath.nuclearArrivalTick(reach) + FINAL_APPLICATION_TICK + 1;
            if (age >= target && !applied && !deadlineWarning) {
                deadlineWarning = true;
                WarheadLifecycleDiagnostics.deadlineViolation(plan.impactId());
                WarMod.LOGGER.warn("Prepared impact {} exceeded wave arrival plus terrain allowance "
                    + "({} ticks): applied={}/{}, received={}, pendingSync={}", plan.impactId(),
                    target, appliedChunkCount(), plan.footprint().requiredChunkCount(), chunks.size(), pendingSync);
            }
        }

        private void startFallback(final ServerLevel level, final String reason) {
            if (fallbackStarted) return;
            fallbackStarted = true;
            fallbackLeaseId = UUID.randomUUID();
            fallbackMetadata = WarheadStateMetadata.capture(level);
            fallbackPalette = WarheadStatePalette.capture();
            PreparedImpactSpec impact = new PreparedImpactSpec(plan.impactId(),
                plan.center(), yield.payloadType(), yield, visualSeed, customFire);
            fallbackRequirements = List.of(new WarheadSnapshotRequirement(impact,
                plan.footprint()));
            ArrayList<Long> missing = new ArrayList<>();
            for (long packed : plan.footprint().requiredChunks()) {
                if (!chunks.containsKey(packed)) missing.add(packed);
            }
            missing.sort(java.util.Comparator.comparingInt((Long packed) ->
                WarheadPlanCompiler.radialActivationTick(plan.center(),
                    plan.footprint().maximumMutationRadius(),
                    ChunkPos.unpack(packed.longValue())))
                .thenComparingLong(Long::longValue));
            fallbackQueue = new ArrayDeque<>(missing);
            WarheadPreparationLeaseManager.acquireOrReplace(level, fallbackLeaseId,
                plan.center(), plan.footprint(), level.getGameTime() + 1_200L);
            WarMod.LOGGER.error("Prepared terrain stream failed for {}; assigning {} "
                + "missing chunks to the complete bounded live compiler", plan.impactId(),
                fallbackQueue.size());
            WarheadLifecycleDiagnostics.fallbackStarted(plan.impactId(), reason);
            WarheadLifecycleDiagnostics.ownershipPlanned(plan.impactId(),
                preparedOwners.size(), fallbackQueue.size());
        }

        private void compileDetachedFallback(final ServerLevel level, final long outerDeadline) {
            if (!fallbackStarted || fallbackQueue == null || fallbackQueue.isEmpty()) return;
            long deadline = Math.min(outerDeadline, System.nanoTime() + FALLBACK_COMPILE_BUDGET_NANOS);
            int inspected = 0;
            int limit = Math.min(fallbackQueue.size(), MAX_FALLBACK_COMPILES_PER_TICK);
            while (inspected < limit && System.nanoTime() < deadline) {
                long packed = fallbackQueue.removeFirst();
                inspected++;
                if (chunks.containsKey(packed)) continue;
                if (!WarheadPreparationLeaseManager.chunkReady(level, fallbackLeaseId,
                    packed)) {
                    fallbackQueue.addLast(packed);
                    continue;
                }
                WarheadChunkSnapshot snapshot = WarheadWorldSnapshotter.captureFallback(level,
                    ChunkPos.unpack(packed), fallbackRequirements, fallbackMetadata);
                if (snapshot == null) {
                    fallbackQueue.addLast(packed);
                    continue;
                }
                try {
                    snapshot.preflight();
                    PreparedChunkPlan compiled = WarheadPlanCompiler.compile(
                        fallbackRequirements.getFirst().impact(), plan.footprint(),
                        snapshot, fallbackPalette);
                    addChunks(List.of(compiled), true);
                    WarheadLifecycleDiagnostics.chunkPrepared(level, plan.impactId());
                } catch (Throwable failure) {
                    fallbackQueue.addLast(packed);
                    WarMod.LOGGER.error("Complete live-fallback compile failed for impact {} "
                        + "chunk {}; ownership retained for retry", plan.impactId(),
                        ChunkPos.unpack(packed), failure);
                }
            }
        }

        private void releaseFallbackLease(final ServerLevel level) {
            if (fallbackLeaseId == null) return;
            WarheadPreparationLeaseManager.release(level, fallbackLeaseId);
            fallbackLeaseId = null;
        }

        private void applyAvailable(final ServerLevel level, final int age,
            final long deadline, final TickBudget budget) {
            int used = 0;
            while (budget.available() && System.nanoTime() < deadline) {
                boolean close = !nearby.isEmpty() && nearby.peek().due() <= age;
                boolean other = !pending.isEmpty() && pending.peek().due() <= age;
                if (!close && !other) break;
                // Limit the priority lane to half the existing allowance.
                var queue = close && (!other || (used & 1) == 0) ? nearby : pending;
                Pending next = queue.remove();
                long packed = next.chunk().chunk().pack();
                // A late radial pass and the crater can share one light/packet update.
                budget.charge(applyChunk(level, next.chunk(), true, age >= next.radial(), budget));
                byte phases = appliedPhases.get(packed);
                if ((phases & IMMEDIATE_APPLIED) != 0) progress.craterDone(packed);
                if (phases == (IMMEDIATE_APPLIED | RADIAL_APPLIED)) {
                    progress.finished(packed);
                } else {
                    // An unavailable chunk only gets one attempt per tick.
                    int due = (phases & IMMEDIATE_APPLIED) == 0 ? age + 1 : Math.max(age + 1, next.radial());
                    queue.add(new Pending(next.chunk(), due, next.radial()));
                }
                used++;
            }
        }

        private CommitCost applyChunk(final ServerLevel level, final PreparedChunkPlan chunkPlan,
            final boolean immediate, final boolean radial, TickBudget budget) {
            long commitStarted = WarModPerformanceDiagnostics.begin();
            long packed = chunkPlan.chunk().pack();
            byte previous = appliedPhases.get(packed);
            boolean applyImmediate = immediate && (previous & IMMEDIATE_APPLIED) == 0;
            boolean applyRadial = radial && (previous & RADIAL_APPLIED) == 0;
            if (!applyImmediate && !applyRadial) return CommitCost.UNCHANGED;
            LevelChunk chunk = level.getChunkSource().getChunkNow(
                chunkPlan.chunk().x(), chunkPlan.chunk().z());
            if (chunk == null) return CommitCost.FULL;
            // Check the live crown before radial stripping. The section revision checks
            // below reject stale pale-log mutations where the trunk has moved.
            if (applyRadial && !chunkPlan.trees().isEmpty()) {
                BlastTreeFall.radial(level, plan.center(), chunkPlan.trees());
            }
            // Most outer chunks in a cluster touch only the biome dome. Check
            // its live palette before allocating block, fire or light work.
            boolean biomeOnly = applyRadial && chunkPlan.blockSections().isEmpty()
                && chunkPlan.trees().isEmpty() && chunkPlan.fireMutations().isEmpty();
            if (biomeOnly) {
                int quarts = changedBiomeQuarts;
                int sections = changedSections;
                BitSet biomes = applyBiomes(level, chunk, chunkPlan.biomeSections());
                boolean changed = !biomes.isEmpty();
                if (changed) {
                    chunk.markUnsaved();
                    budget.enqueue(level, this, chunk, false, biomes, Map.of(), Map.of(), false);
                    int delta = changedBiomeQuarts - quarts;
                    WarheadLifecycleDiagnostics.chunkApplied(level, plan.impactId(), packed,
                        changedSections - sections, 0, delta, 0, 0, 0,
                        new MutationCategoryCounts(0, 0, 0, 0, 0, 0, 0, 0, delta, 0),
                        0, 0, 0, false, true);
                }
                appliedPhases.put(packed, (byte)(previous | RADIAL_APPLIED));
                WarModPerformanceDiagnostics.record(
                    WarModPerformanceDiagnostics.Subsystem.WARHEAD_BULK_COMMIT, commitStarted);
                return changed ? CommitCost.BIOME_ONLY : CommitCost.UNCHANGED;
            }
            ServerPlayer source = sourcePlayer(level);
            ChangeBounds bounds = new ChangeBounds();
            Map<Integer, ShortOpenHashSet> sectionChanges = new HashMap<>();
            Map<Integer, ShortOpenHashSet> directLightingChanges = new HashMap<>();
            boolean blockChanged = false;
            int sectionsBefore = changedSections;
            int blocksBefore = changedBlocks;
            int biomeQuartsBefore = changedBiomeQuarts;
            int firesBefore = craterFire + treeFire + groundFire;
            int bulkBefore = bulkSafeMutations;
            int specialBefore = specialPathMutations;
            int conflictsBefore = conflictedCells;
            int survivalBefore = survivalRejections;
            int semanticRejectedBefore = semanticRejections;
            int equalBefore = alreadyEqualCells;
            long[] categoriesBefore = appliedByCategory.clone();
            for (PreparedSectionPlan sectionPlan : chunkPlan.blockSections()) {
                if ((sectionPlan.phase() == PreparedMutationPhase.IMMEDIATE_CRATER
                    && !applyImmediate) || (sectionPlan.phase()
                        == PreparedMutationPhase.RADIAL_AFTERMATH && !applyRadial)) continue;
                boolean sectionChanged = applySection(level, chunk, sectionPlan, source,
                    bounds, sectionChanges, directLightingChanges);
                blockChanged |= sectionChanged;
                if (sectionChanged && changedSectionIds.add(SectionPos.asLong(
                    chunk.getPos().x(), sectionPlan.sectionY(), chunk.getPos().z()))) {
                    changedSections++;
                }
            }
            BitSet biomes = applyRadial ? applyBiomes(level, chunk, chunkPlan.biomeSections()) : new BitSet();
            boolean biomeChanged = !biomes.isEmpty();
            // Custom ignitions are replicated as patches. Only vanilla fire
            // writes a block that requires height, lighting and packet repair.
            blockChanged |= applyFires(level, chunkPlan.fireMutations(),
                applyImmediate, applyRadial, bounds);
            boolean specialMutation = specialPathMutations > specialBefore;
            boolean relight = specialMutation || !directLightingChanges.isEmpty();
            if (blockChanged) repairHeightmaps(chunk, bounds);
            if (blockChanged || biomeChanged) {
                chunk.markUnsaved();
                budget.enqueue(level, this, chunk, relight, biomes,
                    sectionChanges, directLightingChanges, specialMutation);
            }
            if (applyImmediate) previous |= IMMEDIATE_APPLIED;
            if (applyRadial) previous |= RADIAL_APPLIED;
            appliedPhases.put(packed, previous);
            if (blockChanged || biomeChanged || craterFire + treeFire + groundFire != firesBefore) {
                WarheadLifecycleDiagnostics.chunkApplied(level, plan.impactId(), packed,
                    changedSections - sectionsBefore, changedBlocks - blocksBefore,
                    changedBiomeQuarts - biomeQuartsBefore,
                    bulkSafeMutations - bulkBefore, specialPathMutations - specialBefore,
                    conflictedCells - conflictsBefore,
                    categoryDifference(categoriesBefore,
                        craterFire + treeFire + groundFire - firesBefore,
                        changedBiomeQuarts - biomeQuartsBefore),
                    survivalRejections - survivalBefore,
                    semanticRejections - semanticRejectedBefore,
                    alreadyEqualCells - equalBefore, blockChanged, biomeChanged);
            }
            WarModPerformanceDiagnostics.record(
                WarModPerformanceDiagnostics.Subsystem.WARHEAD_BULK_COMMIT,
                commitStarted);
            if (blockChanged || craterFire + treeFire + groundFire != firesBefore
                || (applyRadial && !chunkPlan.trees().isEmpty())) return CommitCost.FULL;
            return biomeChanged ? CommitCost.BIOME_ONLY : CommitCost.UNCHANGED;
        }

        private boolean applySection(final ServerLevel level, final LevelChunk chunk,
            final PreparedSectionPlan plan, final @Nullable ServerPlayer source,
            final ChangeBounds bounds,
            final Map<Integer, ShortOpenHashSet> sectionChanges,
            final Map<Integer, ShortOpenHashSet> directLightingChanges) {
            int blockY = SectionPos.sectionToBlockCoord(plan.sectionY());
            if (blockY < level.dimensionType().minY()
                || blockY >= level.dimensionType().minY() + level.dimensionType().height()) {
                return false;
            }
            LevelChunkSection section = chunk.getSection(level.getSectionIndex(blockY));
            WarheadChunkRevisionAccess revisions = (WarheadChunkRevisionAccess)(Object)chunk;
            boolean validate = revisions.war_mod$getSectionRevision(plan.sectionY())
                != plan.sourceRevision();
            int[] indices = plan.localIndicesUnsafe();
            int[] expected = plan.expectedStateIdsUnsafe();
            int[] replacements = plan.finalStateIdsUnsafe();
            BitSet semantic = plan.semanticMaskUnsafe();
            BitSet survival = plan.survivalMaskUnsafe();
            BitSet supportCheck = plan.supportCheckMaskUnsafe();
            byte[] categories = plan.mutationCategoriesUnsafe();
            WarheadExplosionWorkManager.FastExplosion explosion = null;
            boolean wasEmpty = section.hasOnlyAir();
            boolean directChanged = false;
            boolean changed = false;
            ShortOpenHashSet changedPositions = null;
            ShortOpenHashSet relightPositions = null;
            BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
            for (int index = 0; index < indices.length; index++) {
                int local = indices[index];
                int localX = local & 15;
                int localZ = local >> 4 & 15;
                int localY = local >> 8 & 15;
                BlockState live = section.getBlockState(localX, localY, localZ);
                if ((validate || semantic.get(index) || survival.get(index)
                    || supportCheck.get(index))
                    && !matchesExpectedState(live, expected[index], categories[index])) {
                    conflictedCells++;
                    continue;
                }
                BlockState replacement = Block.stateById(replacements[index]);
                int worldX = chunk.getPos().getMinBlockX() + localX;
                int worldY = blockY + localY;
                int worldZ = chunk.getPos().getMinBlockZ() + localZ;
                position.set(worldX, worldY, worldZ);
                if (supportCheck.get(index) && live.canSurvive(level, position)) {
                    survivalRejections++;
                    continue;
                }
                if (survival.get(index) && !replacement.isAir()
                    && !replacement.canSurvive(level, position)) {
                    survivalRejections++;
                    replacement = Blocks.AIR.defaultBlockState();
                }
                boolean cellChanged;
                if (semantic.get(index) && categories[index] == WarheadMutationCategory.STRUCTURE.ordinal()
                    && !replacement.isAir() && WarheadStateMetadata.paleTrim(live) == replacement) {
                    // onExplosionHit would destroy a stair before it can be
                    // recoloured. Keep its orientation, joins and water state.
                    cellChanged = level.setBlock(position.immutable(), replacement, UPDATE_FLAGS);
                } else if (semantic.get(index)) {
                    if (explosion == null) {
                        explosion = new WarheadExplosionWorkManager.FastExplosion(level, source,
                            this.plan.center(), Math.max(1.0F,
                                this.plan.footprint().terrainProfile().entityBlastRadius()));
                    }
                    cellChanged = WarheadExplosionWorkManager.applyPreparedSemanticMutation(
                        level, position.immutable(), live, explosion, replacement);
                } else {
                    if (live.equals(replacement)) {
                        alreadyEqualCells++;
                        continue;
                    }
                    section.getStates().set(localX, localY, localZ, replacement);
                    directChanged = true;
                    cellChanged = true;
                }
                if (cellChanged) {
                    changed = true;
                    changedBlocks++;
                    if (semantic.get(index)) specialPathMutations++;
                    else bulkSafeMutations++;
                    appliedByCategory[Byte.toUnsignedInt(categories[index])]++;
                    bounds.include(localX, worldY, localZ);
                    if (changedPositions == null) changedPositions = sectionChanges.computeIfAbsent(
                        plan.sectionY(), ignored -> new ShortOpenHashSet(indices.length));
                    short packedPosition = (short)(localX << 8 | localZ << 4 | localY);
                    changedPositions.add(packedPosition);
                    if (!semantic.get(index) && LightEngine.hasDifferentLightProperties(live, replacement)) {
                        if (relightPositions == null) relightPositions = directLightingChanges.computeIfAbsent(
                            plan.sectionY(), ignored -> new ShortOpenHashSet(indices.length));
                        relightPositions.add(packedPosition);
                    }
                } else if (semantic.get(index)) {
                    semanticRejections++;
                }
            }
            if (directChanged) {
                section.recalcBlockCounts();
                if (wasEmpty != section.hasOnlyAir()) {
                    level.getChunkSource().getLightEngine().updateSectionStatus(
                        SectionPos.of(chunk.getPos(), plan.sectionY()), section.hasOnlyAir());
                    // Even transparent blocks can change which sections store light.
                    directLightingChanges.computeIfAbsent(plan.sectionY(), ignored -> new ShortOpenHashSet());
                }
                revisions.war_mod$markBulkSectionChanged(plan.sectionY());
            }
            return changed;
        }

        @SuppressWarnings("unchecked")
        private BitSet applyBiomes(final ServerLevel level, final LevelChunk chunk,
            final List<PreparedBiomeSectionPlan> plans) {
            BitSet dirty = new BitSet();
            if (plans.isEmpty()) return dirty;
            Holder<Biome> wasteland = level.registryAccess().lookupOrThrow(Registries.BIOME)
                .getOrThrow(ModBiomes.NUCLEAR_WASTELAND);
            for (PreparedBiomeSectionPlan plan : plans) {
                int blockY = SectionPos.sectionToBlockCoord(plan.sectionY());
                if (blockY < level.dimensionType().minY()
                    || blockY >= level.dimensionType().minY()
                        + level.dimensionType().height()) continue;
                LevelChunkSection section = chunk.getSection(level.getSectionIndex(blockY));
                PalettedContainer<Holder<Biome>> biomes =
                    (PalettedContainer<Holder<Biome>>)section.getBiomes();
                long mask = plan.quartMask();
                boolean sectionChanged = false;
                // Acquire once per modified section, never for duplicate masks.
                try {
                    while (mask != 0L) {
                        int bit = Long.numberOfTrailingZeros(mask);
                        mask &= mask - 1L;
                        int x = bit & 3;
                        int z = (bit >> 2) & 3;
                        int y = bit >> 4;
                        if (biomes.get(x, y, z).is(ModBiomes.NUCLEAR_WASTELAND)) continue;
                        if (!sectionChanged) {
                            biomes.acquire();
                            sectionChanged = true;
                        }
                        biomes.getAndSetUnchecked(x, y, z, wasteland);
                        changedBiomeQuarts++;
                    }
                } finally {
                    if (sectionChanged) biomes.release();
                }
                if (!sectionChanged) continue;
                dirty.set(level.getSectionIndex(blockY));
                if (changedSectionIds.add(SectionPos.asLong(
                    chunk.getPos().x(), plan.sectionY(), chunk.getPos().z()))) {
                    changedSections++;
                }
            }
            return dirty;
        }

        private boolean applyFires(final ServerLevel level,
            final List<PreparedFireMutation> fires,
            final boolean immediate, final boolean radial, final ChangeBounds bounds) {
            boolean changed = false;
            for (PreparedFireMutation fire : fires) {
                if ((fire.crater() && !immediate) || (!fire.crater() && !radial)) continue;
                if (fire.crater() && craterFire >= MAX_CRATER_FIRE) continue;
                if (fire.tree() && treeFire >= MAX_TREE_FIRE) continue;
                if (!fire.crater() && !fire.tree() && groundFire >= MAX_GROUND_FIRE) continue;
                BlockPos host = new BlockPos(fire.x(), fire.y(), fire.z());
                boolean placed = fire.tree()
                    ? WarheadFirePlacement.placeBlastFacing(level, host, plan.center(),
                        fire.customFire(), fire.intensity(), fire.seed(), UPDATE_FLAGS)
                    : WarheadFirePlacement.placeAbove(level, host, fire.customFire(),
                        fire.intensity(), fire.seed(), UPDATE_FLAGS);
                if (!placed) continue;
                if (fire.crater()) craterFire++;
                else if (fire.tree()) treeFire++;
                else groundFire++;
                if (fire.customFire()) continue;
                changed = true;
                changedBlocks++;
                specialPathMutations++;
                bounds.include(fire.x() & 15, fire.y() + 1, fire.z() & 15);
            }
            return changed;
        }

        private void repairHeightmaps(final LevelChunk chunk, final ChangeBounds bounds) {
            Heightmap[] maps = new Heightmap[LIVE_HEIGHTMAPS.length];
            int[] previous = new int[maps.length];
            for (int i = 0; i < maps.length; i++) {
                maps[i] = chunk.getOrCreateHeightmapUnprimed(LIVE_HEIGHTMAPS[i]);
            }
            for (int column = bounds.columns.nextSetBit(0); column >= 0;
                column = bounds.columns.nextSetBit(column + 1)) {
                int x = column & 15;
                int z = column >> 4;
                int top = Math.min(bounds.maximumY[column], chunk.getMinY() + chunk.getHeight() - 1);
                int unresolved = 0;
                for (int i = 0; i < maps.length; i++) {
                    previous[i] = maps[i].getHighestTaken(x, z);
                    if (previous[i] <= top) unresolved |= 1 << i;
                }
                // A single descending pass finds additions for all four maps.
                // At the old top let vanilla handle removal, including cavities
                // below our changed band and columns now completely empty.
                for (int y = top; unresolved != 0 && y >= bounds.minimumY[column]; y--) {
                    BlockState state = chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x, y & 15, z);
                    for (int bits = unresolved; bits != 0; bits &= bits - 1) {
                        int i = Integer.numberOfTrailingZeros(bits);
                        if (y == previous[i] || LIVE_HEIGHTMAPS[i].isOpaque().test(state)) {
                            maps[i].update(x, y, z, state);
                            unresolved &= ~(1 << i);
                        }
                    }
                }
            }
        }

        private void sync(final ServerLevel level, final PendingSync batch) {
            var chunk = batch.chunk;
            var biomeSections = batch.biomes;
            var sectionChanges = batch.blocks;
            var directLightingChanges = batch.checks;
            boolean relight = batch.relight;
            boolean biomeChanged = !biomeSections.isEmpty();
            if (relight) chunk.getSkyLightSources().fillFrom(chunk);
            CompletableFuture<?> lightReady;
            ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
            long enqueueStarted = relight ? WarModPerformanceDiagnostics.begin() : 0;
            if (relight) {
                int directLightChecks = directLightingChanges.values().stream()
                    .mapToInt(ShortOpenHashSet::size).sum();
                if (usesExactLightChecks(directLightChecks,
                    directLightingChanges.size())) {
                    BlockPos.MutableBlockPos changed = new BlockPos.MutableBlockPos();
                    int baseX = chunk.getPos().getMinBlockX();
                    int baseZ = chunk.getPos().getMinBlockZ();
                    for (Map.Entry<Integer, ShortOpenHashSet> entry
                        : directLightingChanges.entrySet()) {
                        int baseY = SectionPos.sectionToBlockCoord(entry.getKey());
                        for (short packedPosition : entry.getValue()) {
                            int packed = Short.toUnsignedInt(packedPosition);
                            light.checkBlock(changed.set(baseX + (packed >> 8 & 15),
                                baseY + (packed & 15), baseZ + (packed >> 4 & 15)));
                        }
                    }
                } else if (directLightChecks > 0) {
                    ((WarheadLightEngineAccess)(Object)light)
                        .war_mod$resetChunkLighting(chunk.getPos());
                    for (int index = 0; index < chunk.getSectionsCount(); index++) {
                        LevelChunkSection section = chunk.getSection(index);
                        if (!section.hasOnlyAir()) {
                            light.updateSectionStatus(SectionPos.of(chunk.getPos(),
                                level.getSectionYFromSectionIndex(index)), false);
                        }
                    }
                    light.setLightEnabled(chunk.getPos(), true);
                    light.propagateLightSources(chunk.getPos());
                }
                light.tryScheduleUpdate();
                lightReady = light.waitForPendingTasks(chunk.getPos().x(), chunk.getPos().z());
            } else {
                lightReady = CompletableFuture.completedFuture(null);
            }
            long queued = System.nanoTime();
            if (relight) WarModPerformanceDiagnostics.recordNanos(
                Subsystem.WARHEAD_LIGHT_ENQUEUE, queued - enqueueStarted);
            lightReady.whenComplete((ignored, failure) -> {
                long ready = System.nanoTime();
                level.getServer().execute(() -> {
                    if (relight) {
                        WarModPerformanceDiagnostics.recordNanos(Subsystem.WARHEAD_RELIGHT, ready - queued);
                        WarModPerformanceDiagnostics.record(Subsystem.WARHEAD_LIGHT_RETURN, ready);
                    }
                    try {
                        LevelChunk current = level.getChunkSource().getChunkNow(
                            chunk.getPos().x(), chunk.getPos().z());
                        if (failure != null) {
                            WarMod.LOGGER.error("Prepared chunk relight failed for impact {} chunk {}",
                                plan.impactId(), chunk.getPos(), failure);
                        } else if (current == chunk) {
                            TerrainListener listener = terrainListener;
                            if (listener != null) {
                                long lod = WarModPerformanceDiagnostics.begin();
                                listener.relit(level, chunk, sectionChanges.keySet(), biomeChanged);
                                WarModPerformanceDiagnostics.record(Subsystem.WARHEAD_LOD_SYNC, lod);
                            }
                            long sync = WarModPerformanceDiagnostics.begin();
                            int sent = publish(level, chunk, relight, biomeSections, sectionChanges, batch.full, batch.owners);
                            WarModPerformanceDiagnostics.record(Subsystem.WARHEAD_CHUNK_SYNC, sync);
                            batch.completed(level, sent);
                            WarModPerformanceDiagnostics.add(Gauge.WARHEAD_SERVER_PACKETS_SENT, sent);
                        } else {
                            // A later incarnation has its own initial chunk and light sync.
                            batch.completed(level, 0);
                        }
                    } finally {
                        for (Commit owner : batch.owners) owner.pendingSync--;
                    }
                });
            });
        }

        private int publish(ServerLevel level, LevelChunk chunk, boolean relight, BitSet biomes,
                Map<Integer, ShortOpenHashSet> changes, boolean forced, List<Commit> owners) {
            var watchers = level.getChunkSource().chunkMap.getPlayers(chunk.getPos(), false);
            if (watchers.isEmpty()) return 0;
            var light = level.getChunkSource().getLightEngine();
            ClientboundLevelChunkWithLightPacket full = null;
            List<ClientboundSectionBlocksUpdatePacket> sections = null;
            ClientboundLightUpdatePacket lighting = null;
            ClientboundBlastBiomes biomePacket = null;
            ClientboundBlastDelta delta = null;
            ClientboundChunksBiomesPacket vanillaBiomes = null;
            int sent = 0;
            for (ServerPlayer player : watchers) {
                for (Commit owner : owners) owner.recipients.add(player.getUUID());
                // Keep network clients on compact deltas. An integrated connection
                // shares the packet and avoids encoding an entire chunk on the wire.
                boolean dense = !forced && !changes.isEmpty() && level.getServer().isSingleplayer()
                    && level.getServer().isSingleplayerOwner(player.nameAndId())
                    && BlastReplication.useFullChunk(chunk, changes);
                if (forced || dense) {
                    if (full == null) full = new ClientboundLevelChunkWithLightPacket(chunk, light, null, null);
                    player.connection.send(full);
                    if (dense) {
                        WarModPerformanceDiagnostics.add(Gauge.WARHEAD_DENSE_CHUNKS, 1);
                        WarModPerformanceDiagnostics.add(Gauge.WARHEAD_DENSE_CELLS, BlastReplication.size(changes));
                    }
                    sent++;
                    continue;
                }
                if (!changes.isEmpty()) {
                    if (sections == null) {
                        sections = new ArrayList<>(changes.size());
                        for (var entry : changes.entrySet()) {
                            int index = level.getSectionIndexFromSectionY(entry.getKey());
                            if (index < 0 || index >= chunk.getSectionsCount() || entry.getValue().isEmpty()) continue;
                            sections.add(new ClientboundSectionBlocksUpdatePacket(
                                SectionPos.of(chunk.getPos(), entry.getKey()), entry.getValue(), chunk.getSection(index)));
                        }
                    }
                    WarModPerformanceDiagnostics.add(Gauge.WARHEAD_SECTION_DELTAS, sections.size());
                }
                if (relight) {
                    if (lighting == null) lighting = new ClientboundLightUpdatePacket(chunk.getPos(), light, null, null);
                    var data = lighting.getLightData();
                    WarModPerformanceDiagnostics.add(Gauge.WARHEAD_LIGHT_LAYERS,
                        data.getSkyYMask().cardinality() + data.getBlockYMask().cardinality()
                        + data.getEmptySkyYMask().cardinality() + data.getEmptyBlockYMask().cardinality());
                }
                boolean hasBlocks = sections != null && !sections.isEmpty();
                if (hasBlocks || lighting != null) {
                    if (BlastReplication.BATCH && light.getLightSectionCount() <= ClientboundBlastDelta.MAX_SECTIONS + 2
                        && (!hasBlocks || sections.size() <= ClientboundBlastDelta.MAX_SECTIONS)
                        && ServerPlayNetworking.canSend(player, ClientboundBlastDelta.TYPE)) {
                        if (delta == null) delta = new ClientboundBlastDelta(hasBlocks ? sections : List.of(), lighting);
                        ServerPlayNetworking.send(player, delta);
                        sent++;
                    } else {
                        if (hasBlocks) {
                            for (var section : sections) player.connection.send(section);
                            sent += sections.size();
                        }
                        if (lighting != null) {
                            player.connection.send(lighting);
                            sent++;
                        }
                    }
                }
                if (!biomes.isEmpty()) {
                    if (ServerPlayNetworking.canSend(player, ClientboundBlastBiomes.TYPE)) {
                        if (biomePacket == null) biomePacket = new ClientboundBlastBiomes(
                            new ClientboundChunksBiomesPacket.ChunkBiomeData(chunk), biomes);
                        ServerPlayNetworking.send(player, biomePacket);
                    } else {
                        if (vanillaBiomes == null) vanillaBiomes = ClientboundChunksBiomesPacket.forChunks(List.of(chunk));
                        player.connection.send(vanillaBiomes);
                    }
                    sent++;
                }
            }
            return sent;
        }

        private void sendMarkers(final ServerLevel level) {
            markerSent = true;
            markerSequence = 1L;
            markerSentAt = level.getGameTime();
            pendingAcknowledgements.clear();
            ClientboundWarheadTerrainCommitPayload payload =
                new ClientboundWarheadTerrainCommitPayload(plan.impactId(), markerSequence,
                    chunkSyncs, changedChunkIds.size(), changedSections, changedBlocks,
                    changedBiomeQuarts, markerSentAt);
            for (UUID playerId : recipients) {
                ServerPlayer player = level.getServer().getPlayerList().getPlayer(playerId);
                if (player == null || player.level() != level) continue;
                ServerPlayNetworking.send(player, payload);
                pendingAcknowledgements.add(playerId);
            }
        }

        private boolean complete(final ServerLevel level) {
            if (!markerSent || pendingSync > 0 || !allPhasesApplied()) return false;
            if (pendingAcknowledgements.isEmpty()) return true;
            if (level.getGameTime() - markerSentAt < CLIENT_ACK_TIMEOUT_TICKS) return false;
            WarMod.LOGGER.warn("Prepared impact {} client acknowledgement timeout: {} clients",
                plan.impactId(), pendingAcknowledgements.size());
            return true;
        }

        private boolean allPhasesApplied() {
            return streamClosed && pending.isEmpty() && nearby.isEmpty() && flash.finished()
                && chunks.size() == plan.footprint().requiredChunkCount();
        }

        private int appliedChunkCount() {
            int count = 0;
            for (byte phases : appliedPhases.values()) {
                if ((phases & (IMMEDIATE_APPLIED | RADIAL_APPLIED))
                    == (IMMEDIATE_APPLIED | RADIAL_APPLIED)) count++;
            }
            return count;
        }

        private MutationCategoryCounts categoryDifference(final long[] before,
            final long firesApplied, final long biomeQuartsApplied) {
            return new MutationCategoryCounts(
                appliedByCategory[WarheadMutationCategory.CRATER_EXCAVATION.ordinal()]
                    - before[WarheadMutationCategory.CRATER_EXCAVATION.ordinal()],
                appliedByCategory[WarheadMutationCategory.CRATER_SHELL.ordinal()]
                    - before[WarheadMutationCategory.CRATER_SHELL.ordinal()],
                appliedByCategory[WarheadMutationCategory.CRATER_CLEANUP.ordinal()]
                    - before[WarheadMutationCategory.CRATER_CLEANUP.ordinal()],
                appliedByCategory[WarheadMutationCategory.SURFACE.ordinal()]
                    - before[WarheadMutationCategory.SURFACE.ordinal()],
                appliedByCategory[WarheadMutationCategory.VEGETATION.ordinal()]
                    - before[WarheadMutationCategory.VEGETATION.ordinal()],
                appliedByCategory[WarheadMutationCategory.STRUCTURE.ordinal()]
                    - before[WarheadMutationCategory.STRUCTURE.ordinal()],
                appliedByCategory[WarheadMutationCategory.DECORATION.ordinal()]
                    - before[WarheadMutationCategory.DECORATION.ordinal()],
                firesApplied, biomeQuartsApplied,
                appliedByCategory[WarheadMutationCategory.OTHER.ordinal()]
                    - before[WarheadMutationCategory.OTHER.ordinal()]);
        }

        private ServerPlayer sourcePlayer(final ServerLevel level) {
            if (sourcePlayerId == null) return null;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(sourcePlayerId);
            return player != null && player.level() == level ? player : null;
        }

        private CommitSnapshot snapshot(final ServerLevel level) {
            return new CommitSnapshot(true,
                (int)Math.max(0L, level.getGameTime() - startedAt),
                plan.footprint().requiredChunkCount(),
                appliedChunkCount(), pendingSync, pendingAcknowledgements.size(),
                plannedCells, changedBlocks, conflictedCells, survivalRejections,
                semanticRejections, alreadyEqualCells);
        }
    }

    private static final class ChangeBounds {
        private final BitSet columns = new BitSet(256);
        private final int[] minimumY = new int[256];
        private final int[] maximumY = new int[256];

        private ChangeBounds() {
            java.util.Arrays.fill(minimumY, Integer.MAX_VALUE);
            java.util.Arrays.fill(maximumY, Integer.MIN_VALUE);
        }

        private void include(final int localX, final int y, final int localZ) {
            int column = (localZ & 15) * 16 + (localX & 15);
            columns.set(column);
            minimumY[column] = Math.min(minimumY[column], y);
            maximumY[column] = Math.max(maximumY[column], y);
        }
    }
}
