package com.andye.warmod.warhead;

/** Compact detached copy of a block-state palette and its packed indices. */
final class WarheadPackedSection {
    private final int sectionY;
    private final int[] paletteStateIds;
    private final int bitsPerEntry;
    private final long[] storage;

    WarheadPackedSection(int sectionY, int[] paletteStateIds, int bitsPerEntry, long[] storage) {
        this(sectionY, paletteStateIds, bitsPerEntry, storage, false);
    }

    /** Only for newly allocated arrays from the bulk copier, never live paletted storage. */
    static WarheadPackedSection takeOwnership(int sectionY, int[] palette, int bits, long[] words) {
        return new WarheadPackedSection(sectionY, palette, bits, words, true);
    }

    private WarheadPackedSection(int sectionY, int[] paletteStateIds, int bitsPerEntry,
        long[] storage, boolean owned) {
        if (paletteStateIds == null || paletteStateIds.length == 0
            || bitsPerEntry < 0 || bitsPerEntry > 32 || storage == null) {
            throw new IllegalArgumentException("Malformed packed warhead section");
        }
        if (bitsPerEntry == 0 && storage.length != 0) {
            throw new IllegalArgumentException("Uniform packed section has storage");
        }
        if (bitsPerEntry > 0) {
            int valuesPerLong = 64 / bitsPerEntry;
            int requiredLongs = (4_096 + valuesPerLong - 1) / valuesPerLong;
            if (storage.length != requiredLongs) {
                throw new IllegalArgumentException("Packed section storage length "
                    + storage.length + " != " + requiredLongs);
            }
        }
        this.sectionY = sectionY;
        this.bitsPerEntry = bitsPerEntry;
        this.paletteStateIds = owned ? paletteStateIds : paletteStateIds.clone();
        this.storage = owned ? storage : storage.clone();
    }

    int sectionY() { return sectionY; }
    int bitsPerEntry() { return bitsPerEntry; }

    boolean mayContainVertical(WarheadStateMetadata metadata) {
        for (int state : paletteStateIds)
            if (metadata.relevantVertical(state)) return true;
        return false;
    }

    int stateId(final int localX, final int localY, final int localZ) {
        if ((localX | localY | localZ) < 0 || localX > 15 || localY > 15 || localZ > 15) {
            throw new IndexOutOfBoundsException("Packed section coordinate outside 0..15");
        }
        if (bitsPerEntry == 0 || storage.length == 0) return paletteStateIds[0];
        int index = (localY << 4 | localZ) << 4 | localX;
        int valuesPerLong = 64 / bitsPerEntry;
        int cell = index / valuesPerLong;
        int bit = (index - cell * valuesPerLong) * bitsPerEntry;
        int paletteIndex = (int)(storage[cell] >>> bit
            & (1L << bitsPerEntry) - 1L);
        if (paletteIndex < 0 || paletteIndex >= paletteStateIds.length) {
            throw new IllegalStateException("Packed section palette index " + paletteIndex
                + " outside palette size " + paletteStateIds.length);
        }
        return paletteStateIds[paletteIndex];
    }

    long estimatedBytes() {
        return 48L + (long)paletteStateIds.length * Integer.BYTES
            + (long)storage.length * Long.BYTES;
    }

    public int[] paletteStateIds() { return paletteStateIds.clone(); }
    public long[] storage() { return storage.clone(); }
}
