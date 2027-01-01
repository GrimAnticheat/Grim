package ac.grim.grimac.utils.latency;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PreViaPacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.connection.ConnectionUtils;
import ac.grim.grimac.utils.math.GrimMath;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTickingState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Range;

import java.util.ArrayList;

// see https://github.com/GrimAnticheat/Grim/issues/2609
public class CompensatedTickingState extends GrimProcessor implements PreViaPacketSendListener, PacketReceiveListener {
    private static final int DEFAULT_NANOS_PER_TICK = 50_000_000; // at tick rate 20
    private static final int MAX_NANOS_PER_TICK = 1_000_000_000; // at tick rate 1
    private static final double NANOS_PER_SECOND = 1_000_000_000L;
    private static final ClientTickingState DEFAULT_TICKING_STATE = new ClientTickingState(DEFAULT_NANOS_PER_TICK, false, Integer.MIN_VALUE);

    private final ArrayList<ClientTickingState> possibleTickingStates = new ArrayList<>(11);

    // use MIN_VALUE to give more time before overflow
    // +20 on this.tick is arbitrary, it's set to more than 10 to prevent underflow (and some more, just to be safe)
    private int tick = Integer.MIN_VALUE + 20;
    private int lastDroppedTick = Integer.MIN_VALUE; // should be at most the value of this.tick
    private @Range(from = DEFAULT_NANOS_PER_TICK, to = MAX_NANOS_PER_TICK) int minNanosPerTick = DEFAULT_NANOS_PER_TICK;
    private @Range(from = DEFAULT_NANOS_PER_TICK, to = MAX_NANOS_PER_TICK) int maxNanosPerTick = DEFAULT_NANOS_PER_TICK;

    private boolean couldBeFrozen;
    private boolean mustBeFrozen;

    private boolean receivedNewTickingStateThisTick;

    public CompensatedTickingState(@NotNull GrimPlayer player) {
        super(player);
        // use a constant to save memory for players that never get a custom ticking state
        possibleTickingStates.add(DEFAULT_TICKING_STATE);
    }

    @Override
    public void onPreViaPacketSend(@NotNull PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.TICKING_STATE) return;

        WrapperPlayServerTickingState packet = new WrapperPlayServerTickingState(event);

        float tickRate = GrimMath.clamp(packet.getTickRate(), 1f, 20f);
        int nanosPerTick = (int) (NANOS_PER_SECOND / tickRate);
        boolean frozen = packet.isFrozen();

        // This packet was added after bundle packets, so this is always safe.
        if (!player.packetStateData.sendingBundlePacket) {
            ConnectionUtils.sendPacketPreVia(player, new WrapperPlayServerBundle());
            event.getTasksAfterSend().add(() -> ConnectionUtils.sendPacketPreVia(player, new WrapperPlayServerBundle()));
        }

        player.sendTransaction();

        player.addRealTimeTaskNow(() -> {
            possibleTickingStates.removeIf(tickingState -> tickingState.tick == this.tick);
            possibleTickingStates.add(new ClientTickingState(nanosPerTick, frozen, this.tick));

            minNanosPerTick = Math.min(minNanosPerTick, nanosPerTick);
            maxNanosPerTick = Math.max(maxNanosPerTick, nanosPerTick);
            receivedNewTickingStateThisTick = true;
        });
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        if (isTransaction(event.getPacketType())) {
            // If the client answers a transaction, they must be using the newest ticking state...
            // unless they received the newest ticking state in the same frame as this transaction,
            // in which case, they are using the previous one.
            dropBefore(this.tick - 1);
        } else if (isTickPacket(event.getPacketType())) {
            this.tick++;
            // if the client receives a tick rate change during a lag spike,
            // the client can use the old value for up to 10 ticks. Thanks Mojang.
            // They also cannot answer any transactions during these 10 ticks.
            dropBefore(this.tick - 10);

            if (receivedNewTickingStateThisTick) {
                receivedNewTickingStateThisTick = false;
                updateFrozenCache();
            }
        }
    }

    // The client's frozen state is updated on the tick after it receives the update. (Thanks Mojang!)
    // Additionally, the client may use the old value for up to 10 ticks
    // if they received the new ticking state in a lag spike.
    private void updateFrozenCache() {
        mustBeFrozen = true;
        couldBeFrozen = false;

        for (ClientTickingState tickingState : possibleTickingStates) {
            if (tickingState.tick() == this.tick) continue;
            if (tickingState.frozen()) {
                couldBeFrozen = true;
            } else {
                mustBeFrozen = false;
            }
        }
    }

    public boolean couldBeFrozen() {
        return couldBeFrozen;
    }

    public boolean mustBeFrozen() {
        return mustBeFrozen;
    }

    public @Range(from = DEFAULT_NANOS_PER_TICK, to = MAX_NANOS_PER_TICK) int getMinNanosPerTick() {
        if (couldBeFrozen()) {
            return DEFAULT_NANOS_PER_TICK;
        }

        return minNanosPerTick;
    }

    public @Range(from = DEFAULT_NANOS_PER_TICK, to = MAX_NANOS_PER_TICK) int getMaxNanosPerTick() {
        if (mustBeFrozen()) {
            return DEFAULT_NANOS_PER_TICK;
        }

        return maxNanosPerTick;
    }

    private void dropBefore(int wantedTick) {
        if (possibleTickingStates.size() <= 1
                || lastDroppedTick >= wantedTick) return;

        // ensure the latest ticking state is kept if wantedTick
        // is higher than any ticking state tick in the list
        ClientTickingState kept = null;

        for (int i = 0; i < possibleTickingStates.size(); i++) {
            ClientTickingState tickingState = possibleTickingStates.get(i);
            int tick = tickingState.tick();

            if (tick > wantedTick) break;

            if (kept == null) {
                kept = tickingState;
                continue;
            }

            if (kept.tick() < tick) {
                possibleTickingStates.remove(kept);
                kept = tickingState;
            }
        }

        minNanosPerTick = Integer.MAX_VALUE;
        maxNanosPerTick = Integer.MIN_VALUE;
        for (ClientTickingState tickingState : possibleTickingStates) {
            minNanosPerTick = Math.min(minNanosPerTick, tickingState.nanosPerTick());
            maxNanosPerTick = Math.max(maxNanosPerTick, tickingState.nanosPerTick());
        }

        if (couldBeFrozen) {
            updateFrozenCache();
        }

        lastDroppedTick = wantedTick;
    }

    private record ClientTickingState(@Range(from = DEFAULT_NANOS_PER_TICK, to = MAX_NANOS_PER_TICK) int nanosPerTick, boolean frozen, int tick) {}
}
