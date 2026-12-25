package ac.grim.grimac.utils.combat;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import org.jetbrains.annotations.NotNull;

public enum ItemKind {
    AXE, MACE, OTHER;

    public static @NotNull ItemKind of(@NotNull ItemStack stack) {
        if (stack.getType() == ItemTypes.MACE) return MACE;
        return stack.getType().getName().getKey().endsWith("_axe") ? AXE : OTHER;
    }
}
