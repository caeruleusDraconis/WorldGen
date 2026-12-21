// Copyright 2022 - 2022, Caeruleus Draconis and Taiterio
// SPDX-License-Identifier: Apache-2.0

package caeruleusTait.WorldGen.mixin;

import caeruleusTait.WorldGen.gui.screens.WGConfigScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SelectWorldScreen.class)
public abstract class SelectWorldScreenMixin extends Screen {
    @Unique
    private static final int WG_BUTTON_WIDTH = 72;

    @Unique
    private @Nullable Button worldGenButton = null;

    @Shadow
    private @Nullable WorldSelectionList list;

    @Shadow
    private @Nullable Button playWorldButton;

    @Shadow
    protected @Nullable EditBox searchBox;

    protected SelectWorldScreenMixin(Component title) {
        super(title);
    }

    // The footer is full since 1.20.5, so the button goes right of the search box in the header
    @Unique
    private int worldGenButtonX() {
        int x = searchBox != null ? searchBox.getRight() + 4 : this.width / 2 + 104;
        return Math.min(x, this.width - WG_BUTTON_WIDTH - 4);
    }

    @Unique
    private int worldGenButtonY() {
        return searchBox != null ? searchBox.getY() : 22;
    }

    // Main Work Mixins
    @Inject(method = "init", at = @At("TAIL"))
    private void worldGen$postInit(CallbackInfo info) {
        SelectWorldScreen screen = (SelectWorldScreen) (Object) this;
        worldGenButton = Button.builder(Component.translatable("world-gen.world-gen"), button -> {
                    if (list == null) {
                        return;
                    }
                    list.getSelectedOpt().ifPresent(worldListEntry -> {
                        this.minecraft.setScreenAndShow(new GenericMessageScreen(Component.translatable("selectWorld.data_read")));
                        final LevelSummary summary = worldListEntry.getLevelSummary();
                        final WGConfigScreen wgConfigScreen = new WGConfigScreen(screen, summary.getLevelId());
                        this.minecraft.gui.setScreen(wgConfigScreen);
                    });
                })
                .pos(worldGenButtonX(), worldGenButtonY())
                .size(WG_BUTTON_WIDTH, 20)
                .build();
        worldGenButton.active = playWorldButton != null && playWorldButton.active;
        this.addRenderableWidget(worldGenButton);
    }

    @Inject(method = "repositionElements", at = @At("TAIL"))
    private void worldGen$reposition(CallbackInfo info) {
        if (worldGenButton != null) {
            worldGenButton.setPosition(worldGenButtonX(), worldGenButtonY());
        }
    }

    @Inject(method = "updateButtonStatus", at = @At("TAIL"))
    private void worldGen$updateButtonStatus(@Nullable LevelSummary summary, CallbackInfo info) {
        if (worldGenButton != null) {
            worldGenButton.active = summary != null && playWorldButton != null && playWorldButton.active;
        }
    }
}
