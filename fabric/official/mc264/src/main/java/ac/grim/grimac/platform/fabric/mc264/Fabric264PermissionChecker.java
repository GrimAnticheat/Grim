package ac.grim.grimac.platform.fabric.mc264;

import ac.grim.grimac.platform.fabric.sender.FabricOfficialPermissionChecker;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.commands.CommandSourceStack;
import org.jetbrains.annotations.Nullable;

public class Fabric264PermissionChecker implements FabricOfficialPermissionChecker {
    @Override
    public @Nullable Boolean getPermissionValue(CommandSourceStack source, String node) {
        TriState value = Permissions.getPermissionValue(source, node);
        return value == TriState.DEFAULT ? null : value.get();
    }

    @Override
    public boolean check(CommandSourceStack source, String node, boolean defaultValue) {
        return Permissions.check(source, node, defaultValue);
    }
}
