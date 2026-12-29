package com.andye.warmod.mixin.client;

import com.andye.warmod.compat.iris.BlastShaderPack;
import com.andye.warmod.compat.iris.IrisBlastBridge;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.Optional;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.include.IncludeGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Run once per load, after options, before Iris expands includes or parses blend state. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shaderpack.ShaderPack", remap = false)
public abstract class IrisShaderPackMixin implements BlastShaderPack {
    @Unique private boolean warMod$materials;
    @Unique private float warMod$floor;
    @Override public float warMod$cloudFloor() { return warMod$floor; }
    @Unique private IrisBlastBridge.Result warMod$programs;

    @Override
    public boolean warMod$hasBlastMaterials() {
        return warMod$materials;
    }

    @ModifyExpressionValue(
        method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/ShaderPack;loadProperties(Ljava/nio/file/Path;Ljava/lang/String;)Ljava/util/Optional;"),
        require = 0, remap = false)
    private Optional<String> warMod$compileEffects(Optional<String> properties) {
        warMod$programs = IrisBlastBridge.prepare((ShaderPack)(Object)this, properties);
        return warMod$programs == null ? properties : warMod$programs.properties();
    }

    @ModifyArg(
        method = "<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V",
        at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shaderpack/include/IncludeProcessor;<init>(Lnet/irisshaders/iris/shaderpack/include/IncludeGraph;)V"),
        index = 0, require = 0, remap = false)
    private IncludeGraph warMod$providePrograms(IncludeGraph graph) {
        if (warMod$programs == null) return graph;
        var result = warMod$programs;
        warMod$programs = null;
        warMod$materials = true;
        warMod$floor = result.cloudFloor();
        return result.graph();
    }
}
