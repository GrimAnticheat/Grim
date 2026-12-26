package ac.grim.grimac.utils.data.packetentity.dragon;

public enum DragonPart {
    HEAD(1.0F, 1.0F),
    NECK(3.0F, 3.0F),
    BODY(5.0F, 3.0F),
    TAIL(2.0F, 2.0F),
    WING(4.0F, 2.0F);

    public final float width;
    public final float height;

    DragonPart(float width, float height) {
        this.width = width;
        this.height = height;
    }
}
