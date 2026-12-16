package ac.grim.grimac.checks.impl.breaking;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.BlockBreakListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.nmsutil.BlockBreakSpeed;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Vector3i;

@CheckData(name = "WrongBreak", stableKey = "grim.breaking.wrong_break", description = "Sent block break progress for a different block than the one being mined")
public class WrongBreak extends Check implements BlockBreakListener {
    private static final Verbose V =
            Verbose.of("action={digging}, last=[{mcpos}|null], pos={mcpos}");

    // MultiPlayerGameMode's initial destroyBlockPos, until it starts a non-instant break.
    private static final Vector3i INITIAL_MINING_POSITION = new Vector3i(-1, -1, -1);
    // Only a non-instant start sets the position that can be resumed.
    private Vector3i rememberedTarget;

    private final int exemptedY = player.getClientVersion().isOlderThan(ClientVersion.V_1_8) ? 255 : -1;
    private boolean lastBlockWasInstantBreak = false;
    private Vector3i lastBlock, lastCancelledBlock, lastLastBlock = null;

    public WrongBreak(final GrimPlayer player) {
        super(player);
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14_4)) {
            rememberedTarget = INITIAL_MINING_POSITION;
        }
    }

    // The client sometimes sends a weird cancel packet
    private boolean shouldExempt(final WrappedBlockState block, int yPos) {
        // lastLastBlock is always null when this happens, and lastBlock isn't
        if (lastLastBlock != null || lastBlock == null)
            return false;

        // on pre 1.14.4 clients, the YPos of this packet is always the same
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4) && yPos != exemptedY)
            return false;
        // and if this block is not an instant break
        return player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4)
                // getBlockDamage might not return the correct value if the player
                // switched slots before this, check all slots just to be safe
                || !BlockBreakSpeed.couldInstantlyBreakBlock(player, player.getClientMiningBlockType(block));
    }

    private boolean isExpectedFinish(Vector3i pos) {
        return pos.equals(lastBlock) || pos.equals(rememberedTarget)
                && (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14_4) || pos.equals(lastCancelledBlock));
    }

    @Override
    public void onBlockBreak(BlockBreak blockBreak) {
        if (blockBreak.action == DiggingAction.START_DIGGING) {
            if (blockBreak.isCancelled()) return;
            final Vector3i pos = blockBreak.position;
            BlockBreak.MiningStart start = blockBreak.getMiningStart();
            lastBlockWasInstantBreak = start.isInstant();
            if (!lastBlockWasInstantBreak) {
                rememberedTarget = start.type().isAir() ? null : pos;
            } else if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4)) {
                rememberedTarget = null;
            }
            lastCancelledBlock = null;
            lastLastBlock = lastBlock;
            lastBlock = pos;
        }

        if (blockBreak.action == DiggingAction.CANCELLED_DIGGING) {
            final Vector3i pos = blockBreak.position;

            if (!shouldExempt(blockBreak.block, pos.y) && !pos.equals(lastBlock)) {
                // https://github.com/GrimAnticheat/Grim/issues/1512
                if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4) || (!lastBlockWasInstantBreak && pos.equals(lastCancelledBlock))) {
                    var buf = V.write(verbose()).uint(VerboseCodecs.enumId(DiggingAction.CANCELLED_DIGGING))
                            .bool(lastBlock != null)
                            .mcPos(lastBlock == null ? 0 : lastBlock.x, lastBlock == null ? 0 : lastBlock.y, lastBlock == null ? 0 : lastBlock.z)
                            .mcPos(pos.x, pos.y, pos.z);
                    if (flag(buf)) {
                        if (shouldModifyPackets()) {
                            blockBreak.cancel();
                        }
                    }
                }
            }

            lastCancelledBlock = pos;
            lastLastBlock = null;
            lastBlock = null;
            return;
        }

        if (blockBreak.action == DiggingAction.FINISHED_DIGGING) {
            final Vector3i pos = blockBreak.position;

            // when a player looks away from the mined block, they send a cancel, and if they look at it again, they don't send another start. (thanks mojang!)
            // A modern instant break can also leave the previous mining position intact.
            if (isExpectedFinish(pos)) {
                lastBlock = pos;
            } else {
                var buf = V.write(verbose()).uint(VerboseCodecs.enumId(DiggingAction.FINISHED_DIGGING))
                        .bool(lastBlock != null)
                        .mcPos(lastBlock == null ? 0 : lastBlock.x, lastBlock == null ? 0 : lastBlock.y, lastBlock == null ? 0 : lastBlock.z)
                        .mcPos(pos.x, pos.y, pos.z);
                if (flag(buf)) {
                    if (shouldModifyPackets()) {
                        blockBreak.cancel();
                    }
                }
            }

            // 1.14.4+ clients don't send another start break in protected regions
            if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4)) {
                rememberedTarget = null;
                lastCancelledBlock = null;
                lastLastBlock = null;
                lastBlock = null;
            }
        }
    }
}
