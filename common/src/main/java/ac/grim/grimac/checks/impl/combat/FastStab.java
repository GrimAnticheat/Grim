package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.attribute.ValuedAttribute;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemMinimumAttackCharge;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;

/**
 * A spear only stabs once its attack is fully charged: Minecraft#startAttack checks Player#cannotAttackWithItem(stack, 0)
 * and sends nothing if the charge is short, so a stab before that is one a vanilla client never sends. The charge is
 * counted per client tick from 1.21.11's tick end packets (see StabCharge).
 */
@CheckData(name = "FastStab", stableKey = "grim.combat.stab_before_charged", description = "Stabbed before the weapon was charged", experimental = true)
public class FastStab extends Check implements PacketReceiveListener, PacketSendListener {
    private static final Verbose V = Verbose.of("ticks={sint}, speed={f64:%.3f}, charge={f32:%.3f}/{f32:%.2f}");
    private static final boolean SERVER_HAS_SPEARS = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_11);
    private static final ItemMinimumAttackCharge NO_MINIMUM = new ItemMinimumAttackCharge(0.0F);
    private static final double BASE_ATTACK_SPEED = 4.0;
    private static final byte KEEP_ATTRIBUTES = 1;

    private final StabCharge charge = new StabCharge();
    // Works out the attack speed in an attribute packet the same way our copy of the player's attributes does
    private final ValuedAttribute sentSpeed = ValuedAttribute.ranged(Attributes.ATTACK_SPEED, BASE_ATTACK_SPEED, 0, 1024);

    public FastStab(GrimPlayer player) {
        super(player);
    }

    private boolean applies() {
        return SERVER_HAS_SPEARS && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11);
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!applies()) return;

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
        charge.prune(player.lastTransactionReceived.get());
        charge.onSpeedSent(speed, player.lastTransactionSent.get() + 2, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!applies()) return;

        PacketTypeCommon type = event.getPacketType();
        if (type == PacketType.Play.Client.CLIENT_TICK_END) {
            charge.onTickEnd();
            charge.prune(player.lastTransactionReceived.get());
        } else if (type == PacketType.Play.Client.PLAYER_LOADED) {
            charge.onLoaded();
        } else if (type == PacketType.Play.Client.ATTACK) {
            onAttack();
        } else if (type == PacketType.Play.Client.INTERACT_ENTITY) {
            if (new WrapperPlayClientInteractEntity(event).getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                onAttack();
            }
        } else if (type == PacketType.Play.Client.PLAYER_DIGGING) {
            if (new WrapperPlayClientPlayerDigging(event).getAction() == DiggingAction.STAB) {
                onStab(event);
            }
        }
    }

    private void onAttack() {
        // A 1.21.11 spectator's click goes out as an attack but doesn't reset the charge
        if (player.gamemode != GameMode.SPECTATOR) charge.onAttack();
    }

    private void onStab(PacketReceiveEvent event) {
        // Only a client holding a spear stabs, and every spear needs a full charge. So if our copy of the held item is
        // a step off from the client's, it asks for the same charge or for none
        float minimum = player.inventory.getHeldItem().getComponentOr(ComponentTypes.MINIMUM_ATTACK_CHARGE, NO_MINIMUM).getValue();
        int ticks = charge.ticks();
        double speed = charge.attackSpeed(player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED), player.lastTransactionReceived.get());
        if (StabCharge.tooEarly(minimum, ticks, speed)
                && flag(V.write(verbose()).sint(ticks).f64(speed).f32(StabCharge.charge(ticks, speed)).f32(minimum))
                && shouldModifyPackets()) {
            event.setCancelled(true);
            player.onPacketCancel();
        }
        charge.onStab();
    }
}
