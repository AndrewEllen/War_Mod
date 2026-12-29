package com.andye.warmod.compat.iris;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Match the programs that are actually in use, independently of ZIP names.
 * Each edit is attached to a line in Iris's option-resolved include graph.
 * This preserves include indices, pack options and all other rendering stages.
 */
final class BlastShaderPrograms {
    private static final String TRANSLUCENT = "/program/gbuffers_all_translucent.fsh";
    private static final String ENTITIES = "/program/gbuffers_entities.glsl";
    private final Map<String, List<String>> sources;
    private final Map<String, Map<Integer, String>> edits = new HashMap<>();

    record Plan(String profile, Map<String, Map<Integer, String>> edits, String properties) {}

    private BlastShaderPrograms(Map<String, List<String>> sources) {
        this.sources = sources;
    }

    static Plan prepare(Map<String, List<String>> sources, String properties) {
        var programs = new BlastShaderPrograms(sources);
        if (programs.has(TRANSLUCENT, "Photon Shader by SixthSurge")) {
            if (programs.has(TRANSLUCENT, "uniform vec4 warModBlast;")) {
                if (programs.has(TRANSLUCENT, "warModRange = vec4(min(rangeToParticle")
                        && programs.has("/program/c1_blend_layers.fsh", "texelFetch(colortex17")
                        && properties.contains("blend.gbuffers_entities_translucent.colortex19")) {
                    return new Plan("existing Photon integration", Map.of(), properties);
                }
                return null;
            }
            return programs.photon(properties);
        }
        if (programs.has(ENTITIES, "Complementary Shaders by EminGT")
                && !programs.has(ENTITIES, "warModBlast")
                && programs.has("/world0/gbuffers_entities_translucent.fsh", "GBUFFERS_ENTITIES_TRANSLUCENT")) {
            return programs.complementary(properties);
        }
        return null;
    }

    /** Only a verified, option-resolved Photon cloud deck gives us a bound on
     * the nearest sky occluder. Leave other profiles entirely on the GPU. */
    static float cloudFloor(String profile, List<String> settings) {
        if (!"Photon".equals(profile) || settings == null) return 0;
        boolean blocks = false, second = false;
        float low = 0, high = 0;
        for (String line : settings) {
            String option = line.strip();
            if (!option.startsWith("#define BLOCKY_CLOUDS")) continue;
            String[] words = option.split("\\s+");
            switch (words[1]) {
                case "BLOCKY_CLOUDS" -> blocks = true;
                case "BLOCKY_CLOUDS_LAYER_2" -> second = true;
                case "BLOCKY_CLOUDS_ALTITUDE" -> low = altitude(words);
                case "BLOCKY_CLOUDS_ALTITUDE_2" -> high = altitude(words);
                default -> { }
            }
        }
        return !blocks ? 0 : second ? Math.min(low, high) : low;
    }

    private static float altitude(String[] words) {
        if (words.length < 3) return 0;
        try {
            float y = Float.parseFloat(words[2]);
            return y >= 64 && y <= 320 ? y : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private boolean has(String name, String token) {
        var lines = sources.get(name);
        return lines != null && lines.stream().anyMatch(s -> s.contains(token));
    }

    private Program program(String name) {
        var lines = sources.get(name);
        if (lines == null) throw new IllegalArgumentException("Missing " + name);
        return new Program(name, lines, edits.computeIfAbsent(name, key -> new HashMap<>()));
    }

    private record Program(String name, List<String> lines, Map<Integer, String> edits) {
        void before(String marker, String code) {
            insert(marker, code, false, 1);
        }

        void after(String marker, String code) {
            insert(marker, code, true, 1);
        }

        void insert(String marker, String code, boolean after, int expected) {
            int count = 0;
            for (int i = 0; i < lines.size(); i++) {
                String original = lines.get(i);
                if (!original.strip().equals(marker)) continue;
                String line = edits.getOrDefault(i, original);
                edits.put(i, after ? line + "\n" + code : code + "\n" + line);
                count++;
            }
            if (count != expected) throw new IllegalArgumentException(name + " expected " + expected
                + " matches for " + marker + ", got " + count);
        }
    }

    private static String shader(String name) {
        String root = name.equals("blast_particle") ? "shaders/include/" : "iris/";
        try (var input = BlastShaderPrograms.class.getResourceAsStream("/assets/war_mod/" + root + name + ".glsl")) {
            if (input == null) throw new IllegalStateException("Missing shader " + name);
            String source = new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").stripTrailing();
            return name.equals("blast_materials") ? source.replace("// WAR_MOD_PARTICLE", shader("blast_particle")) : source;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private Plan photon(String properties) {
        String blend = "blend.gbuffers_entities_translucent.colortex13";
        if (!properties.contains(blend) || properties.indexOf(blend) != properties.lastIndexOf(blend)
                || properties.contains("blend.gbuffers_entities_translucent.colortex17")
                || properties.contains("blend.gbuffers_entities_translucent.colortex18")
                || properties.contains("blend.gbuffers_entities_translucent.colortex19")
                || sources.values().stream().flatMap(List::stream)
                    .anyMatch(line -> line.contains("colortex17Format") || line.contains("colortex18Format")
                        || line.contains("colortex19Format"))) return null;
        var translucent = program(TRANSLUCENT);
        String light = shader("blast_light");
        translucent.after("/* RENDERTARGETS: 3,13 */", """
            #elif defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
            layout(location = 0) out vec4 fragment_color;
            layout(location = 1) out vec4 warModLayer;
            layout(location = 2) out vec4 warModRange;
            /* RENDERTARGETS: 13,17,19 */""");
        translucent.before("void main() {", light + """

            #if defined WORLD_OVERWORLD && defined PROGRAM_GBUFFERS_ENTITIES_TRANSLUCENT
            uniform sampler2D colortex18;
            #endif""");
        translucent.before("// Get light colors", shader("blast_materials"));
        translucent.before("#ifdef SNELLS_WINDOW", """
            #if defined WORLD_OVERWORLD
                fragment_color.rgb += blastReflection(direction_world,normal,light_levels.y);
            #endif""");
        var water = program("/include/misc/distant_water.glsl");
        water.before("vec4 draw_distant_water(", "#define WAR_MOD_DISTANT_WATER\n" + light);
        water.before("return water_color;", """
            #if defined WORLD_OVERWORLD
                water_color.rgb += blastReflection(direction_world,normal,light_levels.y);
            #endif""");

        // Use distinct colour, cloud and weighted-range targets. Do not write
        // depth for smoke, or use the depth of the lake bed to fog a plume.
        program("/include/buffers.glsl").before("const bool colortex13Clear = true;", shader("photon_targets"));
        var layers = program("/program/c1_blend_layers.fsh");
        layers.before("uniform sampler2D colortex13; // rendered translucent layer",
            "uniform sampler2D colortex17;\nuniform sampler2D colortex19;");
        layers.before("// Blend fog", """
                vec4 effect = texelFetch(colortex17, texel, 0);
                float path = texelFetch(colortex19, texel, 0).r / max(effect.a, 0.0001);
                float fogWeight = clamp(path / clamp(view_distance, 1.0, 8192.0), 0.0, 1.0);
                fogWeight *= mix(1.0, 0.52, smoothstep(280.0, 1750.0, path));
                if (isEyeInWater == 1) fogWeight = 1.0;""");
        layers.before("fragment_color = fragment_color * fog_transmittance + fog_scattering;",
            "effect.rgb = mix(effect.rgb, effect.rgb * fog_transmittance + effect.a * fog_scattering, fogWeight);");
        layers.insert("fragment_color *= analytic_fog[1];",
            "effect.rgb = mix(effect.rgb, effect.rgb * analytic_fog[1] + effect.a * analytic_fog[0], fogWeight);",
            false, 2);
        int last = layers.lines().size() - 1;
        if (!layers.lines().get(last).strip().equals("}")) return null;
        layers.edits().put(last, """
                fragment_color = fragment_color * (1.0 - effect.a) + effect.rgb;
            #ifdef BLOOMY_FOG
                bloomy_fog = mix(bloomy_fog, 1.0, effect.a * (1.0 - fogWeight));
            #endif
            }""");

        var clouds = program("/include/sky/blocky_clouds.glsl");
        clouds.before("vec4 raymarch_blocky_clouds(", "float warModFront;");
        clouds.before("vec3 world_dir = world_end_pos - world_start_pos;", "warModFront = 65504.0;");
        clouds.before("distance_sum += distance_to_sample * density;",
            "warModFront = min(warModFront, distance_to_sample);");
        var deferred = program("/program/d4_deferred_shading.fsh");
        for (int i = 0; i < deferred.lines().size(); i++) {
            String directive = deferred.lines().get(i).strip();
            if (!directive.equals("/* RENDERTARGETS: 0 */") && !directive.equals("/* RENDERTARGETS: 0,3 */")) continue;
            int location = directive.contains(",3") ? 2 : 1;
            deferred.edits().put(i, "layout(location = " + location + ") out vec4 warModCloud;\n"
                + directive.replace(" */", ",18 */"));
        }
        if (deferred.edits().size() != 2) return null;
        deferred.before("void main() {", "#define WAR_MOD_DEFERRED\n" + light);
        deferred.before("// Sample textures", "warModCloud = vec4(65504.0,1.0,65504.0,1.0);");
        deferred.before("// Blocky clouds", """
            #ifndef BLOCKY_CLOUDS
                warModCloud.xy = vec2(min(65504.0,clouds_apparent_distance), clouds_and_aurora.w);
            #endif""");
        deferred.before("float visibility = pow4(blocky_clouds.a);",
            "warModCloud.xy = vec2(warModFront, pow4(blocky_clouds.a));");
        deferred.before("float new_alpha = sqr(sqr(blocky_clouds.a));", """
            #ifndef BLOCKY_CLOUDS_LAYER_2
                warModCloud.xy = vec2(warModFront, pow4(blocky_clouds.a));
            #else
                warModCloud.zw = vec2(warModFront, pow4(blocky_clouds_l2.a));
            #endif""");
        deferred.before("} else { // Terrain", """
            #if defined WORLD_OVERWORLD
                float trans = clouds_and_aurora.w;
            #ifdef BLOCKY_CLOUDS
                trans *= blocky_clouds.w;
            #endif
                fragment_color += blastSky(direction_world,trans);
            #endif""");
        deferred.before("float view_distance = length(position_view);", """
            #if defined WORLD_OVERWORLD
                fragment_color += blastSurface(position_scene,normal,material.albedo,light_levels.y);
            #endif""");
        String mode = " = ONE ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA\n";
        return new Plan("Photon", edits, properties.replace(blend,
            "blend.gbuffers_entities_translucent.colortex17" + mode
            + "blend.gbuffers_entities_translucent.colortex19" + mode + blend));
    }

    private Plan complementary(String properties) {
        var entities = program(ENTITIES);
        var deferred = program("/program/deferred1.glsl");
        var water = program("/program/gbuffers_water.glsl");
        String light = "#define WAR_MOD_COMPLEMENTARY\n" + shader("blast_light");
        entities.before("float alphaCheck = color.a;", shader("blast_materials"));
        entities.before("in vec2 texCoord;", light);

        // The pack stores colour and reflection data on separate targets.
        // Illuminate both before its fog, temporal filtering and tonemapping.
        deferred.after("noperspective in vec2 texCoord;", "#define WAR_MOD_DEFERRED\n" + light);
        deferred.before("if (z0 < 1.0) {", "bool warModSky = false;");
        deferred.after("skyFade = 1.0;", "warModSky = true;");
        deferred.insert("waterRefColor = color.rgb;", """
            #ifdef OVERWORLD
                if (warModBlast.w > 0.0) {
                    vec3 face = cross(dFdx(playerPos), dFdy(playerPos));
                    face /= max(length(face), 0.000001);
                    if (dot(face,playerPos) > 0.0) face = -face;
                    float openness = 1.0 - clamp(isEyeInCave,0.0,1.0);
                    vec3 base = clamp(color.rgb*1.6 + vec3(0.18),vec3(0.0),vec3(1.0));
                    color.rgb += blastSurface(playerPos,face,base,openness) * 0.85;
                }
            #endif""", false, 2);
        deferred.before("#ifdef SKY_EFFECT_REFLECTION_TRANSLUCENT", """
            #ifdef OVERWORLD
                if (warModSky) {
                    vec3 ray = mat3(gbufferModelViewInverse) * nViewPos;
                    color.rgb += 0.75 * blastSky(ray,1.0-clouds.a);
                }
            #endif""");
        water.before("flat in int mat;", "#define WAR_MOD_WATER\n" + light);
        water.before("/* DRAWBUFFERS:03 */", """
            #ifdef OVERWORLD
                if (mat == 32000 && warModBlast.w > 0.0) {
                    mat3 toWorld = mat3(gbufferModelViewInverse);
                    color.rgb += blastReflection(toWorld*nViewPos, toWorld*normalM, lmCoord.y) * 0.7;
                }
            #endif""");
        return new Plan("Complementary", edits, properties);
    }
}
