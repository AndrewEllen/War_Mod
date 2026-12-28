package com.andye.warmod.fire.client.render;

import com.andye.warmod.fire.FirePhase;
import com.andye.warmod.diagnostics.client.ClientPerformanceTelemetry;
import com.andye.warmod.fire.FireRepresentationPlan.Card;
import com.andye.warmod.fire.client.ClientSmokeFlowField.SmokeFlow;
import com.andye.warmod.fire.client.render.FireWorldRenderer.FireRenderCell;
import com.andye.warmod.fire.client.render.FireWorldRenderer.FireRenderEmber;
import com.andye.warmod.fire.client.render.FireWorldRenderer.FireRenderEmberTrail;
import com.andye.warmod.warhead.client.render.IrisShaderState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Packed analytical rendering of the shared coverage-preserving cell plan. */
public final class FireParticleRenderer {
    private static final long FLAME_SEED = 0x464952455F464C4DL;
    private static final long SMOKE_SEED = 0x534D4F4B455F4649L;
    private static final long EMBER_SEED = 0x454D4245525F4649L;

    private FireParticleRenderer() { }

    public static void renderFlames(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double gameTime, final List<FireRenderCell> cells,
        final Quaternionf camera, final FireFrameBudget budget) {
        long started = System.nanoTime();
        Basis basis = Basis.from(camera, pose, budget, FireFrameBudget.Material.FLAME);
        boolean shaderPack = IrisShaderState.active();
        double[] advection = new double[2];
        // Share the budget across all visible fuel. Walking nearest-first to
        // exhaustion made entire neighbouring roofs wink out as a fire grew.
        int demand = 0;
        for (FireRenderCell render : cells) {
            if (burning(render)) demand += render.plan().flames().size();
        }
        for (int pass = 0; demand > 0 && pass < 2; pass++) {
            basis.surface = pass == 0;
            // About 62% of the rising lobes also spawn a wisp.
            float fraction = Math.min(1, budget.remaining(FireFrameBudget.Material.FLAME)
                * (basis.surface ? 0.40F : 0.60F) / demand);
            float coverage = Math.min(1.48F, 1 / Mth.sqrt(Math.max(0.01F, fraction)));
            flames: for (FireRenderCell render : cells) {
                if (budget.remaining(FireFrameBudget.Material.FLAME) == 0) break;
                if (!burning(render)) continue;
                double batchAge = Math.max(0.0, gameTime - render.cell().ignitionGameTime());
                float stage = stageScale(render.cell().phase(), render.cell().coveredArea()
                    / Math.max(1, render.cell().hostCount()));
                int count = render.plan().flames().size();
                // A fixed ranking per card keeps existing flames in place as the
                // allowance changes. The stride bounds CPU work in pooled cells.
                int stride = Math.max(1, (int)(0.5F / Math.max(fraction, 0.001F)));
                int first = (int)(unit(render.cell().seed(), 21) * stride);
                for (int index = first; index < count; index += stride) {
                    Card card = render.plan().flames().get(index);
                    SmokeFlow space = render.flameFlow(index);
                    if (space == SmokeFlow.BLOCKED) continue;
                    basis.confine(space, render.cameraPosition());
                    if (fraction < 1 && unit(card.seed(), 22) >= fraction * stride) continue;
                    if (!budget.prepare(FireFrameBudget.Material.FLAME)) break flames;
                    double age = card.ignitionTick() == Long.MIN_VALUE ? batchAge : gameTime - card.ignitionTick();
                    boolean hotStart = card.heat() >= 0.66F || (card.heat() < 0 && render.cell().maximumHeat() >= 0.66F);
                    float growth = (float)smoothStep(Mth.clamp(age / 28.0, 0, 1));
                    if (hotStart) growth = Math.max(growth, 0.59F);
                    float flameHeight = card.envelopeHeight() < 0 ? render.cell().flameEnvelopeHeight()
                        : card.envelopeHeight() * (0.12F + 0.88F * growth);
                    if (space.covered()) flameHeight = Math.min(flameHeight,
                        (float)Math.max(0, (space.ceiling() - card.position().y) * 0.84));
                    long value = mix(card.seed() ^ FLAME_SEED);
                    double delay = hotStart ? 0 : unit(value, 0) * 5.0;
                    if (age < delay) continue;
                    double period = 13.0 + unit(value, 1) * 17.0;
                    float temperature = Mth.clamp((card.heat() >= 0 ? card.heat() : render.cell().maximumHeat())
                        + (float)(unit(value, 12) - 0.5) * 0.12F, 0.0F, 1.0F);
                    double phase = unit(value, 5);
                    float alpha = Mth.clamp((float) (card.opacity() * 1.85 * stage * render.flameWeight()
                        * (hotStart ? 1 : smoothStep(Math.min(1.0, (age - delay) / 8.0)))), 0.0F, 0.98F);
                    int surfaceFlow = (int)(positiveModulo(gameTime * (0.011 + unit(value, 11) * 0.007)
                        + unit(value, 13), 1) * 255);
                    int variant = (int)(unit(value, 14) * 32);
                    if (pass == 0) {
                        var surface = FlameMotion.surface(gameTime, card.radius(), temperature,
                            unit(value, 7), phase, space.covered() ? 0 : render.wind().x * 0.035,
                            space.covered() ? 0 : render.wind().z * 0.035,
                            render.cell().band().exactPatch() ? 0.28F : Math.max(0.28F, card.radius()));
                        Vec3 surfaceCenter = card.position().add(surface.x(), surface.y(), surface.z())
                            .subtract(render.cameraPosition());
                        Colour surfaceColour = shaderPack ? fireColour(surface.heat()) : null;
                        basis.variant = variant * 4;
                        billboard(pose, buffer, surfaceCenter, surface.radius() * coverage,
                            (float)((unit(value, 8) - 0.5) * 0.48),
                            shaderPack ? surfaceColour.red : (int)(surface.heat() * 255),
                            shaderPack ? surfaceColour.green : (int)(surface.progress() * 255),
                            shaderPack ? surfaceColour.blue : surfaceFlow, alpha * surface.alpha(),
                            0xF000F0, basis, surface.aspect(), 0.47F);
                        continue;
                    }
                    double progress = positiveModulo(gameTime / period + phase, 1);
                    double windRate = space.covered() ? 0 : 0.075 + render.cell().averageIntensity() * 0.045;
                    if (space.covered()) advection[0] = advection[1] = 0;
                    else render.windDisplacementXZ(gameTime - progress * period, gameTime, advection);
                    var gas = FlameMotion.puff(gameTime, period, card.radius(), flameHeight, temperature,
                        unit(value, 7), phase, advection[0] * windRate, advection[1] * windRate);
                    // Pooled cards retain their own fuel positions. Pulling them
                    // towards a batch centroid would erase the original footprint.
                    Vec3 center = card.position().add(gas.x(), gas.y(), gas.z()).subtract(render.cameraPosition());
                    Colour colour = shaderPack ? fireColour(gas.heat()) : null;
                    int flow = (int)(positiveModulo(gameTime * (0.021 + unit(value, 11) * 0.015)
                        + unit(value, 13), 1) * 255);
                    basis.variant = variant * 4 + 1;
                    billboard(pose, buffer, center, gas.radius() * coverage,
                        (float)((unit(value, 8) - 0.5) * 0.58
                            + Math.sin(gameTime * 0.06 + phase * Mth.TWO_PI) * 0.12 + gas.x() * 0.40),
                        shaderPack ? colour.red : (int)(gas.heat() * 255),
                        shaderPack ? colour.green : (int)(progress * 255),
                        shaderPack ? colour.blue : flow, alpha * gas.alpha(),
                        0xF000F0, basis, gas.aspect(), 0.44F);
                    if (unit(value, 18) > 0.62) continue;
                    if (!budget.prepare(FireFrameBudget.Material.FLAME)) break flames;
                    double wispPeriod = 12 + unit(value, 19) * 12;
                    double wispPhase = positiveModulo(phase + 0.37, 1);
                    double wispAge = positiveModulo(gameTime / wispPeriod + wispPhase, 1) * wispPeriod;
                    if (!space.covered()) render.windDisplacementXZ(gameTime - wispAge, gameTime, advection);
                    var wisp = FlameMotion.wisp(gameTime, wispPeriod,
                        card.radius(), flameHeight, temperature, unit(value, 20),
                        wispPhase, advection[0] * windRate * 0.6,
                        advection[1] * windRate * 0.6);
                    Colour wispColour = shaderPack ? fireColour(wisp.heat()) : null;
                    basis.variant = variant * 4 + 2;
                    billboard(pose, buffer, card.position().add(wisp.x(), wisp.y(), wisp.z())
                            .subtract(render.cameraPosition()), wisp.radius() * coverage,
                        (float)(wisp.x() * 0.85 + Math.sin(gameTime * 0.06 + phase * Mth.TWO_PI) * 0.35),
                        shaderPack ? wispColour.red : (int)(wisp.heat() * 255),
                        shaderPack ? wispColour.green : (int)(wisp.progress() * 255),
                        shaderPack ? wispColour.blue : surfaceFlow, alpha * wisp.alpha(),
                        0xF000F0, basis, wisp.aspect(), 0.25F);
                }
            }
        }
        ClientPerformanceTelemetry.recordFireFlameGeometryNanos(System.nanoTime() - started, false);
    }

    private static boolean burning(FireRenderCell render) {
        return render.flameWeight() > 0.001F && render.cell().phase() != FirePhase.SMOLDERING
            && render.cell().maximumHeat() > 0.04F;
    }

    public static void renderSmoke(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double gameTime, final List<FireRenderCell> cells,
        final Quaternionf camera, final FireFrameBudget budget) {
        long started = System.nanoTime();
        Basis basis = Basis.from(camera, pose, budget, FireFrameBudget.Material.SMOKE);
        double[] advection = new double[2];
        smoke: for (FireRenderCell render : cells) {
            if (budget.remaining(FireFrameBudget.Material.SMOKE) == 0) break;
            if (render.smokeWeight() <= 0.001F) continue;
            double batchAge = Math.max(0.0, gameTime - render.cell().ignitionGameTime());
            double plumeHeight = smokePlumeHeight(render.cell());
            // Fewer, larger parcels at distance. Preserve integrated opacity
            // and stable source positions, without walking every plume's wind history.
            int stride = render.distance() > 160 ? 4 : render.distance() > 74 ? 2 : 1;
            double plumePhase = unit(mix(render.cell().seed()), 17) * Mth.TWO_PI;
            for (int index = 0; index < render.plan().smoke().size(); index += stride) {
                if (!budget.prepare(FireFrameBudget.Material.SMOKE)) break smoke;
                Card card = render.plan().smoke().get(index);
                SmokeFlow flow = render.smokeFlow(index);
                if (flow == SmokeFlow.BLOCKED) continue;
                double age = card.ignitionTick() == Long.MIN_VALUE ? batchAge : gameTime - card.ignitionTick();
                long value = mix(card.seed() ^ SMOKE_SEED);
                double delay = render.cell().maximumHeat() >= 0.66F ? 0 : 4.0 + unit(value, 0) * 6.0;
                if (age < delay) continue;
                double life = 78.0 + unit(value, 1) * 92.0;
                double particleAge = positiveModulo(gameTime + unit(value, 16) * life, life);
                // Newly ignited fuel emits at its surface. Never populate an
                // entire mature chimney in the first frame.
                double riseAge = Math.max(0, age - delay);
                float ignition = (float)(1 - smoothStep(Math.min(1, riseAge / 54)))
                    * render.cell().maximumHeat();
                if (particleAge > riseAge) {
                    if (ignition < 0.5F || unit(value, 15) > 0.24) continue;
                    particleAge = riseAge * (0.25 + 0.7 * unit(value, 14));
                }
                double progress = particleAge / life;
                double turbulence = Math.sin(gameTime * 0.037
                    + unit(value, 2) * Mth.TWO_PI) * (0.08 + progress * 0.32);
                double windRate = 0.34 + render.cell().averageIntensity() * 0.24;
                double sourceHeight = Math.min(1.2, Math.max(0.35,
                    render.cell().flameEnvelopeHeight() * 0.42));
                double unconstrainedRise = sourceHeight + Math.pow(progress, 1.18) * plumeHeight
                    * (0.72 + render.cell().maximumHeat() * 0.28);
                float radius = card.radius() * (stride == 1 ? 1.0F : stride == 2 ? 1.23F : 1.42F)
                    * (1.18F + (float) progress * 1.90F + ignition * 0.54F)
                    * (0.83F + (float) unit(value, 4) * 0.51F);
                Vec3 root = card.position();
                double rise = unconstrainedRise;
                double x = root.x, z = root.z;
                double exposure = FlameMotion.smokeWindExposure(progress);
                double windAge = particleAge;
                double pool = 0;
                boolean venting = false;
                if (flow.covered()) {
                    double clearance = Math.max(0.04, flow.ceiling() - root.y);
                    double excess = unconstrainedRise - clearance;
                    pool = smoothStep(Mth.clamp((excess + 0.8) / 2.6, 0, 1));
                    // The stratified layer deepens with sustained combustion.
                    // Seeds choose persistent positions across the free volume.
                    double fill = smoothStep(Mth.clamp(age / 172, 0, 1));
                    double depth = Math.max(0, clearance - 0.55) * fill
                        * (0.12 + 0.52 * unit(value, 3)) * pool;
                    rise = Math.min(unconstrainedRise, Math.max(0, clearance - 0.24 - depth));
                    double spread = smoothStep(Mth.clamp((excess + 0.65) / 5.2, 0, 1));
                    double tx = Mth.lerp(unit(value, 9), flow.minX(), flow.maxX());
                    double tz = Mth.lerp(unit(value, 10), flow.minZ(), flow.maxZ());
                    exposure = 0;
                    if (flow.vented() && unit(value, 11) < 0.74) {
                        venting = excess > 0;
                        tx = Math.floor(x) + 0.5 + flow.exitX();
                        tz = Math.floor(z) + 0.5 + flow.exitZ();
                        double travel = Math.abs(flow.exitX()) + Math.abs(flow.exitZ());
                        double out = Math.max(0, excess * 1.65);
                        spread = smoothStep(Mth.clamp(out / travel, 0, 1));
                        rise = Math.min(unconstrainedRise, Math.max(0, clearance - 0.38));
                        double released = Math.max(0, out - travel) / 1.65;
                        if (released > 0) {
                            // Count only wind accumulated after clearing the eave.
                            exposure = smoothStep(Math.min(1, released / 2));
                            windAge *= released / unconstrainedRise;
                            rise += released;
                        }
                    }
                    x = Mth.lerp(spread, x, tx);
                    z = Mth.lerp(spread, z, tz);
                    if (venting) {
                        radius = (float)Mth.lerp(exposure, Math.min(0.64, radius), radius);
                        turbulence *= exposure;
                    }
                    radius = (float)Mth.lerp(exposure, Math.min(radius,
                        Math.min(1.9, 0.54 * (flow.ceiling() - flow.base()))), radius);
                }
                double roll = progress * progress * (0.8 + plumeHeight * 0.075)
                    * (flow.covered() ? 0.08 + exposure * 0.92 : 1);
                x += turbulence + Math.sin(progress * 9.0 - gameTime * 0.013 + plumePhase) * roll;
                z += -turbulence * 0.46 + Math.cos(progress * 7.0 - gameTime * 0.011 + plumePhase) * roll;
                if (exposure > 0) {
                    render.windDisplacementXZ(gameTime - windAge, gameTime, advection);
                    x += advection[0] * windRate * exposure;
                    z += advection[1] * windRate * exposure;
                }
                boolean released = flow.covered() && exposure > 0;
                if (venting && !released) flow = flow.outlet(root);
                basis.confine(released ? SmokeFlow.OPEN : flow, render.cameraPosition());
                Vec3 center = new Vec3(x, root.y + rise, z).subtract(render.cameraPosition());
                int shade = Mth.clamp(90 - (int)(render.cell().maximumHeat() * 18)
                    + (int)(progress * 24) + (int)(unit(value, 5) * 18), 65, 125);
                // Coalescing soot absorbs more light in the ceiling layer.
                // Let the cover thin again as parcels vent to open air.
                float density = (float)(pool * (1 - exposure));
                shade = Math.max(43, shade - (int)(24 * density));
                float alpha = Mth.clamp(card.opacity()
                    * render.smokeWeight() * (1 + 1.65F * density) * (stride == 1 ? 1.22F : stride == 2 ? 1.75F : 2.65F)
                    * (float) Math.pow(1.0 - progress, 0.35)
                    * (float)cycleFade(progress, 0.045, 0.78) * (1 + ignition * 0.7F)
                    * (float)smoothStep(Math.min(1, (age - delay) / 10)), 0.0F, 0.86F);
                float smokeRotation = (float)(Math.sin(unit(value, 6) * Mth.TWO_PI + gameTime * 0.022) * 0.22);
                basis.variant = (int)(unit(value, 12) * 32);
                billboard(pose, buffer, center, radius,
                    smokeRotation,
                    shade, shade, shade, alpha, 0xA000A0, basis,
                    0.90F + (float)unit(value, 13) * 0.42F, 0.45F);
            }
        }
        ClientPerformanceTelemetry.recordFireSmokeGeometryNanos(System.nanoTime() - started);
    }

    static double smokePlumeHeight(final com.andye.warmod.fire.network.FireVisualCell cell) {
        return 4.0 + cell.maximumHeat() * 4.0
            + Math.min(12.0, Math.sqrt(Math.max(0.0, cell.smokeMass())) * 2.0);
    }

    /** Aggregate local sparks; authoritative windborne firebrands render below. */
    public static void renderEmbers(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double gameTime, final List<FireRenderCell> cells,
        final Quaternionf camera, final FireFrameBudget budget) {
        Basis basis = Basis.from(camera, pose, budget, FireFrameBudget.Material.EMBER);
        double[] advection = new double[2];
        sparks: for (FireRenderCell render : cells) {
            if (render.flameWeight() <= 0.001F) continue;
            int samples = Math.min(render.plan().flames().size(), Mth.clamp((int)Math.ceil(
                render.cell().coveredArea() * render.cell().maximumHeat()
                * render.cell().averageIntensity() * 0.65), 1, 8));
            for (int index = 0; index < samples; index++) {
                if (!budget.prepare(FireFrameBudget.Material.EMBER)) break sparks;
                int sourceIndex = (index * 37) % render.plan().flames().size();
                Card source = render.plan().flames().get(sourceIndex);
                SmokeFlow flow = render.flameFlow(sourceIndex);
                if (flow == SmokeFlow.BLOCKED) continue;
                basis.confine(flow, render.cameraPosition());
                long value = mix(source.seed() ^ EMBER_SEED);
                double life = 42 + unit(value, 0) * 48;
                double progress = positiveModulo(gameTime / life + unit(value, 7), 1.0);
                if (flow.covered()) advection[0] = advection[1] = 0;
                else render.windDisplacementXZ(gameTime - life * progress, gameTime, advection);
                double flutter = Math.sin(gameTime * 0.10 + unit(value, 8) * Mth.TWO_PI)
                    * progress * 0.18;
                Vec3 center = source.position().add(
                    (unit(value, 1) - 0.5) * source.radius() + advection[0] * 0.08 + flutter,
                    0.12 + progress * (1.4 + render.cell().flameEnvelopeHeight() * 0.9),
                    (unit(value, 2) - 0.5) * source.radius() + advection[1] * 0.08 - flutter * 0.55)
                    .subtract(render.cameraPosition());
                float radius = (float)((0.012 + unit(value, 2) * 0.018) * (1 - progress * 0.45));
                billboard(pose, buffer, center, radius, (float)(gameTime * 0.05), 255,
                    98 + (int)((1 - progress) * 100 + unit(value, 3) * 30), 20,
                    (float) (0.78 * (1.0 - progress * 0.55) * cycleFade(progress, 0.10, 0.82))
                        * render.flameWeight(),
                    0xF000F0, basis, 1.15F + (float)unit(value, 4) * 1.3F);
            }
        }
    }

    /** Renders the same authoritative firebrands that perform server collision. */
    public static void renderFirebrands(final PoseStack.Pose pose, final VertexConsumer buffer,
        final double gameTime, final List<FireRenderEmber> embers,
        final Quaternionf camera, final FireFrameBudget budget) {
        Basis basis = Basis.from(camera, pose, budget, FireFrameBudget.Material.EMBER);
        for (FireRenderEmber ember : embers) {
            double age = Math.max(0.0, gameTime - ember.startGameTime());
            double progress = Mth.clamp(age / Math.max(1.0, ember.lifetime()), 0.0, 1.0);
            long value = mix(ember.seed());
            double flutter = Math.sin(gameTime * (0.24 + unit(value, 0) * 0.12)
                + unit(value, 1) * Mth.TWO_PI) * 0.030;
            Vec3 center = ember.relativePosition().add(
                flutter + (unit(value, 2) - 0.5) * 0.035,
                (unit(value, 3) - 0.5) * 0.050,
                -flutter * 0.62 + (unit(value, 4) - 0.5) * 0.035);
            float radius = (float) ((0.009 + ember.intensity() * 0.014)
                * (1.0 - progress * 0.30) * ember.lodScale());
            Colour colour = fireColour((float)(ember.intensity() * (0.72 - progress * 0.52)));
            Vec3 travel = ember.velocity();
            float angle = (float)Math.atan2(travel.x * basis.upX + travel.y * basis.upY + travel.z * basis.upZ,
                travel.x * basis.rightX + travel.y * basis.rightY + travel.z * basis.rightZ) - Mth.HALF_PI;
            billboard(pose, buffer, center, radius,
                angle + (float)Math.sin(gameTime * 0.12 + unit(value, 5) * Mth.TWO_PI) * 0.20F,
                colour.red(), colour.green(), colour.blue(),
                (float) ((0.55 - progress * 0.35)
                    * smoothStep(Math.min(1.0, age / 5.0))), 0xD000D0, basis, 1.8F);
        }
    }

    public static void renderFirebrandSmoke(final PoseStack.Pose pose,
        final VertexConsumer buffer, final double gameTime,
        final List<FireRenderEmber> embers, final Quaternionf camera, final FireFrameBudget budget) {
        Basis basis = Basis.from(camera, pose, budget, FireFrameBudget.Material.SMOKE);
        for (FireRenderEmber ember : embers) {
            double age = Math.max(0.0, gameTime - ember.startGameTime());
            if (age < 5.0) continue;
            List<FireRenderEmberTrail> trail = ember.trail();
            int wisps = 1;
            int first = Math.max(0, trail.size() - wisps);
            for (int index = first; index < trail.size(); index++) {
                FireRenderEmberTrail sample = trail.get(index);
                double trailAge = Math.max(0.0, gameTime - sample.gameTime());
                double rank = trail.size() - 1 - index + trailAge;
                long value = mix(ember.seed() ^ SMOKE_SEED
                    ^ (long) index * 0xD1B54A32D192ED03L);
                Vec3 center = sample.relativePosition().add(
                    sample.wind().x * rank * 0.030,
                    rank * 0.028 + Math.sin(gameTime * 0.10
                        + unit(value, 0) * Mth.TWO_PI) * 0.018,
                    sample.wind().z * rank * 0.030);
                float radius = (float) ((0.065 + rank * 0.018 + ember.intensity() * 0.040)
                    * (0.85 + unit(value, 1) * 0.30) * Math.sqrt(ember.lodScale()));
                int shade = 112 + (int) (unit(value, 2) * 28.0);
                float alpha = (float) ((0.035F + ember.intensity() * 0.025F)
                    * Math.max(0.18, 1.0 - rank / 10.0)
                    * smoothStep(Math.min(1.0, (age - 5.0) / 3.0)));
                billboard(pose, buffer, center, radius,
                    (float) (unit(value, 3) * Mth.TWO_PI), shade, shade + 4, shade + 8,
                    alpha, 0xA000A0, basis);
            }
        }
    }

    private static float stageScale(final FirePhase phase, final float coverage) {
        float covered = Mth.clamp(coverage, 0, 1);
        return switch (phase) {
            case IGNITION -> 0.20F + covered * 0.80F;
            case GROWING -> 0.34F + covered * 0.66F;
            case FLAMING -> 1.0F;
            case DECAYING -> 0.68F;
            case SMOLDERING -> 0.0F;
        };
    }

    private static Colour fireColour(final float heat) {
        if (heat >= 0.82F) {
            float t = (heat - 0.82F) / 0.18F;
            return new Colour(255, Mth.lerpInt(t, 205, 250), Mth.lerpInt(t, 62, 196));
        }
        if (heat >= 0.48F) {
            float t = (heat - 0.48F) / 0.34F;
            return new Colour(255, Mth.lerpInt(t, 92, 205), Mth.lerpInt(t, 18, 62));
        }
        float t = heat / 0.48F;
        return new Colour(Mth.lerpInt(t, 138, 255), Mth.lerpInt(t, 30, 92), 14);
    }

    private static void billboard(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vec3 center, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis) {
        billboard(pose, buffer, center, radius, rotation, red, green, blue, alpha,
            light, basis, 1.0F);
    }

    private static void billboard(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vec3 center, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis, final float aspect) {
        billboard(pose, buffer, center, radius, rotation, red, green, blue, alpha, light,
            basis, aspect, basis.material == FireFrameBudget.Material.FLAME ? 0.45F : 1.0F);
    }

    private static void billboard(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vec3 center, final float radius, final float rotation,
        final int red, final int green, final int blue, final float alpha,
        final int light, final Basis basis, final float aspect, final float silhouette) {
        if (alpha < 0.015F || !basis.budget.accept(center.x, center.y, center.z,
            radius, aspect, basis.material, 1, silhouette, basis.surface)) return;
        float cos = Mth.cos(rotation), sin = Mth.sin(rotation);
        float ux = cos * radius, uy = sin * radius * aspect;
        float vx = -sin * radius, vy = cos * radius * aspect;
        // One transformed centre per card, rather than a matrix transform and
        // temporary Vector3f for each of its four vertices. The shared billboard
        // axes and normal were already transformed once for the entire pass.
        Vector3f transformedCenter = pose.pose().transformPosition(
            (float)center.x, (float)center.y, (float)center.z, new Vector3f());
        int alphaByte = Mth.clamp((int) (alpha * 255.0F), 0, 255);
        // Match QuadParticleRenderState's winding. Iris can back-face cull
        // the vanilla particle layer even when our own pipeline is two-sided.
        vertex(pose, buffer, transformedCenter, ux - vx, uy - vy, 1.0F, 1.0F,
            red, green, blue, alphaByte, light, basis);
        vertex(pose, buffer, transformedCenter, ux + vx, uy + vy, 1.0F, 0.0F,
            red, green, blue, alphaByte, light, basis);
        vertex(pose, buffer, transformedCenter, -ux + vx, -uy + vy, 0.0F, 0.0F,
            red, green, blue, alphaByte, light, basis);
        vertex(pose, buffer, transformedCenter, -ux - vx, -uy - vy, 0.0F, 1.0F,
            red, green, blue, alphaByte, light, basis);
    }

    private static void vertex(final PoseStack.Pose pose, final VertexConsumer buffer,
        final Vector3f center, final float x, final float y, final float u, final float v,
        final int red, final int green, final int blue, final int alpha,
        final int light, final Basis basis) {
        float ox = basis.rightX * x + basis.upX * y;
        float oy = basis.rightY * x + basis.upY * y;
        float oz = basis.rightZ * x + basis.upZ * y;
        // BufferBuilder has a contiguous entity-format fast path for this
        // overload. Separate setters repeat element lookup/bookkeeping six
        // times per vertex, which dominates dense-fire CPU profiles.
        int color = alpha << 24 | red << 16 | green << 8 | blue;
        float px = center.x + ox, py = center.y + oy, pz = center.z + oz;
        if (basis.clipped) {
            // Bound the rotated corners too. A centre-only test lets both
            // large smoke cards and flame tips protrude through thin roofs.
            px = Mth.clamp(px, basis.minX, basis.maxX);
            py = Mth.clamp(py, basis.minY, basis.maxY);
            pz = Mth.clamp(pz, basis.minZ, basis.maxZ);
        }
        buffer.addVertex(px, py, pz,
            color, u, v + basis.variant * 2.0F, 0, light, basis.normalX, basis.normalY, basis.normalZ);
    }

    private static double positiveModulo(final double value, final double modulus) {
        double result = value % modulus;
        return result < 0.0 ? result + modulus : result;
    }

    /** Briefly fade each recycled analytical card at both ends of its cycle. */
    private static double cycleFade(final double progress, final double fadeInEnd,
        final double fadeOutStart) {
        double safe = Math.max(0.0, Math.min(1.0, progress));
        return smoothStep(Math.min(1.0, safe / Math.max(0.001, fadeInEnd)))
            * smoothStep(Math.min(1.0, (1.0 - safe)
                / Math.max(0.001, 1.0 - fadeOutStart)));
    }

    private static double smoothStep(final double value) {
        double t = Math.max(0.0, Math.min(1.0, value));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double unit(final long value, final int lane) {
        return (mix(value + (long) lane * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
    }

    private static long mix(long value) {
        value ^= value >>> 30; value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27; value *= 0x94D049BB133111EBL;
        return value ^ value >>> 31;
    }

    private record Colour(int red, int green, int blue) { }

    private static final class Basis {
        private final FireFrameBudget budget;
        private final FireFrameBudget.Material material;
        private int variant;
        private boolean surface, clipped;
        private float minX, maxX, minY, maxY, minZ, maxZ;

        void confine(SmokeFlow flow, Vec3 camera) {
            clipped = flow != SmokeFlow.OPEN;
            if (!clipped) return;
            minX = (float)(flow.minX() - camera.x + 0.005);
            maxX = (float)(flow.maxX() - camera.x - 0.005);
            minY = (float)(flow.base() - camera.y + 0.005);
            maxY = (float)(flow.ceiling() - camera.y - 0.005);
            minZ = (float)(flow.minZ() - camera.z + 0.005);
            maxZ = (float)(flow.maxZ() - camera.z - 0.005);
        }

        private final float rightX, rightY, rightZ;
        private final float upX, upY, upZ;
        private final float normalX, normalY, normalZ;
        private Basis(final Vector3f right, final Vector3f up, final Vector3f normal,
            final FireFrameBudget budget, final FireFrameBudget.Material material) {
            this.budget = budget; this.material = material;
            rightX = right.x; rightY = right.y; rightZ = right.z;
            upX = up.x; upY = up.y; upZ = up.z;
            normalX = normal.x; normalY = normal.y; normalZ = normal.z;
        }
        private static Basis from(final Quaternionf camera, final PoseStack.Pose pose,
            final FireFrameBudget budget, final FireFrameBudget.Material material) {
            Quaternionf orientation = camera == null ? new Quaternionf() : camera;
            return new Basis(pose.pose().transformDirection(new Vector3f(1, 0, 0).rotate(orientation)),
                pose.pose().transformDirection(new Vector3f(0, 1, 0).rotate(orientation)),
                pose.transformNormal(new Vector3f(0, 0, 1).rotate(orientation), new Vector3f()),
                budget, material);
        }
    }
}
