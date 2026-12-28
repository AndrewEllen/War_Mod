package com.andye.warmod.mixin.client;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.Platform;
import org.lwjgl.system.windows.User32;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Configure the hidden GLFW window before Minecraft ever shows it. */
@Mixin(Window.class)
public abstract class BackgroundReviewWindowMixin {
    @Shadow private int windowedX;
    @Shadow private int windowedY;
    @Shadow private int x;
    @Shadow private int y;
    @Shadow private boolean focused;
    @Shadow @org.spongepowered.asm.mixin.Final private long handle;

    @Inject(method = "createGlfwWindow", at = @At(value = "INVOKE",
        target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"))
    private static void warMod$createUnfocusedReviewWindow(final CallbackInfoReturnable<Long> ci) {
        if (!Boolean.getBoolean("war_mod.backgroundReview")) return;
        GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, GLFW.GLFW_FALSE);
    }

    @Inject(method = "<init>", at = @At(value = "INVOKE",
        target = "Lcom/mojang/blaze3d/platform/Window;setMode()V"))
    private void warMod$positionReviewWindowBeforeShow(final CallbackInfo ci) {
        if (!Boolean.getBoolean("war_mod.backgroundReview")) return;
        windowedX = x = Integer.getInteger("war_mod.reviewX", 2000);
        windowedY = y = Integer.getInteger("war_mod.reviewY", 80);
        focused = false;
        if (Platform.get() == Platform.WINDOWS) {
            long nativeWindow = GLFWNativeWin32.glfwGetWin32Window(handle);
            long style = User32.GetWindowLongPtr(nativeWindow, User32.GWL_EXSTYLE);
            User32.SetWindowLongPtr(null, nativeWindow, User32.GWL_EXSTYLE, style | User32.WS_EX_NOACTIVATE);
        }
    }
}
