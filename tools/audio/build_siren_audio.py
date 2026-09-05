"""Preserve the supplied siren recording as overlapping positional acoustic grains.

Run from any directory with Python, numpy and ffmpeg available. No synthetic tail,
time stretching or per-grain normalization: the source's pitch and decay survive.
"""
from pathlib import Path
import hashlib
import json
import subprocess
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'tools/audio/source/user/air_raid_siren.m4a'
OUT = ROOT / 'src/main/resources/assets/war_mod/sounds/air_raid_siren'
OUT.mkdir(parents=True, exist_ok=True)
RATE = 48000
raw = subprocess.check_output(['ffmpeg', '-v', 'error', '-i', str(SOURCE), '-f', 'f32le', '-ac', '1', '-ar', str(RATE), '-'])
source = np.frombuffer(raw, dtype=np.float32).copy()
source *= .88 / max(.01, float(np.max(np.abs(source))))
sounds_file = ROOT / 'src/main/resources/assets/war_mod/sounds.json'
sounds = json.loads(sounds_file.read_text())
for profile, cutoff in [('near', 10000), ('medium', 4500), ('far', 2200), ('extreme', 1200)]:
    filtered = subprocess.check_output(['ffmpeg', '-v', 'error', '-f', 'f32le', '-ar', str(RATE), '-ac', '1', '-i', '-',
        '-af', f'highpass=f=65,lowpass=f={cutoff}', '-f', 'f32le', '-'], input=source.astype('<f4').tobytes())
    samples = np.frombuffer(filtered, dtype='<f4')
    for index in range(30):
        start = int(index * .5 * RATE)
        grain = np.zeros(int(.6 * RATE), dtype=np.float32)
        part = samples[start:start + len(grain)]
        grain[:len(part)] = part
        # Adjacent grains share 100ms of source; complementary linear windows.
        overlap = int(.1 * RATE)
        grain[:overlap] *= np.arange(overlap) / overlap
        grain[-overlap:] *= 1 - np.arange(overlap) / overlap
        target = OUT / f'{profile}_{index}.ogg'
        subprocess.run(['ffmpeg', '-y', '-v', 'error', '-f', 'f32le', '-ar', str(RATE), '-ac', '1', '-i', '-',
            '-map_metadata', '-1', '-c:a', 'libvorbis', '-q:a', '6', str(target)], input=grain.astype('<f4').tobytes(), check=True)
        entry = {'sounds': [{'name': f'war_mod:air_raid_siren/{profile}_{index}', 'attenuation_distance': 2048}]}
        # One subtitle per startup / loop, rather than every half second.
        if index == 0: entry['subtitle'] = 'subtitles.war_mod.air_raid_siren'
        sounds[f'air_raid_siren.{profile}.{index}'] = entry
existing = sounds_file.read_text(encoding='utf-8')
marker = '\n  "air_raid_siren.near.0"'
prefix = existing.split(marker)[0].rstrip().rstrip(',') if marker in existing else existing.rstrip()[:-1].rstrip()
entries = {key: value for key, value in sounds.items() if key.startswith('air_raid_siren.')}
sounds_file.write_text(prefix + ',\n' + ',\n'.join('  '+json.dumps(key)+': '+json.dumps(value)
    for key, value in entries.items()) + '\n}\n', encoding='utf-8')
(OUT / 'manifest.json').write_text(json.dumps({'source_sha256': hashlib.sha256(SOURCE.read_bytes()).hexdigest(),
    'source_duration_seconds': len(source)/RATE, 'grain_seconds': .6, 'step_seconds': .5,
    'powered_cycle': [0,29], 'startup': [0,12], 'wind_down': [13,29], 'channels': 1, 'sample_rate': RATE}, indent=2)+'\n')
print('Built 120 mono siren grains with four distance filters.')
