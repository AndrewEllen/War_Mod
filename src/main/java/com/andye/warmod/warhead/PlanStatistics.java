package com.andye.warmod.warhead;

import java.util.HashMap;
import java.util.Map;

public record PlanStatistics(long changedChunks, long changedSections,
    long changedBlocks, long changedBiomeQuarts, long semanticMutations,
    long estimatedBytes, MutationCategoryCounts categories,
    Map<Integer, Long> replacementHistogram) {

    public PlanStatistics {
        if (categories == null || replacementHistogram == null) {
            throw new IllegalArgumentException("Missing plan diagnostics");
        }
        replacementHistogram = Map.copyOf(replacementHistogram);
    }

    public PlanStatistics add(final PlanStatistics other) {
        HashMap<Integer, Long> histogram = new HashMap<>(replacementHistogram);
        other.replacementHistogram.forEach((state, count) -> histogram.merge(state,
            count, Long::sum));
        return new PlanStatistics(changedChunks + other.changedChunks,
            changedSections + other.changedSections,
            changedBlocks + other.changedBlocks,
            changedBiomeQuarts + other.changedBiomeQuarts,
            semanticMutations + other.semanticMutations,
            estimatedBytes + other.estimatedBytes,
            categories.add(other.categories), histogram);
    }

    /** Server-thread aggregation. Freeze diagnostics only when publishing or draining a batch. */
    static final class Accumulator {
        private long chunks, sections, blocks, quarts, semantic, bytes;
        private MutationCategoryCounts counts = MutationCategoryCounts.empty();
        private final HashMap<Integer, Long> histogram = new HashMap<>();

        void add(PlanStatistics part) {
            chunks += part.changedChunks;
            sections += part.changedSections;
            blocks += part.changedBlocks;
            quarts += part.changedBiomeQuarts;
            semantic += part.semanticMutations;
            bytes += part.estimatedBytes;
            counts = counts.add(part.categories);
            part.replacementHistogram.forEach((state, count) -> histogram.merge(state, count, Long::sum));
        }

        PlanStatistics snapshot() {
            return new PlanStatistics(chunks, sections, blocks, quarts, semantic, bytes, counts, histogram);
        }
    }

    public static PlanStatistics empty() {
        return new PlanStatistics(0L, 0L, 0L, 0L, 0L, 0L,
            MutationCategoryCounts.empty(), Map.of());
    }
}
