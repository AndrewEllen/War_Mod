# Air raid siren source

`air_raid_siren.m4a` is the user's supplied `C:/Users/porta/Downloads/videoplayback.m4a`, copied without alteration on 2026-09-05 for the requested mod integration. No online substitute was used. The original recording's author and redistribution license were not supplied; this provenance note does not assert a license.

`tools/audio/build_siren_audio.py` generates mono Ogg assets for positional playback through the existing acoustic engine. The source is about 15.02 seconds long. While powered, the complete rising and falling wail repeats every 15 seconds. Power-off during the rise transitions into the recorded 6.5-second-to-end wind-down; power-off during the descent finishes that descent without restarting it. Each half-second step has a 100 ms complementary crossfade. Four low-pass profiles retain the same timing for distance and obstruction transitions. The generated manifest records the original SHA-256, sample rate and segment boundaries.
