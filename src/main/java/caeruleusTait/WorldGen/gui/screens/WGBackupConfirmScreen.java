// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.gui.screens;

import caeruleusTait.WorldGen.gui.GUIFactory;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

public class WGBackupConfirmScreen extends Screen {
    private final Runnable onConfirm;
    private final Screen parent;

    private MultiLineLabel multiLineLabel;

    public WGBackupConfirmScreen(Screen _parent, Runnable _onConfirm) {
        super(Component.translatable("world-gen.backup.title"));
        parent = _parent;
        onConfirm = _onConfirm;
    }

    @Override
    protected void init() {
        GUIFactory gf = new GUIFactory(this);

        multiLineLabel = MultiLineLabel.create(font, Component.translatable("world-gen.backup.description"), width - 50);
        int btnVPos = 100 + multiLineLabel.getLineCount() * font.lineHeight;

        final Button btnYES = gf.button(btnVPos, CommonComponents.GUI_PROCEED, this::onAccept, 0, 2);
        final Button btnNO = gf.button(btnVPos, CommonComponents.GUI_CANCEL, this::onClose, 1, 2);

        addRenderableWidget(btnYES);
        addRenderableWidget(btnNO);
    }

    @Override
    public void extractRenderState(@NotNull GuiGraphicsExtractor guiGraphics, int i, int j, float f) {
        guiGraphics.centeredText(this.font, this.title, this.width / 2, 25, 0xFFFFFFFF);
        multiLineLabel.visitLines(TextAlignment.CENTER, width / 2, 70, font.lineHeight, guiGraphics.textRenderer());
        super.extractRenderState(guiGraphics, i, j, f);
    }

    private void onAccept(Button btn) {
        onConfirm.run();
    }

    public void onClose(Button btn) {
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
