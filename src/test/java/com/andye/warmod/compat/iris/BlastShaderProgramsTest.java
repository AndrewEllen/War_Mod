package com.andye.warmod.compat.iris;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class BlastShaderProgramsTest {
    @Test
    void opacityCullingRequiresKnownActiveCloudHeights() {
        var settings = List.of("#define BLOCKY_CLOUDS", "#define BLOCKY_CLOUDS_ALTITUDE 318 // option",
            "#define BLOCKY_CLOUDS_LAYER_2", "#define BLOCKY_CLOUDS_ALTITUDE_2 130");
        assertEquals(130F, BlastShaderPrograms.cloudFloor("Photon", settings));
        assertEquals(318F, BlastShaderPrograms.cloudFloor("Photon", settings.subList(0, 2)));
        assertEquals(0F, BlastShaderPrograms.cloudFloor("Photon", settings.subList(0, 3)));
        assertEquals(0F, BlastShaderPrograms.cloudFloor("Complementary", settings));
        assertEquals(0F, BlastShaderPrograms.cloudFloor("Photon", List.of(
            "#define BLOCKY_CLOUDS", "#define BLOCKY_CLOUDS_ALTITUDE NaN")));
        assertEquals(0F, BlastShaderPrograms.cloudFloor("Photon", List.of(
            "//#define BLOCKY_CLOUDS", "#define BLOCKY_CLOUDS_ALTITUDE 318")));
    }

    private static final String PHOTON = "/program/gbuffers_all_translucent.fsh";
    private static final String TITLE = "// Photon Shader by SixthSurge";
    private static final String ENTITY = "/program/gbuffers_entities.glsl";

    @Test
    void unknownPacksAndReservedTargetsSelectThePortableRenderer() {
        assertNull(BlastShaderPrograms.prepare(Map.of(), ""));
        for (int buffer = 17; buffer <= 19; ++buffer) {
            var occupied = Map.of(PHOTON, List.of(TITLE),
                "/other.glsl", List.of("const int colortex" + buffer + "Format = RGB8;"));
            assertNull(BlastShaderPrograms.prepare(occupied, "blend.gbuffers_entities_translucent.colortex13"));
        }
    }

    @Test
    void stockPhotonCombinesAllStagesAndPreservesExistingBlendOptions() {
        String original = "blend.gbuffers_entities_translucent.colortex13 = original";
        var programs = Map.of(
            PHOTON, List.of(TITLE, "/* RENDERTARGETS: 3,13 */", "void main() {",
                "// Get light colors", "#ifdef SNELLS_WINDOW"),
            "/include/misc/distant_water.glsl", List.of("vec4 draw_distant_water(", "return water_color;"),
            "/include/buffers.glsl", List.of("const bool colortex13Clear = true;"),
            "/program/c1_blend_layers.fsh", List.of("uniform sampler2D colortex13; // rendered translucent layer",
                "// Blend fog", "fragment_color = fragment_color * fog_transmittance + fog_scattering;",
                "fragment_color *= analytic_fog[1];", "fragment_color *= analytic_fog[1];", "}"),
            "/include/sky/blocky_clouds.glsl", List.of("vec4 raymarch_blocky_clouds(",
                "vec3 world_dir = world_end_pos - world_start_pos;", "distance_sum += distance_to_sample * density;"),
            "/program/d4_deferred_shading.fsh", List.of("/* RENDERTARGETS: 0 */", "/* RENDERTARGETS: 0,3 */",
                "void main() {", "// Sample textures", "// Blocky clouds", "float visibility = pow4(blocky_clouds.a);",
                "float new_alpha = sqr(sqr(blocky_clouds.a));", "} else { // Terrain",
                "float view_distance = length(position_view);"));
        var plan = BlastShaderPrograms.prepare(programs, original);
        assertEquals("Photon", plan.profile());
        assertEquals(programs.keySet(), plan.edits().keySet());
        assertTrue(plan.properties().endsWith(original));
        assertTrue(plan.properties().contains("colortex17 = ONE ONE_MINUS_SRC_ALPHA"));
        assertTrue(plan.properties().contains("colortex19 = ONE ONE_MINUS_SRC_ALPHA"));
        assertTrue(plan.edits().get(PHOTON).get(3).contains("warModRange = vec4(min(rangeToParticle"));
        assertNull(BlastShaderPrograms.prepare(programs, plan.properties()));
    }

    @Test
    void customPhotonIsRecognizedByItsCompleteProgramWithoutDuplicateLighting() {
        var custom = Map.of(PHOTON, List.of(TITLE, "uniform vec4 warModBlast;",
            "warModRange = vec4(min(rangeToParticle,8192.0)*a,0.0,0.0,a);"),
            "/program/c1_blend_layers.fsh", List.of("texelFetch(colortex17, texel, 0)"));
        assertNull(BlastShaderPrograms.prepare(custom, ""));
        String blend = "blend.gbuffers_entities_translucent.colortex19 = ONE ONE_MINUS_SRC_ALPHA";
        var plan = BlastShaderPrograms.prepare(custom, blend);
        assertTrue(plan.edits().isEmpty());
        assertEquals(blend, plan.properties());
    }

    @Test
    void complementaryReusesSharedMaterialsAndLeavesSourceAndOptionsAlone() {
        var source = complementary(List.of("flat in int mat;", "/* DRAWBUFFERS:03 */"));
        var plan = BlastShaderPrograms.prepare(source, "custom_option=true");
        assertEquals("Complementary", plan.profile());
        assertEquals("custom_option=true", plan.properties());
        assertEquals(3, plan.edits().size());
        String particles = plan.edits().get(ENTITY).get(2);
        assertTrue(particles.contains("warModNoise"));
        assertTrue(particles.contains("tag == 15"));
        assertFalse(particles.contains("// WAR_MOD_PARTICLE"));
        assertEquals("float alphaCheck = color.a;", source.get(ENTITY).get(2));
        assertEquals(plan, BlastShaderPrograms.prepare(source, "custom_option=true"));
    }

    @Test
    void missingOrAmbiguousFinalAnchorCannotPublishAPartialPlan() {
        for (var lines : List.of(List.of("flat in int mat;"),
                List.of("flat in int mat;", "/* DRAWBUFFERS:03 */", "/* DRAWBUFFERS:03 */"))) {
            var source = complementary(lines);
            assertThrows(IllegalArgumentException.class, () -> BlastShaderPrograms.prepare(source, ""));
            assertEquals("in vec2 texCoord;", source.get(ENTITY).get(1));
        }
    }

    private static Map<String, List<String>> complementary(List<String> water) {
        return Map.of(ENTITY, List.of("// Complementary Shaders by EminGT", "in vec2 texCoord;",
                    "float alphaCheck = color.a;"),
                "/world0/gbuffers_entities_translucent.fsh", List.of("#define GBUFFERS_ENTITIES_TRANSLUCENT"),
                "/program/deferred1.glsl", List.of("noperspective in vec2 texCoord;", "if (z0 < 1.0) {",
                    "waterRefColor = color.rgb;", "waterRefColor = color.rgb;", "skyFade = 1.0;",
                    "#ifdef SKY_EFFECT_REFLECTION_TRANSLUCENT"),
                "/program/gbuffers_water.glsl", water);
    }
}
