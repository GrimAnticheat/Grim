package ac.grim.grimac.utils.data.interpolation;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.ReachInterpolationData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.util.Vector3d;
import org.jetbrains.annotations.Nullable;

/**
 * 1.17+ clients put a shulker on the block grid right when they get the packet, no matter where the server has it. GSit
 * holds one between two blocks to keep people crawling.
 * Older ones only go by the attach position in its metadata. 1.17+ servers don't have that anymore, so for them it stays
 * where it spawned, or where it got off a vehicle.
 */
public final class ShulkerInterpolation implements EntityInterpolation {

    private final PacketEntity entity;
    private final boolean ignoresMoves;
    private boolean wasRiding;
    private @Nullable SimpleCollisionBox oldPosition; // they might not have the packet yet
    private @Nullable SimpleCollisionBox lastTickPosition;
    private SimpleCollisionBox position;

    public ShulkerInterpolation(PacketEntity entity, SimpleCollisionBox spawn, boolean ignoresMoves) {
        this.entity = entity;
        this.ignoresMoves = ignoresMoves;
        this.position = ignoresMoves ? spawn : getGridPosition();
    }

    private SimpleCollisionBox getGridPosition() {
        final Vector3d pos = entity.trackedServerPosition.getPos();
        final double x = Math.floor(pos.x) + 0.5;
        final double y = Math.floor(pos.y + 0.5);
        final double z = Math.floor(pos.z) + 0.5;
        return new SimpleCollisionBox(x, y, z, x, y, z, false);
    }

    @Override
    public void begin(@Nullable PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ, @Nullable Float yaw, @Nullable Float pitch, boolean positionSync, int transaction) {
        if (!hasPos || ignoresMoves && !wasRiding) return;
        wasRiding = false;
        oldPosition = combine(oldPosition, position);
        position = getGridPosition();
    }

    @Override
    public void confirm(int transaction) {
        lastTickPosition = combine(lastTickPosition, oldPosition);
        oldPosition = null;
    }

    @Override
    public boolean tick(boolean tickingReliably) {
        lastTickPosition = null;
        return true;
    }

    @Override
    public boolean tickUncertain() {
        return true;
    }

    // On a vehicle it isn't on the grid
    @Override
    public void reset(SimpleCollisionBox position) {
        this.wasRiding = true;
        this.oldPosition = null;
        this.lastTickPosition = null;
        this.position = position;
    }

    @Override
    public SimpleCollisionBox position() {
        return combine(position, combine(oldPosition, lastTickPosition)).copy();
    }

    private static @Nullable SimpleCollisionBox combine(@Nullable SimpleCollisionBox first, @Nullable SimpleCollisionBox second) {
        if (first == null || second == null) return first == null ? second : first;
        return ReachInterpolationData.combineCollisionBox(first, second);
    }

}
