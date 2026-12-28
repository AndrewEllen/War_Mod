package com.andye.warmod.fire.client.render;

import com.andye.warmod.fire.FirePhase;
import com.andye.warmod.fire.FireRepresentationPlan;
import com.andye.warmod.fire.FireRepresentationPlan.Card;
import com.andye.warmod.fire.FireRepresentationPlan.CellPlan;
import com.andye.warmod.fire.client.ClientFireVisualManager.VisualCell;
import com.andye.warmod.fire.network.FireVisualBand;
import com.andye.warmod.fire.network.FireVisualCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Connected surface footprints, rather than independent block-centered fires. */
final class FireSurfaceBodies {
    // Small batches keep terrain culling useful even in a forest fire. Emission
    // sites belong to the source patches, independent of these batch boundaries.
    private static final int MAX_FACES = 16, MAX_SPAN = 4;
    private record Face(long host, Direction face) {
        BlockPos position() { return BlockPos.of(host); }
    }
    private record Site(Vec3 position, long seed, long sourceId, long sourceSeed) { }
    private record Coverage(float strength, float heat, float gas) { }
    private record Root(Vec3 position, float radius, float strength, long seed, float heat) { }
    private record Particle(Vec3 position, long source, int lane, long seed) { }
    private record ParticlePool(long signature, List<Particle> particles, Map<Long, Integer> counts) { }
    private static final class ThermalSource {
        FireVisualCell cell;
        float strongest, fade, heat, intensity, area, clump, energy, desired, opacity, radius, spread;
        void add(VisualCell visual) {
            float weight = visual.transitionWeight();
            FireVisualCell next = visual.cell();
            if (cell == null || weight > strongest) { cell = next; strongest = weight; }
            fade += weight; heat += next.maximumHeat() * weight;
            intensity += next.averageIntensity() * weight; area += next.coveredArea() * weight;
            clump += next.clumpStrength() * weight; energy += next.flameEnergy() * weight;
        }
        void prepare() {
            float inverse = 1 / Math.max(0.0001F, fade);
            heat *= inverse; intensity *= inverse; area *= inverse; clump *= inverse; energy *= inverse;
            spread = Mth.clamp((area - 0.045F) / 0.54F, 0, 1);
            desired = Mth.clamp((2 + intensity * 15) * (0.18F + area * 0.82F)
                * (1 + Math.min(1.5F, clump) * 0.42F), 1, 24);
            if (cell.phase() == FirePhase.IGNITION) desired = Math.min(2, desired);
            opacity = Math.min(0.86F, 0.48F + Math.max(0.05F, energy * 0.82F) * 0.16F);
        }
        void radius(int kept) {
            double footprint = Math.max(0.05, Math.min(area, cell.hostCount() * 1.5)) * (1 + clump * 0.22);
            double flameArea = footprint * (0.30 + Math.min(1.2, intensity) * 0.70)
                * (0.32 + Math.min(1.2, heat) * 0.68) * (1 + clump * 0.42);
            double count = kept * desired / Math.ceil(desired);
            radius = (float)Mth.clamp(Math.sqrt(flameArea / (Math.PI * Math.max(0.001, count)
                * Math.max(0.025, opacity))), 0.06, 0.42);
            radius = Math.min(radius, 0.043F + 0.30F * spread);
        }
    }
    private static final class Cached {
        final long signature;
        final FireVisualCell cell;
        final Map<Face, Body> members;
        List<Root> flames, smoke;
        Cached(long signature, FireVisualCell cell, Map<Face, Body> members) {
            this.signature = signature; this.cell = cell; this.members = members;
        }
    }
    private Map<Face, Cached> previous = Map.of();
    private Map<Long, Cached> footprints = Map.of();
    private final Map<Face, List<Site>> emissionSites = new HashMap<>();
    private final Map<Face, ParticlePool> particlePools = new HashMap<>();
    private List<VisualCell> input = List.of(), output = List.of();

    void clear() {
        previous = Map.of(); footprints = Map.of(); emissionSites.clear(); particlePools.clear(); input = output = List.of();
    }

    List<VisualCell> collect(List<VisualCell> sources) {
        if (input == sources) return output;
        Map<Face, Body> faces = new LinkedHashMap<>();
        ArrayList<VisualCell> result = new ArrayList<>();
        for (VisualCell source : sources) {
            FireVisualCell cell = source.cell();
            if (!cell.band().exactPatch()) { result.add(source); continue; }
            if (source.transitionWeight() <= 0) continue;
            Face face = new Face(BlockPos.asLong(cell.cellX(), cell.cellY(), cell.cellZ()), cell.dominantFace());
            faces.computeIfAbsent(face, ignored -> new Body()).add(source);
        }
        emissionSites.keySet().retainAll(faces.keySet());
        particlePools.keySet().retainAll(faces.keySet());
        var ordered = new ArrayList<>(faces.keySet());
        ordered.sort(Comparator.comparingInt((Face face) -> face.face.ordinal())
            .thenComparingInt(face -> face.position().getY())
            .thenComparingInt(face -> face.position().getZ())
            .thenComparingInt(face -> face.position().getX()));
        Set<Face> visited = new HashSet<>();
        Map<Face, Cached> next = new HashMap<>();
        Map<Long, Cached> nextFootprints = new HashMap<>();
        for (Face start : ordered) {
            if (!visited.add(start)) continue;
            var members = new ArrayList<Face>();
            var pending = new ArrayDeque<Face>();
            pending.add(start);
            double minA = a(start.position(), start.face), maxA = minA;
            double minB = b(start.position(), start.face), maxB = minB;
            while (!pending.isEmpty()) {
                Face face = pending.removeFirst();
                members.add(face);
                for (Direction tangent : tangents(start.face)) {
                    Face neighbour = new Face(face.position().relative(tangent).asLong(), start.face);
                    if (visited.contains(neighbour) || !faces.containsKey(neighbour)
                        || members.size() + pending.size() >= MAX_FACES
                        || !faces.get(face).touches(faces.get(neighbour), start.face)) continue;
                    double nextA = a(neighbour.position(), start.face), nextB = b(neighbour.position(), start.face);
                    if (Math.max(maxA, nextA) - Math.min(minA, nextA) >= MAX_SPAN
                        || Math.max(maxB, nextB) - Math.min(minB, nextB) >= MAX_SPAN) continue;
                    minA = Math.min(minA, nextA); maxA = Math.max(maxA, nextA);
                    minB = Math.min(minB, nextB); maxB = Math.max(maxB, nextB);
                    visited.add(neighbour); pending.addLast(neighbour);
                }
            }
            Body combined = new Body();
            for (Face face : members) combined.merge(faces.get(face));
            Cached cached = previous.get(start);
            if (cached == null || cached.signature != combined.signature) {
                var sourceFaces = new LinkedHashMap<Face, Body>();
                for (Face face : members) sourceFaces.put(face, faces.get(face));
                cached = new Cached(combined.signature, combined.finish(start, members.size()),
                    sourceFaces);
            }
            next.put(start, cached); nextFootprints.put(cached.cell.id(), cached);
            result.add(new VisualCell(cached.cell, 1, combined.source.lastSeenClientTick(),
                combined.source.windHistory()));
        }
        previous = next; footprints = nextFootprints; input = sources; output = List.copyOf(result);
        return output;
    }

    CellPlan plan(FireVisualCell cell, double projectedDiameter, double quality,
        float weight, int detail, float close) {
        Cached footprint = footprints.get(cell.id());
        if (!cell.band().exactPatch() || footprint == null)
            return FireRepresentationPlan.plan(cell, projectedDiameter, quality, weight, detail, close);
        // FireWorldRenderer requests a plan only after terrain, distance and
        // frustum checks. Do not sample thousands of hidden burning footprints.
        if (footprint.flames == null) {
            var flames = new ArrayList<Root>();
            var smoke = new ArrayList<Root>();
            for (var entry : footprint.members.entrySet()) emissionSites.put(entry.getKey(),
                entry.getValue().roots(entry.getKey(), emissionSites.get(entry.getKey()), flames, smoke));
            footprint.flames = List.copyOf(flames); footprint.smoke = List.copyOf(smoke);
        }
        float represented = Mth.clamp(weight, 0, 1);
        var flames = new ArrayList<Card>(footprint.flames.size());
        for (Root root : footprint.flames) {
            // Coverage is already baked into the root strength. All roots keep
            // their position and identity as the connected body grows or splits.
            flames.add(new Card(root.position, root.radius, root.strength * represented, root.seed, root.heat));
        }
        int smokeCount = cell.smokeMass() > 0.012F ? Math.min(24, footprint.smoke.size()) : 0;
        var smoke = new ArrayList<Card>(smokeCount);
        float opticalDepth = cell.smokeMass() * 0.92F;
        float smokeAlpha = smokeCount == 0 ? 0 : (float)(1 - Math.exp(-opticalDepth / smokeCount));
        float smokeRadius = smokeCount == 0 ? 0 : (float)Mth.clamp(Math.sqrt(
            Math.min(cell.coveredArea(), cell.hostCount()) * (0.65 + Math.sqrt(cell.smokeMass()) * 0.82)
                / (Math.PI * smokeCount * Math.max(0.025, smokeAlpha))), 0.28, 0.68);
        for (int index = 0; index < smokeCount; index++) {
            Root root = footprint.smoke.get(index * footprint.smoke.size() / smokeCount);
            smoke.add(new Card(root.position.add(0, 0.30 + smokeRadius * 0.34, 0),
                smokeRadius, Math.min(0.72F, smokeAlpha) * represented, root.seed ^ 0x534D4F4B45L));
        }
        return new CellPlan(List.copyOf(flames), List.copyOf(smoke), flames.isEmpty() ? 0 : 2,
            (float)FireRepresentationPlan.equivalentArea(flames), opticalDepth, represented);
    }

    /** Pool the original source-patch particles; batching never becomes a flame sheet. */
    CellPlan particlePlan(FireVisualCell cell, double projectedDiameter, double quality,
        float weight, int detail, float close) {
        Cached footprint = footprints.get(cell.id());
        if (!cell.band().exactPatch() || footprint == null)
            return FireRepresentationPlan.plan(cell, projectedDiameter, quality, weight, detail, close);
        float represented = Mth.clamp(weight, 0, 1);
        var flames = new ArrayList<Card>(footprint.members.size() * 16);
        var smoke = new ArrayList<Card>(footprint.members.size() * 3);
        for (var entry : footprint.members.entrySet()) {
            Face face = entry.getKey();
            Body body = entry.getValue();
            particlePools.put(face, body.particles(face, particlePools.get(face), flames, represented));
            // The previous path generated a second, discarded flame plan just
            // to select smoke. Emit from the same live patches as the fire.
            body.emitSmoke(face, smoke, represented);
        }
        return new CellPlan(List.copyOf(flames), List.copyOf(smoke), flames.isEmpty() ? 0 : 2,
            (float)FireRepresentationPlan.equivalentArea(flames), cell.smokeMass() * 0.92F, represented);
    }

    private static final class Body {
        private VisualCell source;
        private final List<VisualCell> patches = new ArrayList<>();
        private long signature, occupancy, birth = Long.MAX_VALUE;
        private double x, y, z, weight, intensity, windX, windY, windZ;
        private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        private float flame, smoke, area, heat, height, clump;
        private float phaseScore = -1;
        private FirePhase phase;

        void add(VisualCell visual) {
            patches.add(visual);
            FireVisualCell cell = visual.cell();
            float fade = Mth.clamp(visual.transitionWeight(), 0, 1);
            double amount = Math.max(0.0001, cell.coveredArea()) * fade;
            x += cell.centroid().x * amount; y += cell.centroid().y * amount;
            z += cell.centroid().z * amount; weight += amount;
            intensity += cell.averageIntensity() * amount;
            windX += cell.wind().x * amount; windY += cell.wind().y * amount; windZ += cell.wind().z * amount;
            flame += cell.flameEnergy() * fade; smoke += cell.smokeMass() * fade;
            area += cell.coveredArea() * fade;
            heat = Math.max(heat, cell.maximumHeat() * fade);
            height = Math.max(height, cell.flameEnvelopeHeight()); clump = Math.max(clump, cell.clumpStrength());
            float score = cell.phase() == FirePhase.SMOLDERING ? 0 : cell.flameEnergy() * fade + 0.001F;
            if (score > phaseScore) { phase = cell.phase(); phaseScore = score; }
            occupancy |= cell.occupancyMask(); birth = Math.min(birth, cell.ignitionGameTime());
            signature += mix(cell.id() ^ ((long)System.identityHashCode(cell) << 32) ^ Float.floatToIntBits(fade));
            if (source == null || cell.id() < source.cell().id()) source = visual;
            // Clip the tangential footprint to its fuel face, rather than
            // filling the bounding box of the whole connected component.
            Direction.Axis normal = cell.dominantFace().getAxis();
            minX = Math.min(minX, normal == Direction.Axis.X ? cell.centroid().x
                : Math.max(cell.cellX(), cell.centroid().x - cell.extents().x));
            maxX = Math.max(maxX, normal == Direction.Axis.X ? cell.centroid().x
                : Math.min(cell.cellX() + 1, cell.centroid().x + cell.extents().x));
            minY = Math.min(minY, normal == Direction.Axis.Y ? cell.centroid().y
                : Math.max(cell.cellY(), cell.centroid().y - cell.extents().y));
            maxY = Math.max(maxY, normal == Direction.Axis.Y ? cell.centroid().y
                : Math.min(cell.cellY() + 1, cell.centroid().y + cell.extents().y));
            minZ = Math.min(minZ, normal == Direction.Axis.Z ? cell.centroid().z
                : Math.max(cell.cellZ(), cell.centroid().z - cell.extents().z));
            maxZ = Math.max(maxZ, normal == Direction.Axis.Z ? cell.centroid().z
                : Math.min(cell.cellZ() + 1, cell.centroid().z + cell.extents().z));
        }

        void merge(Body other) {
            if (source == null || other.source.cell().id() < source.cell().id()) source = other.source;
            x += other.x; y += other.y; z += other.z; weight += other.weight; intensity += other.intensity;
            windX += other.windX; windY += other.windY; windZ += other.windZ;
            flame += other.flame; smoke += other.smoke; area += other.area;
            heat = Math.max(heat, other.heat); height = Math.max(height, other.height); clump = Math.max(clump, other.clump);
            if (other.phaseScore > phaseScore) { phase = other.phase; phaseScore = other.phaseScore; }
            occupancy |= other.occupancy; birth = Math.min(birth, other.birth); signature += other.signature;
            minX = Math.min(minX, other.minX); minY = Math.min(minY, other.minY); minZ = Math.min(minZ, other.minZ);
            maxX = Math.max(maxX, other.maxX); maxY = Math.max(maxY, other.maxY); maxZ = Math.max(maxZ, other.maxZ);
        }

        boolean touches(Body other, Direction face) {
            // The hosts are neighbours, but small fires on their far edges may
            // still be physically separate. Do not bridge those cold surfaces.
            return switch (face.getAxis()) {
                case Y -> overlap(minX, maxX, other.minX, other.maxX) && overlap(minZ, maxZ, other.minZ, other.maxZ);
                case Z -> overlap(minX, maxX, other.minX, other.maxX) && overlap(minY, maxY, other.minY, other.maxY);
                case X -> overlap(minZ, maxZ, other.minZ, other.maxZ) && overlap(minY, maxY, other.minY, other.maxY);
            };
        }

        void emitSmoke(Face face, List<Card> output, float represented) {
            if (smoke <= 0.012F || weight <= 0) return;
            int count = Math.min(6, 2 + (int)(Math.sqrt(smoke) * 2.5));
            float alpha = (float)-Math.expm1(-smoke * 0.92 / count);
            float radius = (float)Mth.clamp(Math.sqrt(Math.min(1, area)
                * (0.85 + Math.sqrt(smoke)) / (Math.PI * count * Math.max(0.025, alpha))), 0.32, 0.89);
            Vec3 root = new Vec3(x / weight, y / weight, z / weight);
            for (int i = 0; i < count; i++) {
                long seed = mix(face.host ^ ((long)face.face.ordinal() << 42) ^ i * 0x9E3779B97F4A7C15L);
                Vec3 patch = patches.get(i * patches.size() / count).cell().centroid();
                output.add(new Card(root.lerp(patch, 0.66).add(
                    Vec3.atLowerCornerOf(face.face.getUnitVec3i()).scale(0.065)), radius,
                    Math.min(0.74F, alpha) * represented, seed, -1, birth, -1));
            }
        }

        ParticlePool particles(Face face, ParticlePool previousPool, List<Card> output, float represented) {
            var sources = new LinkedHashMap<Long, ThermalSource>();
            for (VisualCell visual : patches) {
                FireVisualCell cell = visual.cell();
                if (!burning(cell)) continue;
                sources.computeIfAbsent(cell.id(), ignored -> new ThermalSource()).add(visual);
            }
            long geometry = 0;
            for (ThermalSource source : sources.values()) {
                source.prepare();
                FireVisualCell cell = source.cell;
                // Temperature and crossfade weights change every tick. They
                // update attributes, not positions or a sorted candidate pool.
                // Only physical growth at half a Minecraft texture pixel, a
                // new source, or a particle-count change rebuilds geometry.
                long shape = Math.round(cell.centroid().x * 32) * 31L
                    + Math.round(cell.centroid().y * 32) * 131L + Math.round(cell.centroid().z * 32) * 521L
                    + Math.round(cell.extents().x * 32) * 2053L + Math.round(cell.extents().y * 32) * 8209L
                    + Math.round(cell.extents().z * 32) * 32771L + (long)Math.ceil(source.desired) * 131101L;
                geometry += mix(cell.id() ^ cell.seed() ^ mix(shape));
            }
            ParticlePool pool = previousPool;
            if (pool == null || pool.signature != geometry) {
                var candidates = new ArrayList<Particle>();
                BlockPos host = face.position();
                double startA = a(host, face.face), startB = b(host, face.face);
                Vec3 lift = Vec3.atLowerCornerOf(face.face.getUnitVec3i()).scale(0.045).add(0, 0.02, 0);
                for (ThermalSource source : sources.values()) for (int lane = 0; lane < source.desired; lane++) {
                    FireVisualCell cell = source.cell;
                    long seed = mix(cell.seed() ^ 0x464C414D455F4344L ^ lane * 0x9E3779B97F4A7C15L);
                    Vec3 p = FireRepresentationPlan.occupiedPosition(cell, lane, seed);
                    // The first parcel clings to the actual hot spot. Later
                    // parcels spread away from it as that patch consumes fuel.
                    if (lane == 0) p = cell.centroid();
                    else if (source.spread < 1) p = cell.centroid().lerp(p, 0.24 + source.spread * 0.76);
                    p = point(Mth.clamp(a(p, face.face), startA + 0.005, startA + 0.995),
                        Mth.clamp(b(p, face.face), startB + 0.005, startB + 0.995), normal(p, face.face), face.face).add(lift);
                    candidates.add(new Particle(p, cell.id(), lane, seed));
                }
                candidates.sort((left, right) -> Long.compareUnsigned(left.seed, right.seed));
                var selected = List.copyOf(candidates.subList(0, Math.min(96, candidates.size())));
                var counts = new HashMap<Long, Integer>();
                for (Particle particle : selected) counts.merge(particle.source, 1, Integer::sum);
                pool = new ParticlePool(geometry, selected, Map.copyOf(counts));
            }
            for (var entry : pool.counts.entrySet()) sources.get(entry.getKey()).radius(entry.getValue());
            for (Particle particle : pool.particles) {
                ThermalSource source = sources.get(particle.source);
                float fraction = Math.min(1, source.desired - particle.lane);
                output.add(new Card(particle.position, source.radius,
                    source.opacity * Math.min(1, source.fade) * fraction * represented, particle.seed, source.heat,
                    source.cell.ignitionGameTime(), source.cell.flameEnvelopeHeight()));
            }
            return pool;
        }

        List<Site> roots(Face face, List<Site> previousSites, List<Root> flames, List<Root> smokeRoots) {
            BlockPos host = face.position();
            double startA = a(host, face.face), startB = b(host, face.face);
            boolean hasFlame = patches.stream().anyMatch(patch -> burning(patch.cell()));
            var selected = new ArrayList<Site>(4);
            if (previousSites != null) for (Site old : previousSites) {
                boolean alive = false;
                for (VisualCell visual : patches) {
                    FireVisualCell cell = visual.cell();
                    if (cell.id() == old.sourceId && cell.seed() == old.sourceSeed
                        && (!hasFlame || burning(cell))) { alive = true; break; }
                }
                if (alive && gasCoverage(a(old.position, face.face), b(old.position, face.face), face.face) > 0.015F)
                    selected.add(old);
            }
            // Most mature faces already have four surviving sites. Reusing them
            // avoids allocating and sorting every possible source sample when
            // a snapshot changes only fuel temperature or intensity.
            var candidates = new ArrayList<Site>();
            if (selected.size() < 4) for (VisualCell patch : patches) {
                FireVisualCell cell = patch.cell();
                if (hasFlame && !burning(cell)) continue;
                double ea = extentA(cell.extents(), face.face), eb = extentB(cell.extents(), face.face);
                // A small ignition stays at its exact hit position. Wider burning
                // patches shed irregular sites around that position, not around
                // a host center or a common set of quarter-block coordinates.
                int count = Math.min(ea, eb) < 0.28 ? 1 : 4;
                double rotation = unit(mix(cell.seed())) * Math.PI * 2;
                for (int lane = 0; lane < count; lane++) {
                    long seed = mix(cell.seed() ^ cell.id() ^ (lane + 1L) * 0x9E3779B97F4A7C15L);
                    double angle = rotation + lane * Math.PI * 0.5 + (unit(seed) - 0.5) * 0.24;
                    double spread = count == 1 ? 0 : 0.50 + unit(mix(seed)) * 0.12;
                    double localA = a(cell.centroid(), face.face) + Math.cos(angle) * ea * spread;
                    double localB = b(cell.centroid(), face.face) + Math.sin(angle) * eb * spread;
                    if (count > 1) {
                        localA = Mth.clamp(localA, startA + 0.08, startA + 0.92);
                        localB = Mth.clamp(localB, startB + 0.08, startB + 0.92);
                    }
                    candidates.add(new Site(point(localA, localB, normal(cell.centroid(), face.face), face.face),
                        seed, cell.id(), cell.seed()));
                }
            }
            candidates.sort((left, right) -> Long.compareUnsigned(left.seed, right.seed));
            while (selected.size() < 4) {
                Site best = null;
                double distance = selected.isEmpty() ? -1 : 0.27 * 0.27;
                for (Site candidate : candidates) {
                    double nearest = selected.isEmpty() ? 1 : nearestSquared(candidate, selected);
                    if (nearest > distance) { best = candidate; distance = nearest; }
                }
                if (best == null) break;
                selected.add(best);
            }
            float[] radii = new float[selected.size()];
            for (int index = 0; index < radii.length; index++) radii[index] = (float)Mth.clamp(
                Math.sqrt(Math.min(1, area) / (Math.PI * radii.length))
                    * (1.40 + unit(mix(selected.get(index).seed)) * 0.20), 0.12, 0.56);
            // Coverage probes only solve widths. They never become emission
            // positions. This joins burning seams without painting cold holes.
            for (int row = 0; row < 4; row++) for (int column = 0; column < 4; column++) {
                double pa = startA + (column + 0.5) / 4, pb = startB + (row + 0.5) / 4;
                if (selected.isEmpty() || gasCoverage(pa, pb, face.face) < 0.10F) continue;
                int nearest = 0;
                double distance = Double.POSITIVE_INFINITY;
                for (int index = 0; index < selected.size(); index++) {
                    Vec3 p = selected.get(index).position;
                    double da = pa - a(p, face.face), db = pb - b(p, face.face);
                    double squared = da * da + db * db;
                    if (squared < distance) { distance = squared; nearest = index; }
                }
                radii[nearest] = Math.max(radii[nearest], (float)Math.min(0.56, Math.sqrt(distance) + 0.16));
            }
            for (int index = 0; index < selected.size(); index++) {
                Site site = selected.get(index);
                double sa = a(site.position, face.face), sb = b(site.position, face.face);
                Coverage cover = coverage(sa, sb, face.face);
                double edge = Math.max(0, Math.min(Math.min(sa - startA, startA + 1 - sa),
                    Math.min(sb - startB, startB + 1 - sb)));
                float radius = Math.min(radii[index], (float)(0.48 + edge * 0.30));
                Vec3 position = site.position.add(Vec3.atLowerCornerOf(face.face.getUnitVec3i()).scale(0.025))
                    .add(0, 0.012, 0);
                Root root = new Root(position, radius, cover.strength, site.seed, cover.heat);
                if (cover.strength > 0.015F) flames.add(root);
                if (cover.gas > 0.015F) smokeRoots.add(root);
            }
            return List.copyOf(selected);
        }

        private float gasCoverage(double pa, double pb, Direction face) {
            float gas = 0;
            for (VisualCell visual : patches) {
                FireVisualCell cell = visual.cell();
                float covered = (float)Mth.clamp(Math.min(
                    (extentA(cell.extents(), face) - Math.abs(pa - a(cell.centroid(), face))) / 0.10 + 0.5,
                    (extentB(cell.extents(), face) - Math.abs(pb - b(cell.centroid(), face))) / 0.10 + 0.5), 0, 1)
                    * visual.transitionWeight();
                gas = Math.max(gas, covered);
                if (gas >= 1) return 1;
            }
            return gas;
        }

        private Coverage coverage(double pa, double pb, Direction face) {
            float gas = 0, strength = 0;
            double heatSum = 0, heatWeight = 0;
            for (VisualCell visual : patches) {
                FireVisualCell cell = visual.cell();
                double da = pa - a(cell.centroid(), face), db = pb - b(cell.centroid(), face);
                float covered = (float)Mth.clamp(Math.min((extentA(cell.extents(), face) - Math.abs(da)) / 0.10 + 0.5,
                    (extentB(cell.extents(), face) - Math.abs(db)) / 0.10 + 0.5), 0, 1) * visual.transitionWeight();
                gas = Math.max(gas, covered);
                if (!burning(cell)) continue;
                strength = Math.max(strength, covered * (0.50F + 0.36F * Math.min(1, cell.maximumHeat())));
                double influence = covered / (0.025 + da * da + db * db);
                heatSum += cell.maximumHeat() * influence; heatWeight += influence;
            }
            return new Coverage(strength, heatWeight == 0 ? 0 : (float)(heatSum / heatWeight), gas);
        }

        FireVisualCell finish(Face face, int count) {
            FireVisualCell first = source.cell();
            long id = mix(face.host ^ ((long)face.face.ordinal() << 58) ^ 0x464C414D45424F44L) & Long.MAX_VALUE;
            if (id == 0 || id == first.parentId()) id++;
            double safeWeight = Math.max(0.0001, weight);
            Vec3 center = new Vec3(x / safeWeight, y / safeWeight, z / safeWeight);
            Vec3 extents = new Vec3(Math.max(0.10, Math.max(center.x - minX, maxX - center.x)),
                Math.max(0.10, Math.max(center.y - minY, maxY - center.y)),
                Math.max(0.10, Math.max(center.z - minZ, maxZ - center.z)));
            return new FireVisualCell(id, first.parentId(), FireVisualBand.PATCH, 1,
                face.position().getX(), face.position().getY(), face.position().getZ(), center, extents,
                occupancy, flame, height, smoke, heat, (float)(intensity / safeWeight), area, clump,
                new Vec3(windX / safeWeight, windY / safeWeight, windZ / safeWeight), count, id, face.face, phase, birth);
        }
    }

    private static boolean overlap(double min, double max, double otherMin, double otherMax) {
        return max + 0.035 >= otherMin && otherMax + 0.035 >= min;
    }
    private static Direction[] tangents(Direction face) {
        return switch (face.getAxis()) {
            case Y -> HORIZONTAL; case Z -> XY; case X -> ZY;
        };
    }
    private static final Direction[] HORIZONTAL = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
    private static final Direction[] XY = {Direction.WEST, Direction.EAST, Direction.DOWN, Direction.UP};
    private static final Direction[] ZY = {Direction.NORTH, Direction.SOUTH, Direction.DOWN, Direction.UP};
    private static double a(BlockPos p, Direction f) { return f.getAxis() == Direction.Axis.X ? p.getZ() : p.getX(); }
    private static double b(BlockPos p, Direction f) { return f.getAxis() == Direction.Axis.Y ? p.getZ() : p.getY(); }
    private static double a(Vec3 p, Direction f) { return f.getAxis() == Direction.Axis.X ? p.z : p.x; }
    private static double b(Vec3 p, Direction f) { return f.getAxis() == Direction.Axis.Y ? p.z : p.y; }
    private static double extentA(Vec3 p, Direction f) { return a(p, f); }
    private static double extentB(Vec3 p, Direction f) { return b(p, f); }
    private static double normal(Vec3 p, Direction f) {
        return switch (f.getAxis()) { case X -> p.x; case Y -> p.y; case Z -> p.z; };
    }
    private static Vec3 point(double a, double b, double n, Direction f) {
        return switch (f.getAxis()) { case X -> new Vec3(n, b, a); case Y -> new Vec3(a, n, b); case Z -> new Vec3(a, b, n); };
    }
    private static boolean burning(FireVisualCell cell) {
        return cell.phase() != FirePhase.SMOLDERING && cell.flameEnergy() > 0.012F && cell.maximumHeat() > 0.04F;
    }
    private static double nearestSquared(Site candidate, List<Site> sites) {
        double distance = Double.POSITIVE_INFINITY;
        for (Site site : sites) {
            if (candidate.seed == site.seed) return 0;
            distance = Math.min(distance, candidate.position.distanceToSqr(site.position));
        }
        return distance;
    }
    private static double unit(long value) { return (value >>> 11) * 0x1.0p-53; }
    private static long mix(long value) {
        value ^= value >>> 30; value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27; value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }
}
