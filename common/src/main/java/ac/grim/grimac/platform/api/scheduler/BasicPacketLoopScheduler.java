package ac.grim.grimac.platform.api.scheduler;

import ac.grim.grimac.api.plugin.GrimPlugin;
import ac.grim.grimac.platform.api.player.PlatformPlayer;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public abstract class BasicPacketLoopScheduler implements PacketLoopScheduler {

    private static final List<WeakReference<PacketLoopTaskHandle>> handles = new ArrayList<>();

    @Override
    public TaskHandle run(@NotNull GrimPlugin plugin, @NotNull PlatformPlayer player, @NotNull Runnable task) {
        PacketLoopTaskHandle handle = new PacketLoopTaskHandle(plugin, task);
        synchronized (handles) {
            handles.add(new WeakReference<>(handle));
            handles.removeIf(it -> {
                PacketLoopTaskHandle handleInList = it.get();
                return handleInList == null || handleInList.isCancelled();
            });
        }

        injectIntoPacketLoop(player, handle);

        return handle;
    }

    @Override
    public void cancel(@NotNull GrimPlugin plugin) {
        synchronized (handles) {
            Iterator<WeakReference<PacketLoopTaskHandle>> it = handles.iterator();
            while (it.hasNext()) {
                PacketLoopTaskHandle handle = it.next().get();
                if (handle == null || handle.isCancelled()) {
                    it.remove();
                } else if (handle.plugin == plugin) {
                    handle.cancel();
                    it.remove();
                }
            }
        }
    }

    protected abstract void injectIntoPacketLoop(@NotNull PlatformPlayer player, @NotNull PacketLoopTaskHandle handle);

    protected static final class PacketLoopTaskHandle implements Runnable, TaskHandle {
        @Getter
        private final @NotNull GrimPlugin plugin;
        private final @NotNull Runnable runnable;
        @Getter
        private volatile boolean cancelled;

        private PacketLoopTaskHandle(@NotNull GrimPlugin plugin, @NotNull Runnable runnable) {
            this.plugin = plugin;
            this.runnable = runnable;
        }

        @Override
        public boolean isSync() {
            return false;
        }

        @Override
        public void cancel() {
            this.cancelled = true;
        }

        @Override
        public void run() {
            synchronized (handles) {
                Iterator<WeakReference<PacketLoopTaskHandle>> it = handles.iterator();
                while (it.hasNext()) {
                    PacketLoopTaskHandle handle = it.next().get();
                    if (handle == this) {
                        it.remove();
                        break;
                    } else if (handle == null || handle.isCancelled()) {
                        it.remove();
                    }
                }

                if (this.cancelled) {
                    return;
                }
            }

            // there's technically a race condition here with cancel(GrimPlugin),
            // but it doesn't really matter. Making sure people can't deadlock is more important.
            runnable.run();
        }
    }
}
