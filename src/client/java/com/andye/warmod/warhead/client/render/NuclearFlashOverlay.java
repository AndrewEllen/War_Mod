package com.andye.warmod.warhead.client.render;

import com.andye.warmod.client.EffectClock;
import com.andye.warmod.WarMod;
import com.andye.warmod.warhead.WarheadVisualMath;
import com.andye.warmod.warhead.WarheadPayloadType;
import com.andye.warmod.warhead.client.ClientWarheadVisualManager;
import com.andye.warmod.warhead.client.ImpactVisualState;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Distance- and view-aware nuclear flash/afterimage without changing world time or the sun. */
public final class NuclearFlashOverlay {
	private static boolean registered;
	private NuclearFlashOverlay() { }

	public static void register() {
		if (registered) return;
		HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
			Identifier.fromNamespaceAndPath(WarMod.MOD_ID, "nuclear_flash"), (graphics, ticker) -> {
				Minecraft client = Minecraft.getInstance();
				if (client.level == null || client.player == null) return;
				double opacity = 0;
				double clock = EffectClock.now(client.level);
				long time = (long) clock;
				float partial = ticker.getGameTimeDeltaPartialTick(true);
				Vec3 eye = client.player.getEyePosition();
				Vec3 look = client.player.getViewVector(partial).normalize();
				for (ImpactVisualState state : ClientWarheadVisualManager.INSTANCE.snapshot(client.level).impacts()) {
					if (state.payloadType() != WarheadPayloadType.NUCLEAR) continue;
					if (!ClientWarheadVisualManager.INSTANCE
						.isNuclearFlashExposed(state.warheadId())) continue;
					Vec3 toImpact = state.impactPosition().subtract(eye);
					double distance = toImpact.length();
					if (!Double.isFinite(distance) || distance < 1.0E-5) continue;
					double age = state.ageTicks(time, clock - time);
					opacity = Math.max(opacity, WarheadVisualMath.flashOpacity(
						age, distance, look.dot(toImpact.normalize()), state.visualScale()));
				}
				if (opacity > 0.004) {
					graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(),
						((int)(opacity * 255) << 24) | 0x00FFF2CB);
				}
			});
		registered = true;
	}
}
