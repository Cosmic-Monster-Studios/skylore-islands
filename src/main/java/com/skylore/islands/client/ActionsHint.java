package com.skylore.islands.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.neoforged.fml.ModList;

/** After the crash, tells the player which key opens the EZ Actions menu, when the pack has EZ Actions. */
final class ActionsHint {
    private static final String EZ_ACTIONS = "ezactions";
    private static final String OPEN_MENU = "key.ezactions.open";

    private ActionsHint() {}

    static void show() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !ModList.get().isLoaded(EZ_ACTIONS)) {
            return;
        }
        KeyMapping mapping = find(mc, OPEN_MENU);
        if (mapping == null) {
            return;
        }
        MutableComponent text;
        if (mapping.isUnbound()) {
            text = Component.literal("Bind ").withStyle(ChatFormatting.GRAY)
                    .append(Component.translatable(OPEN_MENU).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(" in Controls to bring up the actions menu."));
        } else {
            text = Component.literal("Hold ").withStyle(ChatFormatting.GRAY)
                    .append(Component.literal("[").append(mapping.getTranslatedKeyMessage()).append("]")
                            .withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
                    .append(Component.literal(" to bring up the actions menu."));
        }
        mc.gui.setOverlayMessage(text, false);
        mc.player.displayClientMessage(text, false);
    }

    private static KeyMapping find(Minecraft mc, String name) {
        for (KeyMapping mapping : mc.options.keyMappings) {
            if (mapping.getName().equals(name)) {
                return mapping;
            }
        }
        return null;
    }
}
