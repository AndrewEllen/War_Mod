package com.andye.warmod.warhead.client.audio;

import com.andye.warmod.client.EffectClock;
import com.andye.warmod.acoustics.AcousticSoundRegistry;
import com.andye.warmod.acoustics.AcousticSounds;
import com.andye.warmod.acoustics.ModSoundEvents;
import com.andye.warmod.acoustics.model.AcousticDistanceProfile;
import com.andye.warmod.acoustics.model.AcousticDistanceSound;
import com.andye.warmod.acoustics.physics.AcousticAttenuation;
import com.andye.warmod.warhead.client.WarheadVisualState;
import com.andye.warmod.warhead.network.ClientboundWarheadLaunchPayload;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.phys.Vec3;

public final class ClientTerminalAudioManager {
	public static final ClientTerminalAudioManager INSTANCE = new ClientTerminalAudioManager();
	private static final int MAXIMUM_STATES = 48;
	private final Map<UUID, TerminalAudioState> states = new LinkedHashMap<>();
	private ClientLevel activeLevel;
	private static boolean registered;

	private ClientTerminalAudioManager() { }

	public static void register() {
		if (registered) return;
		ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> INSTANCE.clear(client));
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> INSTANCE.clear(client));
		registered = true;
	}

	public synchronized void acceptLaunch(final ClientboundWarheadLaunchPayload payload) {
		if (!payload.isWellFormed() || states.containsKey(payload.warheadId())) return;
		if (states.size() >= MAXIMUM_STATES) {
			var quietest = states.entrySet().stream()
				.min(Comparator.comparingDouble(entry -> entry.getValue().gain)).orElseThrow();
			cancel(quietest.getValue());
			states.remove(quietest.getKey());
		}
		states.put(payload.warheadId(), new TerminalAudioState(WarheadVisualState.fromPayload(payload)));
	}

	public synchronized void acceptImpact(final UUID id) {
		// An impact doesn't cancel the audio still travelling to the listener.
		TerminalAudioState state = states.get(id);
		if (state != null) state.ended = true;
	}

	public synchronized void acceptRemoval(final UUID id) {
		TerminalAudioState state = states.remove(id);
		if (state != null) cancel(state);
	}

	private synchronized void tick(final Minecraft client) {
		if (client.level == null || client.player == null) {
			clear(client);
			return;
		}
		if (activeLevel != null && activeLevel != client.level) clear(client);
		activeLevel = client.level;
		if (states.isEmpty()) return;
		var definition = AcousticSoundRegistry.get(AcousticSounds.TERMINAL_DESCENT_RUSH_ID).orElse(null);
		double now = EffectClock.now(client.level);
		Vec3 listener = client.player.getEyePosition();
		Iterator<TerminalAudioState> iterator = states.values().iterator();
		while (iterator.hasNext()) {
			TerminalAudioState state = iterator.next();
			var sample = TerminalAudioTrajectorySampler.sample(state.visualState, now, listener);
			if (sample.rushActive() && state.tail == null) {
				AcousticDistanceSound sound = definition == null ? null
					: definition.soundForDistance(sample.apparentDistance()).orElse(null);
				state.gain = sound == null ? 0.0F
					: (float) AcousticAttenuation.gain(sample.apparentDistance(), sound, .42F);
				if (!state.started && state.gain > 0) {
					state.profile = sound.profile();
					state.loop = new TerminalRushLoopSound(loop(state.profile), true, 4, sample.position());
					state.loop.update(sample.position(), state.gain);
					client.getSoundManager().play(state.loop);
					state.started = true;
				} else if (state.started) {
					state.loop.update(sample.position(), state.gain);
				}
			} else if (state.started && state.tail == null) {
				state.loop.fadeOut(10);
				state.tail = new TerminalRushLoopSound(tail(state.profile), false, 2, sample.position());
				state.tail.update(sample.position(), state.gain * .68F);
				client.getSoundManager().play(state.tail);
			}
			if (state.tail != null && !state.tail.isStopped()) {
				state.tail.update(sample.position(), state.gain * .68F);
			}
			if ((state.tail != null && state.loop.isStopped() && state.tail.isStopped())
				|| (!state.started && state.ended && sample.elapsedTicks() >= state.visualState.flightTicks())) {
				iterator.remove();
			} else if (now > state.visualState.launchGameTime() + state.visualState.flightTicks() + 160) {
				cancel(state);
				iterator.remove();
			}
		}
	}

	private static void cancel(final TerminalAudioState state) {
		if (state.loop != null) state.loop.fadeOut(10);
		if (state.tail != null) state.tail.fadeOut(8);
	}

	private synchronized void clear(final Minecraft client) {
		for (TerminalAudioState state : states.values()) {
			if (state.loop != null) client.getSoundManager().stop(state.loop);
			if (state.tail != null) client.getSoundManager().stop(state.tail);
		}
		states.clear();
		activeLevel = null;
	}

	private static SoundEvent loop(final AcousticDistanceProfile profile) {
		return switch (profile) {
			case NEAR -> ModSoundEvents.TERMINAL_RUSH_LOOP_NEAR;
			case MEDIUM -> ModSoundEvents.TERMINAL_RUSH_LOOP_MEDIUM;
			case FAR -> ModSoundEvents.TERMINAL_RUSH_LOOP_FAR;
			case EXTREME -> ModSoundEvents.TERMINAL_RUSH_LOOP_EXTREME;
		};
	}

	private static SoundEvent tail(final AcousticDistanceProfile profile) {
		return switch (profile) {
			case NEAR -> ModSoundEvents.TERMINAL_RUSH_TAIL_NEAR;
			case MEDIUM -> ModSoundEvents.TERMINAL_RUSH_TAIL_MEDIUM;
			case FAR -> ModSoundEvents.TERMINAL_RUSH_TAIL_FAR;
			case EXTREME -> ModSoundEvents.TERMINAL_RUSH_TAIL_EXTREME;
		};
	}
}
