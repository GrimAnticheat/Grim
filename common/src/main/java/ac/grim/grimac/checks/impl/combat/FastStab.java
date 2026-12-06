package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PrePredictionPacketReceiveListener;
import ac.grim.grimac.manager.MaximumAttackCharge;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemMinimumAttackCharge;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;

/**
 * A spear only stabs once its attack is fully charged: Minecraft#startAttack checks Player#cannotAttackWithItem(stack, 0)
 * and sends nothing if the charge is short, so a stab before that is one a vanilla client never sends. The charge is
 * AttackCooldownHandler's count that never goes below the client's (see MaximumAttackCharge).
 */
@CheckData(name = "FastStab", stableKey = "grim.combat.stab_before_charged", description = "Stabbed before the weapon was charged", experimental = true)
public class FastStab extends Check implements PrePredictionPacketReceiveListener {
    private static final Verbose V = Verbose.of("ticks={sint}, speed={f64:%.3f}, charge={f32:%.3f}/{f32:%.2f}");
    private static final ItemMinimumAttackCharge NO_MINIMUM = new ItemMinimumAttackCharge(0.0F);

    public FastStab(GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        // spears and the stab came in 1.21.11
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)
                && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_11);
    }

    // Pre prediction listeners run before AttackCooldownHandler, which resets the charge for this stab
    @Override
    public void onPrePredictionPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_DIGGING) return;
        if (new WrapperPlayClientPlayerDigging(event).getAction() != DiggingAction.STAB) return;

        // Only a client holding a spear stabs, and every spear needs a full charge. So if our copy of the held item is
        // a step off from the client's, it asks for the same charge or for none
        float minimum = player.inventory.getHeldItem().getComponentOr(ComponentTypes.MINIMUM_ATTACK_CHARGE, NO_MINIMUM).getValue();
        int ticks = player.attackCooldown.getMaximumTicks();
        double speed = player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED);
        if (MaximumAttackCharge.tooEarly(minimum, ticks, speed)
                && flag(V.write(verbose()).sint(ticks).f64(speed).f32(MaximumAttackCharge.charge(ticks, speed)).f32(minimum))
                && shouldModifyPackets()) {
            event.setCancelled(true);
            player.onPacketCancel();
        }
    }
}
