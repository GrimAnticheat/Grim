package ac.grim.grimac.utils.data;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.ShulkerPushHandler;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

public record EntityPush(double minX, double maxX, double minZ, double maxZ) {
    private static final double MAX_STRENGTH = 0.05F;

    public static final EntityPush NONE = new EntityPush(0, 0, 0, 0);
    public static final EntityPush ANY_DIRECTION = new EntityPush(-MAX_STRENGTH, MAX_STRENGTH, -MAX_STRENGTH, MAX_STRENGTH);

    public static EntityPush from(GrimPlayer player, PacketEntity pusher, ShulkerPushHandler shulkerPushes) {
        if (pusher.riding != null) return ANY_DIRECTION;

        double threshold = player.getMovementThreshold();
        EntityPush push = from(shulkerPushes.expandByMoveBetweenPushes(pusher.getPossibleLocationBoxes().expand(threshold)), player.lastX, player.lastZ);
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14) || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_17)) {
            return push;
        }

        return push.encompass(from(shulkerPushes.expandByMoveBetweenPushes(pusher.getNextPossibleLocationBoxes().expand(threshold)), player.lastX, player.lastZ));
    }

    public static EntityPush from(SimpleCollisionBox pusher, double x, double z) {
        double minX = x - pusher.maxX;
        double maxX = x - pusher.minX;
        double minZ = z - pusher.maxZ;
        double maxZ = z - pusher.minZ;
        double closestX = closestToZero(minX, maxX);
        double closestZ = closestToZero(minZ, maxZ);

        return new EntityPush(
                Math.min(0, strength(minX, closestZ)),
                Math.max(0, strength(maxX, closestZ)),
                Math.min(0, strength(minZ, closestX)),
                Math.max(0, strength(maxZ, closestX))
        );
    }

    public static EntityPush between(Vector3dm push) {
        return new EntityPush(Math.min(0, push.getX()), Math.max(0, push.getX()), Math.min(0, push.getZ()), Math.max(0, push.getZ()));
    }

    public EntityPush round(Vector3dm velocity, double minimumMovement, boolean together) {
        if (equals(NONE)) return NONE;

        double x = velocity.getX();
        double z = velocity.getZ();
        double fromX = x + minX;
        double toX = x + maxX;
        double fromZ = z + minZ;
        double toZ = z + maxZ;

        if (together) {
            double minimumSquared = minimumMovement * minimumMovement;
            double closestX = closestToZero(fromX, toX);
            double closestZ = closestToZero(fromZ, toZ);
            if (closestX * closestX + closestZ * closestZ < minimumSquared) {
                fromX = Math.min(fromX, 0);
                toX = Math.max(toX, 0);
                fromZ = Math.min(fromZ, 0);
                toZ = Math.max(toZ, 0);
            }

            if (x * x + z * z < minimumSquared) {
                x = 0;
                z = 0;
            }
        } else {
            fromX = round(fromX, minimumMovement);
            toX = round(toX, minimumMovement);
            fromZ = round(fromZ, minimumMovement);
            toZ = round(toZ, minimumMovement);
            x = round(x, minimumMovement);
            z = round(z, minimumMovement);
        }

        return new EntityPush(fromX - x, toX - x, fromZ - z, toZ - z);
    }

    public EntityPush add(EntityPush other) {
        return new EntityPush(minX + other.minX, maxX + other.maxX, minZ + other.minZ, maxZ + other.maxZ);
    }

    public EntityPush encompass(EntityPush other) {
        return new EntityPush(
                Math.min(minX, other.minX), Math.max(maxX, other.maxX),
                Math.min(minZ, other.minZ), Math.max(maxZ, other.maxZ)
        );
    }

    public EntityPush expand(double amount) {
        return new EntityPush(minX - amount, maxX + amount, minZ - amount, maxZ + amount);
    }

    public double length() {
        return Math.hypot(Math.max(-minX, maxX), Math.max(-minZ, maxZ));
    }

    private static double round(double speed, double minimumMovement) {
        return Math.abs(speed) < minimumMovement ? 0 : speed;
    }

    private static double strength(double distance, double otherDistance) {
        double longest = Math.max(Math.abs(distance), Math.abs(otherDistance));
        if (longest == 0) return 0;
        return MAX_STRENGTH * distance / (longest < 1 ? Math.sqrt(longest) : longest);
    }

    private static double closestToZero(double min, double max) {
        return min > 0 ? min : Math.min(max, 0);
    }
}
