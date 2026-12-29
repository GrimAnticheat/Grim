package ac.grim.grimac.utils.data.packetentity.dragon;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
public final class PacketEntityEnderDragon extends PacketEntity {

    private final List<PacketEntityEnderDragonPart> parts = new ArrayList<>();

    public PacketEntityEnderDragon(GrimPlayer player, UUID uuid, int entityID, double x, double y, double z) {
        super(player, uuid, EntityTypes.ENDER_DRAGON, x, y, z);
        final Int2ObjectOpenHashMap<PacketEntity> entityMap = player.compensatedEntities.entityMap;
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.HEAD, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.NECK, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.BODY, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.TAIL, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.TAIL, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.TAIL, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.WING, x, y, z));
        parts.add(new PacketEntityEnderDragonPart(player, DragonPart.WING, x, y, z));
        for (int i = 1; i < parts.size() + 1; i++) {
            entityMap.put(entityID + i, parts.get(i - 1));
        }
    }

    @Override
    public double clampScale(double scale) {
        return 1;
    }
}
