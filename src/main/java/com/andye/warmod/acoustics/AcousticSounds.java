package com.andye.warmod.acoustics;

import com.andye.warmod.WarMod;
import com.andye.warmod.acoustics.model.AcousticDistanceProfile;
import com.andye.warmod.acoustics.model.AcousticDistanceSound;
import com.andye.warmod.acoustics.model.AcousticResponseProfile;
import com.andye.warmod.acoustics.model.AcousticSoundDefinition;
import java.util.List;
import net.minecraft.resources.Identifier;

public final class AcousticSounds {
	public static final Identifier LARGE_EXPLOSION_ID = id("large_explosion");
	public static final Identifier INTERCEPTION_ID = id("interception");
	public static final Identifier NUCLEAR_EXPLOSION_ID = id("nuclear_explosion");
	public static final Identifier ICBM_ENGINE_RUMBLE_ID = id("icbm_engine_rumble");
	public static final Identifier TERMINAL_DESCENT_RUSH_ID = id("terminal_descent_rush");
	public static final Identifier TERMINAL_SONIC_BOOM_ID = id("terminal_sonic_boom");
	public static final Identifier WARHEAD_IMPACT_THUD_ID = id("warhead_impact_thud");
	public static final Identifier NUCLEAR_IMPACT_THUD_ID = id("nuclear_impact_thud");
	public static final Identifier TACTICAL_HE_EXPLOSION_ID = id("tactical_he_explosion");
	public static final Identifier ARTILLERY_FIRE_ID = id("artillery_fire");
	public static final Identifier PISTOL_FIRE_ID = id("pistol_fire");
	public static final Identifier RIFLE_FIRE_ID = id("rifle_fire");
	public static final Identifier SNIPER_FIRE_ID = id("sniper_fire");
	public static final Identifier BULLET_CRACK_ID = id("bullet_crack");
	public static final Identifier BULLET_IMPACT_DIRT_ID = id("bullet_impact_dirt");
	public static final Identifier BULLET_IMPACT_BODY_ID = id("bullet_impact_body");
	public static final Identifier BULLET_IMPACT_METAL_ID = id("bullet_impact_metal");
	public static final Identifier BULLET_PASS_METAL_ID = id("bullet_pass_metal");
	/** Compatibility alias: unclassified impacts deliberately use the dirt fallback. */
	public static final Identifier BULLET_IMPACT_ID = BULLET_IMPACT_DIRT_ID;
	public static final double GROUND_BLAST_RANGE = 1536;
	private static boolean registered;

	private AcousticSounds() {
	}

	public static void register() {
		if (registered) return;
		registerBlast(LARGE_EXPLOSION_ID, GROUND_BLAST_RANGE);
		registerBlast(INTERCEPTION_ID, GROUND_BLAST_RANGE * 1.5);
		registerBlast(NUCLEAR_EXPLOSION_ID, 3000);
		register(ICBM_ENGINE_RUMBLE_ID,
			ModSoundEvents.MISSILE_ENGINE_NEAR_ID,
			ModSoundEvents.MISSILE_ENGINE_MEDIUM_ID,
			ModSoundEvents.MISSILE_ENGINE_FAR_ID,
			ModSoundEvents.MISSILE_ENGINE_EXTREME_ID,
			new double[]{0, 140, 400, 850, 1536},
			new float[]{1, 1.10F, 1.25F, 1.40F}, .006, false,
			AcousticResponseProfile.STANDARD);
		register(TERMINAL_DESCENT_RUSH_ID,
			ModSoundEvents.TERMINAL_RUSH_NEAR_ID,
			ModSoundEvents.TERMINAL_RUSH_MEDIUM_ID,
			ModSoundEvents.TERMINAL_RUSH_FAR_ID,
			ModSoundEvents.TERMINAL_RUSH_EXTREME_ID,
			new double[]{0, 120, 320, 750, 1536},
			new float[]{1, 1.10F, 1.20F, 1.30F}, .006, false,
			AcousticResponseProfile.STANDARD);
		register(TERMINAL_SONIC_BOOM_ID,
			ModSoundEvents.SONIC_BOOM_NEAR_ID,
			ModSoundEvents.SONIC_BOOM_MEDIUM_ID,
			ModSoundEvents.SONIC_BOOM_FAR_ID,
			ModSoundEvents.SONIC_BOOM_EXTREME_ID,
			new double[]{0, 160, 400, 850, 1536},
			new float[]{1.10F, 1.20F, 1.35F, 1.50F}, .006, true,
			AcousticResponseProfile.STANDARD);
		register(WARHEAD_IMPACT_THUD_ID,
			ModSoundEvents.IMPACT_THUD_NEAR_ID,
			ModSoundEvents.IMPACT_THUD_MEDIUM_ID,
			ModSoundEvents.IMPACT_THUD_FAR_ID,
			ModSoundEvents.IMPACT_THUD_EXTREME_ID,
			new double[]{0, 120, 300, 700, 1536},
			new float[]{.85F, .95F, 1.05F, 1.15F}, .008, false,
			AcousticResponseProfile.STANDARD);
		register(TACTICAL_HE_EXPLOSION_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_NEAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_MEDIUM_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_FAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_EXTREME_ID,
			new double[]{0, 65, 145, 220, 480},
			new float[]{.72F, .58F, .38F, .20F}, .018, true,
			AcousticResponseProfile.EXPLOSION);
		register(NUCLEAR_IMPACT_THUD_ID,
			ModSoundEvents.IMPACT_THUD_NEAR_ID,
			ModSoundEvents.IMPACT_THUD_MEDIUM_ID,
			ModSoundEvents.IMPACT_THUD_FAR_ID,
			ModSoundEvents.IMPACT_THUD_EXTREME_ID,
			new double[]{0, 120, 300, 700, 3000},
			new float[]{.85F, .95F, 1.05F, 1.15F}, .008, false,
			AcousticResponseProfile.STANDARD);
		register(ARTILLERY_FIRE_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_NEAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_MEDIUM_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_FAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_EXTREME_ID,
			new double[]{0, 110, 280, 620, 1_200},
			new float[]{.92F, .72F, .48F, .26F}, .009, true,
			AcousticResponseProfile.EXPLOSION);
		register(PISTOL_FIRE_ID,
			ModSoundEvents.PISTOL_NEAR_ID, ModSoundEvents.PISTOL_MEDIUM_ID,
			ModSoundEvents.PISTOL_FAR_ID, ModSoundEvents.PISTOL_EXTREME_ID,
			new double[]{0, 75, 190, 430, 900},
			new float[]{1.0F, .82F, .56F, .30F}, .008, true,
			AcousticResponseProfile.FIREARM);
		register(RIFLE_FIRE_ID,
			ModSoundEvents.RIFLE_NEAR_ID, ModSoundEvents.RIFLE_MEDIUM_ID,
			ModSoundEvents.RIFLE_FAR_ID, ModSoundEvents.RIFLE_EXTREME_ID,
			new double[]{0, 100, 280, 650, 1_400},
			new float[]{1.12F, .94F, .68F, .38F}, .006, true,
			AcousticResponseProfile.FIREARM);
		register(SNIPER_FIRE_ID,
			ModSoundEvents.SNIPER_NEAR_ID, ModSoundEvents.SNIPER_MEDIUM_ID,
			ModSoundEvents.SNIPER_FAR_ID, ModSoundEvents.SNIPER_EXTREME_ID,
			new double[]{0, 130, 360, 850, 1_900},
			new float[]{1.24F, 1.08F, .78F, .44F}, .005, true,
			AcousticResponseProfile.FIREARM);
		register(BULLET_CRACK_ID,
			ModSoundEvents.BULLET_CRACK_NEAR_ID, ModSoundEvents.BULLET_CRACK_MEDIUM_ID,
			ModSoundEvents.BULLET_CRACK_FAR_ID, ModSoundEvents.BULLET_CRACK_EXTREME_ID,
			new double[]{0, 45, 130, 320, 700},
			new float[]{1.0F, .76F, .46F, .22F}, .010, false,
			AcousticResponseProfile.FIREARM);
		register(BULLET_IMPACT_DIRT_ID,
			ModSoundEvents.BULLET_IMPACT_NEAR_ID, ModSoundEvents.BULLET_IMPACT_MEDIUM_ID,
			ModSoundEvents.BULLET_IMPACT_FAR_ID, ModSoundEvents.BULLET_IMPACT_EXTREME_ID,
			new double[]{0, 48, 105, 190, 320},
			new float[]{1.00F, .90F, .66F, .38F}, .008, true,
			AcousticResponseProfile.IMPACT);
		register(BULLET_IMPACT_BODY_ID,
			ModSoundEvents.BULLET_IMPACT_BODY_NEAR_ID, ModSoundEvents.BULLET_IMPACT_BODY_MEDIUM_ID,
			ModSoundEvents.BULLET_IMPACT_BODY_FAR_ID, ModSoundEvents.BULLET_IMPACT_BODY_EXTREME_ID,
			new double[]{0, 20, 52, 105, 180},
			new float[]{.92F, .62F, .34F, .14F}, .012, true,
			AcousticResponseProfile.IMPACT);
		register(BULLET_IMPACT_METAL_ID,
			ModSoundEvents.BULLET_IMPACT_METAL_NEAR_ID, ModSoundEvents.BULLET_IMPACT_METAL_MEDIUM_ID,
			ModSoundEvents.BULLET_IMPACT_METAL_FAR_ID, ModSoundEvents.BULLET_IMPACT_METAL_EXTREME_ID,
			new double[]{0, 30, 82, 165, 300},
			new float[]{1.04F, .78F, .46F, .20F}, .010, true,
			AcousticResponseProfile.IMPACT);
		register(BULLET_PASS_METAL_ID,
			ModSoundEvents.BULLET_PASS_METAL_NEAR_ID, ModSoundEvents.BULLET_PASS_METAL_MEDIUM_ID,
			ModSoundEvents.BULLET_PASS_METAL_FAR_ID, ModSoundEvents.BULLET_PASS_METAL_EXTREME_ID,
			new double[]{0, 8, 18, 32, 48},
			new float[]{1.0F, .78F, .50F, .25F}, .015, false,
			AcousticResponseProfile.IMPACT);
		registered = true;
		WarMod.LOGGER.info("Registered propagated acoustic definitions.");
	}

	private static void registerBlast(Identifier definition, double range) {
		register(definition,
			ModSoundEvents.PROTOTYPE_EXPLOSION_NEAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_MEDIUM_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_FAR_ID,
			ModSoundEvents.PROTOTYPE_EXPLOSION_EXTREME_ID,
			new double[]{0, 90, 210, 300, range},
			new float[]{1.15F, 1.20F, 1.35F, 1.55F}, .008, true,
			AcousticResponseProfile.EXPLOSION);
	}

	private static void register(final Identifier definition, final Identifier near,
		final Identifier medium, final Identifier far, final Identifier extreme,
		final double[] ranges, final float[] volumes, final double minimumGain,
		final boolean echoes, final AcousticResponseProfile responseProfile) {
		AcousticSoundRegistry.register(new AcousticSoundDefinition(definition, List.of(
			new AcousticDistanceSound(AcousticDistanceProfile.NEAR, near,
				ranges[0], ranges[1], volumes[0], 1),
			new AcousticDistanceSound(AcousticDistanceProfile.MEDIUM, medium,
				ranges[1], ranges[2], volumes[1], 1),
			new AcousticDistanceSound(AcousticDistanceProfile.FAR, far,
				ranges[2], ranges[3], volumes[2], 1),
			new AcousticDistanceSound(AcousticDistanceProfile.EXTREME, extreme,
				ranges[3], ranges[4], volumes[3], 1)),
			propagationSpeed(definition), ranges[ranges.length - 1], minimumGain, echoes, responseProfile));
	}

	public static double propagationSpeed(final Identifier definition) {
		double blastSpeed = com.andye.warmod.warhead.WarheadVisualMath
			.BLAST_PROPAGATION_SPEED_BLOCKS_PER_SECOND;
		if (NUCLEAR_EXPLOSION_ID.equals(definition) || NUCLEAR_IMPACT_THUD_ID.equals(definition)) return blastSpeed
			* com.andye.warmod.warhead.WarheadVisualMath.NUCLEAR_TIME_SCALE;
		if (LARGE_EXPLOSION_ID.equals(definition) || INTERCEPTION_ID.equals(definition)
			|| TACTICAL_HE_EXPLOSION_ID.equals(definition)
			|| WARHEAD_IMPACT_THUD_ID.equals(definition))
			return blastSpeed;
		return 343.0;
	}

	private static Identifier id(final String path) {
		return Identifier.fromNamespaceAndPath(WarMod.MOD_ID, path);
	}
}
