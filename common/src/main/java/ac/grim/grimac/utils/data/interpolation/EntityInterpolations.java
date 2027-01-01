package ac.grim.grimac.utils.data.interpolation;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.stepped.v26_3.SteppedEntityInterpolationV26_3;
import ac.grim.grimac.utils.data.interpolation.stepped.v26_4.AmbiguousStartImmediatelyInterpolation;
import ac.grim.grimac.utils.data.interpolation.stepped.v26_4.SteppedEntityInterpolationV26_4;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.viaversion.ViaMovementTranslator;
import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import lombok.experimental.UtilityClass;

@UtilityClass
public final class EntityInterpolations {

    public static EntityInterpolation create(GrimPlayer player, PacketEntity entity, SimpleCollisionBox position) {
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3) && usesStepped(entity.getType())) {
            int interval = updateInterval(entity.getType());
            boolean isPlayer = entity.getType() == EntityTypes.PLAYER;
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
                int interpolationTicks = isPlayer ? 3 : interval;
                if (ViaMovementTranslator.isStartImmediatelyAmbiguous(player.getClientVersion(), PacketEvents.getAPI().getServerManager().getVersion(), ViaVersionUtil.getStartImmediatelyMode())) {
                    return new AmbiguousStartImmediatelyInterpolation(interval, interpolationTicks, isPlayer, position);
                }
                return new SteppedEntityInterpolationV26_4(interval, interpolationTicks, isPlayer, position);
            }

            return new SteppedEntityInterpolationV26_3(interval, position);
        }

        if (entity.getType() == EntityTypes.SHULKER && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9)) {
            boolean isOldClient = player.getClientVersion().isOlderThan(ClientVersion.V_1_17);
            if (!isOldClient || PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_17)) {
                return new ShulkerInterpolation(entity, position, isOldClient);
            }
        }

        return new LegacyEntityInterpolation(player, entity, position);
    }

    public static boolean usesStepped(EntityType type) {
        return EntityTypes.isTypeInstanceOf(type, EntityTypes.LIVINGENTITY) && type != EntityTypes.SHULKER;
    }

    static int updateInterval(EntityType type) {
        if (type == EntityTypes.PLAYER || type == EntityTypes.ALLAY || type == EntityTypes.MANNEQUIN) {
            return 2;
        }

        return 3;
    }

}
