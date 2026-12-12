package ac.grim.grimac.utils.anticheat.update;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.HitboxData;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Vector3i;
import lombok.Getter;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

public final class BlockBreak {
    public final @NotNull Vector3i position;
    public final @NotNull BlockFace face;
    public final int faceId;
    public final @NotNull DiggingAction action;
    public final int sequence;
    public final @NotNull WrappedBlockState block;
    private final @NotNull GrimPlayer player;
    @Getter
    private boolean cancelled;

    public BlockBreak(@NotNull GrimPlayer player,
                      @NotNull Vector3i position,
                      @NotNull BlockFace face,
                      int faceId,
                      @NotNull DiggingAction action,
                      int sequence,
                      @NotNull WrappedBlockState block) {
        this.player = Objects.requireNonNull(player, "player");
        this.position = Objects.requireNonNull(position, "position");
        this.face = Objects.requireNonNull(face, "face");
        this.faceId = faceId;
        this.action = Objects.requireNonNull(action, "action");
        this.sequence = sequence;
        this.block = Objects.requireNonNull(block, "block");
    }

    @Contract(mutates = "this")
    public void cancel() {
        this.cancelled = true;
    }

    @Contract(value = " -> new", pure = true)
    public @NotNull SimpleCollisionBox getCombinedBox() {
        return HitboxData.getCombinedBox(player, player.inventory.getHeldItem().getType().getPlacedType(), block, position);
    }
}
