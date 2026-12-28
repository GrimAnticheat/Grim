package ac.grim.grimac.utils.data;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

public record EntityPush(double minX, double maxX, double minZ, double maxZ) {
    private static final double MAX_STRENGTH = 0.05F;
    private static final double ROUNDED_SPEED = 0.003;

    public static final EntityPush NONE = new EntityPush(0, 0, 0, 0);
    public static final EntityPush ANY_DIRECTION = new EntityPush(-MAX_STRENGTH, MAX_STRENGTH, -MAX_STRENGTH, MAX_STRENGTH);

    public static EntityPush from(GrimPlayer player, PacketEntity pusher) {
        if (pusher.riding != null) return ANY_DIRECTION;

        double threshold = player.getMovementThreshold();
        EntityPush push = from(pusher.getPossibleLocationBoxes().expand(threshold), player.lastX, player.lastZ);
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14) || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_17)) {
            return push;
        }

        return push.encompass(from(pusher.getNextPossibleLocationBoxes().expand(threshold), player.lastX, player.lastZ));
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

    public static EntityPush beforeRounding(Vector3dm velocity) {
        double x = Math.abs(velocity.getX()) < ROUNDED_SPEED ? velocity.getX() : 0;
        double z = Math.abs(velocity.getZ()) < ROUNDED_SPEED ? velocity.getZ() : 0;
        return new EntityPush(Math.min(0, x), Math.max(0, x), Math.min(0, z), Math.max(0, z));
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

    public boolean canPushX(double direction) {
        return direction > 0 ? maxX > 0 : direction < 0 && minX < 0;
    }

    public boolean canPushZ(double direction) {
        return direction > 0 ? maxZ > 0 : direction < 0 && minZ < 0;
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
