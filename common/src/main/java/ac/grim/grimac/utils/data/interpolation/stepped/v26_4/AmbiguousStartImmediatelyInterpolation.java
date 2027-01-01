package ac.grim.grimac.utils.data.interpolation.stepped.v26_4;

import ac.grim.grimac.utils.data.interpolation.EntityInterpolation;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.SteppedPositionPath;
import org.jetbrains.annotations.Nullable;

/**
 * Dual-branch wrapper over {@link SteppedEntityInterpolationV26_4} used when a 26.4+ client connects to a
 * {@code < 26.3} server through an indeterminate installed ViaVersion build (e.g., {@code 5.13.1-SNAPSHOT}).
 *
 * <p>Runs stepped paths under both {@code startImmediately = true} and {@code startImmediately = false} without
 * reconstructing packet paths or cross-pollinating internal bucket states, while forwarding linear and
 * rotation-only packets identically to both branches. {@link #position()} returns the enclosing AABB hull of
 * both branch positions.
 */
public final class AmbiguousStartImmediatelyInterpolation implements EntityInterpolation {

    private final SteppedEntityInterpolationV26_4 immediate;
    private final SteppedEntityInterpolationV26_4 queued;

    public AmbiguousStartImmediatelyInterpolation(int updateInterval, int interpolationTicks, boolean clampToWorldLimit,
                                                  SimpleCollisionBox position) {
        this.immediate = new SteppedEntityInterpolationV26_4(updateInterval, interpolationTicks, clampToWorldLimit, position);
        this.queued = new SteppedEntityInterpolationV26_4(updateInterval, interpolationTicks, clampToWorldLimit, position);
    }

    @Override
    public void begin(@Nullable PositionPath path, boolean relative, boolean hasPos, double packetX, double packetY, double packetZ,
                      @Nullable Float yaw, @Nullable Float pitch, boolean positionSync, int transaction) {
        boolean stepped = path instanceof SteppedPositionPath;
        immediate.begin(path, relative, hasPos, packetX, packetY, packetZ, yaw, pitch, positionSync, transaction, stepped);
        queued.begin(path, relative, hasPos, packetX, packetY, packetZ, yaw, pitch, positionSync, transaction, false);
    }

    @Override
    public void confirm(int transaction) {
        immediate.confirm(transaction);
        queued.confirm(transaction);
    }

    @Override
    public boolean tick(boolean tickingReliably) {
        boolean immediateMoved = immediate.tick(tickingReliably);
        boolean queuedMoved = queued.tick(tickingReliably);
        return immediateMoved || queuedMoved;
    }

    @Override
    public boolean hasStepsLeft() {
        return immediate.hasStepsLeft() || queued.hasStepsLeft();
    }

    @Override
    public boolean tickUncertain() {
        boolean immediateMoved = immediate.tickUncertain();
        boolean queuedMoved = queued.tickUncertain();
        return immediateMoved || queuedMoved;
    }

    @Override
    public void reset(SimpleCollisionBox position) {
        immediate.reset(position);
        queued.reset(position);
    }

    @Override
    public SimpleCollisionBox position() {
        SimpleCollisionBox combined = immediate.position();
        combined.encompass(queued.position());
        return combined;
    }

    @Override
    public void initializeRotation(float yaw, float pitch) {
        immediate.initializeRotation(yaw, pitch);
        queued.initializeRotation(yaw, pitch);
    }

}
