package ac.grim.grimac.platform.fabric.mc264;

import ac.grim.grimac.platform.fabric.GrimACFabricOfficialLoaderPlugin;
import ac.grim.grimac.platform.fabric.player.FabricPlatformPlayerFactory;
import com.github.retrooper.packetevents.manager.server.ServerVersion;

public class Fabric264LoaderPlugin extends GrimACFabricOfficialLoaderPlugin {

    public Fabric264LoaderPlugin() {
        super(
                new FabricPlatformPlayerFactory(
                        Fabric264PlatformPlayer::new,
                        Fabric264GrimEntity::new,
                        Fabric264PlatformInventory::new
                ),
                new Fabric264PlatformServer(),
                new Fabric264MessageUtil(),
                new Fabric264ConversionUtil(),
                new Fabric264PermissionChecker()
        );
    }

    @Override
    public ServerVersion getNativeVersion() {
        return ServerVersion.V_26_4;
    }
}
