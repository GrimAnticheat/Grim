package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.packetorder.AttackPackets;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

@CheckData(name = "IllegalFastSwapBack", stableKey = "grim.combat.fast_swap_back", description = "Repeatedly changed slot immediately after attacking", experimental = true)
public class IllegalFastSwapBack extends Check implements PacketReceiveListener, PostPredictionListener {
    private static final Verbose V = Verbose.of("fast={uint}, samples={uint}");
    private static final long SWAP_BACK_WINDOW = TimeUnit.MILLISECONDS.toNanos(250);
    private static final int MAX_PENDING = 32;

    private final ArrayDeque<Boolean> pending = new ArrayDeque<>();
    private final ArrayDeque<Boolean> samples = new ArrayDeque<>();

    private long maxSwap;
    private long maxPacketGap;
    private int sampleSize;
    private int minFastSwaps;

    private boolean hasMarker;
    private long lastMarker;
    private boolean hasGap;
    private long lastGap;

    private boolean attacked;
    private boolean markerSinceAttack;
    private long attackTime;

    private boolean awaitingMarker;
    private boolean awaitingFast;

    public IllegalFastSwapBack(final GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.canSkipTicks();
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        onPacket(event, System.nanoTime());
    }

    void onPacket(PacketReceiveEvent event, long now) {
        if (!isEnabled()) return;

        PacketTypeCommon packetType = event.getPacketType();
        if (isTickPacket(packetType) || isTransaction(packetType) && player.packetStateData.lastTransactionPacketWasValid) {
            onMarker(now);
        } else if (packetType == PacketType.Play.Client.HELD_ITEM_CHANGE) {
            onSlotChange(now);
        } else if (AttackPackets.isAttack(event)) {
            attacked = true;
            markerSinceAttack = false;
            attackTime = now;
        }
    }

    private void onMarker(long now) {
        boolean gap = !hasMarker || now - lastMarker > maxPacketGap;
        if (gap) {
            hasGap = true;
            lastGap = now;
        }

        if (awaitingMarker) {
            awaitingMarker = false;
            if (!gap && pending.size() < MAX_PENDING) {
                pending.add(awaitingFast);
            }
        }

        hasMarker = true;
        lastMarker = now;
        markerSinceAttack = true;
    }

    private void onSlotChange(long now) {
        if (!attacked) return;
        attacked = false;

        long elapsed = now - attackTime;
        if (elapsed > SWAP_BACK_WINDOW) return;
        if (!hasMarker || hasGap && now - lastGap < SWAP_BACK_WINDOW) return;

        awaitingMarker = true;
        awaitingFast = !markerSinceAttack && elapsed < maxSwap;
    }

    @Override
    public void onPredictionComplete(PredictionComplete predictionComplete) {
        if (!player.isTickingReliablyFor(3)) {
            for (boolean fast : pending) {
                addSample(fast);
            }
        }
        pending.clear();
    }

    private void addSample(boolean fast) {
        samples.add(fast);
        while (samples.size() > sampleSize) {
            samples.poll();
        }

        int fastSwaps = 0;
        for (boolean sample : samples) {
            if (sample) fastSwaps++;
        }

        if (fast && fastSwaps >= minFastSwaps) {
            flag(V.write(verbose()).uint(fastSwaps).uint(samples.size()));
            samples.clear();
        } else if (!fast) {
            reward();
        }
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        maxSwap = TimeUnit.MILLISECONDS.toNanos(config.getIntElse(getConfigName() + ".max-swap-ms", 5));
        maxPacketGap = TimeUnit.MILLISECONDS.toNanos(config.getIntElse(getConfigName() + ".skip-if-packet-gap-over-ms", 75));
        sampleSize = Math.max(1, config.getIntElse(getConfigName() + ".sample-size", 10));
        minFastSwaps = Math.min(sampleSize, Math.max(2, config.getIntElse(getConfigName() + ".min-fast-swaps", 6)));
    }
}
