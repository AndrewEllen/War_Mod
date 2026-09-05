package com.andye.warmod.civildefence.client;

import com.andye.warmod.civildefence.WirelessConfigPayload;
import com.andye.warmod.civildefence.WirelessFrequency;
import com.andye.warmod.client.gui.WarModUiText;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class WirelessFrequencyScreen extends Screen {
    private final WirelessConfigPayload config;
    private EditBox frequency;
    private Button apply;
    private String draft;
    private int left, top;
    public WirelessFrequencyScreen(WirelessConfigPayload config) {
        super(Component.literal("Wireless Redstone"));
        this.config = config;
        this.draft = config.frequency();
    }
    @Override protected void init() {
        left = (width - 280) / 2; top = (height - 170) / 2;
        frequency = addRenderableWidget(new EditBox(font, left + 18, top + 66, 244, 22, Component.literal("Frequency")));
        frequency.setMaxLength(WirelessFrequency.MAX_LENGTH);
        frequency.setValue(draft);
        apply = addRenderableWidget(Button.builder(Component.literal("Apply"), button -> {
            ClientPlayNetworking.send(new WirelessConfigPayload(config.pos(), WirelessFrequency.normalize(frequency.getValue()), config.receiver()));
            onClose();
        }).bounds(left + 144, top + 130, 118, 22).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button -> onClose()).bounds(left + 18, top + 130, 118, 22).build());
        frequency.setResponder(value -> { draft = value; validate(); });
        validate();
        setInitialFocus(frequency);
    }
    private void validate() {
        try { WirelessFrequency.normalize(frequency.getValue()); apply.active = true; }
        catch (IllegalArgumentException ignored) { apply.active = false; }
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        WarModUiText.frame(graphics, left, top, 280, 170);
        WarModUiText.text(graphics, font, title, left + 18, top + 14, WarModUiText.TEXT);
        WarModUiText.text(graphics, font, Component.literal(config.receiver() ? "Receiver • dish" : "Sender • antenna"), left + 18, top + 34, WarModUiText.TEXT);
        WarModUiText.text(graphics, font, Component.literal("Frequency (whole number)"), left + 18, top + 52, WarModUiText.TEXT);
        WarModUiText.text(graphics, font, Component.literal("Matching numbers connect in this dimension."), left + 18, top + 97, WarModUiText.TEXT);
        WarModUiText.text(graphics, font, Component.literal("Shift-right-click the block to change mode."), left + 18, top + 111, WarModUiText.TEXT);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean isInGameUi() { return true; }
}
