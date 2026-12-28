package com.andye.warmod.warhead;

/** Shared continuous cloud envelope, used by the cap, feed column and culling. */
public final class NuclearCloudDynamics {
    private NuclearCloudDynamics() { }

    public static float yieldFactor(final float scale) {
        return (float) WarheadVisualMath.clamp(scale / 2.70, 0.55, 1.55);
    }

    public static float craterRadius(final float scale) {
        return 12.0F + 13.0F * Math.max(1.4F, Math.min(4.2F, scale));
    }

    /** The end of the pressure return cues the rise, without pulling
     * the hot gas back to the centre along with the loose ground dust. */
    public static double collapseTick(float scale) {
        return WarheadVisualMath.nuclearReturnWaveArrivalTicks(0, yieldFactor(scale));
    }

    public static float compression(double age, float scale) {
        double dt = age - collapseTick(scale);
        double stroke = WarheadVisualMath.nuclearReturnWaveDurationTicks(yieldFactor(scale));
        return smooth((float)(1 + dt / (stroke * 0.67))) * (1 - smooth((float)(dt / 106)));
    }

    public static float canopyRelease(double age, float scale) {
        return smooth((float)((age - collapseTick(scale)) / 88));
    }

    private static double buoyantAge(double age, float scale) {
        double t = safeAge(age);
        double collapse = collapseTick(scale);
        // Keep the hot bubble low until the return converges. Recover the
        // original mature rise gradually without a velocity jump at release.
        double u = WarheadVisualMath.clamp((t - collapse) / 440.0, 0, 1);
        double ease = u * u * u * (10 + u * (6 * u - 15));
        double rise = t * (0.37 + 0.63 * ease);
        // A stronger updraft carries the heavy canopy up faster after compression.
        // The lead decays smoothly so the mature silhouette keeps its scale.
        return rise + earlyLift(t, scale);
    }

    private static double earlyLift(double t, float scale) {
        double after = Math.max(0, t - collapseTick(scale));
        // Above a single heavy yield (overlapping bursts) the base ascent
        // already accelerates. Keep the combined rise continuous there too.
        double lift = 0.68 * smooth((scale - 1.82F) / 1.73F)
            - 0.24 * smooth((scale - 3.55F) / 0.65F);
        return lift * after * -Math.expm1(-after / 194) * Math.exp(-after / 485);
    }

    public static float capHeight(final double age, final float scale) {
        double t = buoyantAge(age, scale);
        float yield = yieldFactor(scale);
        // A fast buoyant start eases into a sustained rise. There is no phase
        // boundary where a square-root curve suddenly changes the rise speed.
        return (float) (craterRadius(scale) * 0.20
            + (120.0 + 180.0 * yield) * -Math.expm1(-t / 560.0)
            + (34.0 + 25.0 * yield) * Math.log1p(t / 220.0));
    }

    public static float capRadius(final double age, final float scale) {
        // The early pressure bubble widens while its centre is still low.
        double t = safeAge(age);
        t += 1.18 * earlyLift(t, scale);
        float yield = yieldFactor(scale);
        // Widen the rolling canopy as the initial hot bubble entrains air.
        double spread = 1.0 + 0.52 * smooth((scale - 1.82F) / 1.73F)
            * -Math.expm1(-t / 118.0);
        return (float) (1.18 * spread * ((24.0 + 44.0 * yield) * (0.025 + 0.975 * -Math.expm1(-t / 390.0))
            + (10.0 + 12.0 * yield) * Math.log1p(t / 800.0)));
    }

    public static float capDepth(final double age, final float scale) {
        return capRadius(age, scale) * (0.49F + 0.07F * yieldFactor(scale)
            + 0.075F * smooth((scale - 1.82F) / 1.73F));
    }

    /** Continuous, coherent billows shared by adjacent particles in an updraft. */
    public static float billow(final double angle, final double age, final long seed) {
        double phase = (seed & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
        double t = safeAge(age);
        return (float) (0.28 * Math.sin(angle * 2.0 - phase * 2.1 + t * 0.0022)
            + 0.30 * Math.sin(angle * 3.0 + phase + t * 0.0013)
            + 0.23 * Math.sin(angle * 5.0 - phase * 1.7 - t * 0.0008)
            + 0.12 * Math.sin(angle * 13.0 + (seed >>> 25 & 255) + t * 0.004)
            + 0.17 * Math.sin(angle * 9.0 + phase * 0.6 + t * 0.0019));
    }

    /** Freshly entrained material should not reignite a mature cloud. */
    public static float cloudCooling(final double age, final float scale) {
        return smooth(((float) safeAge(age) - 79.0F) / (182.0F + 49.0F * yieldFactor(scale)));
    }

    public static float hotWeight(final float heat) {
        return smooth((heat - 0.58F) / 0.20F);
    }

    public static float smokeWeight(final float heat) {
        return 1.0F - smooth((heat - 0.16F) / 0.26F);
    }

    public static float coolingWeight(final float heat) {
        return (1.0F - hotWeight(heat)) * (1.0F - smokeWeight(heat));
    }

    /** The feed broadens with the lifted canopy. Preserve a waist, with
     * a turbulent skirt below and a flaring shoulder under the cap. */
    public static float columnRadius(double age, float scale) {
        float initial = craterRadius(scale) * 0.87F;
        float entrained = capRadius(age, scale) * 0.44F;
        return (float)Math.hypot(initial, entrained);
    }

    /** Keep the volume gained during the initial expansion as ash replaces
     * incandescent gas. The lifted canopy gradually overtakes that volume. */
    public static float bodyRadius(double age, float scale) {
        double fire = craterRadius(scale) * (1.36 + 0.26 * yieldFactor(scale))
            * -Math.expm1(-safeAge(age) / 22);
        double crown = 1.04 * capRadius(age, scale);
        return (float)Math.sqrt(Math.hypot(fire * fire, crown * crown));
    }

    public static float columnProfile(float fraction) {
        return 0.90F + 0.23F * (1 - smooth(fraction / 0.32F))
            + 0.54F * smooth((fraction - 0.53F) / 0.47F);
    }

    /** Broad turbulent updrafts share a winding centreline, anchored at both ends. */
    public static float columnOffset(final double fraction, final double age,
        final float scale, final long seed, final boolean zAxis) {
        double f = WarheadVisualMath.clamp(fraction, 0, 1);
        double phase = (seed & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
        double t = safeAge(age);
        double maturity = -Math.expm1(-t / 220.0);
        return (float) ((6.5 + yieldFactor(scale) * 11.0) * maturity * Math.sin(f * Math.PI)
            * (0.72 * Math.sin(f * 7.5 + phase + t * 0.0018 + (zAxis ? 1.7 : 0.0))
                + 0.28 * Math.sin(f * 17.0 - phase + t * 0.0011 + (zAxis ? 0.8 : 0.0))));
    }

    public static float columnBillow(final double fraction, final double age, final long seed) {
        double f = WarheadVisualMath.clamp(fraction, 0, 1);
        double phase = (seed & 0xFFFFL) / 65536.0 * Math.PI * 2.0;
        return (float) (1.0 + 0.24 * Math.sin(f * 21.0 + phase - safeAge(age) * 0.0028)
            + 0.12 * Math.sin(f * 37.0 - phase + safeAge(age) * 0.0014));
    }

    public static float baseSmokeWeight(final double age) {
        return 1.0F - smooth((float) ((safeAge(age) - 160.0) / 1700.0));
    }

    private static float smooth(final float value) {
        float t = Math.max(0.0F, Math.min(1.0F, value));
        return t * t * (3.0F - 2.0F * t);
    }

    private static double safeAge(final double age) {
        return Double.isFinite(age) ? Math.max(0.0, age) : 0.0;
    }
}
