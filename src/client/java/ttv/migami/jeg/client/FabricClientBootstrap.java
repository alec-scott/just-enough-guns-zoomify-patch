package ttv.migami.jeg.client;

import net.minecraft.sounds.SoundSource;
import ttv.migami.jeg.init.ModSounds;
import ttv.migami.jeg.gun.GunWeight;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import ttv.migami.jeg.gun.MinigunSpin;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.audio.StunRingingSound;
import ttv.migami.jeg.client.handler.AimingHandler;
import ttv.migami.jeg.client.medal.MedalManager;
import ttv.migami.jeg.client.render.BulletTrailRenderer;
import ttv.migami.jeg.client.render.entity.BulletRenderer;
import ttv.migami.jeg.client.render.entity.GhoulRenderer;
import ttv.migami.jeg.client.render.entity.PhantomGunnerGeoRenderer;
import ttv.migami.jeg.client.render.entity.RaidEntityRenderer;
import ttv.migami.jeg.client.render.entity.TerrorPhantomGeoRenderer;
import ttv.migami.jeg.client.screen.AttachmentScreen;
import ttv.migami.jeg.compat.ClientHooks;
import ttv.migami.jeg.entity.monster.phantom.PhantomGunner;
import ttv.migami.jeg.gun.GunScopeSupport;
import ttv.migami.jeg.init.ModEffects;
import ttv.migami.jeg.init.ModBlockEntities;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModMenuTypes;
import ttv.migami.jeg.item.AnimatedGunItem;
import ttv.migami.jeg.item.FlashlightAttachmentItem;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.item.MagazineItem;
import ttv.migami.jeg.item.attachment.GunAttachments;
import ttv.migami.jeg.menu.AttachmentMenu;
import ttv.migami.jeg.network.ClientNetworkHandler;
import ttv.migami.jeg.network.NetworkHandler;
import ttv.migami.jeg.vehicle.client.VehicleClientState;
import ttv.migami.jeg.vehicle.client.VehicleInputHandler;
import ttv.migami.jeg.vehicle.client.audio.VehicleFireSoundInstance;
import ttv.migami.jeg.vehicle.client.audio.VehicleRotaryGunAudio;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.client.render.A10Renderer;
import ttv.migami.jeg.vehicle.client.render.Ah6Renderer;
import ttv.migami.jeg.vehicle.client.render.Bmp2Renderer;
import ttv.migami.jeg.vehicle.client.render.Hpj11Renderer;
import ttv.migami.jeg.vehicle.client.render.LaserTowerRenderer;
import ttv.migami.jeg.vehicle.client.render.Lav150Renderer;
import ttv.migami.jeg.vehicle.client.render.Lav25Renderer;
import ttv.migami.jeg.vehicle.client.render.LavAdRenderer;
import ttv.migami.jeg.vehicle.client.render.Mi28Renderer;
import ttv.migami.jeg.vehicle.client.render.SpeedboatRenderer;
import ttv.migami.jeg.vehicle.client.render.Tom6Renderer;
import ttv.migami.jeg.vehicle.client.render.VehicleDecoyRenderer;
import ttv.migami.jeg.vehicle.client.render.VehicleGeoRenderer;
import ttv.migami.jeg.vehicle.client.render.VehicleMissileRenderer;
import ttv.migami.jeg.vehicle.client.render.WaveforceTowerRenderer;
import ttv.migami.jeg.vehicle.client.render.block.VehicleAssemblingTableBlockEntityRenderer;
import ttv.migami.jeg.vehicle.client.screen.VehicleAssemblingScreen;
import ttv.migami.jeg.vehicle.client.screen.VehicleChargingStationScreen;
import ttv.migami.jeg.vehicle.client.screen.VehicleScreen;
import ttv.migami.jeg.vehicle.menu.VehicleAssemblingMenu;
import ttv.migami.jeg.vehicle.menu.VehicleChargingStationMenu;
import ttv.migami.jeg.vehicle.menu.VehicleMenu;

public final class FabricClientBootstrap {
    private static final Gson GSON = new Gson();
    private static final Identifier MUZZLE_FLASH_TEXTURE = Reference.id("textures/effect/muzzle_flash.png");
    private static final double THIRD_PERSON_MUZZLE_FORWARD_OFFSET = 1.35D;
    private static final Identifier OVERHEAT_TEXTURE = Reference.id("textures/gui/timer/overheat.png");
    private static final Identifier HOLD_TEXTURE = Reference.id("textures/gui/timer/hold.png");
    private static final int FULL_BRIGHT = 0x00F000F0;
    private static final int TIMER_BAR_WIDTH = 64;
    private static final int TIMER_BAR_HEIGHT = 6;
    private static final int OFFHAND_FULL_PROMPT_TICKS = 30;
    private static final Component MAGAZINE_UNLOAD_PROMPT = Component.translatable("jeg.magazine.unload.prompt");
    private static final Component OFFHAND_FULL_PROMPT = Component.translatable("jeg.magazine.offhand_full.prompt");
    // Fabric 26.1 gun geo models point the muzzle toward negative local Z.
    private static final float MODEL_FRONT_CLUSTER_DEPTH = 0.45F;
    private static final float MODEL_FRONT_FACE_EPSILON = 0.02F;
    private static final List<String> FIRST_PERSON_MUZZLE_BONE_PRIORITY = List.of("front", "barrel", "gun_body", "bow_body");
    private static final Set<String> HIDDEN_FIRST_PERSON_BONES = Set.of(
            "left_arm",
            "right_arm",
            "fake_left_arm",
            "fake_right_arm",
            "attachment_bone",
            "railing",
            "silencer",
            "makeshift_stock",
            "light_stock",
            "tactical_stock",
            "weighted_stock",
            "light_grip",
            "vertical_grip",
            "angled_grip",
            "extended_mag",
            "extended_mag_2",
            "drum_mag",
            "drum_mag_2"
    );
    private static boolean registered;
    private static String lastContextualPromptText = "";
    private static boolean attackHeldLastTick;
    private static boolean aimingStateLastSent;
    private static boolean swapOffhandHeldLastTick;
    private static int offhandFullPromptTicks;
    private static long nextVisualShotTickMain;
    private static int rocketHoldTicks;
    private static boolean rocketHoldStartSent;
    private static boolean rocketShotSent;
    private static ItemStack lastMainHandStackReference = ItemStack.EMPTY;
    private static int lastMainHandSlot = -1;
    private static final Map<Integer, MuzzleFlashState> MUZZLE_FLASHES = new ConcurrentHashMap<>();
    private static final Map<Integer, VehicleFireSoundInstance> VEHICLE_FIRE_SOUNDS = new HashMap<>();
    private static final Set<String> ALT_MUZZLE_FLASH_IDS = Set.of(
            "subsonic_rifle",
            "flamethrower",
            "supersonic_shotgun",
            "hypersonic_cannon",
            "soulhunter_mk2",
            "blossom_rifle",
            "holy_shotgun"
    );
    private static final MuzzleFlashProfile DEFAULT_MUZZLE_FLASH = new MuzzleFlashProfile(0.8D, 0.0D, 3.96D, -4.785D);
    private static final Map<String, MuzzleFlashProfile> MUZZLE_FLASH_PROFILES = Map.ofEntries(
            Map.entry("abstract_gun", DEFAULT_MUZZLE_FLASH),
            Map.entry("assault_rifle", DEFAULT_MUZZLE_FLASH),
            Map.entry("finger_gun", new MuzzleFlashProfile(0.0D, 0.0D, 3.7D, -4.7D)),
            Map.entry("revolver", new MuzzleFlashProfile(0.8D, 0.0D, 4.695D, -2.785D)),
            Map.entry("waterpipe_shotgun", new MuzzleFlashProfile(0.8D, 0.0D, 3.89D, -7.89D)),
            Map.entry("custom_smg", new MuzzleFlashProfile(0.8D, 0.0D, 4.45D, -2.205D)),
            Map.entry("double_barrel_shotgun", new MuzzleFlashProfile(1.3D, 0.0D, 5.6D, -9.255D)),
            Map.entry("semi_auto_pistol", new MuzzleFlashProfile(0.8D, 0.0D, 5.645D, -2.2D)),
            Map.entry("semi_auto_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.43D, -7.305D)),
            Map.entry("pump_shotgun", new MuzzleFlashProfile(0.8D, 0.0D, 4.075D, -5.785D)),
            Map.entry("combat_pistol", new MuzzleFlashProfile(0.8D, 0.0D, 5.645D, -2.2D)),
            Map.entry("burst_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.34D, -5.865D)),
            Map.entry("combat_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.59D, -7.955D)),
            Map.entry("bolt_action_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.915D, -15.155D)),
            Map.entry("flare_gun", new MuzzleFlashProfile(0.8D, 0.0D, 4.695D, -2.04D)),
            Map.entry("blossom_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.4D, -9.7D)),
            Map.entry("holy_shotgun", new MuzzleFlashProfile(0.8D, 0.0D, 3.05D, -3.03D)),
            Map.entry("atlantean_spear", new MuzzleFlashProfile(0.8D, 0.0D, 2.05D, -4.03D)),
            Map.entry("typhoonee", new MuzzleFlashProfile(0.8D, 0.0D, 2.5D, -3.03D)),
            Map.entry("bubble_cannon", new MuzzleFlashProfile(0.8D, 0.0D, 2.5D, -3.03D)),
            Map.entry("repeating_shotgun", new MuzzleFlashProfile(0.8D, 0.0D, 4.645D, -10.635D)),
            Map.entry("infantry_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.495D, -9.655D)),
            Map.entry("service_rifle", new MuzzleFlashProfile(0.8D, 0.0D, 4.68D, -9.145D)),
            Map.entry("hollenfire_mk2", new MuzzleFlashProfile(0.8D, 0.0D, 4.68D, -7.645D)),
            Map.entry("soulhunter_mk2", new MuzzleFlashProfile(0.8D, 0.0D, 4.52D, -10.66D)),
            Map.entry("supersonic_shotgun", new MuzzleFlashProfile(1.0D, 0.0D, 4.315D, -5.855D)),
            Map.entry("hypersonic_cannon", new MuzzleFlashProfile(0.8D, 0.0D, 3.935D, -2.285D)),
            Map.entry("rocket_launcher", new MuzzleFlashProfile(1.3D, 0.0D, 4.695D, -8.015D)),
            Map.entry("grenade_launcher", new MuzzleFlashProfile(1.0D, 0.0D, 4.86D, -7.0D)),
            Map.entry("light_machine_gun", new MuzzleFlashProfile(0.8D, 0.0D, 4.88D, -10.0D)),
            Map.entry("flamethrower", new MuzzleFlashProfile(0.8D, 0.0D, 4.1D, -11.8D)),
            Map.entry("minigun", new MuzzleFlashProfile(1.0D, 0.0D, -1.1D, -13.0D)),
            Map.entry("vindicator_smg", new MuzzleFlashProfile(0.8D, 0.0D, 4.45D, -5.0D)),
            Map.entry("fire_sweeper", new MuzzleFlashProfile(0.8D, 0.0D, 4.645D, -10.635D)),
            Map.entry("phantom_smg", new MuzzleFlashProfile(0.8D, 0.0D, 4.45D, -2.205D))
    );
    private static final Map<Identifier, Optional<Vector3f>> FIRST_PERSON_MUZZLE_ANCHORS = new ConcurrentHashMap<>();
    private static FirstPersonGunPoseState firstPersonGunPose;
    private static StunRingingSound stunRingingSound;

    private static final class MuzzleFlashState {
        private int ticksRemaining;
        private final float random;

        private MuzzleFlashState(int ticksRemaining, float random) {
            this.ticksRemaining = ticksRemaining;
            this.random = random;
        }
    }

    private record MuzzleFlashProfile(double size, double xOffset, double yOffset, double zOffset) {}

    private static final class FirstPersonGunPoseState {
        private final HumanoidArm arm;
        private final Matrix4f pose;

        private FirstPersonGunPoseState(HumanoidArm arm, Matrix4f pose) {
            this.arm = arm;
            this.pose = pose;
        }
    }

    private FabricClientBootstrap() {}

    public static void init() {
        if (registered) {
            return;
        }
        registered = true;

        KeyBindings.init();
        ParticleFactoryRegistry.init();
        ttv.migami.jeg.vehicle.client.Ac130Airshow.init();
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES)
                .registerReloadListener(ttv.migami.jeg.vehicle.client.resource.DefaultVehicleResource.reloadListener());
        net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES)
                .registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
                    @Override
                    public net.minecraft.resources.Identifier getFabricId() {
                        return ttv.migami.jeg.Reference.id("ac130_sensor_pass");
                    }

                    @Override
                    public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager manager) {
                        ttv.migami.jeg.vehicle.client.overlay.Ac130SensorPass.reset();
                    }
                });
        UseItemCallback.EVENT.register((player, world, hand) -> {
            ItemStack held = player.getItemInHand(hand);
            if (held.getItem() instanceof GunItem) {
                return net.minecraft.world.InteractionResult.FAIL;
            }
            if (GunItem.tryStartWaterCooling(world, player, hand)) {
                player.startUsingItem(hand);
                return net.minecraft.world.InteractionResult.CONSUME;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });
        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            // A gun in hand aims on right-click instead of using the entity, except on a vehicle: with a gun out, a click
            // on a vehicle did nothing, so boarding "sometimes" failed (the user's review, 2026-11-18).
            if (player.getMainHandItem().getItem() instanceof GunItem
                    && !(entity instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity)) {
                return net.minecraft.world.InteractionResult.FAIL;
            }
            return net.minecraft.world.InteractionResult.PASS;
        });

        ClientHooks.setImpl(new ClientHooks.Impl() {
            @Override
            public void addDryFireRecoil(float amount) {
                GunRecoilHandler.addDryFire(amount);
            }

            @Override
            public void addShotRecoil(float amount) {
                GunRecoilHandler.addShot(amount);
            }

            @Override
            public void addBulletTrail(net.minecraft.world.phys.Vec3 start, net.minecraft.world.phys.Vec3 end, int color, float size) {
                BulletTrailRenderer.addInstantTrail(start, end, color, size);
            }
        });

        ClientNetworkHandler.initClient();
        ClientSetup.registerClientExtensions(new RegisterClientExtensionsEvent());

        EntityRendererRegistry.register(ModEntities.GHOUL.get(), GhoulRenderer::new);
        EntityRendererRegistry.register(ModEntities.BULLET.get(), BulletRenderer::new);
        EntityRendererRegistry.register(ModEntities.GRENADE.get(), context -> new ThrownItemRenderer<>(context, 1.0F, true));
        EntityRendererRegistry.register(ModEntities.STUN_GRENADE.get(), context -> new ThrownItemRenderer<>(context, 1.0F, true));
        EntityRendererRegistry.register(ModEntities.SMOKE_GRENADE.get(), context -> new ThrownItemRenderer<>(context, 1.0F, true));
        EntityRendererRegistry.register(ModEntities.MOLOTOV_COCKTAIL.get(), context -> new ThrownItemRenderer<>(context, 1.0F, true));
        EntityRendererRegistry.register(ModEntities.WATER_BOMB.get(), context -> new ThrownItemRenderer<>(context, 1.0F, true));
        EntityRendererRegistry.register(ModEntities.PHANTOM_GUNNER.get(), PhantomGunnerGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.PHANTOM_GUNNER_MINION.get(), PhantomGunnerGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TERROR_PHANTOM.get(), TerrorPhantomGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TERROR_PHANTOM_GUARDIAN.get(), TerrorPhantomGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.RAID_ENTITY.get(), RaidEntityRenderer::new);
        EntityRendererRegistry.register(ModEntities.TEST_WHEEL_VEHICLE.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.LIGHT_COMBAT_VEHICLE.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TEST_HELICOPTER.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TEST_BOAT.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TEST_ARTILLERY.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TEST_AIRCRAFT.get(), VehicleGeoRenderer::new);
        EntityRendererRegistry.register(ModEntities.TRUCK.get(), ttv.migami.jeg.vehicle.client.render.SupportVehicleRenderer::new);
        EntityRendererRegistry.register(ModEntities.LAV150.get(), Lav150Renderer::new);
        EntityRendererRegistry.register(ModEntities.LAV25.get(), Lav25Renderer::new);
        EntityRendererRegistry.register(ModEntities.LAVAD.get(), LavAdRenderer::new);
        EntityRendererRegistry.register(ModEntities.PICKUP.get(), context -> new ttv.migami.jeg.vehicle.client.render.PickupRenderer<>(context, "pickup"));
        EntityRendererRegistry.register(ModEntities.PICKUP_HMG.get(), context -> new ttv.migami.jeg.vehicle.client.render.PickupRenderer<>(context, "pickup_hmg"));
        EntityRendererRegistry.register(ModEntities.PICKUP_ROCKET.get(), context -> new ttv.migami.jeg.vehicle.client.render.PickupRenderer<>(context, "pickup_rocket"));
        EntityRendererRegistry.register(ModEntities.PICKUP_TOW.get(), context -> new ttv.migami.jeg.vehicle.client.render.PickupRenderer<>(context, "pickup_tow"));
        EntityRendererRegistry.register(ModEntities.SPEEDBOAT.get(), SpeedboatRenderer::new);
        EntityRendererRegistry.register(ModEntities.AH6.get(), Ah6Renderer::new);
        EntityRendererRegistry.register(ModEntities.CH47.get(), ttv.migami.jeg.vehicle.client.render.Ch47Renderer::new);
        EntityRendererRegistry.register(ModEntities.A10.get(), A10Renderer::new);
        EntityRendererRegistry.register(ModEntities.BMP2.get(), Bmp2Renderer::new);
        EntityRendererRegistry.register(ModEntities.BULLDOZER.get(), ttv.migami.jeg.vehicle.client.render.BulldozerRenderer::new);
        EntityRendererRegistry.register(ModEntities.MI28.get(), Mi28Renderer::new);
        EntityRendererRegistry.register(ModEntities.AC130.get(), ttv.migami.jeg.vehicle.client.render.Ac130Renderer::new);
        EntityRendererRegistry.register(ModEntities.TOM6.get(), Tom6Renderer::new);
        EntityRendererRegistry.register(ModEntities.LASER_TOWER.get(), LaserTowerRenderer::new);
        EntityRendererRegistry.register(ModEntities.SENTRY.get(), ttv.migami.jeg.vehicle.client.render.SentryRenderer::new);
        EntityRendererRegistry.register(ModEntities.HPJ11.get(), Hpj11Renderer::new);
        EntityRendererRegistry.register(ModEntities.FLAK.get(), ttv.migami.jeg.vehicle.client.render.FlakCannonRenderer::new);
        EntityRendererRegistry.register(ModEntities.MORTAR.get(), ttv.migami.jeg.vehicle.client.render.MortarRenderer::new);
        // A round at 200 m/s is a blur nobody sees: it is heard and its blast is drawn (MissileBlastPayload).
        EntityRendererRegistry.register(ModEntities.MORTAR_ROUND.get(), net.minecraft.client.renderer.entity.NoopRenderer::new);
        EntityRendererRegistry.register(ModEntities.MK42.get(), ttv.migami.jeg.vehicle.client.render.Mk42Renderer::new);
        EntityRendererRegistry.register(ModEntities.BL132.get(), ttv.migami.jeg.vehicle.client.render.Bl132Renderer::new);
        EntityRendererRegistry.register(ModEntities.TOW.get(), ttv.migami.jeg.vehicle.client.render.TowRenderer::new);
        EntityRendererRegistry.register(ModEntities.TYPE63.get(), ttv.migami.jeg.vehicle.client.render.Type63Renderer::new);
        EntityRendererRegistry.register(ModEntities.HOWITZER.get(), ttv.migami.jeg.vehicle.client.render.HowitzerRenderer::new);
        EntityRendererRegistry.register(ModEntities.PLZ05.get(), ttv.migami.jeg.vehicle.client.render.Plz05Renderer::new);
        EntityRendererRegistry.register(ModEntities.YX100.get(), ttv.migami.jeg.vehicle.client.render.Yx100Renderer::new);
        EntityRendererRegistry.register(ModEntities.CANNON_SHELL.get(), net.minecraft.client.renderer.entity.NoopRenderer::new);
        EntityRendererRegistry.register(ModEntities.WAVEFORCE_TOWER.get(), WaveforceTowerRenderer::new);
        EntityRendererRegistry.register(ModEntities.VEHICLE_DECOY.get(), VehicleDecoyRenderer::new);
        EntityRendererRegistry.register(ModEntities.VEHICLE_MISSILE.get(), VehicleMissileRenderer::new);

        BlockEntityRendererRegistry.register(ModBlockEntities.VEHICLE_ASSEMBLING_TABLE.get(), VehicleAssemblingTableBlockEntityRenderer::new);
        registerMenuScreen(ModMenuTypes.ATTACHMENT_MENU.get(), (menu, inventory, title) -> new AttachmentScreen((AttachmentMenu) menu, inventory, title));
        registerMenuScreen(ModMenuTypes.VEHICLE_MENU.get(), (menu, inventory, title) -> new VehicleScreen((VehicleMenu) menu, inventory, title));
        registerMenuScreen(ModMenuTypes.VEHICLE_ASSEMBLING_MENU.get(), (menu, inventory, title) -> new VehicleAssemblingScreen((VehicleAssemblingMenu) menu, inventory, title));
        registerMenuScreen(ModMenuTypes.SUPPORT_FIT_MENU.get(), (menu, inventory, title) -> new ttv.migami.jeg.vehicle.client.screen.SupportFitScreen((ttv.migami.jeg.vehicle.menu.SupportFitMenu) menu, inventory, title));
        registerMenuScreen(ModMenuTypes.SUPPORT_BEACON_MENU.get(), (menu, inventory, title) -> new ttv.migami.jeg.vehicle.client.screen.SupportBeaconScreen((ttv.migami.jeg.vehicle.menu.SupportBeaconMenu) menu, inventory, title));
        registerMenuScreen(ModMenuTypes.VEHICLE_CHARGING_STATION_MENU.get(), (menu, inventory, title) -> new VehicleChargingStationScreen((VehicleChargingStationMenu) menu, inventory, title));

        // Smoke and flame drawn as real smoke (SmokeFx -> the blasts' puff renderer).
        ttv.migami.jeg.vehicle.effect.SmokeFx.install(ttv.migami.jeg.client.render.MissileBlastRenderer::emitPlume);
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(context -> {
            if (context.poseStack() == null || context.bufferSource() == null) {
                return;
            }
            float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
            if (NetworkHandler.shouldRenderLegacyBulletTrail()) {
                BulletTrailRenderer.render(context.poseStack(), context.bufferSource(), partialTick);
            }
            renderMuzzleFlashes(context.poseStack(), context.bufferSource(), partialTick);
            ttv.migami.jeg.client.render.MissileTrailRenderer.render(context.poseStack(), context.bufferSource(), partialTick);
            ttv.migami.jeg.client.render.MissileBlastRenderer.render(context.poseStack(), context.bufferSource(), partialTick);
            ttv.migami.jeg.client.render.GunBarrelHeatRenderer.render(context.poseStack(), context.bufferSource(), partialTick);
            ttv.migami.jeg.vehicle.client.ImpactMarkerRenderer.render(context.poseStack(), context.bufferSource(), partialTick);
        });

        // Far enemy contacts (aircraft crews): stand-in models with the entities, pulled inside the fog.
        LevelRenderEvents.END_EXTRACTION.register(ttv.migami.jeg.vehicle.client.EnemyContactsClient::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(ttv.migami.jeg.vehicle.client.EnemyContactsClient::submit);
        ClientTickEvents.END_CLIENT_TICK.register(ttv.migami.jeg.vehicle.client.EnemyContactsClient::tick);

        ClientTickEvents.START_CLIENT_TICK.register(FabricClientBootstrap::handleOffhandSwapOverride);
        ClientTickEvents.START_CLIENT_TICK.register(ttv.migami.jeg.vehicle.client.ObserverMarker::tick);
        ClientTickEvents.START_CLIENT_TICK.register(ttv.migami.jeg.vehicle.client.MaverickLockTone::tick);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            GunRecoilHandler.tick();
            GunViewModelMotion.tick(client);
            GunCameraSwayHandler.tickShake();
            MinigunClient.tick(client);
            ttv.migami.jeg.client.compat.NeaCompat.registerOnce();
            ttv.migami.jeg.client.compat.EmfCompat.registerOnce();
            ttv.migami.jeg.vehicle.client.audio.HelicopterEngineAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.Ch47CabinAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.JetAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.FarAircraftAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio.tick(client);
            ttv.migami.jeg.vehicle.client.render.AircraftLights.tick(client);
            ttv.migami.jeg.vehicle.client.audio.BulldozerAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.SupportAudio.tick(client);
            ttv.migami.jeg.vehicle.client.audio.GroundVehicleAudio.tick(client);
            ttv.migami.jeg.vehicle.client.VehicleFeel.tick(client);
            ttv.migami.jeg.vehicle.client.audio.CiwsAudio.tick(client);
            ttv.migami.jeg.vehicle.client.SupportHints.tick(client);
            ttv.migami.jeg.vehicle.client.Ch47Hints.tick(client);
            ttv.migami.jeg.vehicle.client.audio.GunReportAudio.tick(client);
            MedalManager.tick();
            if (NetworkHandler.shouldRenderLegacyBulletTrail()) {
                BulletTrailRenderer.tick();
            }
            tickMuzzleFlashState();
            ttv.migami.jeg.client.render.MissileBlastRenderer.tick();
            ttv.migami.jeg.client.render.MissileTrailRenderer.tick();
            ttv.migami.jeg.client.render.GunBarrelHeatRenderer.tick();
            CrosshairHandler.tick();
            tickTransientPrompts(client);

            if (client.player != null) {
                tickImmediateGunSwitch(client.player);
                GunItem.tickClientVisualState(client.player);
            } else {
                clearImmediateGunSwitchState();
            }
            handleCombatInput(client);
            if (client.player != null) {
                tickVehicleFireAudio(client.player);
            } else {
                VEHICLE_FIRE_SOUNDS.clear();
            }
            VehicleInputHandler.tick(client);
            tickVehicleRadioKeys(client);
            suppressSwingAnimation(client);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ttv.migami.jeg.vehicle.client.overlay.Ac130Sensor.disconnect();
            ttv.migami.jeg.vehicle.client.audio.HelicopterEngineAudio.clear(client);
            ttv.migami.jeg.vehicle.client.audio.JetAudio.clear(client);
            ttv.migami.jeg.vehicle.client.audio.FarAircraftAudio.clear(client);
            ttv.migami.jeg.vehicle.client.audio.VehicleRadioAudio.clear(client);
            ttv.migami.jeg.vehicle.client.audio.BulldozerAudio.clear(client);
            ttv.migami.jeg.vehicle.client.audio.SupportAudio.clear(client);
            VehicleRotaryGunAudio.clear(client);
            Config.setSyncedMagazineFeedEnabled(null);
            Config.setSyncedHelicopterFlight(null);
            BulletTrailRenderer.clear();
            MUZZLE_FLASHES.clear();
            VEHICLE_FIRE_SOUNDS.clear();
            firstPersonGunPose = null;
            CrosshairHandler.reset();
            attackHeldLastTick = false;
            aimingStateLastSent = false;
            swapOffhandHeldLastTick = false;
            offhandFullPromptTicks = 0;
            nextVisualShotTickMain = 0L;
            resetRocketHold(false);
            clearImmediateGunSwitchState();
            stunRingingSound = null;
            AimingHandler.get().reset();
            GunRecoilHandler.stopImmediate();
            VehicleClientState.clear();
        });
    }

    private static void handleOffhandSwapOverride(Minecraft client) {
        LocalPlayer player = client.player;
        boolean swapDown = client.options.keySwapOffhand.isDown();
        if (player == null || client.level == null) {
            swapOffhandHeldLastTick = swapDown;
            return;
        }

        if (swapDown && !swapOffhandHeldLastTick && shouldInterceptOffhandSwap(player)) {
            while (client.options.keySwapOffhand.consumeClick()) {
                ClientNetworkHandler.sendUnloadMagazine();
            }
        }

        swapOffhandHeldLastTick = swapDown;
    }

    private static void tickVehicleRadioKeys(Minecraft client) {
        if (client.player == null || client.level == null || client.screen != null) {
            return;
        }
        int vehicleId = activeRadioVehicleId(client);
        if (vehicleId < 0) {
            while (KeyBindings.VEHICLE_RADIO.consumeClick()) {}
            while (KeyBindings.VEHICLE_RADIO_NEXT.consumeClick()) {}
            while (KeyBindings.VEHICLE_RADIO_PLAY_PAUSE.consumeClick()) {}
            return;
        }
        if (KeyBindings.VEHICLE_RADIO.consumeClick()) {
            ttv.migami.jeg.vehicle.client.screen.VehicleRadioScreen.open(vehicleId);
            return;
        }
        if (KeyBindings.VEHICLE_RADIO_NEXT.consumeClick()) {
            if (ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.isBroadcastingVehicle(vehicleId)) {
                ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.nextTrack();
            } else {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        ttv.migami.jeg.vehicle.radio.RadioActionPayload.simple(vehicleId, ttv.migami.jeg.vehicle.radio.RadioActionPayload.Action.SKIP_NEXT));
            }
            client.gui.setOverlayMessage(net.minecraft.network.chat.Component.translatable("message.jeg.radio.skipping"), false);
        }
        if (KeyBindings.VEHICLE_RADIO_PLAY_PAUSE.consumeClick()) {
            if (ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.isBroadcastingVehicle(vehicleId)) {
                ttv.migami.jeg.vehicle.client.audio.SpotifyClientStreamer.togglePlayPause();
            } else {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        ttv.migami.jeg.vehicle.radio.RadioActionPayload.simple(vehicleId, ttv.migami.jeg.vehicle.radio.RadioActionPayload.Action.PLAY_PAUSE));
            }
            client.gui.setOverlayMessage(net.minecraft.network.chat.Component.translatable("message.jeg.radio.toggled"), false);
        }
    }

    private static int activeRadioVehicleId(Minecraft client) {
        if (client.player == null || client.level == null) return -1;
        if (client.player.getRootVehicle() instanceof VehicleEntity v && !v.isWrecked()
                && !(v instanceof ttv.migami.jeg.vehicle.entity.AutoDefenceEntity)) {
            return v.getId();
        }
        int cabinId = ttv.migami.jeg.vehicle.cabin.CabinClient.aboardVehicle();
        if (cabinId >= 0 && client.level.getEntity(cabinId) instanceof VehicleEntity v && !v.isWrecked()) {
            return v.getId();
        }
        // Standing beside a vehicle and looking at it (within 6 blocks).
        if (client.crosshairPickEntity instanceof VehicleEntity v && !v.isWrecked()
                && !(v instanceof ttv.migami.jeg.vehicle.entity.AutoDefenceEntity)
                && client.player.distanceToSqr(v) <= 36.0D) {
            return v.getId();
        }
        return -1;
    }

    /**
     * The weapon sound the player hears from a vehicle's fire: a jet's gun is only played here for its pilot in the cockpit
     * view, so it is the cockpit version (muffled through the airframe, and heavier); everything else is the weapon's own.
     */
    private static net.minecraft.sounds.SoundEvent pilotFireSound(VehicleEntity vehicle) {
        var sound = vehicle.activeVehicleFireSound();
        if (sound != null && vehicle.isJet() && sound == ttv.migami.jeg.vehicle.util.VehicleSoundHelper.jetSound(vehicle, "fire")) {
            var cockpit = ttv.migami.jeg.vehicle.util.VehicleSoundHelper.jetCockpitSound(vehicle, "fire");
            return cockpit != null ? cockpit : sound;
        }
        return sound;
    }

    /** An aircraft's gun is heard as far off as the aircraft (AircraftSoundRange); a ground vehicle's within 128 blocks. */
    private static double fireAudioRangeSqr(VehicleEntity vehicle) {
        double range = ttv.migami.jeg.vehicle.util.VehicleSoundHelper.isAircraft(vehicle)
                ? ttv.migami.jeg.vehicle.client.audio.AircraftSoundRange.MAX_RANGE : 128.0D;
        return range * range;
    }

    private static void tickVehicleFireAudio(LocalPlayer player) {
        Minecraft minecraft = Minecraft.getInstance();
        VehicleRotaryGunAudio.tick(minecraft);
        if (minecraft.level == null) {
            VEHICLE_FIRE_SOUNDS.clear();
            return;
        }
        VEHICLE_FIRE_SOUNDS.entrySet().removeIf(entry -> {
            Entity entity = minecraft.level.getEntity(entry.getKey());
            if (!(entity instanceof VehicleEntity vehicle)
                    || !vehicle.isWeaponFiring()
                    || vehicle.distanceToSqr(player) > fireAudioRangeSqr(vehicle)
                    || (vehicle.isJet() && !ttv.migami.jeg.vehicle.client.audio.JetAudio.inCockpit(vehicle))) {
                minecraft.getSoundManager().stop(entry.getValue());
                // The barrels run on for a moment after the gun stops firing.
                var fireLoop = ModSounds.ALL.get(Reference.id("item.minigun.fire_loop"));
                var fireStop = ModSounds.ALL.get(Reference.id("item.minigun.fire_stop"));
                if (entity instanceof VehicleEntity vehicle && fireLoop != null && fireStop != null
                        && entry.getValue().matches(fireLoop.get())) {
                    VehicleRotaryGunAudio.playStop(minecraft, vehicle);
                }
                // The GAU-8 burst ends with its roar rolling away.
                if (entity instanceof VehicleEntity jet && jet.isJet() && !jet.isWeaponFiring() && ttv.migami.jeg.vehicle.client.audio.JetAudio.inCockpit(jet)) {
                    var tail = ttv.migami.jeg.vehicle.util.VehicleSoundHelper.jetCockpitSound(jet, "gun_stop");
                    if (tail != null) {
                        boolean aboard = player.getRootVehicle() == jet;
                        minecraft.getSoundManager().play(aboard
                                ? net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(tail, 1.0F, 0.9F)
                                : new net.minecraft.client.resources.sounds.SimpleSoundInstance(tail, net.minecraft.sounds.SoundSource.PLAYERS,
                                        8.0F, 1.0F, net.minecraft.util.RandomSource.create(), jet.getX(), jet.getY(), jet.getZ()));
                    }
                }
                return true;
            }
            var sound = pilotFireSound(vehicle);
            if (sound == null || !entry.getValue().matches(sound) || !entry.getValue().listenerModeMatches()) {
                minecraft.getSoundManager().stop(entry.getValue());
                return true;
            }
            return false;
        });
        for (Entity entity : minecraft.level.entitiesForRendering()) {
            if (!(entity instanceof VehicleEntity vehicle)
                    // The HPJ-11's gun and the LAV-AD's GAU-12 have their own near and distant loops (CiwsAudio).
                    || ttv.migami.jeg.vehicle.client.audio.CiwsAudio.ownsFireSound(vehicle)
                    || !vehicle.isWeaponFiring()
                    || vehicle.distanceToSqr(player) > fireAudioRangeSqr(vehicle)
                    || VEHICLE_FIRE_SOUNDS.containsKey(vehicle.getId())
                    || (vehicle.isJet() && !ttv.migami.jeg.vehicle.client.audio.JetAudio.inCockpit(vehicle))) {
                continue;
            }
            var sound = pilotFireSound(vehicle);
            if (sound == null) {
                continue;
            }
            VehicleFireSoundInstance instance = new VehicleFireSoundInstance(vehicle, sound);
            VEHICLE_FIRE_SOUNDS.put(vehicle.getId(), instance);
            minecraft.getSoundManager().play(instance);
        }
    }

    @FunctionalInterface
    private interface ScreenFactory {
        Screen create(AbstractContainerMenu menu, Inventory inventory, Component title);
    }

    @SuppressWarnings("unchecked")
    private static void registerMenuScreen(MenuType<?> menuType, ScreenFactory factory) {
        try {
            Class<?> constructorType = Class.forName("net.minecraft.client.gui.screens.MenuScreens$ScreenConstructor");
            Object constructor = Proxy.newProxyInstance(
                    constructorType.getClassLoader(),
                    new Class<?>[]{constructorType},
                    (proxy, method, args) -> {
                        if ("create".equals(method.getName())) {
                            return factory.create((AbstractContainerMenu) args[0], (Inventory) args[1], (Component) args[2]);
                        }
                        if ("fromPacket".equals(method.getName())) {
                            if (menuType instanceof ExtendedMenuType<?, ?>) {
                                return null;
                            }
                            Minecraft client = (Minecraft) args[2];
                            if (client.player == null) {
                                return null;
                            }
                            AbstractContainerMenu menu = menuType.create((Integer) args[3], client.player.getInventory());
                            client.player.containerMenu = menu;
                            client.setScreen(factory.create(menu, client.player.getInventory(), (Component) args[0]));
                            return null;
                        }
                        return null;
                    }
            );
            var screensField = net.minecraft.client.gui.screens.MenuScreens.class.getDeclaredField("SCREENS");
            screensField.setAccessible(true);
            ((Map<MenuType<?>, Object>) screensField.get(null)).put(menuType, constructor);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Unable to register Fabric vehicle menu screen", exception);
        }
    }

    private static void handleCombatInput(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            attackHeldLastTick = false;
            aimingStateLastSent = false;
            nextVisualShotTickMain = 0L;
            resetRocketHold(false);
            CrosshairHandler.reset();
            return;
        }

        AimingHandler.get().tick(player);
        tickThrowableEffectAudio(player);
        boolean aiming = AimingHandler.get().isAiming();
        if (aiming != aimingStateLastSent) {
            aimingStateLastSent = aiming;
            ClientNetworkHandler.sendAiming(aiming);
        }

        ItemStack heldMain = player.getMainHandItem();
        ItemStack heldOff = player.getOffhandItem();

        boolean drawLocked = GunItem.isDrawOperationLocked(heldMain);
        while (!handsBannedInVehicle(player) && consumeUnlockedClick(KeyBindings.ATTACHMENTS, drawLocked)) {
            if (heldMain.getItem() instanceof GunItem && !GunItem.isDrawOperationLocked(heldMain)) {
                ClientNetworkHandler.sendOpenAttachments();
            }
        }

        if (heldMain.getItem() instanceof GunItem gun) {
            boolean attackDown = client.options.keyAttack.isDown();
            long nowTick = player.level().getGameTime();
            boolean drawLockedMain = GunItem.isDrawOperationLocked(heldMain);

            if (drawLockedMain) {
                resetRocketHold(true);
                nextVisualShotTickMain = 0L;
                GunRecoilHandler.stopImmediate();
            } else if (MinigunSpin.isMinigun(heldMain)) {
                tickMinigun(player, heldMain, gun, attackDown, aiming, nowTick);
            } else if (GunItem.isHoldToFireWeapon(heldMain)) {
                tickHoldToFire(player, heldMain, gun, attackDown, nowTick);
            } else if (attackDown) {
                resetRocketHold(true);
                if (gun.isAutomatic() || !attackHeldLastTick) {
                    ClientNetworkHandler.sendShoot(InteractionHand.MAIN_HAND);
                }
                if (shouldApplyVisualRecoil(player, heldMain, gun, attackHeldLastTick, nowTick)) {
                    applyLocalVisualRecoil(player, heldMain, gun);
                    GunItem.recordClientShotSpread(player, gun.getStats());
                    CrosshairHandler.onGunFired();
                    forceExitScopedAdsAfterShot(heldMain, gun);
                }
            } else if (attackHeldLastTick && !gun.isAutomatic() && GunItem.isTriggerLocked(heldMain)) {
                GunItem.clearTriggerLock(heldMain);
                ClientNetworkHandler.sendTriggerRelease(InteractionHand.MAIN_HAND);
                nextVisualShotTickMain = 0L;
                GunRecoilHandler.releaseTrigger();
            } else {
                nextVisualShotTickMain = 0L;
                GunRecoilHandler.releaseTrigger();
            }
            attackHeldLastTick = attackDown;
        } else {
            attackHeldLastTick = false;
            nextVisualShotTickMain = 0L;
            resetRocketHold(true);
            GunRecoilHandler.stopImmediate();
        }

        if (!(heldMain.getItem() instanceof GunItem) && heldMain.getItem() instanceof FlashlightAttachmentItem && client.options.keyAttack.isDown()) {
            ClientNetworkHandler.sendChargeFlashlight();
            client.options.keyAttack.setDown(false);
        }

        while (!handsBannedInVehicle(player) && consumeUnlockedClick(KeyBindings.MELEE, drawLocked)) {
            if (heldMain.getItem() instanceof GunItem && !GunItem.isDrawOperationLocked(heldMain) && canUseGunMelee(player, heldMain)) {
                GunItem.cancelReloadForImmediateAction(player, heldMain);
                ClientNetworkHandler.sendMelee();
            }
        }

        if (!handsBannedInVehicle(player) && consumeUnlockedClick(KeyBindings.INSPECT, drawLocked)
                && heldMain.getItem() instanceof GunItem && !GunItem.isDrawOperationLocked(heldMain)) {
            if (heldMain.getItem() instanceof AnimatedGunItem) {
                AnimatedGunItem.triggerClientInspect(player);
            }
            ClientNetworkHandler.sendInspect();
        }

        if (!handsBannedInVehicle(player) && consumeUnlockedClick(KeyBindings.RELOAD, drawLocked)) {
            if (heldMain.getItem() instanceof GunItem && !GunItem.isDrawOperationLocked(heldMain)) {
                ClientNetworkHandler.sendReload(InteractionHand.MAIN_HAND);
            } else if (heldOff.getItem() instanceof GunItem && !GunItem.isDrawOperationLocked(heldOff)) {
                ClientNetworkHandler.sendReload(InteractionHand.OFF_HAND);
            } else if (heldMain.getItem() instanceof MagazineItem) {
                ClientNetworkHandler.sendReload(InteractionHand.MAIN_HAND);
            }
        }
    }

    private static boolean canUseGunMelee(LocalPlayer player, ItemStack stack) {
        return !isMeleeBlockedGun(stack)
                && !GunItem.isDrawOperationLocked(stack)
                && !player.getCooldowns().isOnCooldown(stack);
    }

    private static boolean consumeUnlockedClick(net.minecraft.client.KeyMapping key, boolean locked) {
        if (!locked) {
            return key.consumeClick();
        }
        if (!key.isDown()) {
            drainClicks(key);
        }
        return false;
    }

    private static void drainClicks(net.minecraft.client.KeyMapping key) {
        while (key.consumeClick()) {
        }
    }

    private static boolean isMeleeBlockedGun(ItemStack stack) {
        if (!(stack.getItem() instanceof GunItem gun)) {
            return false;
        }
        String path = gun.getStats().id().getPath();
        return "minigun".equals(path)
                || path.endsWith("bow")
                || path.endsWith("blowpipe");
    }

    private static boolean shouldInterceptOffhandSwap(LocalPlayer player) {
        ItemStack heldMain = player.getMainHandItem();
        if (!(heldMain.getItem() instanceof MagazineItem magazine)) {
            return false;
        }
        return magazine.canShowUnloadPrompt(heldMain, player.getOffhandItem());
    }

    private static void tickTransientPrompts(Minecraft client) {
        if (client.player == null || client.level == null) {
            offhandFullPromptTicks = 0;
            return;
        }
        if (offhandFullPromptTicks > 0) {
            offhandFullPromptTicks--;
        }
    }

    private static boolean shouldApplyVisualRecoil(LocalPlayer player, ItemStack stack, GunItem gun, boolean attackHeldLastTick, long nowTick) {
        if (!canPredictShot(player, stack, gun, attackHeldLastTick)) {
            return false;
        }
        int fireDelay = Math.max(1, gun.getStats().fireDelay());
        if (!gun.isAutomatic()) {
            nextVisualShotTickMain = nowTick + fireDelay;
            return true;
        }
        if (nowTick < nextVisualShotTickMain) {
            return false;
        }
        nextVisualShotTickMain = nowTick + fireDelay;
        return true;
    }

    private static void applyLocalVisualRecoil(LocalPlayer player, ItemStack stack, GunItem gun) {
        GunRecoilHandler.onShot(gun.getStats(), GunAttachments.modifiers(stack));
        AnimatedGunItem.suppressSprintAnimationBriefly();
    }

    private static boolean canPredictShot(LocalPlayer player, ItemStack stack, GunItem gun, boolean attackHeldLastTick) {
        if (player.getCooldowns().isOnCooldown(stack)) {
            return false;
        }
        if (!gun.isAutomatic() && (attackHeldLastTick || GunItem.isTriggerLocked(stack))) {
            return false;
        }
        if (gun.usesOverheatMechanic() && gun.getOverheatPercent(stack) >= 100) {
            return false;
        }
        if (GunItem.isRapidCooling(stack)) {
            return false;
        }
        return hasShootableAmmo(player, stack, gun);
    }

    private static boolean hasShootableAmmo(LocalPlayer player, ItemStack stack, GunItem gun) {
        if (player.getAbilities().instabuild) {
            return true;
        }
        if (gun.isInventoryFedGun()) {
            return gun.countInventoryAmmo(player) > 0;
        }
        return gun.getMagazineAmmo(stack) > 0;
    }

    private static void forceExitScopedAdsAfterShot(ItemStack stack, GunItem gun) {
        if (Reference.id("bolt_action_rifle").equals(gun.getStats().id())
                && GunScopeSupport.hasTelescopicSight(stack)) {
            AimingHandler.get().suppressUntilUseReleased();
        }
    }

    /** Drivers and gunners use these keys for the vehicle; other passengers keep normal gun controls. */
    private static boolean handsBannedInVehicle(LocalPlayer player) {
        return player.getVehicle() instanceof VehicleEntity vehicle && vehicle.shouldBanPassengerHand(player);
    }

    private static void suppressSwingAnimation(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null) {
            return;
        }

        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        if (main.getItem() instanceof GunItem || off.getItem() instanceof GunItem) {
            player.attackAnim = 0.0F;
            player.oAttackAnim = 0.0F;
            player.swingTime = 0;
            player.swinging = false;
        }
    }

    private static void tickImmediateGunSwitch(LocalPlayer player) {
        int selectedSlot = player.getInventory().getSelectedSlot();
        ItemStack current = player.getMainHandItem();
        boolean changed = selectedSlot != lastMainHandSlot;

        if (changed && lastMainHandStackReference.getItem() instanceof AnimatedGunItem
                && lastMainHandStackReference != current
                && GunItem.isReloading(lastMainHandStackReference)) {
            GunItem.cancelClientReloadVisualForSwitch(player, lastMainHandStackReference, lastMainHandSlot);
        }

        if (changed
                && current.getItem() instanceof AnimatedGunItem
                && lastMainHandSlot >= 0
                && lastMainHandStackReference != current
                && !ItemStack.isSameItemSameComponents(lastMainHandStackReference, current)) {
            GunItem.startClientDrawAnimationForSwitch(player, current);
        }

        rememberMainHandStack(current, selectedSlot);
    }

    private static void rememberMainHandStack(ItemStack stack, int selectedSlot) {
        lastMainHandStackReference = stack;
        lastMainHandSlot = selectedSlot;
    }

    private static void clearImmediateGunSwitchState() {
        lastMainHandStackReference = ItemStack.EMPTY;
        lastMainHandSlot = -1;
    }

    public static void renderOverheatBar(GuiGraphicsExtractor guiGraphics) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !Config.showTimersHud()) {
            return;
        }

        int screenWidth = guiGraphics.guiWidth();
        int screenHeight = guiGraphics.guiHeight();
        int x = screenWidth / 2 - TIMER_BAR_WIDTH / 2;
        int y = screenHeight / 2 + 24;
        ItemStack held = player.getMainHandItem();
        Component promptText = null;
        int promptColor = 0xFFFFFFFF;

        if (held.getItem() instanceof MagazineItem magazine) {
            if (offhandFullPromptTicks > 0) {
                promptText = OFFHAND_FULL_PROMPT;
                promptColor = 0xFFFF5555;
            } else if (magazine.canShowUnloadPrompt(held, player.getOffhandItem())) {
                promptText = MAGAZINE_UNLOAD_PROMPT;
            } else {
                promptText = magazine.getLoadPromptMessage(held, player.getOffhandItem());
                if (promptText != null) {
                    promptColor = 0xFFFF5555;
                }
            }
        }

        if (held.getItem() instanceof GunItem gun && gun.usesOverheatMechanic()) {
            int percent = gun.getOverheatPercent(held);
            if (percent > 0) {
                float ratio = Math.max(0.0F, Math.min(1.0F, percent / 100.0F));
                int fill = Math.max(1, Math.round(TIMER_BAR_WIDTH * ratio));
                guiGraphics.blit(RenderPipelines.GUI_TEXTURED, OVERHEAT_TEXTURE, x, y, 0.0F, 0.0F, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT * 2);
                guiGraphics.blit(RenderPipelines.GUI_TEXTURED, OVERHEAT_TEXTURE, x, y, 0.0F, TIMER_BAR_HEIGHT, fill, TIMER_BAR_HEIGHT, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT * 2);
            }

            if (GunItem.isRapidCooling(held)) {
                promptText = Component.translatable("jeg.rapid_cooling.active", KeyBindings.RELOAD.getTranslatedKeyMessage());
            } else if (gun.shouldShowWaterCoolingPrompt(held)) {
                promptText = GunItem.canRapidCool(held)
                        ? Component.translatable("jeg.rapid_cooling.prompt", KeyBindings.RELOAD.getTranslatedKeyMessage())
                        : Component.translatable("jeg.water_cooling.prompt");
            }

            ItemStack offhand = player.getOffhandItem();
            ItemStack mainhand = player.getMainHandItem();
            ItemStack coolingStack = ItemStack.EMPTY;
            if (GunItem.canWaterCool(mainhand) && GunItem.isCoolingWithWater(mainhand)) {
                coolingStack = mainhand;
            } else if (GunItem.canWaterCool(offhand) && GunItem.isCoolingWithWater(offhand)) {
                coolingStack = offhand;
            }
            if (!coolingStack.isEmpty()) {
                int coolingY = y - 7;
                float coolingRatio = GunItem.getWaterCoolingProgressPercent(coolingStack) / 100.0F;
                int coolingFill = Math.max(1, Math.round(TIMER_BAR_WIDTH * coolingRatio));
                guiGraphics.fill(x, coolingY, x + TIMER_BAR_WIDTH, coolingY + TIMER_BAR_HEIGHT, 0x66000000);
                guiGraphics.fill(x, coolingY, x + coolingFill, coolingY + TIMER_BAR_HEIGHT, coolingColor(coolingRatio));
            }
        }
        if (GunItem.isHoldToFireWeapon(held) && rocketHoldTicks > 0 && !rocketShotSent) {
            renderHoldBar(guiGraphics, x, y, rocketHoldTicks, GunItem.holdToFireTicks(held));
        }

        if (promptText != null) {
            renderCenteredOverlayPrompt(guiGraphics, minecraft, promptText, y - 30, promptColor);
        } else {
            clearContextualOverlayPrompt(minecraft);
        }
    }

    private static void renderCenteredOverlayPrompt(GuiGraphicsExtractor guiGraphics, Minecraft minecraft, Component text, int textY, int color) {
        int textX = (minecraft.getWindow().getGuiScaledWidth() - minecraft.font.width(text)) / 2;
        guiGraphics.fill(textX - 2, textY - 2, textX + minecraft.font.width(text) + 2, textY + minecraft.font.lineHeight + 2, 0x66000000);
        guiGraphics.text(minecraft.font, text, textX, textY, color, false);
        lastContextualPromptText = text.getString();
    }

    private static void clearContextualOverlayPrompt(Minecraft minecraft) {
        if (lastContextualPromptText.isEmpty()) {
            return;
        }
        lastContextualPromptText = "";
    }

    private static void renderHoldBar(GuiGraphicsExtractor guiGraphics, int x, int y, int holdTicks, int requiredTicks) {
        if (requiredTicks <= 0) {
            return;
        }
        float ratio = Mth.clamp(holdTicks / (float) requiredTicks, 0.0F, 1.0F);
        int fill = Math.max(1, Math.round(TIMER_BAR_WIDTH * ratio));
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, HOLD_TEXTURE, x, y, 0.0F, 0.0F, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT * 2);
        guiGraphics.blit(RenderPipelines.GUI_TEXTURED, HOLD_TEXTURE, x, y, 0.0F, TIMER_BAR_HEIGHT, fill, TIMER_BAR_HEIGHT, TIMER_BAR_WIDTH, TIMER_BAR_HEIGHT * 2);
    }

    public static void showOffhandFullPrompt() {
        offhandFullPromptTicks = OFFHAND_FULL_PROMPT_TICKS;
    }

    public static void renderThrowableEffectOverlay(GuiGraphicsExtractor guiGraphics) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }

        var effect = player.getEffect(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(ModEffects.BLINDED.get()));
        if (effect == null) {
            return;
        }

        float strength = Math.min(1.0F, effect.getDuration() / 40.0F);
        int alpha = Mth.clamp((int) (strength * 210.0F), 32, 210);
        int color = (alpha << 24) | 0x00FFFFFF;
        int screenWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        guiGraphics.fill(0, 0, screenWidth, screenHeight, color);
    }

    private static int coolingColor(float ratio) {
        float clamped = Math.max(0.0F, Math.min(1.0F, ratio));
        int red = Math.round(255.0F * (1.0F - clamped));
        int green = Math.round(255.0F * clamped);
        int blue = 48;
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    private static void tickThrowableEffectAudio(LocalPlayer player) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean deafened = player.hasEffect(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(ModEffects.DEAFENED.get()));
        if (!deafened) {
            stunRingingSound = null;
            return;
        }

        if (stunRingingSound == null || !minecraft.getSoundManager().isActive(stunRingingSound)) {
            stunRingingSound = new StunRingingSound();
            minecraft.getSoundManager().play(stunRingingSound);
        }
    }

    public static void showMuzzleFlash(int entityId, float random) {
        Minecraft minecraft = Minecraft.getInstance();
        Entity entity = minecraft.level != null ? minecraft.level.getEntity(entityId) : null;
        if (entity instanceof PhantomGunner) {
            return;
        }
        if (minecraft.player != null && minecraft.player.getId() == entityId) {
            boolean aiming = AimingHandler.get().isAiming();
            AnimatedGunItem.triggerClientShoot(minecraft.player, aiming);
        }
        MUZZLE_FLASHES.put(entityId, new MuzzleFlashState(2, random));
    }

    /** Aiming or the trigger spins the barrels up; only the trigger fires, and only once they are up to speed. */
    private static void tickMinigun(LocalPlayer player, ItemStack stack, GunItem gun, boolean attackDown, boolean aiming, long nowTick) {
        if (attackDown != rocketHoldStartSent) {
            ClientNetworkHandler.sendHoldFire(InteractionHand.MAIN_HAND, attackDown);
            rocketHoldStartSent = attackDown;
        }
        boolean cooling = GunItem.isRapidCooling(stack);
        boolean canFire = !cooling && !(gun.usesOverheatMechanic() && gun.getOverheatPercent(stack) >= 100)
                && hasShootableAmmo(player, stack, gun);
        // A second minigun in the off hand spins with the first and fires on the same trigger, as long as it has the
        // heat to spare; each gun overheats on its own.
        ItemStack offhand = player.getOffhandItem();
        boolean offhandCanFire = MinigunSpin.isDualWielding(player)
                && !GunItem.isDrawOperationLocked(offhand)
                && offhand.getItem() instanceof GunItem offhandGun
                && !GunItem.isRapidCooling(offhand)
                && !(offhandGun.usesOverheatMechanic() && offhandGun.getOverheatPercent(offhand) >= 100)
                && hasShootableAmmo(player, offhand, offhandGun);
        // Rapid cooling runs the barrels without firing.
        boolean offhandCooling = MinigunSpin.isDualWielding(player) && GunItem.isRapidCooling(offhand);
        boolean spunUp = MinigunClient.updateLocal(player, attackDown || aiming || cooling || offhandCooling,
                attackDown && (canFire || offhandCanFire));
        if (!attackDown) {
            nextVisualShotTickMain = 0L;
            GunRecoilHandler.releaseTrigger();
            return;
        }
        if (!spunUp) {
            return;
        }
        if (offhandCanFire) {
            ClientNetworkHandler.sendShoot(InteractionHand.OFF_HAND);
        }
        if (!canFire) {
            return;
        }
        ClientNetworkHandler.sendShoot(InteractionHand.MAIN_HAND);
        if (shouldApplyVisualRecoil(player, stack, gun, false, nowTick)) {
            applyLocalVisualRecoil(player, stack, gun);
            GunItem.recordClientShotSpread(player, gun.getStats());
            CrosshairHandler.onGunFired();
        }
    }

    private static void tickHoldToFire(LocalPlayer player, ItemStack stack, GunItem gun, boolean attackDown, long nowTick) {
        if (!attackDown) {
            if (rocketHoldStartSent) {
                ClientNetworkHandler.sendHoldFire(InteractionHand.MAIN_HAND, false);
            }
            if (attackHeldLastTick && GunItem.isTriggerLocked(stack)) {
                GunItem.clearTriggerLock(stack);
                ClientNetworkHandler.sendTriggerRelease(InteractionHand.MAIN_HAND);
            }
            resetRocketHold(false);
            nextVisualShotTickMain = 0L;
            GunRecoilHandler.stopImmediate();
            return;
        }

        if (rocketShotSent) {
            return;
        }

        if (!hasShootableAmmo(player, stack, gun)) {
            resetRocketHold(true);
            return;
        }

        if (!rocketHoldStartSent) {
            ClientNetworkHandler.sendHoldFire(InteractionHand.MAIN_HAND, true);
            rocketHoldStartSent = true;
        }

        rocketHoldTicks++;
        if (rocketHoldTicks < GunItem.holdToFireTicks(stack)) {
            return;
        }

        ClientNetworkHandler.sendShoot(InteractionHand.MAIN_HAND);
        rocketShotSent = true;
        if (shouldApplyVisualRecoil(player, stack, gun, false, nowTick)) {
            applyLocalVisualRecoil(player, stack, gun);
            GunItem.recordClientShotSpread(player, gun.getStats());
            CrosshairHandler.onGunFired();
            forceExitScopedAdsAfterShot(stack, gun);
        }
    }

    private static void resetRocketHold(boolean notifyServer) {
        if (notifyServer && rocketHoldStartSent) {
            ClientNetworkHandler.sendHoldFire(InteractionHand.MAIN_HAND, false);
        }
        rocketHoldTicks = 0;
        rocketHoldStartSent = false;
        rocketShotSent = false;
    }

    public static boolean hasMuzzleFlash(int entityId) {
        return MUZZLE_FLASHES.containsKey(entityId);
    }

    /** Actual sound-engine playback, rather than just a selected sound event or a cached loop object. */
    public static boolean isVehicleFireAudioActive(int entityId) {
        VehicleFireSoundInstance sound = VEHICLE_FIRE_SOUNDS.get(entityId);
        return sound != null && sound.getVolume() > 0.0F && Minecraft.getInstance().getSoundManager().isActive(sound);
    }

    /** The pose the first-person gun last rendered at for that arm, or null if it has not rendered yet. */
    public static Matrix4f firstPersonGunPose(HumanoidArm arm) {
        FirstPersonGunPoseState state = firstPersonGunPose;
        return state != null && state.arm == arm ? new Matrix4f(state.pose) : null;
    }

    public static void captureFirstPersonGunPose(HumanoidArm arm, Matrix4f pose) {
        firstPersonGunPose = new FirstPersonGunPoseState(arm, new Matrix4f(pose));
    }

    private static void tickMuzzleFlashState() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            MUZZLE_FLASHES.clear();
            firstPersonGunPose = null;
            ttv.migami.jeg.client.render.gun.GunMuzzleTracker.clear();
            return;
        }
        MUZZLE_FLASHES.entrySet().removeIf(entry -> {
            MuzzleFlashState state = entry.getValue();
            state.ticksRemaining--;
            return state.ticksRemaining <= 0 || minecraft.level.getEntity(entry.getKey()) == null;
        });
    }

    private static void renderMuzzleFlashes(PoseStack poseStack, MultiBufferSource bufferSource, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || MUZZLE_FLASHES.isEmpty()) {
            return;
        }

        var camera = minecraft.gameRenderer.getMainCamera();

        for (var entry : MUZZLE_FLASHES.entrySet()) {
            Entity entity = minecraft.level.getEntity(entry.getKey());
            if (!(entity instanceof LivingEntity living) || !entity.isAlive()) {
                continue;
            }
            if (entity == minecraft.player && minecraft.options.getCameraType().isFirstPerson()) {
                continue;
            }

            ItemStack held = living.getMainHandItem();
            if (!(held.getItem() instanceof GunItem)) {
                continue;
            }
            renderMuzzleFlash(poseStack, bufferSource, camera, living, held, living.getMainArm(), entry.getValue().random, partialTick);
            // A second minigun fires on the same trigger, so it flashes with the first.
            if (MinigunSpin.isDualWielding(living)) {
                renderMuzzleFlash(poseStack, bufferSource, camera, living, living.getOffhandItem(),
                        living.getMainArm().getOpposite(), 1.0F - entry.getValue().random, partialTick);
            }
        }
    }

    private static void renderMuzzleFlash(PoseStack poseStack, MultiBufferSource bufferSource, net.minecraft.client.Camera camera,
                                          LivingEntity living, ItemStack held, HumanoidArm arm, float random, float partialTick) {
        Vec3 cameraPos = camera.position();
        // The flash sits on the gun's muzzle as it was last drawn; the old estimate from the eye only stands in for it.
        Vec3 muzzlePos = ttv.migami.jeg.client.render.gun.GunMuzzleTracker.muzzle(living.getId(), false, arm);
        if (muzzlePos == null) {
            if (arm != living.getMainArm()) {
                return;
            }
            muzzlePos = computeMuzzlePosition(living, held, partialTick);
        }
        MuzzleFlashProfile flash = muzzleFlashProfile(held);
        poseStack.pushPose();
        poseStack.translate(muzzlePos.x - cameraPos.x, muzzlePos.y - cameraPos.y, muzzlePos.z - cameraPos.z);
        float flareScale = flareScale(held);
        if (flareScale > 0.0F) {
            // Fires along the barrel, so it is turned to where the gun points rather than to face the camera.
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - living.getViewYRot(partialTick)));
            poseStack.mulPose(Axis.XP.rotationDegrees(-living.getViewXRot(partialTick)));
            GunFlare.render(poseStack, bufferSource.getBuffer(GunFlare.RENDER_TYPE), random, flareScale);
            poseStack.popPose();
            return;
        }
        poseStack.mulPose(camera.rotation());
        poseStack.mulPose(Axis.ZP.rotationDegrees(random * 360.0F));
        poseStack.mulPose(Axis.XP.rotationDegrees(random >= 0.5F ? 180.0F : 0.0F));

        renderMuzzleFlashQuad(poseStack, held, bufferSource.getBuffer(RenderTypes.entityCutout(MUZZLE_FLASH_TEXTURE)), flash);

        poseStack.popPose();
    }

    public static void submitFirstPersonMuzzleFlashRelativeToBone(
            PoseStack poseStack,
            SubmitNodeCollector collector,
            ItemStack held,
            HumanoidArm arm,
            double bonePivotX,
            double bonePivotY,
            double bonePivotZ
    ) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !(held.getItem() instanceof GunItem)) {
            return;
        }

        MuzzleFlashState state = MUZZLE_FLASHES.get(minecraft.player.getId());
        if (state == null) {
            return;
        }

        MuzzleFlashProfile flash = muzzleFlashProfile(held);
        double xOffset = flash.xOffset() - bonePivotX;
        if (arm == HumanoidArm.LEFT) {
            xOffset *= -1.0D;
        }

        poseStack.pushPose();
        try {
            poseStack.translate(xOffset * 0.0625D, (flash.yOffset() - bonePivotY) * 0.0625D, (flash.zOffset() - bonePivotZ) * 0.0625D);
            float flareScale = flareScale(held);
            if (flareScale > 0.0F) {
                float seed = state.random;
                collector.submitCustomGeometry(poseStack, GunFlare.RENDER_TYPE,
                        (pose, buffer) -> GunFlare.render(pose.pose(), buffer, seed, flareScale));
                return;
            }
            poseStack.mulPose(Axis.ZP.rotationDegrees(state.random * 360.0F));
            poseStack.mulPose(Axis.XP.rotationDegrees(state.random >= 0.5F ? 180.0F : 0.0F));
            poseStack.scale((float) flash.size(), (float) flash.size(), 1.0F);
            poseStack.translate(-0.5F, -0.5F, 0.0F);
            collector.submitCustomGeometry(
                    poseStack,
                    RenderTypes.entityCutout(MUZZLE_FLASH_TEXTURE),
                    (pose, buffer) -> renderMuzzleFlashQuad(pose.pose(), held, buffer)
            );
        } finally {
            poseStack.popPose();
        }
    }

    private static void renderMuzzleFlashQuad(PoseStack poseStack, ItemStack held, VertexConsumer consumer, MuzzleFlashProfile flash) {
        float size = (float) flash.size();
        poseStack.scale(size, size, 1.0F);
        poseStack.translate(-0.5F, -0.5F, 0.0F);
        renderMuzzleFlashQuad(poseStack.last().pose(), held, consumer);
    }

    private static void renderMuzzleFlashQuad(Matrix4f matrix, ItemStack held, VertexConsumer consumer) {
        boolean alternateFlash = held.isEnchanted() || usesAlternateMuzzleFlash(held);
        float minU = alternateFlash ? 0.5F : 0.0F;
        float maxU = alternateFlash ? 1.0F : 0.5F;

        consumer.addVertex(matrix, 0.0F, 0.0F, 0.0F)
                .setColor(255, 255, 255, 255)
                .setUv(maxU, 1.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(0.0F, 0.0F, 1.0F);
        consumer.addVertex(matrix, 1.0F, 0.0F, 0.0F)
                .setColor(255, 255, 255, 255)
                .setUv(minU, 1.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(0.0F, 0.0F, 1.0F);
        consumer.addVertex(matrix, 1.0F, 1.0F, 0.0F)
                .setColor(255, 255, 255, 255)
                .setUv(minU, 0.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(0.0F, 0.0F, 1.0F);
        consumer.addVertex(matrix, 0.0F, 1.0F, 0.0F)
                .setColor(255, 255, 255, 255)
                .setUv(maxU, 0.0F)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(FULL_BRIGHT)
                .setNormal(0.0F, 0.0F, 1.0F);
    }

    private static Vec3 computeMuzzlePosition(LivingEntity shooter, ItemStack held, float partialTick) {
        Vec3 eye = shooter.getEyePosition(partialTick);
        Vec3 look = shooter.getViewVector(partialTick);
        if (look.lengthSqr() < 1.0E-6D) {
            look = Vec3.ZERO;
        } else {
            look = look.normalize();
        }

        Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 side = look.cross(up);
        if (side.lengthSqr() < 1.0E-6D) {
            side = new Vec3(1.0D, 0.0D, 0.0D);
        } else {
            side = side.normalize();
        }

        MuzzleFlashProfile flash = muzzleFlashProfile(held);
        double forwardMul = 0.36D - flash.zOffset() * 0.0625D;
        double sideMul = flash.xOffset() * 0.0625D;
        double heightMul = (flash.yOffset() - 4.75D) * 0.0625D;

        if (shooter instanceof Player player && player.getMainArm() == HumanoidArm.LEFT) {
            sideMul *= -1.0D;
        }

        return eye.add(look.scale(forwardMul + THIRD_PERSON_MUZZLE_FORWARD_OFFSET)).add(side.scale(sideMul)).add(0.0D, heightMul, 0.0D);
    }

    /**
     * How big a gun's muzzle flame is: a pistol spits, a rifle barks and a shotgun blooms. A suppressor all but hides it, and
     * energy and fantasy weapons keep their own flash (0).
     */
    private static float flareScale(ItemStack held) {
        if (!(held.getItem() instanceof GunItem gun) || usesAlternateMuzzleFlash(held) || held.isEnchanted()
                || muzzleFlashProfile(held).size() <= 0.0D) {
            return 0.0F;
        }
        float scale = switch (GunWeight.of(gun.getStats().id())) {
            case PISTOL -> 0.45F;
            case SMG -> 0.55F;
            case RIFLE -> 0.75F;
            case MARKSMAN -> 0.9F;
            case SHOTGUN -> 1.05F;
            case MACHINE_GUN -> 0.95F;
            case LAUNCHER -> 1.1F;
            case MINIGUN -> 1.0F;
            case BOW -> 0.0F;
        };
        return GunAttachments.modifiers(held).silenced() ? scale * 0.3F : scale;
    }

    private static MuzzleFlashProfile muzzleFlashProfile(ItemStack held) {
        if (held.getItem() instanceof GunItem gun) {
            return MUZZLE_FLASH_PROFILES.getOrDefault(gun.getStats().id().getPath(), DEFAULT_MUZZLE_FLASH);
        }
        return DEFAULT_MUZZLE_FLASH;
    }

    private static boolean usesAlternateMuzzleFlash(ItemStack held) {
        return held.getItem() instanceof GunItem gun && ALT_MUZZLE_FLASH_IDS.contains(gun.getStats().id().getPath());
    }

    private static Vec3 computeFirstPersonMuzzlePosition(Minecraft minecraft, LocalPlayer player, ItemStack held) {
        FirstPersonGunPoseState poseState = firstPersonGunPose;
        if (poseState == null || poseState.arm != player.getMainArm()) {
            return null;
        }

        var camera = minecraft.gameRenderer.getMainCamera();
        Vec3 cameraPos = camera.position();
        Vector3f localAnchor = firstPersonMuzzleAnchor(held);
        if (localAnchor == null) {
            return null;
        }
        Vector3f cameraSpace = poseState.pose.transformPosition(localAnchor, new Vector3f());
        cameraSpace.rotate(camera.rotation());
        return cameraPos.add(cameraSpace.x(), cameraSpace.y(), cameraSpace.z());
    }

    private static Vector3f firstPersonMuzzleAnchor(ItemStack held) {
        if (!(held.getItem() instanceof GunItem gun)) {
            return null;
        }
        Optional<Vector3f> cached = FIRST_PERSON_MUZZLE_ANCHORS.computeIfAbsent(
                gun.getStats().id(),
                FabricClientBootstrap::loadFirstPersonMuzzleAnchor
        );
        return cached.map(Vector3f::new).orElse(null);
    }

    private static Optional<Vector3f> loadFirstPersonMuzzleAnchor(Identifier gunId) {
        Identifier modelId = Reference.id("geckolib/models/item/gun/" + gunId.getPath() + ".geo.json");
        try {
            var resource = Minecraft.getInstance().getResourceManager().getResource(modelId);
            if (resource.isEmpty()) {
                return Optional.empty();
            }

            try (var in = resource.get().open();
                 var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                JsonObject root = GSON.fromJson(reader, JsonObject.class);
                if (root == null || !root.has("minecraft:geometry") || !root.get("minecraft:geometry").isJsonArray()) {
                    return Optional.empty();
                }

                JsonArray geometries = root.getAsJsonArray("minecraft:geometry");
                if (geometries.isEmpty() || !geometries.get(0).isJsonObject()) {
                    return Optional.empty();
                }

                JsonObject geometry = geometries.get(0).getAsJsonObject();
                if (!geometry.has("bones") || !geometry.get("bones").isJsonArray()) {
                    return Optional.empty();
                }

                return resolvePreciseMuzzleAnchor(geometry.getAsJsonArray("bones"));
            }
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static Optional<Vector3f> resolvePreciseMuzzleAnchor(JsonArray bones) {
        Map<String, BoneDefinition> definitions = parseBoneDefinitions(bones);
        if (definitions.isEmpty()) {
            return Optional.empty();
        }

        Map<String, Matrix4f> transformCache = new HashMap<>();
        for (String candidateName : FIRST_PERSON_MUZZLE_BONE_PRIORITY) {
            BoneDefinition root = definitions.get(candidateName);
            if (root == null || shouldSkipFirstPersonBone(root.name())) {
                continue;
            }

            List<CubeFrontSample> samples = new ArrayList<>();
            collectVisibleCubeSamples(root, definitions, transformCache, samples);
            Vector3f anchor = resolveFrontClusterAnchor(samples);
            if (anchor != null) {
                return Optional.of(anchor);
            }
        }

        return Optional.empty();
    }

    private static Map<String, BoneDefinition> parseBoneDefinitions(JsonArray bones) {
        Map<String, BoneDefinition> definitions = new HashMap<>();
        for (JsonElement boneElement : bones) {
            if (!(boneElement instanceof JsonObject boneObject)) {
                continue;
            }
            BoneDefinition definition = parseBoneDefinition(boneObject);
            if (definition == null) {
                continue;
            }
            definitions.put(definition.name(), definition);
        }

        for (BoneDefinition definition : definitions.values()) {
            if (!definition.parent().isEmpty()) {
                BoneDefinition parent = definitions.get(definition.parent());
                if (parent != null) {
                    parent.children().add(definition.name());
                }
            }
        }

        return definitions;
    }

    private static BoneDefinition parseBoneDefinition(JsonObject bone) {
        if (!bone.has("name") || !bone.get("name").isJsonPrimitive()) {
            return null;
        }

        String name = bone.get("name").getAsString();
        String parent = bone.has("parent") && bone.get("parent").isJsonPrimitive()
                ? bone.get("parent").getAsString()
                : "";
        Vector3f pivot = readVec3f(bone.get("pivot"));
        Vector3f rotation = readVec3f(bone.get("rotation"));
        List<CubeDefinition> cubes = new ArrayList<>();
        if (bone.has("cubes") && bone.get("cubes").isJsonArray()) {
            for (JsonElement cubeElement : bone.getAsJsonArray("cubes")) {
                if (!(cubeElement instanceof JsonObject cubeObject)) {
                    continue;
                }
                CubeDefinition cube = parseCubeDefinition(cubeObject);
                if (cube != null) {
                    cubes.add(cube);
                }
            }
        }
        return new BoneDefinition(name, parent, pivot, rotation, cubes, new ArrayList<>());
    }

    private static CubeDefinition parseCubeDefinition(JsonObject cube) {
        if (!cube.has("origin") || !cube.has("size")) {
            return null;
        }

        Vector3f origin = readVec3f(cube.get("origin"));
        Vector3f size = readVec3f(cube.get("size"));
        float inflate = cube.has("inflate") && cube.get("inflate").isJsonPrimitive()
                ? cube.get("inflate").getAsFloat()
                : 0.0F;
        if (inflate != 0.0F) {
            origin.sub(inflate, inflate, inflate);
            size.add(inflate * 2.0F, inflate * 2.0F, inflate * 2.0F);
        }

        Vector3f pivot = readVec3f(cube.get("pivot"));
        Vector3f rotation = readVec3f(cube.get("rotation"));
        return new CubeDefinition(origin, size, pivot, rotation);
    }

    private static void collectVisibleCubeSamples(
            BoneDefinition root,
            Map<String, BoneDefinition> definitions,
            Map<String, Matrix4f> transformCache,
            List<CubeFrontSample> samples
    ) {
        if (shouldSkipFirstPersonBone(root.name())) {
            return;
        }

        Matrix4f boneTransform = resolveBoneTransform(root, definitions, transformCache);
        for (CubeDefinition cube : root.cubes()) {
            CubeFrontSample sample = sampleCubeFront(cube, boneTransform);
            if (sample != null) {
                samples.add(sample);
            }
        }

        for (String childName : root.children()) {
            BoneDefinition child = definitions.get(childName);
            if (child != null) {
                collectVisibleCubeSamples(child, definitions, transformCache, samples);
            }
        }
    }

    private static Matrix4f resolveBoneTransform(
            BoneDefinition bone,
            Map<String, BoneDefinition> definitions,
            Map<String, Matrix4f> transformCache
    ) {
        Matrix4f cached = transformCache.get(bone.name());
        if (cached != null) {
            return new Matrix4f(cached);
        }

        Matrix4f transform = new Matrix4f();
        if (!bone.parent().isEmpty()) {
            BoneDefinition parent = definitions.get(bone.parent());
            if (parent != null) {
                transform.set(resolveBoneTransform(parent, definitions, transformCache));
            }
        }
        transform.mul(rotationMatrixAroundPivot(bone.pivot(), bone.rotation()));
        transformCache.put(bone.name(), new Matrix4f(transform));
        return transform;
    }

    private static Matrix4f rotationMatrixAroundPivot(Vector3f pivot, Vector3f rotationDeg) {
        return new Matrix4f()
                .translate(pivot.x(), pivot.y(), pivot.z())
                .rotateZ((float) Math.toRadians(rotationDeg.z()))
                .rotateY((float) Math.toRadians(rotationDeg.y()))
                .rotateX((float) Math.toRadians(rotationDeg.x()))
                .translate(-pivot.x(), -pivot.y(), -pivot.z());
    }

    private static CubeFrontSample sampleCubeFront(CubeDefinition cube, Matrix4f boneTransform) {
        Matrix4f cubeTransform = new Matrix4f(boneTransform);
        if (cube.hasRotation()) {
            cubeTransform.mul(rotationMatrixAroundPivot(cube.pivot(), cube.rotation()));
        }

        List<Vector3f> vertices = new ArrayList<>(8);
        float minZ = Float.POSITIVE_INFINITY;
        Vector3f origin = cube.origin();
        Vector3f size = cube.size();
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 2; z++) {
                    Vector3f vertex = new Vector3f(
                            origin.x() + (x == 0 ? 0.0F : size.x()),
                            origin.y() + (y == 0 ? 0.0F : size.y()),
                            origin.z() + (z == 0 ? 0.0F : size.z())
                    );
                    cubeTransform.transformPosition(vertex);
                    vertices.add(vertex);
                    minZ = Math.min(minZ, vertex.z());
                }
            }
        }

        Vector3f faceCenter = new Vector3f();
        int faceVertexCount = 0;
        for (Vector3f vertex : vertices) {
            if (vertex.z() <= minZ + MODEL_FRONT_FACE_EPSILON) {
                faceCenter.add(vertex);
                faceVertexCount++;
            }
        }
        if (faceVertexCount == 0) {
            return null;
        }

        faceCenter.div(faceVertexCount);
        float weight = Math.max(0.001F, Math.abs(size.x() * size.y()));
        return new CubeFrontSample(faceCenter, minZ, weight);
    }

    private static Vector3f resolveFrontClusterAnchor(List<CubeFrontSample> samples) {
        if (samples.isEmpty()) {
            return null;
        }

        float frontMostZ = Float.POSITIVE_INFINITY;
        for (CubeFrontSample sample : samples) {
            frontMostZ = Math.min(frontMostZ, sample.frontZ());
        }

        float clusterThreshold = frontMostZ + MODEL_FRONT_CLUSTER_DEPTH;
        Vector3f weightedCenter = new Vector3f();
        float totalWeight = 0.0F;
        for (CubeFrontSample sample : samples) {
            if (sample.frontZ() > clusterThreshold) {
                continue;
            }
            weightedCenter.fma(sample.weight(), sample.center());
            totalWeight += sample.weight();
        }

        if (totalWeight <= 0.0F) {
            return null;
        }

        weightedCenter.div(totalWeight);
        return new Vector3f(weightedCenter.x(), weightedCenter.y(), frontMostZ);
    }

    private static boolean shouldSkipFirstPersonBone(String boneName) {
        return HIDDEN_FIRST_PERSON_BONES.contains(boneName);
    }

    private static Vector3f readVec3f(JsonElement element) {
        if (!(element instanceof JsonArray array) || array.size() < 3) {
            return new Vector3f();
        }
        return new Vector3f(
                array.get(0).isJsonPrimitive() ? array.get(0).getAsFloat() : 0.0F,
                array.get(1).isJsonPrimitive() ? array.get(1).getAsFloat() : 0.0F,
                array.get(2).isJsonPrimitive() ? array.get(2).getAsFloat() : 0.0F
        );
    }

    private record BoneDefinition(
            String name,
            String parent,
            Vector3f pivot,
            Vector3f rotation,
            List<CubeDefinition> cubes,
            List<String> children
    ) {}

    private record CubeDefinition(Vector3f origin, Vector3f size, Vector3f pivot, Vector3f rotation) {
        private boolean hasRotation() {
            return Math.abs(rotation.x()) > 1.0E-4F
                    || Math.abs(rotation.y()) > 1.0E-4F
                    || Math.abs(rotation.z()) > 1.0E-4F;
        }
    }

    private record CubeFrontSample(Vector3f center, float frontZ, float weight) {}
}
