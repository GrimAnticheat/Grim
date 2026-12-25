package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.List;

import static com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying.isFlying;

public abstract class PostMovementCheck extends Check implements PreViaPacketReceiveListener, PacketReceiveListener, PostPredictionListener {
    private static final Verbose V = Verbose.of("type={packet}");
    private static final int MAX_QUEUED_FLAGS = 10;
    private static final List<Class<? extends PostMovementCheck>> CHECKS = List.of(
            PostMovementSlot.class, PostMovementAttack.class, PostMovementUse.class);

    private final ArrayDeque<PacketTypeCommon> late = new ArrayDeque<>();
    private final ArrayDeque<PacketTypeCommon> flags = new ArrayDeque<>();
    private boolean sentMovement;
    private boolean insideTickAfterMovement;
    private boolean queuedCurrentPacket;

    protected PostMovementCheck(final GrimPlayer player) {
        super(player);
    }

    public static boolean isOwned(@NotNull GrimPlayer player, @NotNull PacketReceiveEvent event) {
        for (Class<? extends PostMovementCheck> type : CHECKS) {
            if (player.checkManager.get(type).owns(event)) return true;
        }
        return false;
    }

    protected abstract boolean matches(@NotNull PacketReceiveEvent event);

    public final boolean owns(@NotNull PacketReceiveEvent event) {
        return isEnabled() && !isExemptPermission() && isApplicable() && matches(event);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        queuedCurrentPacket = sentMovement && owns(event);
        if (queuedCurrentPacket) {
            late.add(event.getPacketType());
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        PacketTypeCommon packetType = event.getPacketType();

        if (player.supportsEndTick()) {
            if (packetType == PacketType.Play.Client.CLIENT_TICK_END) {
                insideTickAfterMovement = false;
            } else if (isFlying(packetType) && !player.packetStateData.lastPacketWasTeleport) {
                insideTickAfterMovement = true;
            } else if (insideTickAfterMovement && owns(event)) {
                if (queuedCurrentPacket) {
                    late.pollLast();
                    queuedCurrentPacket = false;
                }
                flagPacket(packetType);
            }
        }

        if (isTickPacket(packetType)) {
            late.clear();
            sentMovement = true;
        } else if (isTransaction(packetType) && player.packetStateData.lastTransactionPacketWasValid) {
            if (!late.isEmpty() && flags.size() < MAX_QUEUED_FLAGS) {
                flags.add(late.getFirst());
            }
            late.clear();
            sentMovement = false;
        }
    }

    @Override
    public void onPredictionComplete(PredictionComplete predictionComplete) {
        if (flags.isEmpty()) return;

        if (player.isTickingReliablyFor(3)) {
            for (PacketTypeCommon packetType : flags) {
                flagPacket(packetType);
            }
        }

        flags.clear();
    }

    private void flagPacket(PacketTypeCommon packetType) {
        int packetId = VerboseCodecs.packet(packetType, player.getClientVersion());
        flag(V.write(verbose()).sint(packetId));
    }
}
