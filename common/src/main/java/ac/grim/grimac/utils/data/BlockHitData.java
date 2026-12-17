package ac.grim.grimac.utils.data;

import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@ToString
public class BlockHitData extends HitData {
    private final Vector3i position;
    private final WrappedBlockState state;
    private final BlockFace closestDirection;

    public BlockHitData(Vector3i position, Vector3dm blockHitLocation, BlockFace closestDirection, WrappedBlockState state) {
        super(blockHitLocation);
        this.position = position;
        this.closestDirection = closestDirection;
        this.state = state;
    }

    public Vector3d getRelativeBlockHitLocation() {
        return new Vector3d(getBlockHitLocation().getX() - position.getX(), getBlockHitLocation().getY() - position.getY(), getBlockHitLocation().getZ() - position.getZ());
    }
}
