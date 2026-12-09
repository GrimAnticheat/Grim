package ac.grim.grimac.checks.impl.breaking;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.BlockBreakListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.util.Vector3i;

import java.util.ArrayList;
import java.util.List;

@CheckData(name = "MultiBreak", stableKey = "grim.breaking.multi_break", description = "Tried to break multiple different blocks in the same movement tick", experimental = true)
public class MultiBreak extends Check implements BlockBreakListener, PreViaPacketReceiveListener, PostPredictionListener {
    private static final Verbose V =
            Verbose.of("face={face}, lastFace={face}, pos={mcpos}, lastPos={mcpos}");
    private static final int MAX_XZ = 33554431;

    private final List<FlagData> flags = new ArrayList<>();
    private boolean hasBroken;
    private BlockFace lastFace;
    private Vector3i lastPos;

    public MultiBreak(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onBlockBreak(BlockBreak blockBreak) {
        if (blockBreak.action == DiggingAction.CANCELLED_DIGGING) {
            return;
        }

        if (hasBroken && (blockBreak.face != lastFace || !blockBreak.position.equals(lastPos))) {
            final int face = VerboseCodecs.enumId(blockBreak.face);
            final int previousFace = VerboseCodecs.enumId(lastFace);
            if (!player.canSkipTicks()) {
                if (flag(write(face, previousFace, blockBreak.position, lastPos)) && shouldModifyPackets()) {
                    blockBreak.cancel();
                }
            } else {
                flags.add(new FlagData(face, previousFace, blockBreak.position, lastPos));
            }
        }

        lastFace = blockBreak.face;
        lastPos = blockBreak.position;
        hasBroken = true;
    }

    @Override
    public void onPreViaPacketReceive(PacketReceiveEvent event) {
        if (!player.cameraEntity.isSelf() || isTickPacket(event.getPacketType())) {
            hasBroken = false;
        }
    }

    @Override
    public void onPredictionComplete(PredictionComplete predictionComplete) {
        if (!player.canSkipTicks() || flags.isEmpty()) return;

        // take pending flags off the queue first
        final List<FlagData> pending = new ArrayList<>(flags);
        flags.clear();

        if (player.isTickingReliablyFor(3)) {
            for (FlagData data : pending) {
                flag(write(data.face(), data.previousFace(), data.pos(), data.previousPos()));
            }
        }
    }

    private Verbose.Writer write(int face, int previousFace, Vector3i pos, Vector3i previousPos) {
        return V.write(verbose()).uint(face).uint(previousFace)
                .mcPos(clampXZ(pos.x), pos.y, clampXZ(pos.z))
                .mcPos(clampXZ(previousPos.x), previousPos.y, clampXZ(previousPos.z));
    }

    private static int clampXZ(int coordinate) {
        return Math.max(-MAX_XZ, Math.min(MAX_XZ, coordinate));
    }

    private record FlagData(int face, int previousFace, Vector3i pos, Vector3i previousPos) {}
}
