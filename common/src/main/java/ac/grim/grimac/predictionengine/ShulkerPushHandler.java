package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.predictions.PredictionEngine;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineNormal;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.ShulkerData;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.RequiredArgsConstructor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RequiredArgsConstructor
public final class ShulkerPushHandler {
    private final GrimPlayer player;
    private @Nullable SimpleCollisionBox push;
    private @Nullable SimpleCollisionBox speeds;
    private @Nullable SimpleCollisionBox possibleSpeeds;
    private @Nullable SimpleCollisionBox lastPush;
    private boolean landedBeforeTeleport;
    private double dropToGround;
    private Set<Vector3i> boxesAround = Set.of();

    public void tick() {
        lastPush = push;
        push = null;
    }

    public void onTeleport() {
        landedBeforeTeleport |= couldBePushedOntoGround();
    }

    public void onVelocityReset() {
        speeds = null;
    }

    public double getMaxLift() {
        return push == null ? 0 : push.maxY;
    }

    public SimpleCollisionBox getUnsentPush() {
        final SimpleCollisionBox unsent = new SimpleCollisionBox();
        if (isPushedBeforeSending()) return unsent;

        final SimpleCollisionBox box = GetBoundingBox.getBoundingBoxFromPosAndSize(player, player.x, player.y, player.z, 0.6f, 1.8f).expand(0.01);
        for (ShulkerData data : player.compensatedWorld.openShulkerBoxes) {
            final BlockFace direction = player.compensatedWorld.getLidDirection(data);
            if (data.getCollision().expandToward(direction, 1).isCollided(box)) unsent.expandToward(direction, data.getMaxPush(player, 0));
        }
        return unsent;
    }

    public SimpleCollisionBox getPushAfterMoving() {
        return push == null || !isPushedBeforeSending() ? new SimpleCollisionBox() : push;
    }

    public SimpleCollisionBox getPushBeforeMoving() {
        return push == null || isPushedBeforeSending() ? new SimpleCollisionBox() : push;
    }

    public SimpleCollisionBox expandByMoveBetweenPushes(SimpleCollisionBox location) {
        final SimpleCollisionBox move = isPushedBeforeSending() ? lastPush : push;
        if (move == null) return location;
        if (isPushedBeforeSending()) return location.expandMin(move.minX, 0, move.minZ).expandMax(move.maxX, 0, move.maxZ);
        return location.expandMin(-move.maxX, 0, -move.maxZ).expandMax(-move.minX, 0, -move.minZ);
    }

    public double reduceHeightOffset(double offset, double predictedY) {
        if (push == null || Math.abs(offset) < SimpleCollisionBox.COLLISION_EPSILON) return offset;

        final double x = -push.minX > push.maxX ? push.minX : push.maxX;
        final double z = -push.minZ > push.maxZ ? push.minZ : push.maxZ;
        if (x == 0 && z == 0) return offset;

        final SimpleCollisionBox boundingBox = player.boundingBox;
        final boolean isStepMovement = player.uncertaintyHandler.isStepMovement;
        player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);

        final double moved;
        if (isPushedBeforeSending()) {
            player.boundingBox.offset(player.actualMovement.getX() - x, predictedY, player.actualMovement.getZ() - z);
            moved = predictedY + Collisions.collide(player, x, 0, z).getY();
        } else {
            final Vector3dm pushed = Collisions.collide(player, x, 0, z);
            player.boundingBox.offset(pushed.getX(), pushed.getY(), pushed.getZ());
            final Vector3dm start = player.startTickClientVel;
            moved = pushed.getY() + Collisions.collide(player, start.getX(), pushed.getY() == 0 ? start.getY() : 0, start.getZ()).getY();
        }

        player.boundingBox = boundingBox;
        player.uncertaintyHandler.isStepMovement = isStepMovement;

        final double pushedOffset = player.actualMovement.getY() - moved;
        return Math.abs(pushedOffset) < Math.abs(offset) ? pushedOffset : offset;
    }

    public boolean couldBeInsideBox() {
        return !boxesAround.isEmpty();
    }

    public boolean isInsideClosingBox() {
        return player.compensatedWorld.openShulkerBoxes.stream().anyMatch(data -> data.isClosing && data.blockPos != null && boxesAround.contains(data.blockPos));
    }

    public boolean couldBePushed() {
        return push != null;
    }

    public boolean couldFlipOnGround() {
        return push != null || lastPush != null;
    }

    private boolean couldBePushedOntoGround() {
        return couldBeStopped(true, Math.max(push == null ? 0 : -push.minY, lastPush == null ? 0 : -lastPush.minY));
    }

    private double getDropToGround() {
        final double distance = Math.max(push == null ? 0 : -push.minY, lastPush == null ? 0 : -lastPush.minY);
        final SimpleCollisionBox box = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
        if (player.uncertaintyHandler.isStoppedByEntity(box, true, Math.min(distance, 0.1101 + player.getMovementThreshold()))) return 0;

        final SimpleCollisionBox area = getAreaAhead(BlockFace.DOWN, distance);
        final List<SimpleCollisionBox> collisions = new ArrayList<>();
        Collisions.getCollisionBoxes(player, area, collisions, false);
        removeBoxesAround(collisions);
        double drop = -distance;
        for (SimpleCollisionBox collision : collisions) {
            if (collision.isIntersected(area)) drop = Math.max(drop, collision.maxY - player.lastY);
        }
        return Math.min(0, drop);
    }

    private boolean couldBeStopped(boolean below, double distance) {
        if (distance == 0) return false;

        final SimpleCollisionBox box = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
        final SimpleCollisionBox area = getAreaAhead(below ? BlockFace.DOWN : BlockFace.UP, distance);
        if (isPushedBeforeSending() && lastPush != null) {
            box.expandMin(-lastPush.maxX, 0, -lastPush.maxZ).expandMax(-lastPush.minX, 0, -lastPush.minZ);
            area.expandMin(-lastPush.maxX, 0, -lastPush.maxZ).expandMax(-lastPush.minX, 0, -lastPush.minZ);
        }
        return player.uncertaintyHandler.isStoppedByEntity(box, below, distance) || isBlockIn(area);
    }

    public boolean isPushedBeforeSending() {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3);
    }

    public void addPush(ShulkerData data, BlockFace direction) {
        final boolean isInside = data.blockPos != null && boxesAround.contains(data.blockPos);
        addPush(direction, data.getMaxPush(player, isInside ? getDistanceInside(data.blockPos, getTallestBox()) : 0));
    }

    void addPush(BlockFace direction, double distance) {
        if (distance == 0) return;
        if (push == null) push = new SimpleCollisionBox();
        push.expandMin(Math.min(0, direction.getModX()) * distance, Math.min(0, direction.getModY()) * distance, Math.min(0, direction.getModZ()) * distance);
        push.expandMax(Math.max(0, direction.getModX()) * distance, Math.max(0, direction.getModY()) * distance, Math.max(0, direction.getModZ()) * distance);
    }

    public void updateBoxesAround(boolean wasTeleported) {
        final SimpleCollisionBox box = getTallestBox();
        final Set<Vector3i> around = new HashSet<>();
        for (ShulkerData data : player.compensatedWorld.openShulkerBoxes) {
            if (data.blockPos == null || !player.compensatedWorld.getOpenShulkerBox(data.blockPos).isIntersected(box)) continue;
            if (wasTeleported || boxesAround.contains(data.blockPos) || couldHaveCaught(data)) around.add(data.blockPos);
        }
        boxesAround = around;
    }

    private double getDistanceInside(Vector3i position, SimpleCollisionBox box) {
        final SimpleCollisionBox shulkerBox = player.compensatedWorld.getOpenShulkerBox(position);
        return switch (player.compensatedWorld.getShulkerBoxFacing(position)) {
            case UP -> shulkerBox.maxY - box.minY;
            case DOWN -> box.maxY - shulkerBox.minY;
            case EAST -> shulkerBox.maxX - box.minX;
            case WEST -> box.maxX - shulkerBox.minX;
            case SOUTH -> shulkerBox.maxZ - box.minZ;
            default -> box.maxZ - shulkerBox.minZ;
        };
    }

    private SimpleCollisionBox getTallestBox() {
        return player.inVehicle()
                ? GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ)
                : GetBoundingBox.getBoundingBoxFromPosAndSize(player, player.lastX, player.lastY, player.lastZ, 0.6f, 1.8f);
    }

    private SimpleCollisionBox getAreaAhead(BlockFace direction, double distance) {
        final SimpleCollisionBox area = getTallestBox();
        final double width = area.maxX - area.minX;
        final double height = area.maxY - area.minY;
        if (direction == BlockFace.UP) {
            area.minY += player.inVehicle() ? height : height / 3;
            area.maxY += distance;
            return area;
        }

        final double size = direction == BlockFace.DOWN ? height : width;
        return area.offset(direction.getModX() * size, direction.getModY() * size, direction.getModZ() * size).expandToward(direction, distance - size);
    }

    private boolean isBlockIn(SimpleCollisionBox area) {
        final List<SimpleCollisionBox> collisions = new ArrayList<>();
        Collisions.getCollisionBoxes(player, area, collisions, false);
        removeBoxesAround(collisions);
        return collisions.stream().anyMatch(area::isIntersected);
    }

    private boolean couldHaveCaught(ShulkerData data) {
        final double distance = data.getMaxPush(player, 0);
        if (distance == 0) return false;

        final BlockFace direction = player.compensatedWorld.getShulkerBoxFacing(data.blockPos);
        final SimpleCollisionBox box = getTallestBox();
        final double size = direction.getModY() == 0 ? box.maxX - box.minX : (box.maxY - box.minY) * (player.inVehicle() ? 1 : 1 / 3D);
        if (size < 0.5 || player.uncertaintyHandler.lastStuckSpeedMultiplier.hasOccurredSince(1)) return true;

        final SimpleCollisionBox ahead = getAreaAhead(direction, distance);
        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (player.uncertaintyHandler.isSolid(entity) && entity.getPossibleCollisionBoxes().isIntersected(ahead)) return true;
        }
        for (ShulkerData other : player.compensatedWorld.openShulkerBoxes) {
            if (other != data && other.blockPos != null && player.compensatedWorld.getOpenShulkerBox(other.blockPos).isIntersected(ahead)) return true;
        }
        return isBlockIn(ahead);
    }

    public void removeBoxesAround(List<SimpleCollisionBox> collisions) {
        for (Vector3i position : boxesAround) {
            collisions.removeIf(box -> box.isFullBlock() && box.minX == position.x && box.minY == position.y && box.minZ == position.z);
        }
    }

    public Vector3d moveOutOfLids(Vector3d position) {
        if (player.inVehicle()) return position;

        for (ShulkerData data : player.compensatedWorld.openShulkerBoxes) {
            if (data.blockPos == null || boxesAround.contains(data.blockPos)) continue;

            final SimpleCollisionBox box = GetBoundingBox.getPlayerBoundingBox(player, position.x, position.y, position.z);
            if (!player.compensatedWorld.getOpenShulkerBox(data.blockPos).isIntersected(box) || new SimpleCollisionBox(data.blockPos).isIntersected(box)) continue;

            final BlockFace direction = player.compensatedWorld.getShulkerBoxFacing(data.blockPos);
            final double distance = getDistanceInside(data.blockPos, box);
            final Vector3d moved = position.add(direction.getModX() * distance, direction.getModY() * distance, direction.getModZ() * distance);
            if (Collisions.isEmpty(player, GetBoundingBox.getPlayerBoundingBox(player, moved.x, moved.y, moved.z).expand(-SimpleCollisionBox.COLLISION_EPSILON * 2))) position = moved;
        }
        return position;
    }

    public void flipOnGround(PredictionEngine engine, Set<VectorData> startVectors, List<VectorData> possibleVectors) {
        if (!couldFlipOnGround() || !(engine instanceof PredictionEngineNormal)) return;
        if (!player.lastOnGround && !landedBeforeTeleport && !couldBePushedOntoGround()) return;

        dropToGround = player.lastOnGround || landedBeforeTeleport ? 0 : getDropToGround();
        final Set<VectorData> flipped = new HashSet<>();
        for (VectorData vector : startVectors) {
            if (!vector.isJump()) flipped.add(vector.returnNewModified(VectorData.VectorType.Flip_On_Ground));
        }

        player.lastOnGround = !player.lastOnGround;
        if (!player.inVehicle()) engine.addJumpsToPossibilities(player, flipped);
        possibleVectors.addAll(engine.applyInputsToVelocityPossibilities(player, flipped, BlockProperties.getFrictionInfluencedSpeed(getBlockFriction(), player)));
        player.lastOnGround = !player.lastOnGround;
    }

    public void expand(VectorData vector, SimpleCollisionBox box) {
        final SimpleCollisionBox possible = new SimpleCollisionBox(vector.vector, vector.vector);
        if (!vector.isKnockback()) {
            expandByLastPush(box, vector.isJump());
            expandByLastPush(possible, vector.isJump());
        }

        if (vector.isFlipOnGround() && player.lastOnGround) box.offset(0, dropToGround, 0);

        if (push == null) return;
        if (isPushedBeforeSending()) {
            final boolean isStepMovement = player.uncertaintyHandler.isStepMovement;
            final Vector3dm collided = Collisions.collide(player, vector.vector.getX(), vector.vector.getY(), vector.vector.getZ());
            player.uncertaintyHandler.isStepMovement = isStepMovement;
            vector.collidedBeforePush = collided;
            box.combineToMinimum(collided.getX(), collided.getY(), collided.getZ());
            possible.combineToMinimum(collided.getX(), collided.getY(), collided.getZ());
        }
        vector.speedWithoutPush = box.copy();
        vector.possibleSpeed = possible;
        box.expandMin(push.minX, push.minY, push.minZ);
        box.expandMax(push.maxX, push.maxY, push.maxZ);
    }

    private void expandByLastPush(SimpleCollisionBox box, boolean isJump) {
        if (speeds != null) {
            final Vector3dm start = player.clientVelocity;
            box.expandMin(Math.min(0, speeds.minX - start.getX()), isJump ? 0 : speeds.minY, Math.min(0, speeds.minZ - start.getZ()));
            box.expandMax(Math.max(0, speeds.maxX - start.getX()), isJump ? 0 : speeds.maxY, Math.max(0, speeds.maxZ - start.getZ()));
        }

        final SimpleCollisionBox stoppedPush = isPushedBeforeSending() ? lastPush : push;
        if (isJump || stoppedPush == null) return;
        if (couldBeStopped(false, stoppedPush.maxY)) box.combineToMinimum(box.minX, 0, box.minZ);
        if (couldBeStopped(true, -stoppedPush.minY)) box.combineToMinimum(box.minX, getDropToGround(), box.minZ);
    }

    public void addPossibleSpeed(VectorData vector, Vector3dm movement) {
        if (!couldFlipOnGround()) return;

        final Vector3dm min = getSpeedWithoutPush(vector, movement);
        final Vector3dm max = min.clone();
        if (push != null) {
            final SimpleCollisionBox possible = vector.possibleSpeed;
            min.setX(Math.min(min.getX(), Math.max(possible.minX, movement.getX() - push.maxX)));
            min.setY(Math.min(min.getY(), Math.max(possible.minY, movement.getY() - push.maxY)));
            min.setZ(Math.min(min.getZ(), Math.max(possible.minZ, movement.getZ() - push.maxZ)));
            max.setX(Math.max(max.getX(), Math.min(possible.maxX, movement.getX() - push.minX)));
            max.setY(Math.max(max.getY(), Math.min(possible.maxY, movement.getY() - push.minY)));
            max.setZ(Math.max(max.getZ(), Math.min(possible.maxZ, movement.getZ() - push.minZ)));
        }

        if (vector.collidedBeforePush != null) {
            if (vector.collidedBeforePush.getX() != vector.vector.getX()) include(min, max, 0);
            if (vector.collidedBeforePush.getY() != vector.vector.getY()) include(min, max, 1);
            if (vector.collidedBeforePush.getZ() != vector.vector.getZ()) include(min, max, 2);
        }

        final double friction = vector.isFlipOnGround() ? getFriction() : player.friction;
        min.multiply(friction, 0.98, friction);
        max.multiply(friction, 0.98, friction);
        if (possibleSpeeds == null) {
            possibleSpeeds = new SimpleCollisionBox(min, max);
        } else {
            possibleSpeeds.combineToMinimum(min.getX(), min.getY(), min.getZ());
            possibleSpeeds.combineToMinimum(max.getX(), max.getY(), max.getZ());
        }
    }

    public Vector3dm getCarriedVelocity(VectorData vector, Vector3dm movement) {
        speeds = null;
        landedBeforeTeleport = false;
        if (!couldFlipOnGround()) return movement.clone();

        if (vector.isFlipOnGround()) player.friction = getFriction();
        final Vector3dm carried = getSpeedWithoutPush(vector, movement);
        if (possibleSpeeds != null) {
            speeds = possibleSpeeds.offset(0, -carried.getY() * 0.98, 0);
            possibleSpeeds = null;
        }
        return carried;
    }

    private static void include(Vector3dm min, Vector3dm max, int axis) {
        if (axis == 0) {
            min.setX(Math.min(min.getX(), 0));
            max.setX(Math.max(max.getX(), 0));
        } else if (axis == 1) {
            min.setY(Math.min(min.getY(), 0));
            max.setY(Math.max(max.getY(), 0));
        } else {
            min.setZ(Math.min(min.getZ(), 0));
            max.setZ(Math.max(max.getZ(), 0));
        }
    }

    private Vector3dm getSpeedWithoutPush(VectorData vector, Vector3dm movement) {
        if (push == null) return movement.clone();
        return VectorUtils.cutBoxToVector(movement, vector.speedWithoutPush.min(), vector.speedWithoutPush.max());
    }

    private float getBlockFriction() {
        return BlockProperties.getFriction(player, player.mainSupportingBlockData, new Vector3d(player.lastX, player.lastY, player.lastZ));
    }

    private float getFriction() {
        final float airDrag = BlockProperties.getModifiedAirDrag(0.91F, player);
        return player.lastOnGround ? BlockProperties.getModifiedFriction(getBlockFriction(), player) * airDrag : airDrag;
    }
}
