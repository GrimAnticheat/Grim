package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PrePredictionPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemMinimumAttackCharge;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;

/**
 * A spear only stabs once its attack is fully charged: Minecraft#startAttack checks Player#cannotAttackWithItem(stack, 0)
 * and sends nothing if the charge is short, so a stab before that is one a vanilla client never sends. The charge is
 * AttackCooldownHandler's maximum, which is never below the client's.
 */
@CheckData(name = "FastStab", stableKey = "grim.combat.stab_before_charged", description = "Stabbed before the weapon was charged", experimental = true)
public class FastStab extends Check implements PrePredictionPacketReceiveListener {
    private static final Verbose V = Verbose.of("charge={f32:%.3f}, minimum={f32:%.2f}");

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
        // a step off from the client's, it asks for the same charge or has none to ask for
        ItemMinimumAttackCharge minimum = player.inventory.getHeldItem().getComponentOr(ComponentTypes.MINIMUM_ATTACK_CHARGE, null);
        if (minimum == null) return;

        // Minecraft#startAttack only stabs if Player#cannotAttackWithItem(stack, 0) lets it, which adds that 0 to the ticks
        float charge = player.attackCooldown.getMaximumProgress(0);
        if (charge < minimum.getValue() && flag(V.write(verbose()).f32(charge).f32(minimum.getValue())) && shouldModifyPackets()) {
            event.setCancelled(true);
            player.onPacketCancel();
        }
    }
}
