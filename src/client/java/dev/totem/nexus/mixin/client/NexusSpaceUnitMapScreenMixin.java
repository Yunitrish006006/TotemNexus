package dev.totem.nexus.mixin.client;

import dev.totem.nexus.client.NexusSpaceUnitMapScreen;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


@Mixin(NexusSpaceUnitMapScreen.class)
public abstract class NexusSpaceUnitMapScreenMixin {
    @Shadow
    private SpaceUnitMapPayload payload;

    @Shadow
    private SpaceUnitMapPayload.Entry selectedEntry() {
        throw new AssertionError();
    }

    @Shadow
    private int panelX() {
        throw new AssertionError();
    }

    @Shadow
    private int panelY() {
        throw new AssertionError();
    }

    @Shadow
    private int panelHeight() {
        throw new AssertionError();
    }

    @Shadow
    private int firstFooterButtonX() {
        throw new AssertionError();
    }

    @Shadow
    private String trimToWidth(String value, int width) {
        throw new AssertionError();
    }

    @Inject(method = "drawFooter", at = @At("TAIL"))
    private void totem$drawCatalystQuote(
            GuiGraphicsExtractor extractor,
            int mouseX,
            int mouseY,
            CallbackInfo ci
    ) {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || selected.baseAmethystCost() <= 0) {
            return;
        }

        int x = panelX() + 12;
        int y = panelY() + panelHeight() - 46 + 27;
        int width = Math.max(36, firstFooterButtonX() - x - 8);
        String text = Component.translatable(
                "message.totem.space_unit.metric.amethyst_breakdown",
                selected.baseAmethystCost(),
                selected.sourceCatalysts(),
                selected.targetCatalysts(),
                selected.catalystDiscount(),
                selected.amethystCost()
        ).getString();
        extractor.text(Minecraft.getInstance().font, trimToWidth(text, width), x, y, 0xFFB9A3E3);
    }

}
