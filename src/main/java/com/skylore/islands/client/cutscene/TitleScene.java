package com.skylore.islands.client.cutscene;

import com.mojang.blaze3d.systems.RenderSystem;
import com.skylore.islands.SkyloreIslands;
import com.skylore.islands.cutscene.CutscenePayloads;
import net.minecraft.Util;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaternionf;

/**
 * The title cutscene on the client: the camera eases back and up from the player while the title music builds,
 * the title card fades in over the held chord, and on the low hit at {@link #CUT_AT} the view cuts straight back
 * to the player's eyes with the HUD and controls back. The music's tail rings on under play.
 *
 * <p>Everything is timed against {@code music.title}, which starts on the same tick as the clock; changing any
 * time here means checking it against the track.
 */
public final class TitleScene {
    private static final ResourceLocation MUSIC = ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "music.title");
    /** The low BAM in the music: the cut back to the player. */
    public static final float CUT_AT = 38.4F;
    /** The title card fades in from here and is fully up on the held chord. */
    private static final float CARD_IN = 32.0F;
    private static final float CARD_FULL = 35.2F;
    /** The title logo; a resource pack can replace it (keep it 230 x 68). */
    private static final ResourceLocation LOGO = ResourceLocation.fromNamespaceAndPath(SkyloreIslands.MOD_ID, "textures/gui/title_logo.png");
    private static final int LOGO_W = 230;
    private static final int LOGO_H = 68;
    private static final double LOGO_SPAN = 0.85;
    /** Where the logo's middle sits, as a share of the screen height from the top. */
    private static final float LOGO_Y = 0.32F;
    private static final float BARS_IN = 1.5F;
    /** How far the camera ends up: back from the player, and above them. */
    private static final double END_BACK = 140.0;
    private static final double END_UP = 80.0;
    /** The rush out starts here, under the title card. */
    private static final float RUSH_FROM = 33.6F;
    /** Share of the distance covered by the slow drift before and through the rush; the rush covers the rest. */
    private static final double DRIFT_SHARE = 0.4;
    /** A slow turn around the player over the whole pull-back, in degrees. */
    private static final float ORBIT = 25.0F;
    /** Seconds over which the view turns from where the player was looking to looking back at them. */
    private static final float TURN = 3.0F;
    /** Closer than this the camera would see the inside of the player's head, so their body is only drawn beyond it. */
    private static final double SHOW_BODY_FROM = 2.0;
    private static final int OFFER_SETTLE_TICKS = 40;
    private static final int SKIP_HOLD_TICKS = 30;

    private enum Stage { IDLE, OFFERED, PLAYING }

    private static Stage stage = Stage.IDLE;
    private static boolean skippable = true;
    private static int settle;
    private static int skipHeld;
    /** Timeline position in seconds. It follows the wall clock, so it keeps pace with the music whatever the frame rate. */
    private static double clock;
    private static long lastNanos;
    private static boolean paused;
    /** Where the player's eyes were and where they were looking when it started. */
    private static Vec3 eye = Vec3.ZERO;
    private static float startYaw;
    private static float startPitch;
    private static SoundInstance music;

    private TitleScene() {}

    public static boolean active() {
        return stage == Stage.PLAYING;
    }

    public static void receive(CutscenePayloads.ToClient payload) {
        if (payload.kind() == CutscenePayloads.TITLE_OFFER) {
            skippable = payload.skippable();
            if (stage == Stage.IDLE) {
                stage = Stage.OFFERED;
                settle = 0;
            }
        } else if (payload.kind() == CutscenePayloads.TITLE_STOP) {
            reset(true);
        }
    }

    // ---- timeline ----

    private static float time(float partial) {
        if (lastNanos == 0L || paused) {
            return (float) clock;
        }
        // Between ticks, carry on smoothly with real time (capped so a stall doesn't run ahead).
        return (float) (clock + Math.min((Util.getNanos() - lastNanos) / 1.0e9, 0.1));
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        if (stage == Stage.IDLE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            reset(true);
            return;
        }
        if (stage == Stage.OFFERED) {
            // Wait until the quest book (or whatever else) has been closed for a moment, and never over the arrival scene.
            settle = mc.screen == null && !CutscenePlayer.active() ? settle + 1 : 0;
            if (settle >= OFFER_SETTLE_TICKS) {
                begin(mc, player);
            }
            return;
        }
        tickPlaying(mc, player);
    }

    private static void begin(Minecraft mc, LocalPlayer player) {
        stage = Stage.PLAYING;
        eye = player.getEyePosition();
        startYaw = player.getYRot();
        startPitch = player.getXRot();
        clock = 0.0;
        skipHeld = 0;
        paused = false;
        mc.getMusicManager().stopPlaying();
        stopMusic();
        // On the music channel, so the player's music volume applies. Preloaded, so it sounds on this tick.
        music = new SimpleSoundInstance(MUSIC, SoundSource.MUSIC, 1.0F, 1.0F, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true);
        mc.getSoundManager().play(music);
        lastNanos = Util.getNanos();
        PacketDistributor.sendToServer(new CutscenePayloads.ToServer(CutscenePayloads.TITLE_READY));
    }

    private static void tickPlaying(Minecraft mc, LocalPlayer player) {
        // The cut lands back on the view they had, and their body stays put in the shot.
        player.setYRot(startYaw);
        player.setXRot(startPitch);
        player.yRotO = startYaw;
        player.xRotO = startPitch;
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.getToasts().clear();
        mc.getMusicManager().stopPlaying();
        long now = Util.getNanos();
        double elapsed = (now - lastNanos) / 1.0e9;
        lastNanos = now;
        // A pause also pauses the music, so the picture waits with it; no other screen stops either.
        paused = mc.isPaused();
        if (paused) {
            return;
        }
        clock += elapsed;
        if (skippable && mc.options.keyJump.isDown()) {
            if (++skipHeld >= SKIP_HOLD_TICKS) {
                end(true);
                return;
            }
        } else {
            skipHeld = 0;
        }
        if (clock >= CUT_AT) {
            end(false);
        }
    }

    /** The cut back to the player. Skipping also stops the music; reaching the hit lets its tail ring on. */
    private static void end(boolean skipped) {
        PacketDistributor.sendToServer(new CutscenePayloads.ToServer(CutscenePayloads.TITLE_END));
        reset(skipped);
    }

    private static void reset(boolean stopMusic) {
        stage = Stage.IDLE;
        lastNanos = 0L;
        if (stopMusic) {
            stopMusic();
        }
    }

    private static void stopMusic() {
        if (music != null) {
            Minecraft.getInstance().getSoundManager().stop(music);
            music = null;
        }
    }

    // ---- camera ----

    /**
     * How far along the pull-back is: a slow drift that quickens as the music builds, then from {@link #RUSH_FROM}
     * a rush that covers most of the distance and is fastest right as it cuts.
     */
    private static double pull(float t) {
        float u = Mth.clamp(t / CUT_AT, 0.0F, 1.0F);
        float r = Mth.clamp((t - RUSH_FROM) / (CUT_AT - RUSH_FROM), 0.0F, 1.0F);
        return DRIFT_SHARE * u * u + (1.0 - DRIFT_SHARE) * r * r * r;
    }

    /** Whether the camera has pulled far enough out to draw the player's own body. */
    public static boolean showBody(float partial) {
        return active() && pull(time(partial)) * Math.hypot(END_BACK, END_UP) > SHOW_BODY_FROM;
    }

    public static CutscenePlayer.CameraPose camera(float partial) {
        float t = time(partial);
        double e = pull(t);
        float orbit = ORBIT * Mth.clamp(t / CUT_AT, 0.0F, 1.0F);
        // Straight back from where the player faced, swung slowly round them.
        float a = (startYaw + orbit) * Mth.DEG_TO_RAD;
        Vec3 back = new Vec3(Mth.sin(a), 0.0, -Mth.cos(a));
        Vec3 pos = eye.add(back.scale(END_BACK * e)).add(0.0, END_UP * e, 0.0);
        // Looking back at the player; at the start that's the player's own heading, tipped down.
        float lookYaw = startYaw + orbit;
        float lookPitch = (float) Math.toDegrees(Math.atan2(END_UP, END_BACK));
        float w = Mth.clamp(t / TURN, 0.0F, 1.0F);
        w = w * w * (3.0F - 2.0F * w);
        float yaw = lookYaw;
        float pitch = Mth.lerp(w, startPitch, lookPitch);
        // Same construction as Camera.setRotation.
        Quaternionf rot = new Quaternionf().rotationYXZ(Mth.PI - yaw * Mth.DEG_TO_RAD, -pitch * Mth.DEG_TO_RAD, 0.0F);
        return new CutscenePlayer.CameraPose(pos, rot, yaw, pitch);
    }

    // ---- overlay ----

    private static void renderOverlay(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        int w = g.guiWidth();
        int h = g.guiHeight();
        float t = time(delta.getGameTimeDeltaPartialTick(false));

        int bar = (int) (h / 9 * Mth.clamp(t / BARS_IN, 0.0F, 1.0F));
        g.fill(0, 0, w, bar, 0xFF000000);
        g.fill(0, h - bar, w, h, 0xFF000000);

        float card = Mth.clamp((t - CARD_IN) / (CARD_FULL - CARD_IN), 0.0F, 1.0F);
        int alpha = (int) (card * 255);
        if (alpha > 8) {
            // Pixel art: a whole number of screen pixels per logo pixel, up to 85% of the screen wide, in the upper
            // third (kept clear of the letterbox bar).
            double guiScale = mc.getWindow().getGuiScale();
            int k = Math.max(1, (int) (mc.getWindow().getWidth() * LOGO_SPAN / LOGO_W));
            float scale = (float) (k / guiScale);
            float lw = LOGO_W * scale;
            float lh = LOGO_H * scale;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.setColor(1.0F, 1.0F, 1.0F, card);
            g.pose().pushPose();
            g.pose().translate((w - lw) / 2.0F, Math.max(h / 9.0F + 4.0F, h * LOGO_Y - lh / 2.0F), 0.0F);
            g.pose().scale(scale, scale, 1.0F);
            g.blit(LOGO, 0, 0, 0.0F, 0.0F, LOGO_W, LOGO_H, LOGO_W, LOGO_H);
            g.pose().popPose();
            g.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }

        if (skippable) {
            Component hint = Component.translatable("cutscene.skylore_islands.skip", mc.options.keyJump.getTranslatedKeyMessage());
            int hw = font.width(hint);
            int x = w - hw - 8;
            int y = Math.max(4, bar / 2 - 4);
            g.drawString(font, hint, x, y, 0x99FFFFFF);
            if (skipHeld > 0) {
                g.fill(x, y + 10, x + hw * skipHeld / SKIP_HOLD_TICKS, y + 11, 0xFFFFFFFF);
            }
        }
    }

    // ---- event plumbing ----

    /** Draws the letterbox and card in place of the whole HUD, other mods' HUDs included. */
    public static void onRenderGui(RenderGuiEvent.Pre event) {
        if (active()) {
            renderOverlay(event.getGuiGraphics(), event.getPartialTick());
            event.setCanceled(true);
        }
    }

    public static void onMovementInput(MovementInputUpdateEvent event) {
        if (active()) {
            var input = event.getInput();
            input.leftImpulse = 0.0F;
            input.forwardImpulse = 0.0F;
            input.up = input.down = input.left = input.right = false;
            input.jumping = false;
            input.shiftKeyDown = false;
        }
    }

    public static void onInteract(InputEvent.InteractionKeyMappingTriggered event) {
        if (active()) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    /** No mouse look: this sensitivity makes vanilla's turn factor exactly zero. */
    public static void onPlayerTurn(CalculatePlayerTurnEvent event) {
        if (active()) {
            event.setMouseSensitivity(-1.0 / 3.0);
            event.setCinematicCameraEnabled(false);
        }
    }

    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (active() && (event.getNewScreen() instanceof InventoryScreen || event.getNewScreen() instanceof CreativeModeInventoryScreen)) {
            event.setCanceled(true);
        }
    }

    public static void onRenderHand(RenderHandEvent event) {
        if (active()) {
            event.setCanceled(true);
        }
    }

    public static void onHighlight(RenderHighlightEvent.Block event) {
        if (active()) {
            event.setCanceled(true);
        }
    }

    /** The world still sounds as normal; only other music is kept out from under the title track. */
    public static void onPlaySound(PlaySoundEvent event) {
        SoundInstance sound = event.getSound();
        if (active() && sound != null && (sound.getSource() == SoundSource.MUSIC || sound.getSource() == SoundSource.RECORDS)
                && !sound.getLocation().getNamespace().equals(SkyloreIslands.MOD_ID)) {
            event.setSound(null);
        }
    }

    public static void onLoggedOut() {
        reset(true);
    }
}
