package ac.grim.grimac.utils.data.packetentity.dragon;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import org.jetbrains.annotations.Contract;

public final class PacketEntityEnderDragonPart extends PacketEntity {
    public final DragonPart part;

    public PacketEntityEnderDragonPart(GrimPlayer player, DragonPart part, double x, double y, double z) {
        super(player, null, EntityTypes.ENDER_DRAGON, x, y, z);
        this.part = part;
    }

    @Contract(pure = true)
    public float getWidth() {
        return part.width;
    }

    @Contract(pure = true)
    public float getHeight() {
        return part.height;
    }
}
