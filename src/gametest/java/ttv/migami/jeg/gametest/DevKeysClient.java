package ttv.migami.jeg.gametest;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Dev-only: {@code /jegkey <name> [ticks]} presses a key binding as if the player pressed it, for driving the game from
 * outside (mcpfabric's control tools only hold the vanilla movement keys). {@code name} is a binding id such as
 * {@code key.jeg.vehicle_tow}, or just {@code vehicle_tow} for JEG's own. {@code /jegkey list} lists JEG's bindings.
 * {@code /jegstick <dx> <dy> <ticks>} moves the cursor that many pixels each tick, as a hand on the mouse would: an
 * aircraft flies from the cursor's movement, which mcpfabric cannot make (negative dy pulls the nose up).
 * {@code /jegclick <x> <y> [shift]} clicks the open screen at GUI coordinates, and {@code /jegclick slot <index> [shift]}
 * on a menu slot's centre, as a real left click (mcpfabric's ui.click only takes named widgets; shift 1 holds Shift).
 * {@code /jegsounds <ticks>} logs every sound the client starts for that long (id, volume, pitch, tick, looping), in
 * the log as {@code [jegsounds]} lines and as a count per id in chat: we can't hear the game.
 * Lives in the gametest source set, so it reaches only dev and pack-client runs, never the shipped jar.
 */
public final class DevKeysClient implements ClientModInitializer {
    /** Bindings held down, with the client ticks left before they are released. */
    private static final Map<KeyMapping, Integer> HELD = new HashMap<>();
    /** The cursor movement /jegstick asked for: pixels a tick across and down, and the ticks left. */
    private static double stickX;
    private static double stickY;
    private static int stickTicks;
    /** Ticks left for /jegmouse, and the count since it started. */
    private static int mouseTicks;
    private static int mouseTick;
    private static final org.slf4j.Logger MOUSE_LOG = org.slf4j.LoggerFactory.getLogger("jeg-devkeys");

    private static void logMouse(Minecraft minecraft) {
        if (mouseTicks <= 0) {
            mouseTick = 0;
            return;
        }
        mouseTicks--;
        if (mouseTick++ % 10 != 0 || minecraft.player == null) {
            return;
        }
        var player = minecraft.player;
        String hull = player.getVehicle() instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity vehicle
                ? String.format(java.util.Locale.ROOT, "seat %d hull %.2f", vehicle.getSeatIndex(player), vehicle.getXRot()) : "not aboard";
        MOUSE_LOG.info(String.format(java.util.Locale.ROOT,
                "[jegmouse] t%d cursor %.1f,%.1f dY %.3f lerpY %.4f grabbed %s focused %s screen %s view %.2f/%.2f %s camera %s",
                mouseTick - 1, minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos(),
                ttv.migami.jeg.vehicle.client.VehicleClientState.mouseDeltaY(), ttv.migami.jeg.vehicle.client.VehicleClientState.mouseLerpY(),
                minecraft.mouseHandler.isMouseGrabbed(), minecraft.isWindowActive(),
                minecraft.screen == null ? "-" : minecraft.screen.getClass().getSimpleName(),
                player.getXRot(), player.xRotO, hull, minecraft.options.getCameraType()));
    }

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegclearchat").executes(ctx -> {
                    Minecraft.getInstance().gui.getChat().clearMessages(false);
                    return 1;
                })));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            dispatcher.register(LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegdebugboxes").executes(ctx -> {
                Minecraft.getInstance().debugEntries.toggleStatus(net.minecraft.client.gui.components.debug.DebugScreenEntries.ENTITY_HITBOXES);
                return 1;
            }));
            dispatcher.register(LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegflightstate").executes(ctx -> {
                var player = Minecraft.getInstance().player;
                if (player == null || !(player.getVehicle() instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity v)) return 0;
                MOUSE_LOG.info("[airframe-health] {}", v.vehicleHealth());
                MOUSE_LOG.info(String.format(java.util.Locale.ROOT,
                        "[flightstate] %d %.2f %.2f %.2f %.2f %.2f %.2f %.2f %b",
                        v.getSeatIndex(player), v.getX(), v.getY(), v.getZ(), v.getYRot(), v.getXRot(),
                        v.getDeltaMovement().length(), v.jetThrottle(), v.onGround()));
                return 1;
            }));
            dispatcher.register(LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegquitclient").executes(ctx -> {
                Minecraft.getInstance().stop();
                return 1;
            }));
        });
        ChinookDevTools.init();
        BlastDevTools.init();
        RadioDevTools.init();
        DriveDevTools.init();
        // The window opens unfocused (WindowNoFocusMixin), out of the user's way: don't stop for the pause menu or drop
        // to the 10 FPS AFK cap after 10 minutes without real keyboard/mouse input.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            client.options.pauseOnLostFocus = false;
            client.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegkey")
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("list").executes(DevKeysClient::list))
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, String>argument("key", StringArgumentType.word())
                                .executes(context -> press(context, 1))
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ticks", IntegerArgumentType.integer(1, 1200))
                                        .executes(context -> press(context, IntegerArgumentType.getInteger(context, "ticks")))))));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegstick")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("dx", IntegerArgumentType.integer(-200, 200))
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("dy", IntegerArgumentType.integer(-200, 200))
                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ticks", IntegerArgumentType.integer(1, 1200))
                                                .executes(DevKeysClient::stick))))));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegclick")
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("slot")
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("index", IntegerArgumentType.integer(0, 512))
                                        .executes(context -> clickSlot(context, false))
                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("shift", IntegerArgumentType.integer(0, 1))
                                                .executes(context -> clickSlot(context, IntegerArgumentType.getInteger(context, "shift") == 1)))))
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("x", IntegerArgumentType.integer(0, 10000))
                                .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("y", IntegerArgumentType.integer(0, 10000))
                                        .executes(context -> clickAt(context, false))
                                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("shift", IntegerArgumentType.integer(0, 1))
                                                .executes(context -> clickAt(context, IntegerArgumentType.getInteger(context, "shift") == 1)))))));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegsounds")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ticks", IntegerArgumentType.integer(1, 2400))
                                .executes(DevKeysClient::sounds))));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegfps")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("seconds", IntegerArgumentType.integer(1, 120))
                                .executes(DevKeysClient::fps))));
        // /jegreload: reloads the resource packs (F3+T), for before/after sound and texture checks.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegreload").executes(context -> {
                    net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
                    return 1;
                })));
        // /jegview <chunks>: render distance at run time (the pack's player snapshot overrides options.txt at launch).
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegview")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("chunks", IntegerArgumentType.integer(2, 32))
                                .executes(context -> {
                                    int chunks = IntegerArgumentType.getInteger(context, "chunks");
                                    net.minecraft.client.Minecraft.getInstance().options.renderDistance().set(chunks);
                                    context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("render distance " + chunks));
                                    return 1;
                                }))));
        // /jegcontacts: the far enemy contacts this client has and the stand-ins' cost per frame since the last call.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegcontacts").executes(context -> {
                    long frames = ttv.migami.jeg.vehicle.client.EnemyContactsClient.frames;
                    String line = String.format(java.util.Locale.ROOT, "contacts %s| %d frames, %.1f drawn, extract %.1f us + submit %.1f us a frame",
                            ttv.migami.jeg.vehicle.client.EnemyContactsClient.describe(), frames,
                            frames == 0 ? 0.0D : (double) ttv.migami.jeg.vehicle.client.EnemyContactsClient.drawnTotal / frames,
                            frames == 0 ? 0.0D : ttv.migami.jeg.vehicle.client.EnemyContactsClient.extractNanos / 1000.0D / frames,
                            frames == 0 ? 0.0D : ttv.migami.jeg.vehicle.client.EnemyContactsClient.submitNanos / 1000.0D / frames);
                    // Singleplayer: the integrated server shares this JVM, so its counters are read directly.
                    line += String.format(java.util.Locale.ROOT, " | server: track %.3f us x %d, send %.1f us x %d, %d packets",
                            ttv.migami.jeg.vehicle.ai.EnemyContacts.trackCalls == 0 ? 0.0D
                                    : ttv.migami.jeg.vehicle.ai.EnemyContacts.trackNanos / 1000.0D / ttv.migami.jeg.vehicle.ai.EnemyContacts.trackCalls,
                            ttv.migami.jeg.vehicle.ai.EnemyContacts.trackCalls,
                            ttv.migami.jeg.vehicle.ai.EnemyContacts.sendCalls == 0 ? 0.0D
                                    : ttv.migami.jeg.vehicle.ai.EnemyContacts.sendNanos / 1000.0D / ttv.migami.jeg.vehicle.ai.EnemyContacts.sendCalls,
                            ttv.migami.jeg.vehicle.ai.EnemyContacts.sendCalls, ttv.migami.jeg.vehicle.ai.EnemyContacts.sentPackets);
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.measure = true;
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.trackNanos = 0;
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.trackCalls = 0;
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.sendNanos = 0;
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.sendCalls = 0;
                    ttv.migami.jeg.vehicle.ai.EnemyContacts.sentPackets = 0;
                    org.slf4j.LoggerFactory.getLogger("jeg-dev").info("[jegcontacts] {}", line);
                    context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal(line));
                    ttv.migami.jeg.vehicle.client.EnemyContactsClient.frames = 0;
                    ttv.migami.jeg.vehicle.client.EnemyContactsClient.drawnTotal = 0;
                    ttv.migami.jeg.vehicle.client.EnemyContactsClient.extractNanos = 0;
                    ttv.migami.jeg.vehicle.client.EnemyContactsClient.submitNanos = 0;
                    return 1;
                })));
        // /jegcull on|off: the vehicle renderer's culling (VehicleDrawCulling), for /jegfps A/B play-tests.
        // /jegcull spill on|off: only the lamp-spill reuse. /jegcull check on|off: draw each spill face both ways and
        // compare (reports how many faces differed; must be 0).
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegcull")
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> cull(context, true)))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> cull(context, false)))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("spill")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> spill(context, true)))
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> spill(context, false))))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("turns")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> turns(context, true)))
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> turns(context, false))))
                        .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("check")
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("on").executes(context -> check(context, true)))
                                .then(LiteralArgumentBuilder.<FabricClientCommandSource>literal("off").executes(context -> check(context, false))))));
        // /jegturret: the riding vehicle's turret as this client draws it, and the seat, for play-tests.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegturret").executes(context -> {
                    var player = Minecraft.getInstance().player;
                    if (player == null || !(player.getVehicle() instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity vehicle)) {
                        context.getSource().sendError(Component.literal("Not aboard a vehicle"));
                        return 0;
                    }
                    context.getSource().sendFeedback(Component.literal(String.format(java.util.Locale.ROOT,
                            "[jegturret] seat %d yaw %.1f pitch %.1f hull %.1f look %.1f/%.1f camera %s",
                            vehicle.getSeatIndex(player), vehicle.turretYaw(1.0F), vehicle.turretPitch(1.0F), vehicle.getYRot(),
                            player.getYRot(), player.getXRot(), Minecraft.getInstance().options.getCameraType())));
                    return 1;
                })));
        // /jegmouse <ticks>: logs what the pilot's client makes of the mouse every 10 ticks ([jegmouse] lines), for the
        // AH-6 pitch drift (2026-12-02): cursor, the per-tick delta and the smoothed stick, focus and grab, the view and hull pitch.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                LiteralArgumentBuilder.<FabricClientCommandSource>literal("jegmouse")
                        .then(RequiredArgumentBuilder.<FabricClientCommandSource, Integer>argument("ticks", IntegerArgumentType.integer(1, 2400))
                                .executes(context -> {
                                    mouseTicks = IntegerArgumentType.getInteger(context, "ticks");
                                    context.getSource().sendFeedback(Component.literal("Logging the mouse for " + mouseTicks + " ticks"));
                                    return 1;
                                }))));
        ClientTickEvents.START_CLIENT_TICK.register(DevKeysClient::moveCursor);
        ClientTickEvents.END_CLIENT_TICK.register(DevKeysClient::logMouse);
        ClientTickEvents.END_CLIENT_TICK.register(DevKeysClient::tick);
        ClientTickEvents.END_CLIENT_TICK.register(DevKeysClient::sampleFps);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.options.inactivityFpsLimit().get() == net.minecraft.client.InactivityFpsLimit.AFK) {
                client.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
            }
            client.getFramerateLimitTracker().onInputReceived();
        });
    }

    // /jegfps <seconds>: the game's frame rate over that long, for comparing settings (shader options) by play-test,
    // since mcpfabric reports none and the F3 overlay can't be opened through a key binding. Averages the game's own
    // per-second counter and takes the last frame's time each tick for the slow frames.
    private static int fpsTicksLeft;
    private static final java.util.List<Integer> FPS_SAMPLES = new java.util.ArrayList<>();
    private static final java.util.List<Long> FRAME_NS_SAMPLES = new java.util.ArrayList<>();
    private static int lastFpsSecond = -1;

    private static int cull(CommandContext<FabricClientCommandSource> context, boolean on) {
        ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.set(on);
        context.getSource().sendFeedback(Component.literal("[jegcull] vehicle draw culling " + (on ? "on" : "off")
                + " (so far: " + ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.quadsMasked + " quads masked, "
                + ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.evenDraws + " one-light draws)"));
        return 1;
    }

    private static int spill(CommandContext<FabricClientCommandSource> context, boolean on) {
        ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.spillReuse = on;
        context.getSource().sendFeedback(Component.literal("[jegcull] lamp-spill reuse " + (on ? "on" : "off")));
        return 1;
    }

    private static int turns(CommandContext<FabricClientCommandSource> context, boolean on) {
        ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.cubeTurns = on;
        context.getSource().sendFeedback(Component.literal("[jegcull] zero-angle cube turns skipped: " + on));
        return 1;
    }

    private static int check(CommandContext<FabricClientCommandSource> context, boolean on) {
        ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.spillCheck = on;
        String line = "[jegcull] spill check " + (on ? "on" : "off") + ": "
                + ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.spillFacesChecked + " faces compared, "
                + ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.spillFacesDiffering + " differed or lit a cube out of reach, "
                + ttv.migami.jeg.vehicle.client.render.VehicleDrawCulling.spillCubesSkipped + " cubes out of reach";
        context.getSource().sendFeedback(Component.literal(line));
        org.slf4j.LoggerFactory.getLogger("jegcull").info(line);
        return 1;
    }

    private static int fps(CommandContext<FabricClientCommandSource> context) {
        fpsTicksLeft = IntegerArgumentType.getInteger(context, "seconds") * 20;
        FPS_SAMPLES.clear();
        FRAME_NS_SAMPLES.clear();
        lastFpsSecond = -1;
        context.getSource().sendFeedback(Component.literal("[jegfps] sampling " + fpsTicksLeft / 20 + " s"));
        return 1;
    }

    private static void sampleFps(Minecraft client) {
        if (fpsTicksLeft <= 0) {
            return;
        }
        fpsTicksLeft--;
        FRAME_NS_SAMPLES.add(client.getFrameTimeNs());
        int second = fpsTicksLeft / 20;
        if (second != lastFpsSecond) {
            lastFpsSecond = second;
            FPS_SAMPLES.add(client.getFps());
        }
        if (fpsTicksLeft == 0 && client.player != null) {
            double avg = FPS_SAMPLES.stream().mapToInt(Integer::intValue).average().orElse(0);
            int min = FPS_SAMPLES.stream().mapToInt(Integer::intValue).min().orElse(0);
            java.util.List<Long> sorted = new java.util.ArrayList<>(FRAME_NS_SAMPLES);
            sorted.sort(null);
            double p99ms = sorted.isEmpty() ? 0 : sorted.get(Math.min(sorted.size() - 1, (int) (sorted.size() * 0.99))) / 1.0e6;
            double medianMs = sorted.isEmpty() ? 0 : sorted.get(sorted.size() / 2) / 1.0e6;
            String line = String.format(java.util.Locale.ROOT, "[jegfps] avg %.1f fps, min %d fps, frame median %.2f ms, p99 %.2f ms (%d s)",
                    avg, min, medianMs, p99ms, FPS_SAMPLES.size());
            client.gui.getChat().addClientSystemMessage(Component.literal(line));
            org.slf4j.LoggerFactory.getLogger("jegfps").info(line);
        }
    }

    private static int press(CommandContext<FabricClientCommandSource> context, int ticks) {
        String name = StringArgumentType.getString(context, "key");
        KeyMapping mapping = KeyMapping.get(name.contains(".") ? name : "key.jeg." + name);
        if (mapping == null) {
            context.getSource().sendError(Component.literal("No key binding " + name + "; try /jegkey list"));
            return 0;
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        KeyMapping.set(key, true);
        KeyMapping.click(key);
        HELD.put(mapping, ticks);
        context.getSource().sendFeedback(Component.literal("Pressed " + mapping.getName() + " for " + ticks + " ticks"));
        return 1;
    }

    private static int clickAt(CommandContext<FabricClientCommandSource> context, boolean shift) {
        return click(context, IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "y"), shift);
    }

    private static int clickSlot(CommandContext<FabricClientCommandSource> context, boolean shift) {
        if (!(Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen)) {
            context.getSource().sendError(Component.literal("No container screen open"));
            return 0;
        }
        int index = IntegerArgumentType.getInteger(context, "index");
        if (index >= screen.getMenu().slots.size()) {
            context.getSource().sendError(Component.literal("No slot " + index));
            return 0;
        }
        var slot = screen.getMenu().slots.get(index);
        try {
            var left = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("leftPos");
            var top = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("topPos");
            left.setAccessible(true);
            top.setAccessible(true);
            return click(context, left.getInt(screen) + slot.x + 8, top.getInt(screen) + slot.y + 8, shift);
        } catch (ReflectiveOperationException e) {
            context.getSource().sendError(Component.literal("jegclick: " + e));
            return 0;
        }
    }

    /** A left click at GUI coordinates on the open screen: press and release, with Shift held if asked. */
    private static int click(CommandContext<FabricClientCommandSource> context, int x, int y, boolean shift) {
        var screen = Minecraft.getInstance().screen;
        if (screen == null) {
            context.getSource().sendError(Component.literal("No screen open"));
            return 0;
        }
        var info = new net.minecraft.client.input.MouseButtonInfo(0, shift ? 1 : 0);
        var event = new net.minecraft.client.input.MouseButtonEvent(x, y, info);
        boolean handled = screen.mouseClicked(event, false);
        screen.mouseReleased(event);
        context.getSource().sendFeedback(Component.literal("Clicked " + x + ", " + y + (shift ? " with Shift" : "") + (handled ? "" : " (not handled)")));
        return 1;
    }

    private static final org.slf4j.Logger SOUND_LOG = org.slf4j.LoggerFactory.getLogger("jegsounds");
    private static final Map<String, Integer> HEARD = new java.util.TreeMap<>();
    private static int soundTicks;
    private static int soundTick;
    private static net.minecraft.client.sounds.SoundEventListener soundListener;

    private static int sounds(CommandContext<FabricClientCommandSource> context) {
        var manager = Minecraft.getInstance().getSoundManager();
        if (soundListener == null) {
            soundListener = (sound, events, range) -> {
                if (soundTicks <= 0) return;
                String id = sound.getIdentifier().toString();
                synchronized (HEARD) {
                    HEARD.merge(id, 1, Integer::sum);
                }
                SOUND_LOG.info("[jegsounds] t{} {} vol {} pitch {} loop {} rel {} at {} {} {}", soundTick, id,
                        String.format("%.2f", sound.getVolume()), String.format("%.2f", sound.getPitch()), sound.isLooping(),
                        sound.isRelative(), (int) sound.getX(), (int) sound.getY(), (int) sound.getZ());
            };
            manager.addListener(soundListener);
        }
        synchronized (HEARD) {
            HEARD.clear();
        }
        soundTick = 0;
        soundTicks = IntegerArgumentType.getInteger(context, "ticks");
        context.getSource().sendFeedback(Component.literal("Logging sounds for " + soundTicks + " ticks"));
        return 1;
    }

    private static void soundTick(Minecraft minecraft) {
        if (soundTicks <= 0) return;
        soundTick++;
        if (soundTick % 20 == 0) {
            logPlaying(minecraft);
        }
        if (--soundTicks == 0) {
            String summary;
            synchronized (HEARD) {
                summary = HEARD.entrySet().stream().map(e -> e.getKey().replace("jeg:", "") + " x" + e.getValue())
                        .collect(Collectors.joining(", "));
            }
            SOUND_LOG.info("[jegsounds] summary: {}", summary);
            minecraft.gui.getChat().addClientSystemMessage(Component.literal("Sounds: " + summary));
        }
    }

    /** Every playing JEG sound with its volume now (a loop's volume changes as it plays; the listener sees only its start). */
    private static void logPlaying(Minecraft minecraft) {
        try {
            Object engine = null;
            for (var field : minecraft.getSoundManager().getClass().getDeclaredFields()) {
                if (field.getType().getSimpleName().equals("SoundEngine")) {
                    field.setAccessible(true);
                    engine = field.get(minecraft.getSoundManager());
                }
            }
            if (engine == null) return;
            StringBuilder line = new StringBuilder();
            for (var field : engine.getClass().getDeclaredFields()) {
                if (!Map.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(engine);
                if (map == null || map.isEmpty() || !(map.keySet().iterator().next() instanceof net.minecraft.client.resources.sounds.SoundInstance)) continue;
                for (Object key : new java.util.ArrayList<>(map.keySet())) {
                    var sound = (net.minecraft.client.resources.sounds.SoundInstance) key;
                    String id = sound.getIdentifier().toString();
                    if (!id.startsWith("jeg:")) continue;
                    line.append(id.substring(4)).append(' ').append(String.format("%.2f", sound.getVolume()))
                            .append('/').append(String.format("%.2f", sound.getPitch())).append("; ");
                }
                break;
            }
            SOUND_LOG.info("[jegsounds] t{} playing: {}", soundTick, line);
        } catch (ReflectiveOperationException | RuntimeException e) {
            SOUND_LOG.info("[jegsounds] playing: {}", e.toString());
        }
    }

    private static int stick(CommandContext<FabricClientCommandSource> context) {
        stickX = IntegerArgumentType.getInteger(context, "dx");
        stickY = IntegerArgumentType.getInteger(context, "dy");
        stickTicks = IntegerArgumentType.getInteger(context, "ticks");
        context.getSource().sendFeedback(Component.literal("Stick " + (int) stickX + ", " + (int) stickY + " a tick for " + stickTicks + " ticks"));
        return 1;
    }

    /**
     * Moves the cursor as a real mouse event would: the mouse handler's own onMove (what a GLFW cursor event calls), and
     * the real cursor put there too. Setting only the handler's position snapped back on the next real event, a flick
     * the size of every move so far (it put the bush plane's nose down 9 degrees mid-climb).
     */
    private static void moveCursor(Minecraft minecraft) {
        if (stickTicks <= 0) {
            return;
        }
        stickTicks--;
        try {
            var handler = minecraft.mouseHandler;
            long window = minecraft.getWindow().handle();
            double x = handler.xpos() + stickX;
            double y = handler.ypos() + stickY;
            org.lwjgl.glfw.GLFW.glfwSetCursorPos(window, x, y);
            var onMove = handler.getClass().getDeclaredMethod("onMove", long.class, double.class, double.class);
            onMove.setAccessible(true);
            onMove.invoke(handler, window, x, y);
        } catch (ReflectiveOperationException e) {
            stickTicks = 0;
            minecraft.gui.getChat().addClientSystemMessage(Component.literal("jegstick: " + e));
        }
    }

    private static int list(CommandContext<FabricClientCommandSource> context) {
        String names = java.util.Arrays.stream(Minecraft.getInstance().options.keyMappings)
                .map(KeyMapping::getName)
                .filter(name -> name.startsWith("key.jeg."))
                .map(name -> name.substring("key.jeg.".length()))
                .sorted()
                .collect(Collectors.joining(", "));
        context.getSource().sendFeedback(Component.literal(names));
        return 1;
    }

    private static void tick(Minecraft minecraft) {
        soundTick(minecraft);
        HELD.entrySet().removeIf(entry -> {
            int left = entry.getValue() - 1;
            if (left > 0) {
                entry.setValue(left);
                return false;
            }
            KeyMapping.set(InputConstants.getKey(entry.getKey().saveString()), false);
            return true;
        });
    }
}
