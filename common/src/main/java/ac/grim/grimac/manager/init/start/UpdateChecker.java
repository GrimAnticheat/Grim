package ac.grim.grimac.manager.init.start;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.command.commands.GrimVersion;
import ac.grim.grimac.platform.api.sender.Sender;

public class UpdateChecker implements StartableInitable {
    @Override
    public void start() {
        if (GrimAPI.INSTANCE.getConfigManager().getConfig().getBooleanElse("check-for-updates", true)) {
            GrimAPI.INSTANCE.getScheduler().getGlobalRegionScheduler().run(GrimAPI.INSTANCE.getGrimPlugin(), () -> {
                Sender console = GrimAPI.INSTANCE.getPlatformServer().getConsoleSender();
                if (console != null) {
                    GrimVersion.checkForUpdatesAsync(console);
                }
            });
        }
    }
}
