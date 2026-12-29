package com.andye.warmod.warhead;

public interface WarheadChunkRevisionAccess {
    /** Unlike the local edit counter, this changes on unload and reload. */
    long war_mod$getChunkIncarnation();

    long war_mod$getChunkRevision();

    long war_mod$getSectionRevision(int sectionY);

    void war_mod$markBulkSectionChanged(int sectionY);
}
