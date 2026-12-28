package com.andye.warmod.acoustics.client;

import com.andye.warmod.acoustics.ModSoundEvents;
import com.andye.warmod.acoustics.model.AcousticResponseProfile;
import net.minecraft.resources.Identifier;

/** The dry attack is separate. These one-shots lose upper bands over time.
 * The existing listener probe supplies the path and shelter for both stages. */
record BlastDecay(Identifier sound, float gain, float pitch, int delay) {
    static BlastDecay roll(boolean nuclear, double eventVolume, double primaryGain,
        float pitch, double distance, AcousticEnvironment room) {
        double decay = room.reflectionStrength(AcousticResponseProfile.EXPLOSION);
        double loss = Math.min(1, room.highFrequencyLoss() + distance / 890);
        boolean dark = loss > 0.61;
        Identifier sound = nuclear
            ? (dark ? ModSoundEvents.BLAST_DEEP_DARK_ID : ModSoundEvents.BLAST_DEEP_CLEAR_ID)
            : (dark ? ModSoundEvents.BLAST_ROLL_DARK_ID : ModSoundEvents.BLAST_ROLL_CLEAR_ID);
        double strength = Math.min(1, eventVolume / (nuclear ? 2.86 : 1.28));
        double ratio = (nuclear ? 0.55 : 0.38) * (0.55 + strength * 0.45)
            * (1 + 0.33 * decay) * (1 - 0.24 * room.foliageAbsorption());
        float gain = (float)Math.min(0.62, primaryGain * ratio);
        double rate = (1.21 - 0.21 * strength) * (1 - 0.10 * decay - 0.05 * loss);
        return new BlastDecay(sound, gain, (float)Math.clamp(pitch * rate, 0.76, 1.55),
            nuclear ? 35 : 19);
    }

    static BlastDecay reflection(double directPath, double path, double loss,
        double reflectedGain, float pitch) {
        double excess = Math.max(0, path - directPath);
        double absorption = Math.min(1, loss + path / 1050 + excess / 430);
        return new BlastDecay(absorption > 0.54 ? ModSoundEvents.BLAST_RETURN_DARK_ID
            : ModSoundEvents.BLAST_RETURN_CLEAR_ID,
            (float)Math.min(0.45, reflectedGain * Math.exp(-excess / 820)),
            (float)Math.clamp(pitch * (1 - 0.09 * absorption), 0.72, 1.44), 0);
    }
}
