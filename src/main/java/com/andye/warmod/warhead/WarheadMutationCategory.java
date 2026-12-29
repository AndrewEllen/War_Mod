package com.andye.warmod.warhead;

/** Semantic owner of a prepared mutation, retained through commit diagnostics. */
public enum WarheadMutationCategory {
    CRATER_EXCAVATION,
    CRATER_SHELL,
    CRATER_CLEANUP,
    SURFACE,
    VEGETATION,
    STRUCTURE,
    DECORATION,
    OTHER;

    private static final WarheadMutationCategory[] BY_ID = values();

    byte wireId() {
        return (byte)ordinal();
    }

    static WarheadMutationCategory fromWireId(final byte id) {
        int index = Byte.toUnsignedInt(id);
        if (index >= BY_ID.length) {
            throw new IllegalArgumentException("Unknown mutation category " + index);
        }
        return BY_ID[index];
    }
}
