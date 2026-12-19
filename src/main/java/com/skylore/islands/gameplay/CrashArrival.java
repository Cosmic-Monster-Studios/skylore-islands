package com.skylore.islands.gameplay;

import com.skylore.islands.block.WreckContainerBlockEntity;
import com.skylore.islands.config.SkyloreConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.List;
import java.util.function.Consumer;

/** First moments after the crash: waking up dazed, and the black box's corrupted flight log. */
public final class CrashArrival {
    private static final int LOG_LINE_TICKS = 30;

    // SIGNAL LOST, in ticks after the wake-up starts.
    private static final int SIGNAL_AT = 80;
    private static final int SIGNAL_FADE_IN = 20;
    private static final int SIGNAL_STAY = 70;
    private static final int SIGNAL_FADE_OUT = 30;

    /** A player with this tag has been shown the HUD hint. Packs read it, so the name stays as it is. */
    public static final String HUD_HINT_TAG = "skylore_islands.hud_hint_shown";
    // The hint waits for SIGNAL LOST to fade right out, then a short gap.
    private static final int HINT_GAP = 20;
    private static final int HINT_AT = SIGNAL_AT + SIGNAL_FADE_IN + SIGNAL_STAY + SIGNAL_FADE_OUT + HINT_GAP;
    private static final int HINT_FADE_IN = 10;
    private static final int HINT_STAY = 90;
    private static final int HINT_FADE_OUT = 20;
    // The client drops an action bar line after 60 ticks, so it is sent again before that.
    private static final int ACTION_BAR_RESEND = 40;
    private static final int CHIME_STEP = 4;
    private static final float[] CHIME_PITCHES = {1.0F, 1.26F, 1.5F, 2.0F};

    private CrashArrival() {}

    /** Dark, ringing, hurt and hungry, then the title once the eyes clear. */
    public static void wakeUp(ServerPlayer player) {
        player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 90, 0, false, false));
        player.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 280, 0, false, false));
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 240, 1, false, false));
        player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 600, 0, false, false));
        player.setHealth(12.0F);
        player.getFoodData().setFoodLevel(10);
        player.getFoodData().setSaturation(0.0F);

        sound(player, SoundEvents.GENERIC_EXPLODE.value(), 0.5F, 0.5F);
        later(player, 10, p -> sound(p, SoundEvents.AMETHYST_BLOCK_RESONATE, 1.0F, 1.9F));
        later(player, 30, p -> sound(p, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.6F, 1.95F));
        later(player, 55, p -> sound(p, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.3F, 2.0F));
        later(player, SIGNAL_AT, p -> {
            p.connection.send(new ClientboundSetTitlesAnimationPacket(SIGNAL_FADE_IN, SIGNAL_STAY, SIGNAL_FADE_OUT));
            p.connection.send(new ClientboundSetTitleTextPacket(
                    Component.literal("SIGNAL LOST").withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD)));
            p.connection.send(new ClientboundSetSubtitleTextPacket(
                    Component.literal("Location: ").withStyle(ChatFormatting.GRAY).append(glitch("unknown"))));
            sound(p, SoundEvents.BEACON_DEACTIVATE, 0.8F, 0.6F);
        });
        if (SkyloreConfig.hudHintEnabled() && !player.getTags().contains(HUD_HINT_TAG)) {
            later(player, HINT_AT, CrashArrival::hudHint);
        }
    }

    /**
     * The pack's line on which key opens its menu, once SIGNAL LOST has gone: a title and the action bar
     * with a rising chime. A player gets it once. The tag goes on only here, when the hint is really shown,
     * so one who logged out before it came up is still without it.
     */
    private static void hudHint(ServerPlayer player) {
        // Checked again here: a second wake-up may have queued the hint before the first one showed it.
        if (!SkyloreConfig.hudHintEnabled() || !player.addTag(HUD_HINT_TAG)) {
            return;
        }
        // Clearing first drops SIGNAL LOST's subtitle and timing, so nothing of it carries into this title.
        player.connection.send(new ClientboundClearTitlesPacket(true));
        player.connection.send(new ClientboundSetTitlesAnimationPacket(HINT_FADE_IN, HINT_STAY, HINT_FADE_OUT));
        player.connection.send(new ClientboundSetSubtitleTextPacket(
                Component.literal(SkyloreConfig.hudHintSubtitle()).withStyle(ChatFormatting.GRAY)));
        player.connection.send(new ClientboundSetTitleTextPacket(
                Component.literal(SkyloreConfig.hudHintTitle()).withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)));

        String actionBar = SkyloreConfig.hudHintActionBar();
        if (!actionBar.isEmpty()) {
            Component bar = Component.literal(actionBar).withStyle(ChatFormatting.AQUA);
            int shown = HINT_FADE_IN + HINT_STAY + HINT_FADE_OUT;
            for (int at = 0; at <= shown; at += ACTION_BAR_RESEND) {
                later(player, at, p -> p.connection.send(new ClientboundSetActionBarTextPacket(bar)));
            }
        }

        sound(player, SoundEvents.BEACON_ACTIVATE, 1.0F, 1.4F);
        for (int i = 0; i < CHIME_PITCHES.length; i++) {
            float pitch = CHIME_PITCHES[i];
            later(player, i * CHIME_STEP, p -> sound(p, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.0F, pitch));
        }
    }

    /** Plays the recovered log in chat line by line and drops the log book into the box. */
    public static void playFlightLog(ServerPlayer player, WreckContainerBlockEntity box) {
        box.addItem(logBook());
        List<Component> lines = List.of(
                line("Emergency recorder online."),
                line("Impact detected. Hull integrity: 3%"),
                line("NAV ARRAY ").append(glitch("....")).append(" OFFLINE"),
                line("Position: ").append(glitch("##.###")).append(" / ").append(glitch("##.###")).append(" - no fix"),
                line("Cargo pods jettisoned: 3. Status: unknown."),
                line("Recorder entering low power mode."));
        for (int i = 0; i < lines.size(); i++) {
            Component text = lines.get(i);
            later(player, i * LOG_LINE_TICKS, p -> {
                p.sendSystemMessage(text);
                sound(p, SoundEvents.NOTE_BLOCK_BIT.value(), 0.5F, 1.4F);
            });
        }
    }

    private static ItemStack logBook() {
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        List<Filterable<Component>> pages = List.of(
                page(Component.literal("FLIGHT RECORDER\nUNIT 7-C\n\nLOG RECOVERED: 4%\n\n")
                        .append("> T-00:41 reactor surge, deck 2\n> T-00:33 hull breach, deck 3")),
                page(Component.literal("> T-00:20 NAV ARRAY OFFLINE\n> T-00:12 cargo pods jettisoned (3)\n"
                        + "> T-00:04 impact imminent\n> T-00:00 ").append(glitch("########"))),
                page(Component.literal("POSITION: ").append(glitch("##.###")).append("\nSTATUS: UNKNOWN\n\n")
                        .append("Recover cargo pods.\nRestore signal.\n\n// end of log")));
        book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
                Filterable.passThrough("Flight Log 7-C"), "Black Box", 3, pages, true));
        return book;
    }

    private static Filterable<Component> page(Component text) {
        return Filterable.passThrough(text);
    }

    private static MutableComponent line(String text) {
        return Component.literal("[BLACK BOX] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    private static MutableComponent glitch(String text) {
        return Component.literal(text).withStyle(ChatFormatting.OBFUSCATED, ChatFormatting.DARK_GRAY);
    }

    private static void sound(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        player.playNotifySound(sound, SoundSource.MASTER, volume, pitch);
    }

    private static void later(ServerPlayer player, int ticks, Consumer<ServerPlayer> action) {
        PlayerTasks.schedule(player, ticks, action);
    }
}
