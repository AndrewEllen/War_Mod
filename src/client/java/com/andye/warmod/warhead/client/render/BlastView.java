package com.andye.warmod.warhead.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Four side planes in impact-local coordinates. Long-range rendering scales
 * the entire effect about the eye, so near/far distances would be wrong here.
 */
final class BlastView {
    private final Vector4f left, right, top, bottom;
    final Matrix4f clip;
    final Vec3 origin;

    BlastView(Matrix4f clip) {
        this.clip = clip;
        origin = Vec3.ZERO;
        left = clip.frustumPlane(Matrix4f.PLANE_NX, new Vector4f());
        right = clip.frustumPlane(Matrix4f.PLANE_PX, new Vector4f());
        top = clip.frustumPlane(Matrix4f.PLANE_PY, new Vector4f());
        bottom = clip.frustumPlane(Matrix4f.PLANE_NY, new Vector4f());
    }

    private BlastView(BlastView parent, Vec3 offset) {
        clip = parent.clip;
        origin = parent.origin.add(offset);
        left = translated(parent.left, offset);
        right = translated(parent.right, offset);
        top = translated(parent.top, offset);
        bottom = translated(parent.bottom, offset);
    }

    BlastView at(Vec3 relativeCenter) {
        return new BlastView(this, relativeCenter);
    }

    private static Vector4f translated(Vector4f plane, Vec3 offset) {
        return new Vector4f(plane.x, plane.y, plane.z, (float) (plane.w +
            plane.x * offset.x + plane.y * offset.y + plane.z * offset.z));
    }

    boolean visible(float x, float y, float z, float radius) {
        return left.dot(x, y, z, 1) >= -radius && right.dot(x, y, z, 1) >= -radius
            && top.dot(x, y, z, 1) >= -radius && bottom.dot(x, y, z, 1) >= -radius;
    }
}
