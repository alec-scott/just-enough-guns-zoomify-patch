package ttv.migami.jeg.vehicle.client.screen;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.mixin.EditBoxAccessor;
import ttv.migami.jeg.vehicle.client.audio.SpotifyAudioRouter;
import ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer;
import ttv.migami.jeg.vehicle.client.audio.SpotifyMediaBridge;
import ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio;
import ttv.migami.jeg.vehicle.client.overlay.HudKit;
import ttv.migami.jeg.vehicle.radio.RadioActionPayload;
import ttv.migami.jeg.vehicle.radio.RadioStatePayload;
import ttv.migami.jeg.vehicle.radio.VehicleRadioManager;

/**
 * Clean, modern in-vehicle music player drawn in the mod's {@link HudKit} slate-card style.
 * Supports pasting or typing Spotify/YouTube/HTTP links or song searches, clear transport controls,
 * an explicit Inside / PA Speaker mode switch, volume slider, scrollable queue, and hover tooltips on every control.
 */
public final class VehicleRadioScreen extends Screen {
    private static final int PANEL_W = 316;
    private static final int PANEL_H = 226;
    private static final int PAD = 10;
    private static final int INNER_W = PANEL_W - PAD * 2; // 296
    private static final int VISIBLE_ROWS = 5;
    private static final int ROW_H = 11;

    private static final int CARD = 0xF2151A1F;
    private static final int CARD_EDGE = 0xFF2B323A;
    private static final int SUB_CARD = 0xFF0E1216;
    private static final int SUB_EDGE = 0xFF232A32;
    private static final int BTN_BG = 0xFF1D232B;
    private static final int BTN_HOVER = 0xFF28313C;
    private static final int BTN_EDGE = 0xFF323C48;
    private static final int BTN_OK_BG = 0xFF193526;
    private static final int BTN_OK_HOVER = 0xFF214632;
    private static final int BTN_PA_BG = 0xFF3A2A12;
    private static final int BTN_PA_HOVER = 0xFF4C3717;
    private static final int BTN_STOP_HOVER = 0xFF3F2022;

    private final int vehicleId;
    private int leftPos;
    private int topPos;
    private EditBox urlBox;
    private int scrollOffset;
    private boolean draggingVolume;
    /** Volume being dragged, shown at once and sent at most every {@link #VOLUME_SEND_MS} (NaN when none). */
    private float pendingVolume = Float.NaN;
    private long lastVolumeSendMs;
    private static final long VOLUME_SEND_MS = 120L;
    private final List<ControlButton> buttons = new ArrayList<>();

    private record ControlButton(
            int x, int y, int w, int h,
            Component label,
            int bg, int hoverBg, int edge, int textColor,
            List<Component> tooltip,
            Runnable action
    ) {
        boolean over(double mx, double my) {
            return mx >= this.x && mx < this.x + this.w && my >= this.y && my < this.y + this.h;
        }
    }

    public VehicleRadioScreen(int vehicleId) {
        super(Component.translatable("gui.jeg.radio.title"));
        this.vehicleId = vehicleId;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2;

        RadioStatePayload state = VehicleRadioAudio.stateFor(this.vehicleId);
        String existing = this.urlBox != null ? this.urlBox.getValue()
                : (state != null && !VehicleRadioManager.isLiveSpotifySource(state.sourceUrl()) ? state.sourceUrl() : "");
        // EditBox for typing, drawn in the HUD font inside a custom rounded HudKit input well (x+10, y+80, w=202, h=18).
        this.urlBox = new HudEditBox(this.font, this.leftPos + PAD + 6, this.topPos + 81, 190, 16,
                Component.translatable("gui.jeg.radio.url_label"));
        this.urlBox.setBordered(false);
        this.urlBox.setMaxLength(512);
        this.urlBox.setHint(Component.translatable("gui.jeg.radio.url_hint"));
        this.urlBox.setValue(existing);
        this.urlBox.setTextColor(HudKit.TEXT);
        this.urlBox.setTextColorUneditable(HudKit.MUTED);
        this.addRenderableWidget(this.urlBox);

        ClientPlayNetworking.send(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.REQUEST_STATE));
    }

    private void playClickSound() {
        if (this.minecraft != null) {
            this.minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    private void sendAction(RadioActionPayload payload) {
        ClientPlayNetworking.send(payload);
        playClickSound();
    }

    private void submitUrl() {
        if (this.urlBox == null) return;
        String text = this.urlBox.getValue().trim();
        if (!text.isEmpty()) {
            if (SpotifyClientStreamer.isBroadcastingVehicle(this.vehicleId)) {
                SpotifyClientStreamer.stop(false);
            }
            sendAction(RadioActionPayload.loadUrl(this.vehicleId, text));
            // Unfocus input so Esc / E / Radio key can immediately close the panel while music plays.
            this.urlBox.setFocused(false);
            this.setFocused(null);
        }
    }

    private void rebuildButtons(RadioStatePayload state) {
        this.buttons.clear();
        int x = this.leftPos;
        int y = this.topPos;
        boolean localSpotify = SpotifyClientStreamer.isBroadcastingVehicle(this.vehicleId);
        SpotifyMediaBridge.MediaSnapshot liveSnap = localSpotify ? SpotifyClientStreamer.liveSnapshot() : SpotifyMediaBridge.MediaSnapshot.EMPTY;
        boolean playing = localSpotify
                ? (liveSnap.found() ? liveSnap.playing() : (state != null && state.playing()))
                : (state != null && state.playing());
        boolean active = localSpotify || (state != null && state.active());
        boolean shuffle = state != null && state.shuffle();
        int repeat = state != null ? state.repeatMode() : RadioStatePayload.REPEAT_QUEUE;
        boolean paMode = state != null && state.paMode();

        // ---- Header segmented output mode toggle [ Inside | PA Speaker ] + Close [ X ]
        int closeSize = 16;
        int closeX = x + PANEL_W - PAD - closeSize;
        int segW = 114;
        int segX = closeX - 4 - segW;
        int segY = y + 7;
        int insideW = 50;
        int paW = segW - insideW;
        this.buttons.add(new ControlButton(
                segX, segY, insideW, 16,
                Component.translatable("gui.jeg.radio.cab"),
                !paMode ? BTN_OK_BG : SUB_CARD,
                !paMode ? BTN_OK_HOVER : BTN_BG,
                !paMode ? HudKit.OK : SUB_EDGE,
                !paMode ? HudKit.OK : HudKit.MUTED,
                List.of(
                        Component.translatable("gui.jeg.radio.tip.cab.title").withStyle(ChatFormatting.GREEN),
                        Component.translatable("gui.jeg.radio.tip.cab.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> {
                    if (paMode) {
                        sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.TOGGLE_PA));
                    }
                }
        ));
        this.buttons.add(new ControlButton(
                segX + insideW, segY, paW, 16,
                Component.translatable("gui.jeg.radio.pa"),
                paMode ? BTN_PA_BG : SUB_CARD,
                paMode ? BTN_PA_HOVER : BTN_BG,
                paMode ? HudKit.ACCENT : SUB_EDGE,
                paMode ? HudKit.ACCENT : HudKit.MUTED,
                List.of(
                        Component.translatable("gui.jeg.radio.tip.pa.title").withStyle(ChatFormatting.GOLD),
                        Component.translatable("gui.jeg.radio.tip.pa.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> {
                    if (!paMode) {
                        sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.TOGGLE_PA));
                    }
                }
        ));
        this.buttons.add(new ControlButton(
                closeX, segY, closeSize, 16,
                Component.literal("x"),
                BTN_BG, BTN_STOP_HOVER, BTN_EDGE, HudKit.MUTED,
                List.of(
                        Component.translatable("gui.jeg.radio.tip.close.title").withStyle(ChatFormatting.WHITE),
                        Component.translatable("gui.jeg.radio.tip.close.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> {
                    playClickSound();
                    this.onClose();
                }
        ));

        // ---- URL row actions: [ Load ] [ Spotify ] (input 202 + 4 + 36 + 4 + 50 = 296 px)
        int loadX = x + PAD + 206;
        int urlY = y + 80;
        this.buttons.add(new ControlButton(
                loadX, urlY, 36, 18,
                Component.translatable("gui.jeg.radio.tune"),
                BTN_PA_BG, BTN_PA_HOVER, HudKit.ACCENT, HudKit.ACCENT,
                List.of(
                        Component.translatable("gui.jeg.radio.tip.load.title").withStyle(ChatFormatting.GOLD),
                        Component.translatable("gui.jeg.radio.tip.load.desc").withStyle(ChatFormatting.GRAY)
                ),
                this::submitUrl
        ));
        this.buttons.add(new ControlButton(
                loadX + 40, urlY, 50, 18,
                Component.translatable("gui.jeg.radio.spotify_app"),
                localSpotify ? BTN_OK_BG : BTN_BG,
                localSpotify ? BTN_OK_HOVER : BTN_HOVER,
                localSpotify ? HudKit.OK : BTN_EDGE,
                localSpotify ? HudKit.OK : HudKit.TEXT,
                List.of(
                        Component.translatable(localSpotify ? "gui.jeg.radio.tip.spotify.on" : "gui.jeg.radio.tip.spotify.off")
                                .withStyle(localSpotify ? ChatFormatting.GREEN : ChatFormatting.WHITE),
                        Component.translatable("gui.jeg.radio.tip.spotify.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> {
                    SpotifyClientStreamer.toggle(this.vehicleId);
                    playClickSound();
                }
        ));

        // ---- Transport row (y + 104): [ |< ] [ Play / Pause ] [ >| ] [ Stop ]   [ Shuffle ] [ Repeat ]
        // Widths: 24 + 4 + 58 + 4 + 24 + 4 + 36 = 154 | gap 14 | 58 + 4 + 66 = 128 -> total 296 px.
        int ty = y + 104;
        int bx = x + PAD;
        this.buttons.add(new ControlButton(
                bx, ty, 24, 20,
                Component.literal("|<"),
                BTN_BG, BTN_HOVER, BTN_EDGE, HudKit.TEXT,
                List.of(Component.translatable("gui.jeg.radio.tip.prev").withStyle(ChatFormatting.WHITE)),
                () -> {
                    if (localSpotify) {
                        SpotifyClientStreamer.previousTrack();
                        playClickSound();
                    } else {
                        sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.SKIP_PREV));
                    }
                }
        ));
        bx += 28;
        this.buttons.add(new ControlButton(
                bx, ty, 58, 20,
                Component.translatable(playing ? "gui.jeg.radio.pause" : "gui.jeg.radio.play"),
                playing ? BTN_OK_BG : BTN_BG,
                playing ? BTN_OK_HOVER : BTN_HOVER,
                playing ? HudKit.OK : (active ? HudKit.ACCENT : BTN_EDGE),
                playing ? HudKit.OK : HudKit.TEXT,
                List.of(Component.translatable(playing ? "gui.jeg.radio.tip.pause" : "gui.jeg.radio.tip.play")
                        .withStyle(ChatFormatting.WHITE)),
                () -> {
                    if (localSpotify) {
                        SpotifyClientStreamer.togglePlayPause();
                        playClickSound();
                    } else {
                        sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.PLAY_PAUSE));
                    }
                }
        ));
        bx += 62;
        this.buttons.add(new ControlButton(
                bx, ty, 24, 20,
                Component.literal(">|"),
                BTN_BG, BTN_HOVER, BTN_EDGE, HudKit.TEXT,
                List.of(Component.translatable("gui.jeg.radio.tip.next").withStyle(ChatFormatting.WHITE)),
                () -> {
                    if (localSpotify) {
                        SpotifyClientStreamer.nextTrack();
                        playClickSound();
                    } else {
                        sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.SKIP_NEXT));
                    }
                }
        ));
        bx += 28;
        this.buttons.add(new ControlButton(
                bx, ty, 36, 20,
                Component.translatable("gui.jeg.radio.stop"),
                BTN_BG, active ? BTN_STOP_HOVER : BTN_HOVER,
                active ? 0xFF6B3438 : BTN_EDGE,
                active ? HudKit.BAD : HudKit.MUTED,
                List.of(
                        Component.translatable("gui.jeg.radio.tip.stop.title").withStyle(ChatFormatting.RED),
                        Component.translatable("gui.jeg.radio.tip.stop.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> {
                    if (localSpotify) {
                        SpotifyClientStreamer.stop(true);
                    }
                    sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.STOP));
                }
        ));
        bx += 50;
        this.buttons.add(new ControlButton(
                bx, ty, 58, 20,
                Component.translatable("gui.jeg.radio.shuffle"),
                shuffle ? BTN_OK_BG : BTN_BG,
                shuffle ? BTN_OK_HOVER : BTN_HOVER,
                shuffle ? HudKit.OK : BTN_EDGE,
                shuffle ? HudKit.OK : HudKit.MUTED,
                List.of(
                        Component.translatable(shuffle ? "gui.jeg.radio.tip.shuffle.on" : "gui.jeg.radio.tip.shuffle.off")
                                .withStyle(shuffle ? ChatFormatting.GREEN : ChatFormatting.WHITE),
                        Component.translatable("gui.jeg.radio.tip.shuffle.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.TOGGLE_SHUFFLE))
        ));
        bx += 62;
        String rptKey = repeat == RadioStatePayload.REPEAT_TRACK ? "gui.jeg.radio.repeat_one"
                : repeat == RadioStatePayload.REPEAT_QUEUE ? "gui.jeg.radio.repeat_all" : "gui.jeg.radio.repeat_off";
        String rptTipKey = repeat == RadioStatePayload.REPEAT_TRACK ? "gui.jeg.radio.tip.repeat.one"
                : repeat == RadioStatePayload.REPEAT_QUEUE ? "gui.jeg.radio.tip.repeat.all" : "gui.jeg.radio.tip.repeat.off";
        boolean rptOn = repeat != RadioStatePayload.REPEAT_OFF;
        this.buttons.add(new ControlButton(
                bx, ty, 66, 20,
                Component.translatable(rptKey),
                rptOn ? BTN_OK_BG : BTN_BG,
                rptOn ? BTN_OK_HOVER : BTN_HOVER,
                rptOn ? HudKit.OK : BTN_EDGE,
                rptOn ? HudKit.OK : HudKit.MUTED,
                List.of(
                        Component.translatable(rptTipKey).withStyle(rptOn ? ChatFormatting.GREEN : ChatFormatting.WHITE),
                        Component.translatable("gui.jeg.radio.tip.repeat.desc").withStyle(ChatFormatting.GRAY)
                ),
                () -> sendAction(RadioActionPayload.simple(this.vehicleId, RadioActionPayload.Action.CYCLE_REPEAT))
        ));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, 0x7A000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (this.minecraft != null) {
            HudKit.useDensity(this.minecraft.getWindow().getGuiScale());
        }
        this.extractBackground(g, mouseX, mouseY, partialTick);
        int x = this.leftPos;
        int y = this.topPos;
        RadioStatePayload state = VehicleRadioAudio.stateFor(this.vehicleId);
        this.rebuildButtons(state);

        // ---- Main slate card (matching VehicleScreen)
        HudKit.roundRect(g, x, y, PANEL_W, PANEL_H, 3, CARD_EDGE);
        HudKit.roundRect(g, x + 1, y + 1, PANEL_W - 2, PANEL_H - 2, 2, CARD);
        g.fill(x + 6, y + 1, x + PANEL_W - 6, y + 2, HudKit.fade(HudKit.ACCENT, 0.65F));

        boolean localSpotify = SpotifyClientStreamer.isBroadcastingVehicle(this.vehicleId);
        boolean remoteSpotify = !localSpotify && state != null && state.active()
                && VehicleRadioManager.isLiveSpotifySource(state.sourceUrl());
        SpotifyMediaBridge.MediaSnapshot liveSnap = localSpotify ? SpotifyClientStreamer.liveSnapshot() : SpotifyMediaBridge.MediaSnapshot.EMPTY;

        boolean active = localSpotify || (state != null && state.active());
        boolean playing = localSpotify
                ? (liveSnap.found() ? liveSnap.playing() : (state != null && state.playing()))
                : (state != null && state.playing());
        boolean loading = !localSpotify && state != null && state.loading();
        boolean paMode = state != null && state.paMode();

        // ---- Header: status dot + title + state pill
        String notice = SpotifyClientStreamer.lastNotice();
        int dotCol = !notice.isEmpty() ? HudKit.WARN : loading ? HudKit.WARN : playing ? HudKit.OK : active ? HudKit.WARN : HudKit.FAINT;
        HudKit.dot(g, x + PAD + 2, y + 12, dotCol);
        HudKit.text(g, this.font, Component.translatable("gui.jeg.radio.title"), x + PAD + 10, y + 12, HudKit.TEXT);
        int titleW = HudKit.width(this.font, Component.translatable("gui.jeg.radio.title"));
        String statusStr = !notice.isEmpty() ? notice
                : localSpotify ? (playing ? Component.translatable("gui.jeg.radio.spotify_live").getString()
                        : Component.translatable("gui.jeg.radio.paused").getString())
                : (state != null && !state.statusText().isBlank() ? state.statusText()
                : loading ? Component.translatable("gui.jeg.radio.tuning").getString()
                : playing ? Component.translatable("gui.jeg.radio.on_air").getString()
                : active ? Component.translatable("gui.jeg.radio.paused").getString()
                : Component.translatable("gui.jeg.radio.standby").getString());
        int maxStatusW = Math.max(24, INNER_W - 142 - titleW - 18);
        HudKit.text(g, this.font, trimHud(statusStr, maxStatusW), x + PAD + 16 + titleW, y + 12,
                !notice.isEmpty() || loading ? HudKit.WARN : playing ? HudKit.OK : HudKit.MUTED);

        // ---- Now Playing sub-card
        int npX = x + PAD, npY = y + 28, npW = INNER_W, npH = 46;
        HudKit.roundRect(g, npX, npY, npW, npH, 3, SUB_EDGE);
        HudKit.roundRect(g, npX + 1, npY + 1, npW - 2, npH - 2, 2, SUB_CARD);

        String title;
        String artist;
        long pos;
        long dur;
        if (localSpotify && liveSnap.found()) {
            title = !liveSnap.title().isBlank() ? liveSnap.title() : Component.translatable("gui.jeg.radio.spotify_live").getString();
            artist = !liveSnap.artist().isBlank() ? liveSnap.artist() : Component.translatable("gui.jeg.radio.spotify_app").getString();
            pos = liveSnap.estimatedPositionMs();
            dur = liveSnap.durationMs();
        } else {
            title = state != null && !state.currentTitle().isBlank()
                    ? state.currentTitle()
                    : (localSpotify ? Component.translatable("gui.jeg.radio.spotify_live").getString()
                    : Component.translatable("gui.jeg.radio.no_signal").getString());
            artist = state != null && !state.currentArtist().isBlank()
                    ? state.currentArtist()
                    : (state != null && !state.playlistName().isBlank()
                    ? state.playlistName()
                    : Component.translatable("gui.jeg.radio.idle_subtitle").getString());
            pos = state != null ? VehicleRadioAudio.positionMs(this.vehicleId) : 0L;
            dur = state != null ? state.durationMs() : 0L;
        }
        HudKit.text(g, this.font, trimHud(title, npW - 18), npX + 9, npY + 8, active ? HudKit.TEXT : HudKit.MUTED);
        HudKit.text(g, this.font, trimHud(artist, npW - 18), npX + 9, npY + 19, active ? HudKit.MUTED : HudKit.FAINT);

        // Progress bar & time
        float progress = dur > 0L ? Mth.clamp((float) pos / (float) dur, 0.0F, 1.0F) : (playing ? 1.0F : 0.0F);
        String timeText = formatTime(pos) + " / " + (dur > 0L ? formatTime(dur) : "LIVE");
        int timeW = HudKit.width(this.font, Component.literal(timeText));
        int progW = Math.max(40, npW - timeW - 28);
        HudKit.bar(g, npX + 9, npY + 33, progW, progress, paMode ? HudKit.ACCENT : HudKit.OK);
        HudKit.rightAligned(g, this.font, Component.literal(timeText), npX + npW - 9, npY + 32, HudKit.MUTED);

        // ---- URL input well (EditBox renders inside this frame)
        int inX = x + PAD, inY = y + 80, inW = 202, inH = 18;
        boolean urlFocused = this.urlBox != null && this.urlBox.isFocused();
        HudKit.roundRect(g, inX, inY, inW, inH, 3, urlFocused ? HudKit.ACCENT : SUB_EDGE);
        HudKit.roundRect(g, inX + 1, inY + 1, inW - 2, inH - 2, 2, SUB_CARD);

        // ---- Control buttons + hover tooltip tracking
        List<Component> hoveredTooltip = null;
        for (ControlButton b : this.buttons) {
            boolean hover = b.over(mouseX, mouseY);
            HudKit.roundRect(g, b.x(), b.y(), b.w(), b.h(), 3, hover ? HudKit.ACCENT : b.edge());
            HudKit.roundRect(g, b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, 2, hover ? b.hoverBg() : b.bg());
            int textY = b.y() + (b.h() - HudKit.CAP) / 2;
            HudKit.centred(g, this.font, b.label(), b.x() + b.w() / 2, textY, b.textColor());
            if (hover && !b.tooltip().isEmpty()) {
                hoveredTooltip = b.tooltip();
            }
        }

        // ---- Volume slider row (y + 130)
        int vy = y + 130;
        float vol = displayedVolume(state);
        HudKit.text(g, this.font, Component.translatable("gui.jeg.radio.volume"), x + PAD + 2, vy + 2, HudKit.MUTED);
        int barX = x + PAD + 44;
        int barW = INNER_W - 78;
        int volColor = paMode ? HudKit.ACCENT : HudKit.OK;
        HudKit.pill(g, barX, vy + 3, barW, 4, HudKit.TRACK);
        int fillW = Math.round(barW * Mth.clamp(vol, 0.0F, 1.0F));
        if (fillW > 0) {
            HudKit.pill(g, barX, vy + 3, Math.max(4, fillW), 4, volColor);
        }
        int knobX = barX + Mth.clamp(fillW, 2, barW - 2);
        boolean hoverVol = mouseX >= barX - 3 && mouseX <= barX + barW + 3 && mouseY >= vy - 2 && mouseY <= vy + 12;
        HudKit.roundRect(g, knobX - 2, vy + 1, 5, 8, 2, hoverVol || this.draggingVolume ? HudKit.TEXT : volColor);
        HudKit.rightAligned(g, this.font, Component.literal(Math.round(vol * 100.0F) + "%"),
                x + PANEL_W - PAD - 2, vy + 2, HudKit.TEXT);
        if (hoverVol) {
            hoveredTooltip = List.of(
                    Component.translatable("gui.jeg.radio.tip.volume.title").withStyle(ChatFormatting.WHITE),
                    Component.translatable("gui.jeg.radio.tip.volume.desc").withStyle(ChatFormatting.GRAY)
            );
        }

        // ---- Queue / Spotify Live sub-card (y + 146, height 72)
        int qx = x + PAD, qy = y + 146, qw = INNER_W, qh = 72;
        HudKit.roundRect(g, qx, qy, qw, qh, 3, SUB_EDGE);
        HudKit.roundRect(g, qx + 1, qy + 1, qw - 2, qh - 2, 2, SUB_CARD);

        if (localSpotify) {
            boolean inGame3d = SpotifyClientStreamer.isInGameAudioActive();
            HudKit.text(g, this.font, Component.translatable("gui.jeg.radio.spotify_live_header"), qx + 8, qy + 5, HudKit.OK);
            HudKit.rightAligned(g, this.font, Component.translatable(
                            inGame3d ? "gui.jeg.radio.spotify_3d_mode" : "gui.jeg.radio.spotify_no_echo"),
                    qx + qw - 8, qy + 5, inGame3d ? HudKit.OK : HudKit.WARN);
            g.fill(qx + 6, qy + 14, qx + qw - 6, qy + 15, HudKit.DIVIDER);

            // Live captured signal meter so you can see real audio flowing from spotify.exe.
            float level = SpotifyClientStreamer.signalLevel();
            HudKit.text(g, this.font, Component.translatable("gui.jeg.radio.signal"), qx + 8, qy + 24, HudKit.MUTED);
            HudKit.bar(g, qx + 48, qy + 25, qw - 60, level, level > 0.02F ? HudKit.OK : HudKit.FAINT);
            String line1 = inGame3d
                    ? Component.translatable("gui.jeg.radio.spotify_3d_line1").getString()
                    : Component.translatable("gui.jeg.radio.spotify_live_line1").getString();
            String sinkName = SpotifyClientStreamer.isolatedSinkName();
            SpotifyAudioRouter.IsolationDecision decision = SpotifyClientStreamer.isolationDecision();
            String line2;
            if (inGame3d) {
                line2 = Component.translatable("gui.jeg.radio.spotify_3d_line2",
                        sinkName.isBlank() ? "virtual sink" : sinkName).getString();
            } else if (decision.status() == SpotifyAudioRouter.IsolationStatus.SAME_AS_MINECRAFT_OUTPUT) {
                line2 = Component.translatable("gui.jeg.radio.spotify_live_same_output").getString();
            } else if (decision.status() == SpotifyAudioRouter.IsolationStatus.MONITORED_SINK) {
                line2 = Component.translatable("gui.jeg.radio.spotify_live_monitored").getString();
            } else if (decision.silentSinkAvailable()) {
                line2 = Component.translatable("gui.jeg.radio.spotify_live_route_hint",
                        decision.suggestedSinkName().isBlank() ? "CABLE Input" : decision.suggestedSinkName()).getString();
            } else {
                line2 = Component.translatable("gui.jeg.radio.spotify_live_line2").getString();
            }
            HudKit.text(g, this.font, trimHud(line1, qw - 16), qx + 8, qy + 41, HudKit.MUTED);
            HudKit.text(g, this.font, trimHud(line2, qw - 16), qx + 8, qy + 53, HudKit.FAINT);
        } else if (remoteSpotify) {
            HudKit.text(g, this.font, Component.translatable("gui.jeg.radio.spotify_live_header"), qx + 8, qy + 5, HudKit.OK);
            HudKit.rightAligned(g, this.font, Component.literal(state.playlistName()), qx + qw - 8, qy + 5, HudKit.MUTED);
            g.fill(qx + 6, qy + 14, qx + qw - 6, qy + 15, HudKit.DIVIDER);
            HudKit.text(g, this.font, trimHud(Component.translatable("gui.jeg.radio.spotify_remote_line").getString(), qw - 16),
                    qx + 8, qy + 30, HudKit.MUTED);
        } else {
            int queueCount = state != null ? state.queueSize() : 0;
            String qHeader = queueCount > 0
                    ? Component.translatable("gui.jeg.radio.queue_header", queueCount).getString()
                    : Component.translatable("gui.jeg.radio.queue_empty").getString();
            HudKit.text(g, this.font, qHeader, qx + 8, qy + 5, HudKit.MUTED);
            if (queueCount > 0) {
                HudKit.rightAligned(g, this.font, Component.translatable("gui.jeg.radio.queue_hint"),
                        qx + qw - 8, qy + 5, HudKit.FAINT);
            }
            g.fill(qx + 6, qy + 14, qx + qw - 6, qy + 15, HudKit.DIVIDER);

            List<RadioStatePayload.TrackEntry> entries = state != null ? state.queue() : List.of();
            int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
            this.scrollOffset = Mth.clamp(this.scrollOffset, 0, maxScroll);
            int currentOrig = state != null ? state.currentIndex() : -1;
            boolean hasScrollbar = maxScroll > 0;
            int rowRight = qx + qw - (hasScrollbar ? 12 : 6);

            for (int row = 0; row < VISIBLE_ROWS; row++) {
                int listIdx = this.scrollOffset + row;
                if (listIdx >= entries.size()) break;
                RadioStatePayload.TrackEntry entry = entries.get(listIdx);
                int ry = qy + 17 + row * ROW_H;
                boolean isCurrent = entry.index() == currentOrig;
                boolean hover = mouseX >= qx + 5 && mouseX < rowRight && mouseY >= ry && mouseY < ry + ROW_H;
                if (isCurrent) {
                    g.fill(qx + 5, ry, rowRight, ry + ROW_H - 1, 0x2663D68B);
                    g.fill(qx + 5, ry, qx + 7, ry + ROW_H - 1, HudKit.OK);
                } else if (hover) {
                    g.fill(qx + 5, ry, rowRight, ry + ROW_H - 1, 0x18FFFFFF);
                }
                String prefix = String.format(java.util.Locale.ROOT, "%2d. ", listIdx + 1);
                String fullLabel = entry.artist().isBlank() ? entry.title() : entry.artist() + " - " + entry.title();
                String durStr = entry.durationMs() > 0L ? formatTime(entry.durationMs()) : "";
                int durW = durStr.isEmpty() ? 0 : HudKit.width(this.font, Component.literal(durStr)) + 6;
                String trimmed = trimHud(prefix + fullLabel, (rowRight - (qx + 10)) - durW);
                int col = isCurrent ? HudKit.OK : hover ? HudKit.TEXT : HudKit.MUTED;
                HudKit.text(g, this.font, trimmed, qx + 10, ry + 3, col);
                if (!durStr.isEmpty()) {
                    HudKit.rightAligned(g, this.font, Component.literal(durStr), rowRight - 3, ry + 3, HudKit.FAINT);
                }
                if (hover) {
                    hoveredTooltip = List.of(
                            Component.literal(entry.title()).withStyle(isCurrent ? ChatFormatting.GREEN : ChatFormatting.WHITE),
                            Component.literal(entry.artist().isBlank() ? "Click to play" : entry.artist() + "  •  Click to play")
                                    .withStyle(ChatFormatting.GRAY)
                    );
                }
            }

            // Scrollbar thumb when queue exceeds visible rows
            if (hasScrollbar) {
                int trackX = qx + qw - 8;
                int trackY = qy + 17;
                int trackH = VISIBLE_ROWS * ROW_H - 2;
                HudKit.pill(g, trackX, trackY, 2, trackH, HudKit.TRACK);
                int thumbH = Math.max(10, Math.round(trackH * (VISIBLE_ROWS / (float) entries.size())));
                int thumbY = trackY + Math.round((trackH - thumbH) * (this.scrollOffset / (float) maxScroll));
                HudKit.pill(g, trackX, thumbY, 2, thumbH, HudKit.MUTED);
            }
        }

        // Render EditBox on top of its recessed well
        super.extractRenderState(g, mouseX, mouseY, partialTick);

        if (hoveredTooltip != null) {
            // Tooltip text in the HUD font, like the rest of the panel.
            g.setComponentTooltipForNextFrame(this.font, hoveredTooltip.stream().map(c -> (Component) HudKit.hud(c)).toList(),
                    mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            for (ControlButton b : this.buttons) {
                if (b.over(mx, my)) {
                    if (this.urlBox != null && this.urlBox.isFocused()) {
                        this.urlBox.setFocused(false);
                        this.setFocused(null);
                    }
                    b.action().run();
                    return true;
                }
            }
            // Clicking anywhere inside the custom URL input well focuses the EditBox.
            int inX = this.leftPos + PAD, inY = this.topPos + 80, inW = 202, inH = 18;
            if (this.urlBox != null && mx >= inX && mx < inX + inW && my >= inY && my < inY + inH) {
                this.urlBox.setFocused(true);
                this.setFocused(this.urlBox);
                return super.mouseClicked(event, doubleClick);
            } else if (this.urlBox != null && this.urlBox.isFocused()) {
                this.urlBox.setFocused(false);
                this.setFocused(null);
            }
            // Volume slider click.
            int vy = this.topPos + 130;
            int barX = this.leftPos + PAD + 44;
            int barW = INNER_W - 78;
            if (mx >= barX - 3 && mx <= barX + barW + 3 && my >= vy - 2 && my <= vy + 12) {
                this.draggingVolume = true;
                setVolumeFromMouse(mx, barX, barW);
                return true;
            }
            // Queue row click -> jump to track.
            int qx = this.leftPos + PAD, qy = this.topPos + 146, qw = INNER_W;
            RadioStatePayload state = VehicleRadioAudio.stateFor(this.vehicleId);
            if (state != null && !state.queue().isEmpty() && mx >= qx + 5 && mx < qx + qw - 6) {
                int relY = (int) my - (qy + 17);
                if (relY >= 0 && relY < VISIBLE_ROWS * ROW_H) {
                    int row = relY / ROW_H;
                    int listIdx = this.scrollOffset + row;
                    if (listIdx >= 0 && listIdx < state.queue().size()) {
                        sendAction(RadioActionPayload.jump(this.vehicleId, state.queue().get(listIdx).index()));
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (this.draggingVolume && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            setVolumeFromMouse(event.x(), this.leftPos + PAD + 44, INNER_W - 78);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (this.draggingVolume) {
            this.draggingVolume = false;
            flushVolume();
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        // Scroll over the volume bar adjusts volume in 5% steps.
        int vy = this.topPos + 130;
        int barX = this.leftPos + PAD + 44;
        int barW = INNER_W - 78;
        if (mouseX >= barX - 8 && mouseX <= barX + barW + 36 && mouseY >= vy - 3 && mouseY <= vy + 13) {
            float cur = displayedVolume(VehicleRadioAudio.stateFor(this.vehicleId));
            this.pendingVolume = Mth.clamp(cur + (float) Math.signum(scrollY) * 0.05F, 0.0F, 1.0F);
            flushVolume();
            return true;
        }
        RadioStatePayload state = VehicleRadioAudio.stateFor(this.vehicleId);
        int maxScroll = state == null ? 0 : Math.max(0, state.queue().size() - VISIBLE_ROWS);
        if (maxScroll > 0) {
            this.scrollOffset = Mth.clamp(this.scrollOffset - (int) Math.signum(scrollY), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.urlBox != null && this.urlBox.isFocused()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                submitUrl();
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                this.onClose();
                return true;
            }
            return this.urlBox.keyPressed(event);
        }
        // Allow Esc, Inventory key (E), or the Radio toggle key to close the UI while the music keeps playing.
        if (this.minecraft != null && (this.minecraft.options.keyInventory.matches(event)
                || KeyBindings.VEHICLE_RADIO.matches(event))) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    private void setVolumeFromMouse(double mx, int barX, int barW) {
        this.pendingVolume = Mth.clamp((float) ((mx - barX) / (double) barW), 0.0F, 1.0F);
        if (Util.getMillis() - this.lastVolumeSendMs >= VOLUME_SEND_MS) {
            flushVolume();
        }
    }

    /** Sends the pending volume, if any (the drag sends at most every 120 ms; release and wheel send at once). */
    private void flushVolume() {
        if (Float.isNaN(this.pendingVolume)) return;
        ClientPlayNetworking.send(RadioActionPayload.volume(this.vehicleId, this.pendingVolume));
        this.lastVolumeSendMs = Util.getMillis();
    }

    /** The dragged value while it is ahead of the server, else the server's. */
    private float displayedVolume(RadioStatePayload state) {
        float server = state != null ? state.volume() : 0.85F;
        if (Float.isNaN(this.pendingVolume)) return server;
        if (!this.draggingVolume && Math.abs(server - this.pendingVolume) < 0.005F) {
            this.pendingVolume = Float.NaN; // The server caught up.
            return server;
        }
        return this.pendingVolume;
    }

    /**
     * EditBox that keeps vanilla's typing, clipboard and selection handling but draws (and places the cursor) in the
     * smooth HUD font instead of the pixel font.
     */
    private final class HudEditBox extends EditBox {
        private int scroll;

        HudEditBox(Font font, int x, int y, int width, int height, Component message) {
            super(font, x, y, width, height, message);
        }

        private int w(String text) {
            return HudKit.width(VehicleRadioScreen.this.font, Component.literal(text));
        }

        /** Index in the value nearest to screen x. */
        private int indexAt(double mouseX) {
            String value = this.getValue();
            this.scroll = Mth.clamp(this.scroll, 0, value.length());
            double rel = mouseX - this.getX();
            int i = this.scroll;
            while (i < value.length()) {
                int left = w(value.substring(this.scroll, i));
                int right = w(value.substring(this.scroll, i + 1));
                if (rel < (left + right) / 2.0D) break;
                i++;
            }
            return i;
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            if (doubleClick) {
                this.moveCursorToEnd(false);
                this.setHighlightPos(0);
                return;
            }
            this.moveCursorTo(indexAt(event.x()), event.hasShiftDown());
        }

        @Override
        protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
            this.moveCursorTo(indexAt(event.x()), true);
        }

        @Override
        public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
            if (!this.isVisible()) return;
            String value = this.getValue();
            int cursor = Mth.clamp(this.getCursorPosition(), 0, value.length());
            int anchor = Mth.clamp(((EditBoxAccessor) (Object) this).jeg$getHighlightPos(), 0, value.length());
            int room = this.getWidth() - 2;
            // Scroll just enough to keep the cursor in view.
            this.scroll = Mth.clamp(this.scroll, 0, value.length());
            if (this.scroll > cursor) this.scroll = cursor;
            while (this.scroll < cursor && w(value.substring(this.scroll, cursor)) > room) this.scroll++;
            int end = this.scroll;
            while (end < value.length() && w(value.substring(this.scroll, end + 1)) <= room) end++;
            String visible = value.substring(this.scroll, end);

            Font font = VehicleRadioScreen.this.font;
            int x = this.getX();
            int ty = this.getY() + (this.getHeight() - HudKit.CAP) / 2;
            if (value.isEmpty() && !this.isFocused()) {
                HudKit.text(g, font, Component.translatable("gui.jeg.radio.url_hint"), x, ty, HudKit.FAINT);
                return;
            }
            int lo = Mth.clamp(Math.min(anchor, cursor), this.scroll, end);
            int hi = Mth.clamp(Math.max(anchor, cursor), this.scroll, end);
            if (hi > lo) {
                g.fill(x + w(value.substring(this.scroll, lo)), ty - 2, x + w(value.substring(this.scroll, hi)), ty + HudKit.CAP + 2,
                        HudKit.fade(HudKit.INFO, 0.45F));
            }
            HudKit.text(g, font, visible, x, ty, HudKit.TEXT);
            if (this.isFocused() && (Util.getMillis() / 500L) % 2L == 0L && cursor >= this.scroll && cursor <= end) {
                int cx = x + w(value.substring(this.scroll, cursor));
                g.fill(cx, ty - 2, cx + 1, ty + HudKit.CAP + 2, HudKit.TEXT);
            }
        }
    }

    private String trimHud(String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        if (HudKit.width(this.font, Component.literal(text)) <= maxWidth) return text;
        String ellipsis = "...";
        int ellipsisW = HudKit.width(this.font, Component.literal(ellipsis));
        int limit = Math.max(0, maxWidth - ellipsisW);
        int lo = 0, hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (HudKit.width(this.font, Component.literal(text.substring(0, mid))) <= limit) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return text.substring(0, lo) + ellipsis;
    }

    private static String formatTime(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long mins = sec / 60L;
        long rem = sec % 60L;
        return mins + ":" + (rem < 10L ? "0" : "") + rem;
    }

    /** Convenience opener used by keybinds and {@link VehicleScreen}. */
    public static void open(int vehicleId) {
        Minecraft.getInstance().setScreen(new VehicleRadioScreen(vehicleId));
    }
}
