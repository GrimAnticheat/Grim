package ac.grim.grimac.platform.bukkit.scheduler.folia;

import ac.grim.grimac.platform.bukkit.scheduler.bukkit.BukkitAsyncScheduler;
import ac.grim.grimac.platform.bukkit.scheduler.bukkit.BukkitPacketLoopScheduler;
import ac.grim.grimac.utils.reflection.ReflectionUtils;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;

import java.lang.reflect.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class FoliaPacketLoopScheduler extends BukkitPacketLoopScheduler {

    @Override
    protected BiConsumer<Player, Runnable> createScheduler() throws Throwable {
        final ServerVersion version = PacketEvents.getAPI().getServerManager().getVersion();

        if (version.isOlderThanOrEquals(ServerVersion.V_1_21_8)) {
            Server bukkitServer = Bukkit.getServer();
            Method getServer = bukkitServer.getClass().getMethod("getServer");
            Object server = getServer.invoke(bukkitServer);
            Method isSameThread = server.getClass().getMethod("isSameThread");

            Class<?> CraftEntity = Class.forName("org.bukkit.craftbukkit.entity.CraftEntity");
            Field taskSchedulerField = CraftEntity.getField("taskScheduler");
            Class<?> EntityScheduler = Class.forName("io.papermc.paper.threadedregions.EntityScheduler"); // not the same as the public API scheduler
            Method scheduleMethod = EntityScheduler.getDeclaredMethod("schedule", Consumer.class, Consumer.class, long.class);

            return (player, runnable) -> {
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

            Field packetProcessorField = CraftPlayer.getField("packetProcessor");
            final Class<?> PacketProcessor = Class.forName("net.minecraft.network.PacketProcessor");
            final Class<?> PacketListener = Class.forName("net.minecraft.network.PacketListener");
            final Class<?> Packet = Class.forName("net.minecraft.network.protocol.Packet");
            Method scheduleIfPossible = PacketProcessor.getMethod(obfuscated ? "a" : "scheduleIfPossible", PacketListener, Packet);

            Field connection = EntityPlayer.getDeclaredField(obfuscated ? "g" : "connection");

            Class<?> TickThread = Class.forName("ca.spottedleaf.moonrise.common.util.TickThread");
            Method isTickThread = TickThread.getDeclaredMethod("isTickThread");

            return (player, runnable) -> {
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
    }
}
