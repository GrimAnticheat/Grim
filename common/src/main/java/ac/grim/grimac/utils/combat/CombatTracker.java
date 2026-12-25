package ac.grim.grimac.utils.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.impl.aim.processor.AimProcessor;
import ac.grim.grimac.checks.impl.packetorder.AttackPackets;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class CombatTracker extends GrimProcessor implements PacketReceiveListener, PacketSendListener, PostPredictionListener {
    private static final int TARGET_TIMEOUT = 100;
    private static final double MAX_TARGET_DISTANCE = 8;
    private static final double RAY_LENGTH = 8;
    private static final double PLAYER_WIDTH = 0.6;
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double OUTSIDE_MARGIN = 0.15;
    private static final double SMASH_FALL_DISTANCE = 1.5;

    @Getter
    private final CombatHistory history = new CombatHistory();
    @Getter
    private long completedTicks;
    @Getter
    private long resets;
    @Getter
    private int swapAttacks;
    @Getter
    private int normalAttacks;

    private int targetId = Integer.MIN_VALUE;
    private int ticksSinceAttack;
    private boolean breaking;
    private boolean recorderEnabled;

    public CombatTracker(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.RESPAWN) {
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), this::reset);
        }
    }

    @Override
    public void onPredictionComplete(PredictionComplete predictionComplete) {
        CombatTick tick = history.current();
        tick.knockback |= player.predictedVelocity.isKnockback();
        if (!player.supportsEndTickPreVia()) {
            tick.jump |= player.predictedVelocity.isJump();
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!recorderEnabled && !player.isExperimentalChecks()) return;

        PacketTypeCommon packetType = event.getPacketType();
        CombatTick tick = history.current();

        if (isAnimation(packetType)) {
            tick.clicks++;
        } else if (packetType == PacketType.Play.Client.HELD_ITEM_CHANGE) {
            tick.swapped = true;
        } else if (packetType == PacketType.Play.Client.PLAYER_DIGGING) {
            onDigging(event, tick);
        } else if (packetType == PacketType.Play.Client.USE_ITEM || packetType == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT
                || packetType == PacketType.Play.Client.CLICK_WINDOW) {
            tick.clickNoise = true;
        } else if (packetType == PacketType.Play.Client.ATTACK) {
            onAttack(new WrapperPlayClientAttack(event).getEntityId(), tick);
        } else if (packetType == PacketType.Play.Client.INTERACT_ENTITY) {
            if (AttackPackets.isAttack(event)) {
                onAttack(new WrapperPlayClientInteractEntity(event).getEntityId(), tick);
            } else {
                tick.clickNoise = true;
            }
        }

        if (player.packetStateData.lastPacketWasTeleport) {
            reset();
        } else if (isTickPacket(packetType)) {
            completeTick(tick);
        }
    }

    private void onDigging(PacketReceiveEvent event, CombatTick tick) {
        DiggingAction action = new WrapperPlayClientPlayerDigging(event).getAction();
        if (action == DiggingAction.START_DIGGING) {
            breaking = true;
        } else if (action == DiggingAction.FINISHED_DIGGING || action == DiggingAction.CANCELLED_DIGGING) {
            breaking = false;
        }
        tick.clickNoise = true;
    }

    private void onAttack(int entityId, CombatTick tick) {
        PacketEntity entity = player.compensatedEntities.getEntity(entityId);
        if (entity == null || entity.isDead || entity.getType() != EntityTypes.PLAYER) return;

        if (entityId != targetId) {
            if (targetId != Integer.MIN_VALUE) {
                reset();
                tick = history.current();
            }
            targetId = entityId;
        }

        ticksSinceAttack = 0;
        tick.targetAttacks++;
        if (tick.swapped) {
            tick.swappedBeforeAttack = true;
            swapAttacks++;
        } else {
            normalAttacks++;
        }

        ItemKind item = ItemKind.of(player.inventory.getHeldItem());
        tick.axeHitOnShield |= item == ItemKind.AXE && entity.isBlockingWithShield();
        tick.maceSmash |= item == ItemKind.MACE && player.fallDistance > SMASH_FALL_DISTANCE;
    }

    private void completeTick(CombatTick tick) {
        PacketEntity target = findTarget();
        if (targetId != Integer.MIN_VALUE && (target == null || ++ticksSinceAttack > TARGET_TIMEOUT)) {
            reset();
            return;
        }

        tick.reliable = player.isTickingReliablyFor(3) && !player.inVehicle();
        tick.clickNoise |= breaking;
        tick.held = ItemKind.of(player.inventory.getHeldItem());
        tick.yaw = player.yaw;
        tick.pitch = player.pitch;
        tick.yawStep = player.checkManager.get(AimProcessor.class).modeYaw;
        tick.onGround = player.onGround;
        tick.charge = getCharge();
        if (player.supportsEndTickPreVia()) {
            tick.jump = player.packetStateData.knownInput.jump();
        }
        if (target != null) {
            updateTarget(tick, target);
        }

        history.complete();
        completedTicks++;
    }

    private float getCharge() {
        return player.getClientVersion().isOlderThan(ClientVersion.V_1_9) ? 1 : player.attackCooldown.getMinimumProgress(0);
    }

    private @Nullable PacketEntity findTarget() {
        if (targetId == Integer.MIN_VALUE) return null;
        PacketEntity target = player.compensatedEntities.getEntity(targetId);
        if (target == null || target.isDead) return null;
        return ReachUtils.getMinReachToBox(player, target.getPossibleCollisionBoxes()) > MAX_TARGET_DISTANCE ? null : target;
    }

    private void updateTarget(CombatTick tick, @NotNull PacketEntity target) {
        SimpleCollisionBox possible = target.getPossibleCollisionBoxes();
        double eyeX = player.x;
        double eyeY = player.y + player.getEyeHeight();
        double eyeZ = player.z;

        tick.hasTarget = true;
        tick.distance = (float) ReachUtils.getMinReachToBox(player, possible);
        tick.targetBlocking = target.isBlockingWithShield();

        double x = (possible.minX + possible.maxX) / 2 - eyeX;
        double y = (possible.minY + possible.maxY) / 2 - eyeY;
        double z = (possible.minZ + possible.maxZ) / 2 - eyeZ;
        tick.targetYaw = (float) Math.toDegrees(Math.atan2(-x, z));
        tick.targetPitch = (float) -Math.toDegrees(Math.atan2(y, Math.sqrt(x * x + z * z)));

        boolean normalSize = target.getAttribute(Attributes.SCALE).map(scale -> scale.get() == 1).orElse(true);
        tick.ray = normalSize ? getRayState(possible, eyeX, eyeY, eyeZ) : RayState.UNCERTAIN;
    }

    private RayState getRayState(SimpleCollisionBox possible, double eyeX, double eyeY, double eyeZ) {
        Vector3dm look = ReachUtils.getLook(player, player.yaw, player.pitch).multiply(RAY_LENGTH);
        double endX = eyeX + look.getX();
        double endY = eyeY + look.getY();
        double endZ = eyeZ + look.getZ();

        SimpleCollisionBox outer = possible.copy().expand(OUTSIDE_MARGIN);
        if (!ReachUtils.isVecInside(outer, eyeX, eyeY, eyeZ)
                && ReachUtils.calculateIntercept(outer, eyeX, eyeY, eyeZ, endX, endY, endZ).first() == null) {
            return RayState.OUTSIDE;
        }

        SimpleCollisionBox certain = new SimpleCollisionBox(
                possible.maxX - PLAYER_WIDTH, Math.max(possible.minY, possible.maxY - PLAYER_HEIGHT), possible.maxZ - PLAYER_WIDTH,
                possible.minX + PLAYER_WIDTH, Math.min(possible.maxY, possible.minY + PLAYER_HEIGHT), possible.minZ + PLAYER_WIDTH, false);
        if (certain.minX >= certain.maxX || certain.minY >= certain.maxY || certain.minZ >= certain.maxZ) return RayState.UNCERTAIN;
        return ReachUtils.calculateIntercept(certain, eyeX, eyeY, eyeZ, endX, endY, endZ).first() == null
                ? RayState.UNCERTAIN : RayState.INSIDE;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        recorderEnabled = config.getBooleanElse("ml.recorder.enabled", false);
    }

    public void reset() {
        history.reset();
        resets++;
        targetId = Integer.MIN_VALUE;
        ticksSinceAttack = 0;
    }
}
