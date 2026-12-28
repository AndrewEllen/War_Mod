"""Create a local WarMod-Photon.zip from an installed Photon 1.3b pack."""
import argparse
from pathlib import Path
from zipfile import ZipFile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("photon", type=Path, help="Path to photon_v1.3b.zip")
args = parser.parse_args()
target = args.photon.with_name("WarMod-Photon.zip")
translucent = "shaders/program/gbuffers_all_translucent.fsh"
deferred = "shaders/program/d4_deferred_shading.fsh"
properties = "shaders/shaders.properties"
layers = "shaders/program/c1_blend_layers.fsh"
buffers = "shaders/include/buffers.glsl"
clouds = "shaders/include/sky/blocky_clouds.glsl"
water = "shaders/include/misc/distant_water.glsl"


def shader_source(name):
    # Use the same shader bytes on Windows checkouts with automatic CRLF conversion.
    return Path(__file__).with_name(name).read_bytes().replace(b"\r\n", b"\n")


materials = shader_source("blast_materials.glsl")
light = shader_source("blast_light.glsl")


def before(program, marker, code):
    if program.count(marker) != 1:
        parser.error("Expected the unmodified Photon 1.3b program at " + marker.decode())
    return program.replace(marker, code + b"\n" + marker)


def replace_once(program, marker, code):
    if program.count(marker) != 1:
        parser.error("Expected the unmodified Photon 1.3b program at " + marker.decode())
    return program.replace(marker, code)


with ZipFile(args.photon) as src:
    fragment = src.read(translucent)
    shading = src.read(deferred)
    if b"warModBlast" in fragment or b"warModBlast" in shading:
        parser.error("Use the unmodified Photon 1.3b pack")
    fragment = before(fragment, b"void main() {", light + b"""
#if defined WORLD_OVERWORLD && defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
uniform sampler2D colortex18;
#endif
""")
    options = src.read(properties)
    # The Voxy composite can discard or cover the whole translucent buffer
    # over water. Keep depth-tested effects separate until after that resolve.
    # Photon 1.3b ends at attachment 16. Iris 1.11 supports indices up to 31.
    options = before(options, b"blend.gbuffers_entities_translucent.colortex13",
                     b"blend.gbuffers_entities_translucent.colortex17 = ONE ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA\n"
                     b"blend.gbuffers_entities_translucent.colortex19 = ONE ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA")
    targets = before(src.read(buffers), b"const int colortex13Format", b"""
const int colortex19Format = R16F;
const bool colortex19Clear = true;
const vec4 colortex19ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const int colortex17Format = RGBA16F;
const bool colortex17Clear = true;
#ifdef BLOCKY_CLOUDS_LAYER_2
const int colortex18Format = RGBA16F;
#else
const int colortex18Format = RG16F;
#endif
const bool colortex18Clear = false;
const vec4 colortex17ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
""")
    fragment = before(fragment, b"#else\nlayout(location = 0) out vec4 fragment_color;", b"""
#elif defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
layout(location = 0) out vec4 fragment_color;
layout(location = 1) out vec4 warModLayer;
layout(location = 2) out vec4 warModRange;
/* RENDERTARGETS: 13,17,19 */
""")
    # Transparent effects do not write depth. Photon would attenuate a nearby
    # plume using the distance to the sky or water behind it. Carry one
    # alpha-weighted range channel through the same back-to-front blend.
    composite = before(src.read(layers), b"uniform sampler2D colortex13;",
                       b"uniform sampler2D colortex17;\nuniform sampler2D colortex19;")
    composite = before(composite, b"    // Blend fog", b"""
    vec4 effect = texelFetch(colortex17, texel, 0);
    float path = texelFetch(colortex19, texel, 0).r / max(effect.a, 0.0001);
    // Composite each layer through haze up to its weighted depth. A clear
    // sky behind a plume must not impose the full far-plane extinction.
    float fogWeight = clamp(path / clamp(view_distance, 1.0, 8192.0), 0.0, 1.0);
    fogWeight *= mix(1.0, 0.52, smoothstep(280.0, 1750.0, path));
    if (isEyeInWater == 1) fogWeight = 1.0;
""")
    composite = before(composite, b"    fragment_color = fragment_color * fog_transmittance", b"""
    effect.rgb = mix(effect.rgb, effect.rgb * fog_transmittance + effect.a * fog_scattering, fogWeight);
""")
    composite = composite.replace(b"        fragment_color *= analytic_fog[1];", b"""
        effect.rgb = mix(effect.rgb, effect.rgb * analytic_fog[1] + effect.a * analytic_fog[0], fogWeight);
        fragment_color *= analytic_fog[1];""")
    if not composite.rstrip().endswith(b"}"):
        parser.error("Unexpected Photon layer blend")
    composite = composite.rstrip()[:-1] + b"""
    fragment_color = fragment_color * (1.0 - effect.a) + effect.rgb;
#ifdef BLOOMY_FOG
    bloomy_fog = mix(bloomy_fog, 1.0, effect.a * (1.0 - fogWeight));
#endif
}
"""
    water_shader = before(src.read(water), b"vec4 draw_distant_water(",
                          b"#define WAR_MOD_DISTANT_WATER\n" + light)
    water_shader = before(water_shader, b"    return water_color;", b"""
#if defined WORLD_OVERWORLD
    water_color.rgb += blastReflection(direction_world,normal,light_levels.y);
#endif
""")
    fragment = before(fragment, b"    // Get light colors", materials)
    fragment = before(fragment, b"#ifdef SNELLS_WINDOW", b"""
#if defined WORLD_OVERWORLD
        fragment_color.rgb += blastReflection(direction_world,normal,light_levels.y);
#endif
""")
    # Record the first occupied sample in Photon's own march. Both cloud
    # layers keep their own depth, including when viewed from above. This
    # shares the exact wind, edges, jitter and terrain clipping of the sky.
    march = before(src.read(clouds), b"vec4 raymarch_blocky_clouds(", b"float warModFront;")
    march = before(march, b"    vec3 world_dir = world_end_pos", b"    warModFront = 65504.0;")
    march = before(march, b"        distance_sum += distance_to_sample",
                   b"        warModFront = min(warModFront, distance_to_sample);")
    for loc, outputs in [(1, b"0"), (2, b"0,3")]:
        marker = b"/* RENDERTARGETS: " + outputs + b" */"
        shading = replace_once(shading, marker,
            b"layout(location = %d) out vec4 warModCloud;\n" % loc
            + b"/* RENDERTARGETS: " + outputs + b",18 */")
    shading = before(shading, b"    // Sample textures",
                     b"    warModCloud = vec4(65504.0,1.0,65504.0,1.0);")
    shading = before(shading, b"    // Blocky clouds", b"""
#ifndef BLOCKY_CLOUDS
    warModCloud.xy = vec2(min(65504.0,clouds_apparent_distance), clouds_and_aurora.w);
#endif
""")
    shading = before(shading, b"    float new_alpha = sqr(sqr(blocky_clouds.a));", b"""
#ifndef BLOCKY_CLOUDS_LAYER_2
    warModCloud.xy = vec2(warModFront, pow4(blocky_clouds.a));
#else
    warModCloud.zw = vec2(warModFront, pow4(blocky_clouds_l2.a));
#endif
""")
    shading = before(shading, b"    float visibility = pow4(blocky_clouds.a);",
                     b"    warModCloud.xy = vec2(warModFront, pow4(blocky_clouds.a));")
    shading = before(shading, b"void main() {", b"#define WAR_MOD_DEFERRED\n" + light)
    shading = before(shading, b"    } else { // Terrain", b"""
#if defined WORLD_OVERWORLD
        float trans = clouds_and_aurora.w;
#ifdef BLOCKY_CLOUDS
        trans *= blocky_clouds.w;
#endif
        fragment_color += blastSky(direction_world,trans);
#endif
""")
    shading = before(shading, b"        float view_distance = length(position_view);", b"""
#if defined WORLD_OVERWORLD
        fragment_color += blastSurface(position_scene,normal,material.albedo,light_levels.y);
#endif
""")
    with ZipFile(target, "x") as dst:
        for entry in src.infolist():
            if entry.filename == translucent:
                data = fragment
            elif entry.filename == deferred:
                data = shading
            elif entry.filename == properties:
                data = options
            elif entry.filename == buffers:
                data = targets
            elif entry.filename == clouds:
                data = march
            elif entry.filename == layers:
                data = composite
            elif entry.filename == water:
                data = water_shader
            else:
                data = src.read(entry)
            dst.writestr(entry, data)
print(target)
