package ac.grim.grimac.ml;

import ac.grim.grimac.utils.combat.CombatTick;
import lombok.experimental.UtilityClass;
import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;

@UtilityClass
public final class CombatSchema {
    public static final int VERSION = 1;
    public static final int TICK_BYTES = 38;
    public static final int WINDOW_TICKS = 200;

    public static void write(@NotNull ByteBuffer buffer, @NotNull CombatTick tick, long firstIndex) {
        buffer.putInt((int) (tick.index - firstIndex));
        buffer.putShort(flags(tick));
        buffer.put((byte) tick.ray.ordinal());
        buffer.put((byte) tick.held.ordinal());
        buffer.put((byte) Math.min(tick.clicks, Byte.MAX_VALUE));
        buffer.put((byte) Math.min(tick.targetAttacks, Byte.MAX_VALUE));
        buffer.putFloat(tick.yaw);
        buffer.putFloat(tick.pitch);
        buffer.putFloat(tick.targetYaw);
        buffer.putFloat(tick.targetPitch);
        buffer.putFloat((float) tick.yawStep);
        buffer.putFloat(tick.charge);
        buffer.putFloat(tick.distance);
    }

    private static short flags(CombatTick tick) {
        int flags = tick.reliable ? 1 : 0;
        if (tick.clickNoise) flags |= 1 << 1;
        if (tick.swapped) flags |= 1 << 2;
        if (tick.swappedBeforeAttack) flags |= 1 << 3;
        if (tick.axeHitOnShield) flags |= 1 << 4;
        if (tick.maceSmash) flags |= 1 << 5;
        if (tick.targetBlocking) flags |= 1 << 6;
        if (tick.knockback) flags |= 1 << 7;
        if (tick.jump) flags |= 1 << 8;
        if (tick.onGround) flags |= 1 << 9;
        return (short) flags;
    }
}
