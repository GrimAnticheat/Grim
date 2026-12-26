package ac.grim.grimac.player;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.AbstractCheck;
import ac.grim.grimac.api.GrimUser;
import ac.grim.grimac.api.PacketWorld;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.handler.ResyncHandler;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.aim.processor.AimProcessor;
import ac.grim.grimac.checks.impl.misc.ClientBrand;
import ac.grim.grimac.checks.impl.misc.TransactionOrder;
import ac.grim.grimac.checks.impl.packetorder.PacketOrderProcessor;
import ac.grim.grimac.events.packets.CheckManagerListener;
import ac.grim.grimac.events.packets.PacketEntityReplication;
import ac.grim.grimac.manager.*;
import ac.grim.grimac.manager.player.features.FeatureManagerImpl;
import ac.grim.grimac.manager.player.handlers.DefaultResyncHandler;
import ac.grim.grimac.manager.player.handlers.NoOpResyncHandler;
import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.predictionengine.EntityFluidInteraction;
import ac.grim.grimac.predictionengine.MovementCheckRunner;
import ac.grim.grimac.predictionengine.PointThreeEstimator;
import ac.grim.grimac.predictionengine.UncertaintyHandler;
import ac.grim.grimac.manager.AttackCooldownHandler;
import ac.grim.grimac.predictionengine.blockeffects.CompensatedGeysers;
import ac.grim.grimac.predictionengine.blockeffects.PotentSulfurGeyser;
import ac.grim.grimac.predictionengine.predictions.PredictionEngine;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.anticheat.MessageUtil;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.change.PlayerBlockHistory;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.*;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityHappyGhast;
import ac.grim.grimac.utils.data.packetentity.PacketEntityNautilus;
import ac.grim.grimac.utils.data.packetentity.PacketEntitySelf;
import ac.grim.grimac.utils.data.tags.SyncedTag;
import ac.grim.grimac.utils.data.tags.SyncedTags;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.enums.Pose;
import ac.grim.grimac.utils.latency.*;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Location;
import ac.grim.grimac.utils.math.TrigHandler;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.Materials;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemEquippable;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.dimension.DimensionType;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluids;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.ProtocolPathEntry;
import com.viaversion.viaversion.api.protocol.packet.PacketTracker;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import io.github.retrooper.packetevents.adventure.serializer.legacy.LegacyComponentSerializer;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2DoubleArrayMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import lombok.Setter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Everything in this class should be sync'd to the anticheat thread.
// Put variables sync'd to the Netty thread in PacketStateData
// Variables that need lag compensation should have their own class
// Soon there will be a generic class for lag compensation
public class GrimPlayer implements GrimUser {
    public final @NotNull User user;
    public final @NotNull UUID uuid;
    public int entityID;
    public @MonotonicNonNull PlatformPlayer platformPlayer;
    // Start transaction handling stuff
    // Determining player ping
    // The difference between keepalive and transactions is that keepalive is async while transactions are sync
    public final @NotNull Queue<@NotNull ShortToLongPair> transactionsSent = new ConcurrentLinkedQueue<>();
    public final @NotNull Set<@NotNull Short> didWeSendThatTrans = ConcurrentHashMap.newKeySet();
    private final @NotNull AtomicInteger transactionIDCounter = new AtomicInteger(0);
    public final @NotNull AtomicInteger lastTransactionSent = new AtomicInteger(0);
    public final @NotNull AtomicInteger lastTransactionReceived = new AtomicInteger(0);
    // End transaction handling stuff
    // Manager like classes
    public final @NotNull CheckManager checkManager;
    public final @NotNull AttackCooldownHandler attackCooldown;
    public final @NotNull PunishmentManager punishmentManager;
    public final @NotNull MovementCheckRunner movementCheckRunner;
    public final @NotNull SyncedTags tagManager;
    // End manager like classes
    public @NotNull Vector3dm clientVelocity = new Vector3dm();
    private @MonotonicNonNull PacketTracker viaPacketTracker;
    public final @NotNull PacketOrderProcessor packetOrderProcessor = new PacketOrderProcessor(this);
    private long transactionPing;
    public long lastTransSent;
    public long lastTransReceived;
    private long playerClockAtLeast = System.nanoTime();
    public double lastWasClimbing;
    public boolean canSwimHop;
    public byte riptideSpinAttackTicks;
    public short powderSnowFrozenTicks;
    public boolean hasGravity = true;
    public final long joinTime = System.currentTimeMillis();
    public boolean playerEntityHasGravity = true;
    public @NotNull VectorData predictedVelocity = new VectorData(new Vector3dm(), VectorData.VectorType.Normal);
    public @NotNull Vector3dm actualMovement = new Vector3dm();
    public @NotNull IndexedVector3d stuckSpeedMultiplier = StuckSpeed.NONE;
    public @NotNull IndexedVector3d lastStuckSpeedMultiplier = StuckSpeed.NONE;
    public final @NotNull UncertaintyHandler uncertaintyHandler;
    public double gravity;
    public float friction;
    public double speed;
    public final @NotNull Vector3dm filterMojangStupidityOnMojangStupidity = new Vector3dm();
    public double x;
    public double y;
    public double z;
    public double lastX;
    public double lastY;
    public double lastZ;
    // Mojang uses xRot pitch and yRot for yaw
    public float yaw;
    public float pitch;
    public float lastYaw;
    public float lastPitch;
    public boolean onGround;
    public boolean lastOnGround;
    public boolean isSneaking;
    public boolean wasSneaking;
    public boolean isSprinting;
    public boolean lastSprinting;
    // The client updates sprinting attribute at end of each tick
    // Don't false if the server update's the player's sprinting status
    public boolean lastSprintingForSpeed;
    // https://github.com/GrimAnticheat/Grim/issues/838
    // A speed update that takes the sprint speed bonus away from a sprinting player counts as applied once
    // the client answers the transaction sent just before it, but a client tick can land between that answer and the
    // packet. The client then re-sprints before the update wipes its bonus and is left at walking speed while we
    // predict sprinting. Each window is the transaction in front of one of the player's own speed updates. Once a tick
    // lands inside one, the engine also tries the speed without the bonus until a clean ground movement settles it.
    // Never the other way around: this only ever accepts less speed than we predict
    public final Deque<SprintBonusWindow> sprintBonusWindows = new ConcurrentLinkedDeque<>();
    public boolean sprintBonusAmbiguous;
    public boolean insideSprintBonusWindow;
    public float sprintBonusSlowSpeed = Float.NaN;
    public float frictionSpeedPrimary = Float.NaN;
    public float frictionSpeedSlow = Float.NaN;
    public double sprintBonusExactPrimary, sprintBonusExactSlow, sprintBonusBoundPrimary, sprintBonusBoundSlow;
    public boolean isFlying;
    public boolean canFly;
    public boolean wasFlying;
    public boolean isSwimming;
    public boolean wasSwimming;
    public boolean isClimbing;
    public boolean isGliding;
    public boolean wasGliding;
    public boolean isRiptidePose;
    public double fallDistance;
    public @NotNull SimpleCollisionBox boundingBox = GetBoundingBox.getBoundingBoxFromPosAndSizeRaw(x, y, z, 0.6f, 1.8f);
    public @NotNull Pose pose = Pose.STANDING;
    public @NotNull Pose lastPose = Pose.STANDING;
    // Determining slow movement has to be done before pose is updated
    public boolean isSlowMovement;
    public boolean isInBed;
    public boolean lastInBed;
    public byte food = 20;
    public float depthStriderLevel;
    public float sneakingSpeedMultiplier = 0.3f;
    public float flySpeed;
    public final @NotNull VehicleData vehicleData = new VehicleData();
    // The client claims this
    public boolean clientClaimsLastOnGround;
    // Set from base tick
    public boolean wasTouchingWater;
    public boolean wasWasTouchingWater;
    public boolean wasTouchingLava;
    public boolean wasEyeInWater;
    public @Nullable FluidTag fluidOnEyes;
    public boolean softHorizontalCollision;
    public boolean horizontalCollision;
    public boolean verticalCollision;
    public boolean clientControlledVerticalCollision;
    // Okay, this is our 0.03 detection
    //
    // couldSkipTick determines if an input could have resulted in the player skipping a tick < 0.03
    //
    // skippedTickInActualMovement determines if, relative to actual movement, the player didn't move enough
    // and a 0.03 vector was "close enough" to be an accurate prediction
    public boolean couldSkipTick;
    // This determines if the
    public boolean skippedTickInActualMovement;
    // You cannot initialize everything here for some reason
    public final @NotNull LastInstanceManager lastInstanceManager;
    public final @NotNull CompensatedFireworks fireworks;
    public final @NotNull CompensatedWorld compensatedWorld;
    public final @NotNull CompensatedGeysers compensatedGeysers;
    public final @NotNull CompensatedEntities compensatedEntities;
    public final @NotNull CompensatedDashableEntities dashableEntities;
    public final @NotNull CompensatedInventory inventory;
    public final @NotNull PacketEntityReplication packetEntityReplication = new PacketEntityReplication(this);
    public final @NotNull LatencyUtils latencyUtils = new LatencyUtils(this);
    public final @NotNull PointThreeEstimator pointThreeEstimator;
    public final @NotNull TrigHandler trigHandler = new TrigHandler(this);
    public final @NotNull PacketStateData packetStateData = new PacketStateData();
    // Keep track of basetick stuff
    public final @NotNull Vector3dm baseTickAddition = new Vector3dm();
    public final @NotNull Vector3dm baseTickWaterPushing = new Vector3dm();
    public final @NotNull Vector3dm baseTickApplied = new Vector3dm();
    public @NotNull Vector3dm startTickClientVel = new Vector3dm();
    public double preMoveY = Double.NaN;
    public @Nullable VelocityData firstBreadKB;
    public @Nullable VelocityData likelyKB;
    public @Nullable VelocityData firstBreadExplosion;
    public @Nullable VelocityData likelyExplosions;
    public byte minAttackSlow;
    public byte maxAttackSlow;
    public @MonotonicNonNull GameMode gamemode;
    public @MonotonicNonNull DimensionType dimensionType;
    public @Nullable String worldName;
    public @MonotonicNonNull Vector3d bedPosition;
    public long lastBlockPlaceUseItem;
    public final @NotNull AtomicInteger cancelledPackets = new AtomicInteger(0);
    public @NotNull MainSupportingBlockData mainSupportingBlockData = MainSupportingBlockData.AIR_OFF_GROUND;
    public final @NotNull Object2DoubleMap<FluidTag> fluidHeight = new Object2DoubleArrayMap<>(2);
    // possibleEyeHeights[0] = Standing eye heights, [1] = Sneaking. [2] = Elytra, Swimming, and Riptide Trident which only exists in 1.9+
    public final double[][] possibleEyeHeights = new double[3][];
    public final @NotNull Queue<@NotNull BlockPlaceSnapshot> placeUseItemPackets = new LinkedBlockingQueue<>();
    public final @NotNull Queue<@NotNull BlockBreak> queuedBreaks = new LinkedBlockingQueue<>();
    public final @NotNull PlayerBlockHistory blockHistory = new PlayerBlockHistory();
    public final @NotNull ArrayDeque<@NotNull RotationData> pendingRotations = new ArrayDeque<>();
    public final @NotNull CompensatedCameraEntity cameraEntity;
    @Getter @Setter private ResyncHandler resyncHandler = GrimAPI.INSTANCE.getConfigManager().getConfig().getBooleanElse("disable-default-resync-handler", false) ? NoOpResyncHandler.INSTANCE : new DefaultResyncHandler(this);
    @Getter private final @NotNull FeatureManagerImpl featureManager = new FeatureManagerImpl(this);
    public boolean serverOpenedInventoryThisTick;
    // Whether this tick's movement intersected a nether portal block (see MultiActionsD)
    public boolean intersectedWithNetherPortal;
    public boolean touchedWaterWhileMoving;
    public boolean isInPowderSnow;
    public boolean wasInPowderSnow;
    // start config
    private boolean debugPacketCancel;
    private short spamThreshold = 100;
    private short maxTransactionTime = 60;
    @Getter private boolean ignoreDuplicatePacketRotation;
    @Getter @Setter private boolean experimentalChecks;
    @Getter private boolean cancelDuplicatePacket = true;
    @Getter @Setter private boolean exemptElytra;
    @Getter @Setter private boolean forceStuckSpeed = true;
    @Getter @Setter private boolean forceSlowMovement = true;
    @Getter private boolean resetItemUsageOnAttack;
    @Getter private boolean resetItemUsageOnItemUpdate;
    @Getter private boolean resetItemUsageOnSlotChange;
    @Getter private boolean resetItemUsageOnItemUse;
    // end config
    public boolean noModifyPacketPermission;
    public boolean noSetbackPermission;
    // This variable is for support with test servers that want to be able to disable grim
    // Grim disabler 2022 still working!
    public boolean disableGrim;
    public final @NotNull ArrayDeque<@NotNull Movement> movementThisTick = new ArrayDeque<>(8);
    public final @NotNull List<@NotNull Movement> finalMovementsThisTick = new ObjectArrayList<>();
    public final @NotNull LongSet visitedBlocks = new LongOpenHashSet();
    private @MonotonicNonNull UserConnection viaUserConnection;
    public boolean wasLastPredictionCompleteChecked;
    public boolean isJumping;
    public boolean lastJumping;
    public final @NotNull EntityFluidInteraction fluidInteraction;
    public boolean canFloatWhileRidden;

    public GrimPlayer(@NotNull User user) {
        this.user = Objects.requireNonNull(user, "user");
        this.uuid = Objects.requireNonNull(user.getUUID(), "uuid");
        this.fireworks = new CompensatedFireworks(this); // Must be before checkmanager
        this.inventory = new CompensatedInventory(this);

        this.compensatedWorld = new CompensatedWorld(this);
        this.compensatedGeysers = new CompensatedGeysers();
        this.compensatedEntities = new CompensatedEntities(this);
        this.dashableEntities = new CompensatedDashableEntities();
        this.cameraEntity = new CompensatedCameraEntity(this);

        this.lastInstanceManager = new LastInstanceManager(this);
        this.attackCooldown = new AttackCooldownHandler(this);
        this.checkManager = new CheckManager(this);
        this.punishmentManager = new PunishmentManager(this);
        this.tagManager = new SyncedTags(this); // must be after this.user = user
        this.fluidInteraction = EntityFluidInteraction.create(this);
        this.movementCheckRunner = new MovementCheckRunner(this);

        this.uncertaintyHandler = new UncertaintyHandler(this); // must be after checkmanager
        this.pointThreeEstimator = new PointThreeEstimator(this);

        if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14)) {
            final float scale = (float) compensatedEntities.self.getAttributeValue(Attributes.SCALE);
            possibleEyeHeights[2] = new double[]{0.4 * scale, 1.62 * scale, 1.27 * scale}; // Elytra, standing, sneaking (1.14)
            possibleEyeHeights[1] = new double[]{1.27 * scale, 1.62 * scale, 0.4 * scale}; // sneaking (1.14), standing, Elytra
            possibleEyeHeights[0] = new double[]{1.62 * scale, 1.27 * scale, 0.4 * scale}; // standing, sneaking (1.14), Elytra
        } else if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9)) { // standing, sneaking Elytra
            possibleEyeHeights[2] = new double[]{0.4, 1.62, 1.54}; // Elytra, standing, sneaking (1.13)
            possibleEyeHeights[1] = new double[]{1.54, 1.62, 0.4}; // sneaking (1.9-1.13), standing, Elytra
            possibleEyeHeights[0] = new double[]{1.62, 1.54, 0.4}; // standing, sneaking (1.9-1.13), Elytra
        } else {
            possibleEyeHeights[1] = new double[]{(double) (1.62f - 0.08f), (double) (1.62f)}; // sneaking, standing
            possibleEyeHeights[0] = new double[]{(double) (1.62f), (double) (1.62f - 0.08f)}; // standing, sneaking
        }

        // reload last
        reload();
    }

    public void onPacketCancel() {
        if (spamThreshold != -1 && cancelledPackets.incrementAndGet() > spamThreshold) {
            LogUtil.info("Disconnecting " + getName() + " for spamming invalid packets, packets cancelled within a second " + cancelledPackets);
            disconnect(MessageUtil.miniMessage(MessageUtil.replacePlaceholders(this, GrimAPI.INSTANCE.getConfigManager().getDisconnectClosed())));
            cancelledPackets.set(0);

            if (debugPacketCancel) {
                try {
                    throw new Exception();
                } catch (Exception e) {
                    LogUtil.error("Stacktrace for onPacketCancel (debug-packet-cancel=true)", e);
                }
            }
        }
    }

    public Set<VectorData> getPossibleVelocities() {
        Set<VectorData> set = new HashSet<>();

        if (firstBreadKB != null) {
            set.add(new VectorData(firstBreadKB.vector.clone(), VectorData.VectorType.Knockback).returnNewModified(VectorData.VectorType.FirstBreadKnockback));
        }

        if (likelyKB != null) {
            // Allow water pushing to affect knockback
            set.add(new VectorData(likelyKB.vector.clone(), VectorData.VectorType.Knockback));
        }

        set.addAll(getPossibleVelocitiesMinusKnockback());
        return set;
    }

    public Set<VectorData> getPossibleVelocitiesMinusKnockback() {
        Set<VectorData> possibleMovements = new HashSet<>();
        possibleMovements.add(new VectorData(clientVelocity, VectorData.VectorType.Normal));
        for (Vector3dm velocity : fireworks.possibleVelocities) {
            possibleMovements.add(new VectorData(velocity, VectorData.VectorType.Firework));
        }

        // A player cannot swim hop (> 0 y vel) and be on the ground
        // Fixes bug with underwater stepping movement being confused with swim hopping movement
        if (canSwimHop && !onGround) {
            Vector3dm vector = clientVelocity.clone().setY(0.30000001192092896 + (canFloatWhileRidden ? 0.03999999910593033 : 0.0));
            if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2)) {
                Collisions.resolveBlockEffects(this, vector, true, finalMovementsThisTick);
            }

            if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_2)) {
                PotentSulfurGeyser.launchEntityTicker(this, vector, false);
            }

            vector.setY(vector.getY() + baseTickApplied.getY());
            possibleMovements.add(new VectorData(vector, VectorData.VectorType.Swimhop));
        }

        // If the player has that client sided riptide thing and has colliding with an entity
        // This was determined in the previous tick but whatever just include the 2 ticks around it
        // for a bit of safety as I doubt people will try to bypass this, it would be a very useless cheat
        if (riptideSpinAttackTicks >= 0 && Collections.max(uncertaintyHandler.riptideEntities) > 0) {
            possibleMovements.add(new VectorData(clientVelocity.clone().multiply(-0.2), VectorData.VectorType.Trident));
        }

        if (lastWasClimbing != 0) {
            Vector3dm vector = clientVelocity.clone().setY(lastWasClimbing);
            if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2)) {
                Collisions.resolveBlockEffects(this, vector, true, finalMovementsThisTick);
            }

            if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_2)) {
                PotentSulfurGeyser.launchEntityTicker(this, vector, false);
            }

            vector.setY(vector.getY() + baseTickApplied.getY());
            possibleMovements.add(new VectorData(vector, VectorData.VectorType.Climbable));
        }

        // Knockback takes precedence over piston pushing in my testing
        // It's very difficult to test precedence so if there's issues with this bouncy implementation let me know
        for (VectorData data : new HashSet<>(possibleMovements)) {
            for (BlockFace direction : uncertaintyHandler.slimePistonBounces) {
                if (direction.getModX() != 0) {
                    possibleMovements.add(data.returnNewModified(data.vector.clone().setX(direction.getModX()), VectorData.VectorType.SlimePistonBounce));
                } else if (direction.getModY() != 0) {
                    possibleMovements.add(data.returnNewModified(data.vector.clone().setY(direction.getModY()), VectorData.VectorType.SlimePistonBounce));
                } else if (direction.getModZ() != 0) {
                    possibleMovements.add(data.returnNewModified(data.vector.clone().setZ(direction.getModZ()), VectorData.VectorType.SlimePistonBounce));
                }
            }
        }

        return possibleMovements;
    }

    // Players can get 0 ping by repeatedly sending invalid transaction packets, but that will only hurt them
    // The design is allowing players to miss transaction packets, which shouldn't be possible
    // But if some error made a client miss a packet, then it won't hurt them too bad.
    // Also it forces players to take knockback
    public boolean addTransactionResponse(short id) {
        ShortToLongPair data = null;
        boolean hasID = false;
        int skipped = 0;
        for (ShortToLongPair iterator : transactionsSent) {
            if (iterator.first() == id) {
                hasID = true;
                break;
            }
            skipped++;
        }

        if (hasID) {
            // Transactions that we send don't count towards total limit
            if (viaPacketTracker != null) viaPacketTracker.setIntervalPackets(viaPacketTracker.getIntervalPackets() - 1);

            if (skipped > 0 && System.currentTimeMillis() - joinTime > 5000)
                checkManager.get(TransactionOrder.class).flag("skipped=" + skipped);

            do {
                data = transactionsSent.poll();
                if (data == null)
                    break;

                lastTransactionReceived.incrementAndGet();
                lastTransReceived = System.currentTimeMillis();
                transactionPing = (System.nanoTime() - data.second());
                playerClockAtLeast = data.second();
            } while (data.first() != id);

            // A transaction means a new tick, so handle any block interactions
            CheckManagerListener.handleQueuedPlaces(this, false, 0, 0, System.currentTimeMillis());
            CheckManagerListener.handleQueuedBreaks(this, false, 0, 0);
            latencyUtils.handleNettySyncTransaction(lastTransactionReceived.get());
        }

        // Were we the ones who sent the packet?
        return data != null;
    }

    public void baseTickAddWaterPushing(Vector3dm vector) {
        baseTickWaterPushing.add(vector);
    }

    public void baseTickAddVector(@NotNull Vector3dm vector) {
        baseTickAddVector(vector.getX(), vector.getY(), vector.getZ());
    }

    public void baseTickAddVector(double x, double y, double z) {
        clientVelocity.add(x, y, z);
        baseTickApplied.add(x, y, z);
    }

    public void trackBaseTickAddition(@NotNull Vector3dm vector) {
        trackBaseTickAddition(vector.getX(), vector.getY(), vector.getZ());
    }

    public void trackBaseTickAddition(double x, double y, double z) {
        baseTickAddition.add(x, y, z);
    }

    public float getMaxUpStep() {
        final PacketEntitySelf self = compensatedEntities.self;
        final PacketEntity riding = self.getRiding();
        if (riding == null) return (float) self.getAttributeValue(Attributes.STEP_HEIGHT);

        if (riding.isBoat) {
            return 0f;
        }

        float value = (float) riding.getAttributeValue(Attributes.STEP_HEIGHT);
        if (riding.isHappyGhast) {
            return ((PacketEntityHappyGhast) riding).isControllingPassenger() ? Math.max(value, 1.0F) : value;
        }

        // Pigs, horses, striders, and other vehicles all have 1 stepping height by default
        return value;
    }

    public void sendTransaction() {
        sendTransaction(false);
    }

    public void sendTransaction(boolean async) {
        // don't send transactions outside PLAY phase
        // Sending in non-play corrupts the pipeline, don't waste bandwidth when anticheat disabled
        if (user.getEncoderState() != ConnectionState.PLAY) return;

        // Send a packet once every 15 seconds to avoid any memory leaks
        if (disableGrim && (System.nanoTime() - getPlayerClockAtLeast()) > 15e9) {
            return;
        }

        lastTransSent = System.currentTimeMillis();
        short transactionID = (short) (-1 * (transactionIDCounter.getAndIncrement() & 0x7FFF));
        try {

            PacketWrapper<?> packet;
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_17)) {
                packet = new WrapperPlayServerPing(transactionID);
            } else {
                packet = new WrapperPlayServerWindowConfirmation((byte) 0, transactionID, false);
            }

            if (async) {
                runSafely(() -> {
                    addTransactionSend(transactionID);
                    user.writePacket(packet);
                });
            } else {
                addTransactionSend(transactionID);
                user.writePacket(packet);
            }
        } catch (Exception ignored) { // Fix protocollib + viaversion support by ignoring any errors :) // TODO: Fix this
            // recompile
        }
    }

    public void addTransactionSend(short id) {
        didWeSendThatTrans.add(id);
    }

    // From the send event of the player's own movement speed update, right after the transaction in front of it went
    // out. A transaction right behind the packet, flushed so it travels with it: answered before the
    // client's next movement, it shows the client had the update before that tick
    public void trackSprintBonusWindow(PacketSendEvent event, boolean stripsBonus) {
        SprintBonusWindow window = new SprintBonusWindow(lastTransactionSent.get(), stripsBonus);
        sprintBonusWindows.add(window);
        event.getTasksAfterSend().add(() -> {
            sendTransaction();
            int sent = lastTransactionSent.get();
            // None went out (say the connection just left the play state): the limit closes the window instead
            if (sent > window.transaction) window.closingTransaction = sent;
            user.flushPackets();
        });
    }

    // Before each movement. A window is open from the client's answer to the transaction in front of the update until
    // its answer to the one behind it. If that one never goes out, the window closes anyway after a while
    public void updateSprintBonusWindows() {
        int answered = lastTransactionReceived.get();
        insideSprintBonusWindow = false;
        for (Iterator<SprintBonusWindow> it = sprintBonusWindows.iterator(); it.hasNext(); ) {
            SprintBonusWindow window = it.next();
            if (window.transaction > answered) break; // the client hasn't reached this update yet

            if (answered < window.closingTransaction && answered - window.transaction <= SPRINT_BONUS_WINDOW_LIMIT) {
                // The client answered the transaction in front of the update but not the one behind it, so it may or
                // may not have handled the update before this tick
                insideSprintBonusWindow = true;
                window.tickInside = true;
                if (window.stripsBonus) sprintBonusAmbiguous = true;
                continue;
            }

            it.remove();
            // The client has handled this update now. Only a tick in between, before an update that took the bonus
            // away, can have left it without the bonus; otherwise its bonus is the server's, and so is ours
            if (!insideSprintBonusWindow) sprintBonusAmbiguous = window.tickInside && window.stripsBonus;
        }
    }

    // Transactions answered past a window's opening one before it closes even if its closing one never went out
    private static final int SPRINT_BONUS_WINDOW_LIMIT = 40;
    // A movement settles the sprint bonus when one speed fits this well and the other misses by this much
    public static final double SPRINT_BONUS_FIT = 1e-3, SPRINT_BONUS_MARGIN = 0.01;

    public static final class SprintBonusWindow {
        private final int transaction;
        private final boolean stripsBonus;
        private boolean tickInside;
        private int closingTransaction = Integer.MAX_VALUE;

        private SprintBonusWindow(int transaction, boolean stripsBonus) {
            this.transaction = transaction;
            this.stripsBonus = stripsBonus;
        }
    }

    public double getEyeHeight() {
        return getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9) ?
                compensatedEntities.self.getAttributeValue(Attributes.SCALE) * pose.eyeHeight
                : isSneaking ? 1.54f : 1.62f;
    }

    private final AtomicBoolean hasDisconnected = new AtomicBoolean(false);

    public void timedOut() {
        disconnect(MessageUtil.miniMessage(MessageUtil.replacePlaceholders(this, GrimAPI.INSTANCE.getConfigManager().getDisconnectTimeout())));
    }

    public void disconnect(Component reason) {
        if (!hasDisconnected.compareAndSet(false, true)) {
            return;
        }

        String textReason;
        if (reason instanceof TranslatableComponent translatableComponent) {
            textReason = translatableComponent.key();
        } else {
            textReason = LegacyComponentSerializer.legacySection().serialize(reason);
        }
        LogUtil.info("Disconnecting " + user.getProfile().getName() + " for " + MessageUtil.stripColor(textReason));
        try {
            user.sendPacket(new WrapperPlayServerDisconnect(reason));
        } catch (Exception ignored) { // There may (?) be an exception if the player is in the wrong state...
            LogUtil.warn("Failed to send disconnect packet to disconnect " + user.getProfile().getName() + "! Disconnecting anyways.");
        }
        user.closeConnection();
        if (platformPlayer != null) {
            GrimAPI.INSTANCE.getScheduler().getEntityScheduler().execute(platformPlayer, GrimAPI.INSTANCE.getGrimPlugin(),
                    () -> platformPlayer.kickPlayer(textReason), null, 1);
        }
    }

    public void pollData() {
        // Send a transaction at least once a tick, for timer and post check purposes
        // Don't be the first to send the transaction, or we will stack overflow
        //
        // This will only really activate if there's no entities around the player being tracked
        // 80 is a magic value that is roughly every other tick, we don't want to spam too many packets.
        if (lastTransSent != 0 && lastTransSent + 80 < System.currentTimeMillis()) {
            sendTransaction(true); // send on netty thread
        }
        if ((System.nanoTime() - getPlayerClockAtLeast()) > maxTransactionTime * 1e9) {
            timedOut();
        }

        if (!GrimAPI.INSTANCE.getPlayerDataManager().shouldCheck(user)) {
            GrimAPI.INSTANCE.getPlayerDataManager().remove(user);
        }

        if (viaPacketTracker == null && ViaVersionUtil.isAvailable) {
            final UserConnection connection = getViaUserConnection();
            viaPacketTracker = connection != null ? connection.getPacketTracker() : null;
        }

        if (this.platformPlayer == null) {
            this.platformPlayer = GrimAPI.INSTANCE.getPlatformPlayerFactory().getFromUUID(uuid);
            updatePermissions();
        }

        // Datastore session heartbeat — throttled internally to once per
        // `database.session.heartbeat-interval-ms`, so this runs every tick
        // but only emits a row upsert every N seconds. Bounds how stale
        // last_activity_epoch_ms can be when the server crashes.
        GrimAPI.INSTANCE.getDataStoreLifecycle().sessionTracker()
                .pollHeartbeat(uuid, System.currentTimeMillis());
    }

    public void updateVelocityMovementSkipping() {
        if (!couldSkipTick) {
            couldSkipTick = pointThreeEstimator.determineCanSkipTick(BlockProperties.getFrictionInfluencedSpeed((float) (speed * (isSprinting ? 1.3 : 1)), this), getPossibleVelocitiesMinusKnockback());
        }

        Set<VectorData> knockback = new HashSet<>();
        if (firstBreadKB != null) knockback.add(new VectorData(firstBreadKB.vector.clone(), VectorData.VectorType.Knockback));
        if (likelyKB != null) knockback.add(new VectorData(likelyKB.vector.clone(), VectorData.VectorType.Knockback));

        // 1. handleSetEntityMotion replaces deltaMovement with the decoded vector
        // 2. LivingEntity.aiStep zeros small velocities (abs(Y) < 0.003)
        // 3. Normal air travel moves the player, then applies gravity and drag for the next tick
        // 4. LocalPlayer.sendPosition checks <= 0.0002
        //
        // For example, LP rounds Y = 0.00301626 to 0.00299091, which aiStep then zeros
        // With no input or jump, the player does not move and can send no movement packet that tick,
        // but gravity and drag still leave Y = -0.07840000 for the next tick
        //
        // Without this threshold, we test 0.00299091 against 0.0002 and think the knockback cannot hide a tick
        new PredictionEngine().applyMovementThreshold(this, knockback);

        boolean kbPointThree = pointThreeEstimator.determineCanSkipTick(BlockProperties.getFrictionInfluencedSpeed((float) (speed * (isSprinting ? 1.3 : 1)), this), knockback);
        checkManager.getKnockbackHandler().setPointThree(kbPointThree);

        Set<VectorData> explosion = new HashSet<>();
        if (firstBreadExplosion != null)
            explosion.add(new VectorData(firstBreadExplosion.vector, VectorData.VectorType.Explosion));
        if (likelyExplosions != null)
            explosion.add(new VectorData(likelyExplosions.vector, VectorData.VectorType.Explosion));

        boolean explosionPointThree = pointThreeEstimator.determineCanSkipTick(BlockProperties.getFrictionInfluencedSpeed((float) (speed * (isSprinting ? 1.3 : 1)), this), explosion);
        checkManager.getExplosionHandler().setPointThree(explosionPointThree);

        if (kbPointThree || explosionPointThree) {
            uncertaintyHandler.lastPointThree.reset();
        }
    }

    // TODO: Create a configurable timer for this
    @Override
    public void updatePermissions() {
        runSafely(() -> {
            try {
                boolean noModifyPacketPermission = hasPermission("grim.nomodifypacket");
                boolean noSetbackPermission = hasPermission("grim.nosetback");
                boolean disabledPermission = hasPermission("grim.disabled");
                boolean exemptPermission = hasPermission("grim.exempt");
                for (AbstractCheck check : getChecks()) {
                    if (check instanceof Check c) {
                        c.updatePermissions();
                    }
                }

                this.noModifyPacketPermission = noModifyPacketPermission;
                this.noSetbackPermission = noSetbackPermission;
                this.disableGrim = disabledPermission;
                if (exemptPermission) {
                    GrimAPI.INSTANCE.getPlayerDataManager().exemptUser(user);
                }
            } catch (Exception e) {
                LogUtil.error("Failed to update permissions for " + getName() + "!", e);
            }
        });
    }

    public boolean isPointThree() {
        return getClientVersion().isOlderThan(ClientVersion.V_1_18_2);
    }

    public double getMovementThreshold() {
        return isPointThree() ? 0.03 : 0.0002;
    }

    @Contract(pure = true)
    public ClientVersion getClientVersion() {
        // If temporarily null, assume server version...
        return Objects.requireNonNullElseGet(user.getClientVersion(), () -> ClientVersion.getById(PacketEvents.getAPI().getServerManager().getVersion().getProtocolVersion()));
    }

    // Alright, someone at mojang decided to not send a flying packet every tick with 1.9
    // Thanks for wasting my time to save 1 MB an hour
    //
    // MEANING, to get an "acceptable" 1.9+ reach check, we must only treat it like a 1.8 clients
    // when it is acting like one and sending a packet every tick.
    //
    // There are two predictable scenarios where this happens:
    // 1. The player moves more than 0.03/0.0002 blocks every tick
    //     - This code runs after the prediction engine to prevent a false when immediately switching back to 1.9-like movements
    //     - 3 ticks is a magic value, but it should buffer out incorrect predictions somewhat.
    // 2. The player is in a vehicle
    public boolean isTickingReliablyFor(int ticks) {
        if (!cameraEntity.isSelf()) return false;

        // 1.21.2+: Tick end packet, on servers 1.21.2+
        // 1.8-: Flying packet
        return !canSkipTicks() || (inVehicle()
                || !uncertaintyHandler.lastPointThree.hasOccurredSince(ticks))
                && !uncertaintyHandler.lastVehicleSwitch.hasOccurredSince(1);
    }

    public boolean inVehicle() {
        return compensatedEntities.self.inVehicle();
    }

    public PacketEntity getVehicle() {
        return compensatedEntities.self.riding;
    }

    public EntityType getVehicleType() {
        return inVehicle() ? getVehicle().getType() : null;
    }

    public double[] getPossibleEyeHeights() { // We don't return sleeping eye height
        // 1.8 Players once again ruin my clean switch-case
        if (this.getClientVersion().isOlderThan(ClientVersion.V_1_9)) {
            return this.possibleEyeHeights[this.isSneaking ? 1 : 0];
        } else {
            // 1.8 players just have their pose set to standing all the time
            return switch (pose) {
                case FALL_FLYING, // Elytra gliding
                     SPIN_ATTACK, // Riptide trident
                     SWIMMING -> // Swimming (includes crawling in 1.14+)
                        this.possibleEyeHeights[2]; // [swimming/gliding/riptide height, standing height, sneaking height]
                case NINE_CROUCHING, CROUCHING -> this.possibleEyeHeights[1]; // [sneaking height, standing height, swimming/gliding/riptide height]
                default -> this.possibleEyeHeights[0]; // [standing height, sneaking height, swimming/gliding/riptide height]
            };
        }
    }

    @Override
    public PacketWorld getPacketWorld() {
        return compensatedWorld;
    }

    @Override
    public int getTransactionPing() {
        return GrimMath.floor(transactionPing / 1e6);
    }

    @Override
    public int getKeepAlivePing() {
        if (platformPlayer == null) return -1;
        return PacketEvents.getAPI().getPlayerManager().getPing(platformPlayer.getNative());
    }

    public long getPlayerClockAtLeast() {
        if (lastTransactionSent.get() == 0) {
            playerClockAtLeast = System.nanoTime();
        }
        return playerClockAtLeast;
    }

    public SetbackTeleportUtil getSetbackTeleportUtil() {
        return checkManager.getSetbackUtil();
    }

    public boolean wouldCollisionResultFlagGroundSpoof(double inputY, double collisionY) {
        boolean verticalCollision = inputY != collisionY;
        boolean calculatedOnGround = verticalCollision && inputY < 0.0D;

        // We don't care about ground results here
        if (exemptOnGround()) return false;

        // If the player is on the ground with a y velocity of 0, let the player decide (too close to call)
        if (inputY == -SimpleCollisionBox.COLLISION_EPSILON && collisionY > -SimpleCollisionBox.COLLISION_EPSILON && collisionY <= 0)
            return false;

        return calculatedOnGround != onGround;
    }

    public boolean exemptOnGround() {
        return inVehicle()
                || Collections.max(uncertaintyHandler.pistonX) != 0 || Collections.max(uncertaintyHandler.pistonY) != 0
                || Collections.max(uncertaintyHandler.pistonZ) != 0 || uncertaintyHandler.isStepMovement
                || isFlying || compensatedEntities.self.isDead || isInBed || lastInBed || uncertaintyHandler.lastFlyingStatusChange.hasOccurredSince(30)
                || uncertaintyHandler.lastHardCollidingLerpingEntity.hasOccurredSince(3) || uncertaintyHandler.isOrWasNearGlitchyBlock;
    }

    public void handleMountVehicle(int vehicleID) {
        compensatedEntities.serverPlayerVehicle = vehicleID;
        TrackerData data = compensatedEntities.getTrackedEntity(vehicleID);

        if (data != null) {
            // If we actually need to check vehicle movement
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9) && getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9)) {
                // And if the vehicle is a type of vehicle that we track
                if (EntityTypes.isTypeInstanceOf(data.getEntityType(), EntityTypes.BOAT) ||
                        EntityTypes.isTypeInstanceOf(data.getEntityType(), EntityTypes.ABSTRACT_HORSE) ||
                        data.getEntityType() == EntityTypes.PIG ||
                        data.getEntityType() == EntityTypes.STRIDER ||
                        EntityTypes.isTypeInstanceOf(data.getEntityType(), EntityTypes.CAMEL) ||
                        data.getEntityType() == EntityTypes.HAPPY_GHAST ||
                        EntityTypes.isTypeInstanceOf(data.getEntityType(), EntityTypes.ABSTRACT_NAUTILUS)) {
                    // We need to set its velocity otherwise it will jump a bit on us, flagging the anticheat
                    // The server does override this with some vehicles. This is intentional.
                    user.writePacket(new WrapperPlayServerEntityVelocity(vehicleID, Vector3d.zero()));
                }
            }
        }

        // Help prevent transaction split
        sendTransaction();

        latencyUtils.addRealTimeTask(lastTransactionSent.get(), () -> this.vehicleData.wasVehicleSwitch = true);
    }

    public int getRidingVehicleId() {
        return compensatedEntities.getPacketEntityID(compensatedEntities.self.getRiding());
    }

    public void handleDismountVehicle(PacketSendEvent event) {
        EntityType entityType = getVehicleType();

        // Help prevent transaction split
        sendTransaction();

        compensatedEntities.serverPlayerVehicle = null;
        event.getTasksAfterSend().add(() -> {
            if (inVehicle()) {
                int ridingId = getRidingVehicleId();
                TrackerData data = compensatedEntities.serverPositionsMap.get(ridingId);
                if (data != null) {
                    final Vector3d pos = new Vector3d(data.getX(), data.getY(), data.getZ());
                    // Resync the position of the entity
                    if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_2)) {
                        // Yes, this is the new "entity teleport" on 1.21.2+!
                        // WrapperPlayServerEntityTeleport on 1.21.2+ still exists but has a different purpose!
                        // Using WrapperPlayServerEntityTeleport is wrong and will lead to weird behaviour!
                        user.writePacket(new WrapperPlayServerEntityPositionSync(ridingId, new EntityPositionData(pos, Vector3d.zero(), data.getXRot(), data.getYRot()), false));
                    } else {
                        user.writePacket(new WrapperPlayServerEntityTeleport(ridingId, pos, data.getXRot(), data.getYRot(), false));
                    }
                }
            }
        });

        latencyUtils.addRealTimeTask(lastTransactionSent.get(), () -> {
            this.vehicleData.wasVehicleSwitch = true;
            // Pre-1.14 players desync sprinting attribute when in vehicle to be false, sprinting itself doesn't change
            // 1.21.5 introduced this again! (only in dummy vehicles?)
            if (getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_14)) {
                compensatedEntities.hasSprintingAttributeEnabled = false;
                sprintBonusAmbiguous = false; // set outright, so no doubt from before carries on
            }
        });
    }

    public boolean canGlide() {
        // don't check the client/server version, this is relevant for all
        final ItemStack chestPlate = inventory.getChestplate();
        if (chestPlate.getType() == ItemTypes.ELYTRA && chestPlate.getDamageValue() < chestPlate.getMaxDamage() - 1)
            return true;

        // if the server or client doesn't support glider components return false
        if (getClientVersion().isOlderThan(ClientVersion.V_1_21_2)
                || PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_2)) return false;

        return isGlider(inventory.getHelmet(), EquipmentSlot.HELMET)
                || isGlider(inventory.getChestplate(), EquipmentSlot.CHEST_PLATE)
                || isGlider(inventory.getLeggings(), EquipmentSlot.LEGGINGS)
                || isGlider(inventory.getBoots(), EquipmentSlot.BOOTS)
                || isGlider(inventory.getOffHand(), EquipmentSlot.OFF_HAND);
    }

    private static boolean isGlider(ItemStack stack, EquipmentSlot slot) {
        if (!stack.hasComponent(ComponentTypes.GLIDER) || (stack.canBeDepleted() && stack.getDamageValue() >= (stack.getMaxDamage() - 1))) {
            return false;
        }

        Optional<ItemEquippable> equippable = stack.getComponent(ComponentTypes.EQUIPPABLE);
        return equippable.isPresent() && equippable.get().getSlot() == slot;
    }

    public void resyncGlidingState() {
        if (platformPlayer != null) platformPlayer.resyncSharedFlags();
    }

    public boolean canPlaceGameMasterBlocks() {
        // This check was added in 1.11
        // 1.11+ players must be in creative and have a permission level at or above 2
        return getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_10) || canUseGameMasterBlocks();
    }

    public boolean canUseGameMasterBlocks() {
        return (gamemode == GameMode.CREATIVE && compensatedEntities.self.opLevel >= 2);
    }

    public boolean isInWaterOrRain() {
        return compensatedWorld.isRaining || Collisions.hasMaterial(this, boundingBox.copy().expand(0.1f), (block, x, y, z) -> Materials.isWater(CompensatedWorld.blockVersion, block));
    }

    @Contract(pure = true)
    public boolean supportsEndTickPreVia() {
        return getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2);
    }

    @Contract(pure = true)
    public boolean supportsEndTick() {
        return supportsEndTickPreVia() && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_2);
    }

    @Contract(pure = true)
    public boolean canSkipTicksPreVia() {
        return getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9) && !supportsEndTickPreVia();
    }

    @Contract(pure = true)
    public boolean canSkipTicks() {
        return getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9) && !supportsEndTick();
    }

    @Override
    public void runSafely(Runnable runnable) {
        Objects.requireNonNull(runnable, "runnable");
        ChannelHelper.runInEventLoop(this.user.getChannel(), runnable);
    }

    @Override
    public int getLastTransactionReceived() {
        return lastTransactionReceived.get();
    }

    @Override
    public int getLastTransactionSent() {
        return lastTransactionSent.get();
    }

    @Override
    public void addRealTimeTask(int transaction, Runnable runnable) {
        latencyUtils.addRealTimeTask(transaction, runnable);
    }

    @Override
    public String getName() {
        return user.getName();
    }

    @Override
    public UUID getUniqueId() {
        return user.getProfile().getUUID();
    }

    @Override
    public String getBrand() {
        return checkManager.get(ClientBrand.class).getBrand();
    }

    @Override
    public @Nullable String getWorldName() {
        return platformPlayer != null ? platformPlayer.getWorld().getName() : null;
    }

    @Override
    public @Nullable UUID getWorldUID() {
        return platformPlayer != null ? platformPlayer.getWorld().getUID() : null;
    }

    @Override
    public String getVersionName() {
        return getClientVersion().getReleaseName();
    }

    @Override
    public double getHorizontalSensitivity() {
        return checkManager.get(AimProcessor.class).sensitivityYaw;
    }

    @Override
    public double getVerticalSensitivity() {
        return checkManager.get(AimProcessor.class).sensitivityPitch;
    }

    @Override
    public boolean isVanillaMath() {
        return trigHandler.isVanillaMath();
    }

    @Override
    public Collection<? extends AbstractCheck> getChecks() {
        return checkManager.checks;
    }

    public void runNettyTaskInMs(@NotNull Runnable runnable, int ms) {
        Objects.requireNonNull(runnable, "runnable");
        ((Channel) user.getChannel()).eventLoop().schedule(runnable, ms, TimeUnit.MILLISECONDS);
    }

    @Override
    public final void reload(ConfigManager config) {
        updatePermissions();
        featureManager.onReload(config);
        debugPacketCancel = config.getBooleanElse("debug-packet-cancel", false);
        spamThreshold = (short) GrimMath.clamp(config.getIntElse("packet-spam-threshold", 100), -1, Short.MAX_VALUE);
        maxTransactionTime = (short) GrimMath.clamp(config.getIntElse("max-transaction-time", 60), 1, 180);
        ignoreDuplicatePacketRotation = config.getBooleanElse("ignore-duplicate-packet-rotation", false);
        cancelDuplicatePacket = config.getBooleanElse("cancel-duplicate-packet", true);

        boolean shouldDisableResync = config.getBooleanElse("disable-default-resync-handler", false);
        Class<?> currentHandlerClass = this.resyncHandler.getClass();

        // Check if the current handler is EXACTLY one of our internal types.
        // If someone extended DefaultResyncHandler, .getClass() will not match,
        // so we will skip this block and preserve their custom handler.
        boolean isInternalHandler = currentHandlerClass == DefaultResyncHandler.class
                || currentHandlerClass == NoOpResyncHandler.class;

        if (isInternalHandler) {
            if (shouldDisableResync) {
                // Config says disable, but we aren't using NoOp yet? Switch to NoOp.
                if (currentHandlerClass != NoOpResyncHandler.class) {
                    this.resyncHandler = NoOpResyncHandler.INSTANCE;
                }
            } else {
                // Config says enable, but we are using NoOp? Switch to Default.
                if (currentHandlerClass != DefaultResyncHandler.class) {
                    this.resyncHandler = new DefaultResyncHandler(this);
                }
            }
        }

        resetItemUsageOnAttack = config.getBooleanElse("reset-item-usage-on-attack", true);
        resetItemUsageOnItemUpdate = config.getBooleanElse("reset-item-usage-on-item-update", true);
        resetItemUsageOnSlotChange = config.getBooleanElse("reset-item-usage-on-slot-change", true);
        resetItemUsageOnItemUse = config.getBooleanElse("reset-item-usage-on-item-use", true);
        // reload all checks
        checkManager.reload();
        // reload punishment manager
        punishmentManager.reload(config);
        this.movementCheckRunner.reload(config);
    }

    @Override
    public void reload() {
        reload(GrimAPI.INSTANCE.getConfigManager().getConfig());
    }

    @Override
    public void sendMessage(String message) {
        if (platformPlayer != null) platformPlayer.sendMessage(message);
    }

    @Override
    public boolean hasPermission(String s) {
        return platformPlayer != null && platformPlayer.hasPermission(s);
    }

    public boolean hasPermission(String s, boolean defaultIfUnset) {
        return platformPlayer != null && platformPlayer.hasPermission(s, defaultIfUnset);
    }

    public void sendMessage(Component message) {
        if (platformPlayer != null) platformPlayer.sendMessage(message);
    }

    public void resyncPosition(@NotNull Vector3i pos) {
        resyncPosition(pos.getX(), pos.getY(), pos.getZ());
    }

    public void resyncPosition(int x, int y, int z) {
        resyncPositions(x, y, z, x, y, z);
    }

    public void resyncPosition(@NotNull Vector3i pos, int sequenceID) {
        resyncPosition(pos.x, pos.y, pos.z, sequenceID);
    }

    public void resyncPosition(int x, int y, int z, int sequenceID) {
        this.resyncHandler.resyncPosition(x, y, z, sequenceID);
    }

    public void resyncPositions(int x1, int y1, int z1, int x2, int y2, int z2) {
        this.resyncHandler.resync(x1, y1, z1, x2, y2, z2);
    }

    public void resyncPositions(@NotNull SimpleCollisionBox box) {
        resyncPositions(GrimMath.floor(box.minX), GrimMath.floor(box.minY), GrimMath.floor(box.minZ),
                GrimMath.ceil(box.maxX), GrimMath.ceil(box.maxY), GrimMath.ceil(box.maxZ));
    }

    public void addMovementThisTick(@NotNull GrimPlayer.Movement movement) {
        Objects.requireNonNull(movement, "movement");

        if (this.movementThisTick.size() >= 100) {
            GrimPlayer.Movement movement1 = this.movementThisTick.removeFirst();
            GrimPlayer.Movement movement2 = this.movementThisTick.removeFirst();
            GrimPlayer.Movement movement3 = new GrimPlayer.Movement(movement1.from(), movement2.to());
            this.movementThisTick.addFirst(movement3);
        }

        this.movementThisTick.add(movement);
    }

    public void resetStuckSpeedMultiplier() {
        this.lastStuckSpeedMultiplier = this.stuckSpeedMultiplier;
        this.stuckSpeedMultiplier = StuckSpeed.NONE;
    }

    public record Movement(Vector3d from, Vector3d to, Vector3d axisDependentOriginalMovement) {

        public Movement(Vector3d from, Vector3d to) {
            this(from, to, null);
        }

        public boolean axisIndependant() {
            return axisDependentOriginalMovement != null;
        }

    }

    // TODO (Cross-platform) keep track of world at packet level; do not rely on potentially non-lag-compensated platformPlayer.getWorld()
    public Location getLocation() {
        return new Location(platformPlayer.getWorld(), this.x, this.y, this.z, this.yaw, this.pitch);
    }

    // Looked up on first use, the server can send tags during configuration before pollData's first tick
    public @Nullable UserConnection getViaUserConnection() {
        if (this.viaUserConnection == null && ViaVersionUtil.isAvailable) {
            this.viaUserConnection = Via.getManager().getConnectionManager().getConnectedClient(uuid);
        }
        return this.viaUserConnection;
    }

    /** Block type the client mines. Global state IDs are relative to a protocol's palette. */
    public StateType getClientMiningBlockType(WrappedBlockState state) {
        StateType type = state.getType();
        ClientVersion version = getClientVersion();
        // If client is older than the server, fetch block client actually sees from via
        // otherwise just return the server-side block (since if client is >= server version the block is guaranteed to exist in client version)
        if (type.isAir() || version.isNewerThanOrEquals(PacketEvents.getAPI().getServerManager().getVersion().toClientVersion())) {
            return type;
        }
        if (!ViaVersionUtil.isAvailable || getViaUserConnection() == null) {
            // With translation on a proxy, only types represented in the client registry are known.
            return WrappedBlockState.getDefaultState(version, type).getType();
        }
        // TODO this lazy loads PacketEvents mappings for older versions for clients on versions older than the servers, increasing memory usage
        //  * its the only thing we use non-native mappings for behind ViaVersion
        //  * can we translate back "up" to server version and run check against server version to avoid loading older registries?
        return WrappedBlockState.getByGlobalId(version, getViaTranslatedClientBlockID(state.getGlobalId())).getType();
    }

    public int getViaTranslatedClientBlockID(int blockStateId) {
        final UserConnection connection = getViaUserConnection();
        if (connection == null) {
            return blockStateId;
        }

        final ProtocolVersion clientVersion = connection.getProtocolInfo().protocolVersion();
        final ProtocolVersion serverVersion = connection.getProtocolInfo().serverProtocolVersion();

        final List<ProtocolPathEntry> protocolPath = Via.getManager().getProtocolManager().getProtocolPath(clientVersion, serverVersion);
        if (protocolPath == null) {
            return blockStateId;
        }

        for (int i = protocolPath.size() - 1; i >= 0; i--) {
            final Protocol<?, ?, ?, ?> protocol = protocolPath.get(i).protocol();
            if (protocol.getMappingData() != null && protocol.getMappingData().getBlockStateMappings() != null) {
                blockStateId = protocol.getMappingData().getNewBlockStateId(blockStateId);
            }
        }

        return blockStateId;
    }

    public double getFluidHeight(FluidTag fluidTag) {
        if (getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_21_11)) return this.fluidHeight.getDouble(fluidTag);
        return this.fluidInteraction.getFluidHeight(fluidTag);
    }

    public double getFluidJumpHeight(FluidTag travelFluid) {
        if (getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
            return this.fluidInteraction.getMaxFluidHeight();
        }

        return getFluidHeight(travelFluid);
    }

    public boolean isInFluid(SyncedTag<Fluid> tag) {
        if (getClientVersion().isOlderThan(ClientVersion.V_26_3)) {
            return (tag.contains(Fluids.WATER) && wasTouchingWater) || (tag.contains(Fluids.LAVA) && wasTouchingLava);
        }

        return this.fluidInteraction.getFluidHeight(tag) > 0;
    }

    public boolean isEyeInFluid(FluidTag fluidTag) {
        if (getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_21_11)) return this.fluidOnEyes == fluidTag;
        return this.fluidInteraction.isEyeInFluid(fluidTag);
    }

    public boolean isPushedByFluid() {
        if (!this.inVehicle()) return !this.isFlying;
        PacketEntity vehicle = getVehicle();
        return !(vehicle instanceof PacketEntityNautilus);
    }

}
