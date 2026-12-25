package ac.grim.grimac.testing;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.plugin.GrimPlugin;
import ac.grim.grimac.platform.api.PlatformLoader;

import java.util.logging.Logger;

import static org.mockito.Mockito.*;

public final class LoggerStub implements AutoCloseable {
    private final PlatformLoader previous;

    public LoggerStub() throws ReflectiveOperationException {
        var field = GrimAPI.class.getDeclaredField("loader");
        field.setAccessible(true);
        previous = (PlatformLoader) field.get(GrimAPI.INSTANCE);
        GrimPlugin plugin = mock(GrimPlugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("Grim test"));
        PlatformLoader loader = mock(PlatformLoader.class);
        when(loader.getPlugin()).thenReturn(plugin);
        field.set(GrimAPI.INSTANCE, loader);
    }

    @Override
    public void close() throws ReflectiveOperationException {
        CheckHarness.set(GrimAPI.class, GrimAPI.INSTANCE, "loader", previous);
    }
}
