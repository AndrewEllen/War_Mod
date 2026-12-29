package com.andye.warmod.compat.iris;

import com.andye.warmod.WarMod;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.include.IncludeGraph;
import net.irisshaders.iris.shaderpack.transform.line.LineTransform;

/** Isolate optional Iris types from the renderer and the dedicated server. */
public final class IrisBlastBridge {
    private static final LineTransform UNCHANGED = (index, line) -> line;
    public record Result(IncludeGraph graph, Optional<String> properties, float cloudFloor) {}

    private IrisBlastBridge() {}

    public static Result prepare(ShaderPack pack, Optional<String> properties) {
        try {
            var graph = pack.getShaderPackOptions().getIncludes();
            var sources = new HashMap<String, List<String>>();
            graph.getNodes().forEach((path, file) -> sources.put(path.getPathString(), file.getLines()));
            var plan = BlastShaderPrograms.prepare(sources, properties.orElse(""));
            if (plan != null) {
                // IncludeGraph.map returns a new graph. Publish it together with
                // its blend directives only when every stage was matched.
                var compiled = plan.edits().isEmpty() ? graph : graph.map(path -> {
                    var edits = plan.edits().get(path.getPathString());
                    return edits == null ? UNCHANGED : (index, line) -> edits.getOrDefault(index, line);
                });
                WarMod.LOGGER.info("War Mod blast rendering via Iris: {}", plan.profile());
                float floor = BlastShaderPrograms.cloudFloor(plan.profile(), sources.get("/settings.glsl"));
                return new Result(compiled, Optional.of(plan.properties()), floor);
            }
        } catch (RuntimeException | LinkageError error) {
            WarMod.LOGGER.warn("Skipping unsupported Iris blast program layout: {}", error.toString());
        }
        WarMod.LOGGER.info("War Mod blast rendering via portable materials and scene lighting");
        return null;
    }
}
