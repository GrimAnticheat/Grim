package ac.grim.grimac.platform.bukkit.scheduler.folia;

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
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class FoliaPacketLoopScheduler extends BasicPacketLoopScheduler {

    private static final BiConsumer<Player, Runnable> schedule;

    @Override
    protected void injectIntoPacketLoop(@NotNull PlatformPlayer player, @NotNull PacketLoopTaskHandle handle) {
        schedule.accept((Player) player.getNative(), handle);
    }

    private static @NonNull Object createPacket(Runnable task) {
        class Holder {
            private static final @NotNull Class<?> Packet = Objects.requireNonNull(ReflectionUtils.getClass("net.minecraft.network.protocol.Packet"), "Packet");
        }

        return Proxy.newProxyInstance(Holder.Packet.getClassLoader(), new Class[] { Holder.Packet }, (Object proxy, Method method, Object[] args) -> {
            if ("type".equals(method.getName()) && method.getParameterCount() == 0) {
                return null; // doesn't matter
            }

            if ("handle".equals(method.getName()) && method.getParameterCount() == 1) {
                task.run();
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

    static {
        final ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();

        try {
            if (version.isOlderThanOrEquals(ServerVersion.V_1_21_8)) {
                Server bukkitServer = Bukkit.getServer();
                Method getServer = bukkitServer.getClass().getMethod("getServer");
                Object server = getServer.invoke(bukkitServer);
                Method isSameThread = server.getClass().getMethod("isSameThread");

                Class<?> CraftEntity = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity");
                Field taskSchedulerField = CraftEntity.getField("taskScheduler");
                Class<?> EntityScheduler = Class.forName("io.papermc.paper.threadedregions.EntityScheduler"); // not the same as the public API scheduler
                Method scheduleMethod = EntityScheduler.getDeclaredMethod("schedule", Consumer.class, Consumer.class, long.class);

                schedule = (player, runnable) -> {
                    try {
                        if ((boolean) isSameThread.invoke(server)) {
                            runnable.run();
                            return;
                        }

                        Object instance = taskSchedulerField.get(player);
                        Consumer<?> task = ignored -> runnable.run();
                        scheduleMethod.invoke(instance, task, null, 1L);
                    } catch (IllegalAccessException | InvocationTargetException e) {
                        throw new RuntimeException(e);
                    }
                };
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

                Field packetProcessorField = CraftPlayer.getField("packetProcessor"); // TODO: obf name
                final Class<?> PacketProcessor = Class.forName("net.minecraft.network.PacketProcessor");
                final Class<?> PacketListener = Class.forName("net.minecraft.network.PacketListener");
                final Class<?> Packet = Class.forName("net.minecraft.network.protocol.Packet");
                Method scheduleIfPossible = PacketProcessor.getMethod(obfuscated ? "a" : "scheduleIfPossible", PacketListener, Packet);

                Field connection = EntityPlayer.getDeclaredField(obfuscated ? "g" : "connection");


                Class<?> TickThread = Class.forName("ca.spottedleaf.moonrise.common.util.TickThread");
                Method isTickThread = TickThread.getDeclaredMethod("isTickThread");

                schedule = (player, runnable) -> {
                    try {
                        Object packetProcessor = packetProcessorField.get(player);

                        if ((boolean) isTickThread.invoke(null)) {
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
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

}
