package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.enums.Thickness;
import com.github.retrooper.packetevents.protocol.world.states.enums.VerticalDirection;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.protocol.world.states.type.StateValue;
import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;

@UtilityClass
public class Dripstone {

    public static boolean canConnect(@NotNull GrimPlayer player, @NotNull StateType type, @NotNull WrappedBlockState support, @NotNull BlockFace direction) {
        return isSameType(player, type, support.getType()) && hasDirection(support, VerticalDirection.valueOf(direction.name()));
    }

    public static void update(@NotNull GrimPlayer player, @NotNull WrappedBlockState toPlace, int x, int y, int z, boolean secondaryUse) {
        VerticalDirection primaryDirection = toPlace.getVerticalDirection();
        VerticalDirection opposite = toPlace.getVerticalDirection() == VerticalDirection.UP ? VerticalDirection.DOWN : VerticalDirection.UP;

        WrappedBlockState typePlacingOn = player.compensatedWorld.getBlock(x, y + (primaryDirection == VerticalDirection.UP ? 1 : -1), z);

        if (hasDirection(typePlacingOn, opposite) && isSameType(player, toPlace.getType(), typePlacingOn.getType())) {
            // Use tip if the player is sneaking, or if it already is merged (somehow)
            // secondary use is flipped, for some reason, remember!
            Thickness thick = secondaryUse && typePlacingOn.getThickness() != Thickness.TIP_MERGE ? Thickness.TIP : Thickness.TIP_MERGE;

            toPlace.setThickness(thick);
        } else {
            // Check if the blockstate air does not have the direction of UP already (somehow)
            if (!hasDirection(typePlacingOn, primaryDirection)) {
                toPlace.setThickness(Thickness.TIP);
            } else {
                Thickness dripThick = typePlacingOn.getThickness();
                if (dripThick != Thickness.TIP && dripThick != Thickness.TIP_MERGE) {
                    // Look downwards
                    WrappedBlockState oppositeData = player.compensatedWorld.getBlock(x, y + (opposite == VerticalDirection.UP ? 1 : -1), z);
                    Thickness toSetThick = !hasDirection(oppositeData, primaryDirection)
                            ? Thickness.BASE : Thickness.MIDDLE;
                    toPlace.setThickness(toSetThick);
                } else {
                    toPlace.setThickness(Thickness.FRUSTUM);
                }
            }
        }

        if (toPlace.hasProperty(StateValue.ATTACHED)) {
            WrappedBlockState support = player.compensatedWorld.getBlock(x, y + (opposite == VerticalDirection.UP ? 1 : -1), z);
            toPlace.setAttached(support.getType() != toPlace.getType());
        }
    }

    private static boolean isSameType(@NotNull GrimPlayer player, @NotNull StateType type, @NotNull StateType other) {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_26_2)) return true;
        return seenAs(player, type) == seenAs(player, other);
    }

    private static StateType seenAs(@NotNull GrimPlayer player, @NotNull StateType type) {
        return type == StateTypes.ICICLE && player.getClientVersion().isOlderThan(ClientVersion.V_26_4) ? StateTypes.POINTED_DRIPSTONE : type;
    }

    private static boolean hasDirection(@NotNull WrappedBlockState state, VerticalDirection direction) {
        return state.hasProperty(StateValue.THICKNESS) && state.hasProperty(StateValue.VERTICAL_DIRECTION) && state.getVerticalDirection() == direction;
    }
}
