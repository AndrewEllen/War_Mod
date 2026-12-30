package com.andye.warmod.warhead.client;

import com.andye.warmod.warhead.client.audio.ClientTerminalAudioManager;
import com.andye.warmod.warhead.network.ClientboundWarheadDebrisPayload;
import com.andye.warmod.warhead.network.ClientboundWarheadImpactPayload;
import com.andye.warmod.warhead.network.ClientboundWarheadLaunchPayload;
import com.andye.warmod.warhead.network.ClientboundWarheadRemovePayload;
import com.andye.warmod.warhead.network.ClientboundWarheadTimingCorrectionPayload;
import com.andye.warmod.warhead.network.ClientboundWarheadClientControlPayload;
import com.andye.warmod.warhead.network.ClientboundWarheadTerrainCommitPayload;
import com.andye.warmod.warhead.network.ClientboundBlastBiomes;
import com.andye.warmod.warhead.network.ClientboundBlastDelta;
import com.andye.warmod.warhead.network.ServerboundWarheadTerrainCommitAckPayload;
import com.andye.warmod.warhead.client.render.WarheadClientControlHandler;
import com.andye.warmod.diagnostics.client.ClientPerformanceTelemetry;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class ClientWarheadNetworking {
	private static boolean registered;

	private ClientWarheadNetworking() {
	}

	public static void register() {
		if (registered) return;
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadLaunchPayload.TYPE, (payload, context) -> {
			ClientWarheadVisualManager.INSTANCE.acceptLaunch(payload);
			ClientTerminalAudioManager.INSTANCE.acceptLaunch(payload);
		});
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadImpactPayload.TYPE, (payload, context) -> {
			VoxyBlastBridge.contact(payload);
			ClientPerformanceTelemetry.markImpactAccepted(payload.warheadId());
			ClientWarheadVisualManager.INSTANCE.acceptImpact(payload);
			ClientTerminalAudioManager.INSTANCE.acceptImpact(payload.warheadId());
		});
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadDebrisPayload.TYPE,
			(payload, context) -> ClientDebrisBatchManager.INSTANCE.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadTimingCorrectionPayload.TYPE,
			(payload, context) -> ClientWarheadVisualManager.INSTANCE.acceptTimingCorrection(payload));
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadRemovePayload.TYPE, (payload, context) -> {
			ClientWarheadVisualManager.INSTANCE.acceptRemove(payload);
			ClientTerminalAudioManager.INSTANCE.acceptRemoval(payload.warheadId());
		});
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadClientControlPayload.TYPE,
			(payload, context) -> WarheadClientControlHandler.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(ClientboundBlastDelta.TYPE,
			(payload, context) -> BlastRefresh.accept(context.client(), payload));
		ClientPlayNetworking.registerGlobalReceiver(ClientboundBlastBiomes.TYPE,
			(payload, context) -> BlastBiomeRefresh.accept(context.client(), payload));
		ClientPlayNetworking.registerGlobalReceiver(ClientboundWarheadTerrainCommitPayload.TYPE,
			(payload, context) -> {
				long callbackStarted = System.nanoTime();
				if (payload.isWellFormed()) {
					BlastBiomeRefresh.flush(context.client());
					VoxyBlastBridge.complete(context.client().level, payload.impactId());
					ClientPerformanceTelemetry.acceptTerrainCommit(payload, callbackStarted);
					ClientPlayNetworking.send(
					new ServerboundWarheadTerrainCommitAckPayload(
						payload.impactId(), payload.sequence()));
				}
			});
		ClientTickEvents.END_CLIENT_TICK.register(BlastBiomeRefresh::endTick);
		ClientTickEvents.END_CLIENT_TICK.register(ClientWarheadVisualManager.INSTANCE::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> {
			ClientWarheadVisualManager.INSTANCE.clear();
			ClientDebrisBatchManager.INSTANCE.clear();
			BlastBiomeRefresh.clear();
			ClientPerformanceTelemetry.clearTerrainLifecycle();
		});
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
			ClientWarheadVisualManager.INSTANCE.clear();
			ClientDebrisBatchManager.INSTANCE.clear();
			BlastBiomeRefresh.clear();
			ClientPerformanceTelemetry.clearTerrainLifecycle();
		});
		registered = true;
	}
}
