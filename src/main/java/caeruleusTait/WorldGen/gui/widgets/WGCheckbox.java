// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.gui.widgets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * A checkbox with a press callback and a programmatic setter.
 * The vanilla {@link net.minecraft.client.gui.components.Checkbox} can no longer be subclassed (private constructor),
 * so this re-implements its look on top of {@link AbstractButton}.
 */
public class WGCheckbox extends AbstractButton {
    private static final Identifier CHECKBOX_SELECTED_HIGHLIGHTED_SPRITE = Identifier.withDefaultNamespace("widget/checkbox_selected_highlighted");
    private static final Identifier CHECKBOX_SELECTED_SPRITE = Identifier.withDefaultNamespace("widget/checkbox_selected");
    private static final Identifier CHECKBOX_HIGHLIGHTED_SPRITE = Identifier.withDefaultNamespace("widget/checkbox_highlighted");
    private static final Identifier CHECKBOX_SPRITE = Identifier.withDefaultNamespace("widget/checkbox");
    private static final int BOX_SIZE = 17;

    public interface OnPress {
        void onPress(WGCheckbox checkbox);
    }

    private final OnPress cb;
    private final boolean showLabel;
    private boolean selected;

    public WGCheckbox(int x, int y, int width, int height, Component component, OnPress onPress, boolean selected) {
        this(x, y, width, height, component, onPress, selected, true);
    }

    public WGCheckbox(int x, int y, int width, int height, Component component, OnPress onPress, boolean selected, boolean showLabel) {
        super(x, y, width, height, component);
        this.cb = onPress;
        this.selected = selected;
        this.showLabel = showLabel;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        selected = !selected;
        if (cb != null) {
            cb.onPress(this);
        }
    }

    public boolean selected() {
        return selected;
    }

    public void setSelected(boolean isSelected) {
        selected = isSelected;
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        Font font = Minecraft.getInstance().font;
        Identifier sprite;
        if (selected) {
            sprite = isFocused() || isHovered() ? CHECKBOX_SELECTED_HIGHLIGHTED_SPRITE : CHECKBOX_SELECTED_SPRITE;
        } else {
            sprite = isFocused() || isHovered() ? CHECKBOX_HIGHLIGHTED_SPRITE : CHECKBOX_SPRITE;
        }
        int boxY = getY() + (height - BOX_SIZE) / 2;
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, getX(), boxY, BOX_SIZE, BOX_SIZE, ARGB.white(this.alpha));
        if (showLabel) {
            int color = active ? 0xFFE0E0E0 : 0xFFA0A0A0;
            graphics.text(font, getMessage(), getX() + BOX_SIZE + 4, getY() + (height - font.lineHeight) / 2 + 1, ARGB.color(this.alpha, color));
        }
    }

    @Override
    public void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, this.createNarrationMessage());
        if (this.active) {
            output.add(
                    NarratedElementType.USAGE,
                    Component.translatable(selected ? "narration.checkbox.usage.focused.uncheck" : "narration.checkbox.usage.focused.check")
            );
        }
    }
}
