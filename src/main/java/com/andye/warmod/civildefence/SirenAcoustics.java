package com.andye.warmod.civildefence;

import com.andye.warmod.acoustics.AcousticSoundRegistry;
import com.andye.warmod.acoustics.model.*;
import java.util.ArrayList;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

public final class SirenAcoustics {
    private SirenAcoustics() { }
    public static Identifier grain(int index) { return Identifier.fromNamespaceAndPath("war_mod", "air_raid_siren/grain_" + index); }
    public static void register() {
        String[] names = {"near", "medium", "far", "extreme"};
        double[] ranges = {0, 128, 384, 896, 2048};
        float[] gains = {1.2F, 1.05F, .85F, .6F};
        for (int grain = 0; grain < SirenCycle.GRAIN_COUNT; grain++) {
            var sounds = new ArrayList<AcousticDistanceSound>();
            for (int distance = 0; distance < names.length; distance++) {
                Identifier id = Identifier.fromNamespaceAndPath("war_mod", "air_raid_siren." + names[distance] + "." + grain);
                Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
                sounds.add(new AcousticDistanceSound(AcousticDistanceProfile.values()[distance], id,
                    ranges[distance], ranges[distance + 1], gains[distance], 1));
            }
            AcousticSoundRegistry.register(new AcousticSoundDefinition(grain(grain), sounds, 343, 2048, .004, true, AcousticResponseProfile.SIREN));
        }
    }
}
