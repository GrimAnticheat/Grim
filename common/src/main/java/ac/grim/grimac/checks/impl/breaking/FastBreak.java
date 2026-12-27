package ac.grim.grimac.checks.impl.breaking;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.BlockBreakListener;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.nmsutil.BlockBreakSpeed;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

// Based loosely off of Hawk BlockBreakSpeedSurvival
// Also based loosely off of NoCheatPlus FastBreak
// Also based off minecraft wiki: https://minecraft.wiki/w/Breaking#Instant_breaking
@CheckData(name = "FastBreak", stableKey = "grim.breaking.fast_break", description = "Breaking blocks too quickly")
public class FastBreak extends Check implements BlockBreakListener, PacketReceiveListener {
    private static final Verbose V =
            Verbose.of("[delay={ulong}ms|diff={f64:%.1f}ms, balance={f64:%.1f}ms], type={block}");

    // For some reason these states flag and I don't know why.
    // Better to just exempt to not annoy legit players.
    private static final Set<StateType> EXEMPT_STATES = Set.of();

    public FastBreak(GrimPlayer player) {
        super(player);
    }

    private record Target(Vector3i position, int serverStateId, StateType clientType) {}
    // The block the player is currently breaking
    private Target target;
    private boolean awaitingSwing;
    // The maximum amount of damage the player deals to the block
    //
    // Includes changes in tool or ground status during the current attempt.
    double maximumBlockDamage;
    // The last time a finish digging packet was sent, to enforce 0.3-second delay after non-instabreak
    long lastFinishBreak = 0;
    // The time the player started to break the block, to know how long the player waited until they finished breaking the block
    long startBreak = 0;

    // The buffer to this check
    double blockBreakBalance = 0;
    double blockDelayBalance = 0;

    private double breakThreshold;
    private double delayThreshold;

    @Override
    public void onBlockBreak(BlockBreak blockBreak) {
        if (blockBreak.action == DiggingAction.START_DIGGING) {
            if (blockBreak.isCancelled()) return;
            long now = System.currentTimeMillis();
            BlockBreak.MiningStart start = blockBreak.getMiningStart();
            StateType type = start.type();
            // Exempt all blocks that do not exist in the player version
            if (type.isAir() || EXEMPT_STATES.contains(type)) {
                clearTarget();
                return;
            }

            double breakDelay = now - lastFinishBreak;

            if (breakDelay >= 275) { // Reduce buffer if "close enough"
                blockDelayBalance *= 0.9;
            } else { // Otherwise, increase buffer
                blockDelayBalance += 300 - breakDelay;
            }

            if (blockDelayBalance > delayThreshold) {
                int verboseType = VerboseCodecs.block(blockBreak.block.getType(), player.getClientVersion());
                if (flag(V.write(verbose()).bool(true).ulong((long) breakDelay).f64(0).f64(0).sint(verboseType)) && shouldModifyPackets()) {
                    blockBreak.cancel();
                }
            }

            clampBalance();
            if (blockBreak.isCancelled()) return;

            // From 1.14.4 onward an instant break leaves the client's previous mining position intact.
            if (!start.isInstant()) {
                startBreak = now - (target == null ? 50 : 0);
                target = new Target(blockBreak.position, blockBreak.block.getGlobalId(), type);
                awaitingSwing = false;
                maximumBlockDamage = start.damage();
            } else if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14_4)) {
                clearTarget();
            }
            return;
        }

        if (target == null || !target.position.equals(blockBreak.position)) {
            if (blockBreak.action == DiggingAction.FINISHED_DIGGING && shouldModifyPackets()) {
                blockBreak.cancel();
            }
            return;
        }
        if (blockBreak.action == DiggingAction.CANCELLED_DIGGING) {
            // Looking back at the same block can resume mining without another START.
            awaitingSwing = true;
            startBreak = System.currentTimeMillis();
            maximumBlockDamage = 0;
            return;
        }
        if (blockBreak.action != DiggingAction.FINISHED_DIGGING) return;
        StateType finishedType = observedType(blockBreak.block);
        if (finishedType.isAir()) return;
        if (finishedType == target.clientType) {
            scoreFinish(blockBreak);
        } else {
            // Vanilla continues at the same position across a server replacement. The old block's
            // timing cannot describe that finish, but later retries should use the replacement.
            target = new Target(blockBreak.position, blockBreak.block.getGlobalId(), finishedType);
        }
        lastFinishBreak = System.currentTimeMillis();
        maximumBlockDamage = 0;
        // Since 1.14.4 a restored block at the same position can be mined again without another START.
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14_4)) {
            // also set start time because the breaking netcode is fucked on 1.14.4+
            startBreak = lastFinishBreak;
            awaitingSwing = false;
        } else {
            clearTarget();
        }
    }

    private void scoreFinish(BlockBreak blockBreak) {
        maximumBlockDamage = Math.max(maximumBlockDamage, currentDamage());
        double predictedTime = Math.ceil(1 / maximumBlockDamage) * 50;
        double realTime = System.currentTimeMillis() - startBreak;
        double diff = predictedTime - realTime;

        clampBalance();

        if (diff < 25) {  // Reduce buffer if "close enough"
            blockBreakBalance *= 0.9;
        } else { // Otherwise, increase buffer
            blockBreakBalance += diff;
        }

        if (blockBreakBalance > breakThreshold) {
            int type = VerboseCodecs.block(blockBreak.block.getType(), player.getClientVersion());
            if (flag(V.write(verbose()).bool(false).ulong(0).f64(diff).f64(blockBreakBalance).sint(type)) && shouldModifyPackets()) {
                blockBreak.cancel();
            }
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        // Find the most optimal block damage using the animation packet, which is sent at least once a tick when breaking blocks
        // On 1.8 clients, via screws with this packet meaning we must fall back to the 1.8 idle flying packet
        //
        // listen for flying packets because some block breaks can happen before the next animation (somehow???), causing onGround desync
        if (target == null) return;
        boolean animation = isAnimation(event.getPacketType());
        boolean supportsAnimation = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9);
        if (awaitingSwing && supportsAnimation && !animation) return;
        if ((WrapperPlayClientPlayerFlying.isFlying(event.getPacketType()) || supportsAnimation && animation)
                && observedType(player.compensatedWorld.getBlock(target.position)) == target.clientType) {
            if (awaitingSwing && supportsAnimation) {
                // Exclude idle look-away time after cancellation in the wall-clock timing model.
                startBreak = System.currentTimeMillis() - 50;
            }
            awaitingSwing = false;
            maximumBlockDamage = Math.max(maximumBlockDamage, currentDamage());
        }
    }

    private void clearTarget() {
        target = null;
        awaitingSwing = false;
        maximumBlockDamage = 0;
    }

    private StateType observedType(WrappedBlockState state) {
        return state.getGlobalId() == target.serverStateId ? target.clientType : player.getClientMiningBlockType(state);
    }

    private double currentDamage() {
        return BlockBreakSpeed.getBlockDamage(player, player.inventory.getHeldItem(), target.clientType);
    }

    private void clampBalance() {
        double breakBalance = Math.max(breakThreshold, player.getTransactionPing());
        double delayBalance = Math.max(delayThreshold, player.getTransactionPing());
        blockBreakBalance = GrimMath.clamp(blockBreakBalance, -breakBalance, breakBalance); // Clamp not Math.max in case other logic changes
        blockDelayBalance = GrimMath.clamp(blockDelayBalance, -delayBalance, delayBalance);
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        breakThreshold = config.getDoubleElse(getConfigName() + ".break-threshold", 1000);
        delayThreshold = config.getDoubleElse(getConfigName() + ".delay-threshold", 1000);
    }
}
