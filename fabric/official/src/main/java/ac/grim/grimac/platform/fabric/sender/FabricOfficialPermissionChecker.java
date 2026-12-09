package ac.grim.grimac.platform.fabric.sender;

import net.minecraft.commands.CommandSourceStack;
import org.jetbrains.annotations.Nullable;

public interface FabricOfficialPermissionChecker {
    @Nullable Boolean getPermissionValue(CommandSourceStack source, String node);

    boolean check(CommandSourceStack source, String node, boolean defaultValue);
}
