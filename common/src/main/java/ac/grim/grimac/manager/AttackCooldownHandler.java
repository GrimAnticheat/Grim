package ac.grim.grimac.manager;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.attribute.ValuedAttribute;
import ac.grim.grimac.utils.math.GrimMath;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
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
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;

public class AttackCooldownHandler extends GrimProcessor implements PacketReceiveListener, PacketSendListener {
    private static final double BASE_ATTACK_SPEED = 4.0;
    private static final byte KEEP_ATTRIBUTES = 1;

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
    // Works out the attack speed in an attribute packet the same way our copy of the player's attributes does
    private final ValuedAttribute sentSpeed = ValuedAttribute.ranged(Attributes.ATTACK_SPEED, BASE_ATTACK_SPEED, 0, 1024);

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
                maximum.prune(player.lastTransactionReceived.get());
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

    @Override
    public void onPacketSend(final PacketSendEvent event) {
        if (!player.supportsEndTick()) return;

        // PacketEntityReplication and PacketPlayerRespawn send a transaction right before these, so the second one
        // from now is after the packet whichever of us gets the packet first
        if (event.getPacketType() == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
            WrapperPlayServerUpdateAttributes packet = new WrapperPlayServerUpdateAttributes(event);
            if (packet.getEntityId() != player.entityID) return;
            for (WrapperPlayServerUpdateAttributes.Property property : packet.getProperties()) {
                if (Attributes.ATTACK_SPEED.equals(property.getAttribute())) {
                    speedSent(sentSpeed.with(property));
                }
            }
        } else if (event.getPacketType() == PacketType.Play.Server.RESPAWN) {
            // A respawn that doesn't keep attributes puts the client back on the base attack speed until the server
            // sends the item's again
            if ((new WrapperPlayServerRespawn(event).getKeptData() & KEEP_ATTRIBUTES) == 0) speedSent(BASE_ATTACK_SPEED);
        }
    }

    private void speedSent(double speed) {
        maximum.prune(player.lastTransactionReceived.get());
        maximum.onSpeedSent(speed, player.lastTransactionSent.get() + 2, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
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

    /**
     * The highest attack speed the client could be using right now, with attack speeds still on their way counted. Only
     * from the player's netty thread, it prunes a list the packet listeners above write to
     */
    public double getMaximumAttackSpeed() {
        return maximum.attackSpeed(player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED), player.lastTransactionReceived.get());
    }
}
