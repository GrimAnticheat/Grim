package ac.grim.grimac.manager;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.math.GrimMath;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;

public class AttackCooldownHandler extends GrimProcessor implements PacketReceiveListener {
    private int ticksSinceLastSwing;
    private ItemStack stack = ItemStack.EMPTY;
    // Since we don't know when the client ticks, we call updateHeldItem() when the held item changes,
    // but that means ticksSinceLastSwing is incremented after it gets reset. This is wrong, so we
    // compensate for that by not incrementing ticksSinceLastSwing if updateHeldItem() was called
    // (and the held item changed) before the tick packet.
    private boolean stackChanged;
    // ticksSinceLastSwing resets on every swing and held item change, so it runs low, which is what the attack slowdown
    // needs. A check that flags needs a count that never goes below the client's, so this one only resets where the
    // client surely does. It needs the tick end packet, so it stays unknown (always charged) before 1.21.2
    private final MaximumAttackCharge maximum = new MaximumAttackCharge();

    public AttackCooldownHandler(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(final PacketReceiveEvent event) {
        if (isAnimation(event.getPacketType())) {
            // FIXME: should only run when the click misses
            reset();
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
            if (packet.getAction() == DiggingAction.CANCELLED_DIGGING && packet.getBlockFace() == BlockFace.DOWN) {
                // FIXME: this could also be triggered by switching targets while looking at the bottom face of a block
                reset();
            } else if (packet.getAction() == DiggingAction.STAB) {
                // The client sets its charge to 0 right after it sends a stab (Player#onAttack), and on 26.x no swing
                // goes with the stab. FastStab reads the charge for this stab before here, in its pre prediction listener
                reset();
                if (player.supportsEndTick()) maximum.onStab();
            }
        }

        if (isTickPacket(event.getPacketType())) {
            if (!stackChanged) {
                ++ticksSinceLastSwing;
            }
            updateHeldItem(true);
            stackChanged = false;
        }

        if (player.supportsEndTick()) {
            PacketTypeCommon type = event.getPacketType();
            if (type == PacketType.Play.Client.CLIENT_TICK_END) {
                maximum.onTickEnd();
            } else if (type == PacketType.Play.Client.PLAYER_LOADED) {
                // Only 1.21.4+ clients send this once they've loaded. On older ones skipping it only keeps the count higher
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_4)) maximum.onLoaded();
            } else if (type == PacketType.Play.Client.ATTACK || type == PacketType.Play.Client.INTERACT_ENTITY
                    && new WrapperPlayClientInteractEntity(event).getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                // A 1.21.11 spectator's click goes out as an attack but doesn't reset the charge
                if (player.gamemode != GameMode.SPECTATOR) maximum.onAttack();
            }
        }
    }

    public void reset() {
        ticksSinceLastSwing = 0;
    }

    // called on client tick and whenever the slot gets updated
    public void updateHeldItem(boolean tick) {
        if (!tick && player.supportsEndTick()) return;
        ItemStack held = player.inventory.getHeldItem().copy();

        if (!(stack.isEmpty() && held.isEmpty() || stack.getType() == held.getType() && (stack.isDamageableItem() || stack.getLegacyData() == held.getLegacyData()))) {
            reset();
            stackChanged = true;
        }

        stack = held;
    }

    public float getMinimumProgress() {
        return GrimMath.clamp(((float) ticksSinceLastSwing + 0.5F) / (float) (1d / player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED) * 20.0D), 0, 1);
    }

    /** The most ticks the client can have counted since it last reset its charge, never fewer than it has */
    public int getMaximumTicks() {
        return maximum.ticks();
    }
}
