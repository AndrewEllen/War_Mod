package com.andye.warmod.warhead.network;

import com.andye.warmod.warhead.ConventionalDebrisBallistics;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.util.Mth;

/** Combines nearby encoded debris entries into fewer, larger connected fragments. */
final class WarheadDebrisVisualTuner {
    private static final int MAX_PARTS = 48;

    private WarheadDebrisVisualTuner() { }

    static ClientboundWarheadDebrisPayload tune(final ClientboundWarheadDebrisPayload payload,
        final float visualScale, final boolean nuclear) {
        if (payload == null || payload.entries().isEmpty()) return payload;
        int groupSize = nuclear
            ? Mth.clamp(Math.round(2.0F + visualScale * 0.85F), 3, 6)
            : visualScale < 0.55F ? 1 : Mth.clamp(Math.round(1.0F + visualScale), 2, 4);
        if (payload.entries().size() < 2 || groupSize <= 1) {
            return nuclear ? payload : ensureConventionalClearance(payload, visualScale);
        }

        ArrayList<ClientboundWarheadDebrisPayload.Entry> remaining = new ArrayList<>(payload.entries());
        ArrayList<ClientboundWarheadDebrisPayload.Entry> combined = new ArrayList<>();
        while (!remaining.isEmpty() && combined.size() < 320) {
            ClientboundWarheadDebrisPayload.Entry root = remaining.remove(0);
            remaining.sort(Comparator.comparingDouble(entry -> distanceSquared(root, entry)));
            ArrayList<ClientboundWarheadDebrisPayload.Entry> group = new ArrayList<>();
            group.add(root);
            int partCount = root.parts().size();
            while (!remaining.isEmpty() && group.size() < groupSize) {
                ClientboundWarheadDebrisPayload.Entry candidate = remaining.get(0);
                if (partCount + candidate.parts().size() > MAX_PARTS) break;
                if (distanceSquared(root, candidate) > 72.0) break;
                remaining.remove(0);
                group.add(candidate);
                partCount += candidate.parts().size();
            }
            combined.add(combine(group, visualScale, nuclear));
        }
        return new ClientboundWarheadDebrisPayload(payload.impactId(), payload.originX(), payload.originY(),
            payload.originZ(), payload.spawnGameTime(), nuclear, List.copyOf(combined));
    }

    private static ClientboundWarheadDebrisPayload ensureConventionalClearance(
        final ClientboundWarheadDebrisPayload payload, final float visualScale) {
        ArrayList<ClientboundWarheadDebrisPayload.Entry> cleared =
            new ArrayList<>(payload.entries().size());
        for (ClientboundWarheadDebrisPayload.Entry entry : payload.entries()) {
            net.minecraft.world.phys.Vec3 velocity =
                ConventionalDebrisBallistics.ensureClearance(
                    new net.minecraft.world.phys.Vec3(entry.velocityX(), entry.velocityY(),
                        entry.velocityZ()), entry.offsetX(), entry.offsetZ(), visualScale);
            cleared.add(new ClientboundWarheadDebrisPayload.Entry(
                entry.offsetX(), entry.offsetY(), entry.offsetZ(),
                (float) velocity.x, (float) velocity.y, (float) velocity.z,
                entry.spinX(), entry.spinY(), entry.spinZ(), entry.scale(), entry.lifetime(),
                entry.parts()));
        }
        return new ClientboundWarheadDebrisPayload(payload.impactId(), payload.originX(),
            payload.originY(), payload.originZ(), payload.spawnGameTime(), false,
            List.copyOf(cleared));
    }

    private static ClientboundWarheadDebrisPayload.Entry combine(
        final List<ClientboundWarheadDebrisPayload.Entry> group, final float visualScale,
        final boolean nuclear) {
        double weightTotal = 0.0;
        double offsetX = 0.0, offsetY = 0.0, offsetZ = 0.0;
        double velocityX = 0.0, velocityY = 0.0, velocityZ = 0.0;
        double spinX = 0.0, spinY = 0.0, spinZ = 0.0;
        for (ClientboundWarheadDebrisPayload.Entry entry : group) {
            double weight = Math.max(1, entry.parts().size());
            weightTotal += weight;
            offsetX += entry.offsetX() * weight;
            offsetY += entry.offsetY() * weight;
            offsetZ += entry.offsetZ() * weight;
            velocityX += entry.velocityX() * weight;
            velocityY += entry.velocityY() * weight;
            velocityZ += entry.velocityZ() * weight;
            spinX += entry.spinX() * weight;
            spinY += entry.spinY() * weight;
            spinZ += entry.spinZ() * weight;
        }
        offsetX /= weightTotal; offsetY /= weightTotal; offsetZ /= weightTotal;
        velocityX /= weightTotal; velocityY /= weightTotal; velocityZ /= weightTotal;
        spinX /= weightTotal; spinY /= weightTotal; spinZ /= weightTotal;

        ArrayList<ClientboundWarheadDebrisPayload.Part> parts = new ArrayList<>(MAX_PARTS);
        for (ClientboundWarheadDebrisPayload.Entry entry : group) {
            for (ClientboundWarheadDebrisPayload.Part part : entry.parts()) {
                if (parts.size() >= MAX_PARTS) break;
                int x = Mth.clamp((int) Math.round(entry.offsetX() + part.offsetX() - offsetX), -12, 12);
                int y = Mth.clamp((int) Math.round(entry.offsetY() + part.offsetY() - offsetY), -12, 12);
                int z = Mth.clamp((int) Math.round(entry.offsetZ() + part.offsetZ() - offsetZ), -12, 12);
                parts.add(new ClientboundWarheadDebrisPayload.Part(part.blockStateId(), (byte) x, (byte) y, (byte) z));
            }
        }

        double horizontal = Math.sqrt(velocityX * velocityX + velocityZ * velocityZ);
        if (nuclear) {
            // Preserve differences in launch angle after grouping. Scale
            // both axes together if a large chunk would exceed the cap.
            double mass = 1 / Math.sqrt(Math.max(1, parts.size()));
            double strength = Mth.clamp(visualScale / 1.82, 1, 1.96);
            double maximumHorizontal = (0.82 + 0.45 * mass) * strength;
            if (horizontal > maximumHorizontal) {
                double factor = maximumHorizontal / horizontal;
                velocityX *= factor;
                velocityZ *= factor;
                velocityY *= factor;
            }
            double maximumVertical = (0.74 + 0.44 * mass) * strength;
            if (velocityY > maximumVertical) {
                double factor = maximumVertical / velocityY;
                velocityX *= factor;
                velocityZ *= factor;
                velocityY = maximumVertical;
            }
        } else {
            /* Grouping keeps the weighted momentum. Only add the radial component
               required to leave the shared opaque core before it clears. */
            net.minecraft.world.phys.Vec3 cleared =
                ConventionalDebrisBallistics.ensureClearance(
                    new net.minecraft.world.phys.Vec3(velocityX, velocityY, velocityZ),
                    offsetX, offsetZ, visualScale);
            velocityX = cleared.x;
            velocityY = cleared.y;
            velocityZ = cleared.z;
        }
        double spinScale = 1.0 / Math.sqrt(Math.max(1.0, parts.size() / 4.0));
        float scale = Mth.clamp(0.92F + (float) Math.sqrt(parts.size()) * 0.028F
            + Math.min(0.08F, visualScale * 0.018F), 0.92F, 1.15F);
        int lifetime = Mth.clamp(90 + parts.size() * 2, 100, 240);
        return new ClientboundWarheadDebrisPayload.Entry((float) offsetX, (float) offsetY, (float) offsetZ,
            (float) velocityX, (float) velocityY, (float) velocityZ,
            (float) (spinX * spinScale), (float) (spinY * spinScale), (float) (spinZ * spinScale),
            scale, lifetime, List.copyOf(parts));
    }

    private static double distanceSquared(final ClientboundWarheadDebrisPayload.Entry a,
        final ClientboundWarheadDebrisPayload.Entry b) {
        double x = a.offsetX() - b.offsetX();
        double y = a.offsetY() - b.offsetY();
        double z = a.offsetZ() - b.offsetZ();
        return x * x + y * y + z * z;
    }
}
