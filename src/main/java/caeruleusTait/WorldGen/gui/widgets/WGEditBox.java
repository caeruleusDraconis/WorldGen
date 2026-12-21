// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.gui.widgets;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.function.Predicate;

/**
 * An EditBox that rejects typed input not matching a filter (vanilla removed EditBox.setFilter).
 */
public class WGEditBox extends EditBox {
    private Predicate<String> filter = s -> true;

    public WGEditBox(Font font, int x, int y, int width, int height, Component narration) {
        super(font, x, y, width, height, narration);
    }

    public void setFilter(Predicate<String> filter) {
        this.filter = filter;
    }

    @Override
    public void insertText(String input) {
        final String oldValue = getValue();
        final int oldCursor = getCursorPosition();
        super.insertText(input);
        if (!filter.test(getValue())) {
            setValue(oldValue);
            setCursorPosition(oldCursor);
            setHighlightPos(oldCursor);
        }
    }
}
