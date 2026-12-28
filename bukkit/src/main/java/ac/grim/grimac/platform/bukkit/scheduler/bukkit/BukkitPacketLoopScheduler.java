package ac.grim.grimac.platform.bukkit.scheduler.bukkit;

import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.platform.api.scheduler.BasicPacketLoopScheduler;
import ac.grim.grimac.utils.reflection.ReflectionUtils;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.*;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

public class BukkitPacketLoopScheduler extends BasicPacketLoopScheduler {

    private final BiConsumer<Player, Runnable> schedule;

    public BukkitPacketLoopScheduler() {
        try {
            this.schedule = createScheduler();
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    protected void injectIntoPacketLoop(@NotNull PlatformPlayer player, @NotNull PacketLoopTaskHandle handle) {
        schedule.accept((Player) player.getNative(), handle);
    }

    protected static @NonNull Object createPacket(Runnable task) {
        class Holder {
            private static final @NotNull Class<?> Packet = Objects.requireNonNull(ReflectionUtils.getClass("net.minecraft.network.protocol.Packet"), "Packet");
        }

        return Proxy.newProxyInstance(Holder.Packet.getClassLoader(), new Class[] { Holder.Packet }, (Object proxy, Method method, Object[] args) -> {
            // type() and handle(PacketListener), Spigot calls both of them "a"
            if (Modifier.isAbstract(method.getModifiers()) && method.getDeclaringClass().equals(Holder.Packet)) {
                if (method.getParameterCount() == 1) task.run();
                // the type doesn't matter, and can just be null
                // handle(PacketListener) returns void (null in proxies)
                return null;
            }

            return invokeDefaults(proxy, method, args);
        });
    }

    private static @Nullable Object invokeDefaults(@NonNull Object proxy, @NonNull Method method, Object @NonNull [] args) throws Throwable {
        if (method.isDefault()) { // default methods declared in interface
            return InvocationHandler.invokeDefault(proxy, method, args);
        } else if (method.getDeclaringClass() == Object.class) {
            // should handle all methods. Final methods seem to be ignored by proxies,
            // and the below cases handle all non-final methods in Object
            if (method.getParameterCount() == 0) {
                switch (method.getName()) {
                    case "hashCode" -> {
                        return System.identityHashCode(proxy);
                    }
                    case "toString" -> {
                        // copied from Java src
                        return proxy.getClass().getName() + "@" + Integer.toHexString(proxy.hashCode());
                    }
                    case "clone" -> throw new CloneNotSupportedException(proxy.getClass().getName());
                    case "finalize" -> {
                        return null;
                    }
                }
            } else if (method.getParameterCount() == 1 && "equals".equals(method.getName())) {
                return proxy == args[0];
            }
        }

        throw new UnsupportedOperationException(method.toString());
    }

    protected BiConsumer<Player, Runnable> createScheduler() throws Throwable {
        final ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();

        Server bukkitServer = Bukkit.getServer();
        Method getServer = bukkitServer.getClass().getMethod("getServer");
        Object server = getServer.invoke(bukkitServer);

        if (version.isOlderThanOrEquals(ServerVersion.V_1_21_8)) {
            if (server instanceof Executor executor) { // 1.14+
                return (player, runnable) -> executor.execute(runnable);
            } else {
                Method postToMainThread = server.getClass().getMethod("postToMainThread", Runnable.class);
                return (player, runnable) -> {
                    try {
                        postToMainThread.invoke(server, runnable);
                    } catch (IllegalAccessException | InvocationTargetException e) {
                        throw new RuntimeException(e);
                    }
                };
            }
        } else {
            Class<?> CraftPlayer = ReflectionUtils.getClass("org.bukkit.craftbukkit.entity.CraftPlayer");
            final String nmsPackage;

            if (CraftPlayer != null) {
                nmsPackage = null;
            } else {
                nmsPackage = Bukkit.getServer().getClass().getPackageName().split("\\.")[3];
                CraftPlayer = Class.forName("org.bukkit.craftbukkit." + nmsPackage + ".entity.CraftPlayer");
            }

            final Method getHandle = CraftPlayer.getMethod("getHandle");

            final boolean obfuscated = nmsPackage != null;
            final Class<?> EntityPlayer = getHandle.getReturnType();

            String getPacketProcessorMethodName = !obfuscated ? "packetProcessor"
                    : version == ServerVersion.V_1_21_11 ? "bv" : "bz";
            final Method getPacketProcessor = server.getClass().getMethod(getPacketProcessorMethodName);
            Object packetProcessor = getPacketProcessor.invoke(server);
            final Class<?> PacketProcessor = packetProcessor.getClass();
            final Class<?> PacketListener = Class.forName("net.minecraft.network.PacketListener");
            final Class<?> Packet = Class.forName("net.minecraft.network.protocol.Packet");
            Method isSameThread = PacketProcessor.getMethod(obfuscated ? "a" : "isSameThread");
            Method scheduleIfPossible = PacketProcessor.getMethod(obfuscated ? "a" : "scheduleIfPossible", PacketListener, Packet);

            Field connection = EntityPlayer.getDeclaredField(obfuscated ? "g" : "connection");

            return (player, runnable) -> {
                try {
                    if ((boolean) isSameThread.invoke(packetProcessor)) {
                        runnable.run();
                    } else {
                        Object handle = getHandle.invoke(player);
                        Object listener = connection.get(handle);
                        // noinspection JavaReflectionInvocation: IntelliJ doesn't like me passing listener here, but it's fine
                        scheduleIfPossible.invoke(packetProcessor, listener, createPacket(runnable));
                    }
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw new RuntimeException(e);
                }
            };
        }
    }
}
