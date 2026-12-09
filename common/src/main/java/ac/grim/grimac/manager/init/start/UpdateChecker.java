package ac.grim.grimac.manager.init.start;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.command.commands.GrimVersion;
import ac.grim.grimac.platform.api.sender.Sender;

public class UpdateChecker implements StartableInitable {
    @Override
    public void start() {
        if (GrimAPI.INSTANCE.getConfigManager().getConfig().getBooleanElse("check-for-updates", true)) {
            Sender console = GrimAPI.INSTANCE.getPlatformServer().getConsoleSender();
            if (console != null) {
                GrimVersion.checkForUpdatesAsync(console);
                return;
            }

            // Fabric 26.4+ has no console command source until a level is loaded, which happens after Grim starts
            GrimAPI.INSTANCE.getScheduler().getGlobalRegionScheduler().run(GrimAPI.INSTANCE.getGrimPlugin(), () -> {
                Sender loadedConsole = GrimAPI.INSTANCE.getPlatformServer().getConsoleSender();
                if (loadedConsole != null) {
                    GrimVersion.checkForUpdatesAsync(loadedConsole);
                }
            });
        }
    }
}
