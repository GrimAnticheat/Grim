package ac.grim.grimac.manager;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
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

public class AttackCooldownHandler extends GrimProcessor implements PreViaPacketReceiveListener, PacketReceiveListener {
    // Resets on every swing and held item change, so it runs low, which is what the attack slowdown needs
    private int minTicksSinceLastSwing;
    // The client's own count (Player#attackStrengthTicker) as far as its packets show it. It only resets where the client
    // surely does: an attack, a stab, a new player that has loaded. The client also resets after a miss, when it lets go
    // of a half mined block and when its main hand changes item, which no packet tells us for sure, so this is never
    // below the client's. It counts tick ends, so before 1.21.2 and until the first reset it stays at
    // Integer.MAX_VALUE: the client could have any charge
    private int maxTicksSinceLastSwing = Integer.MAX_VALUE;
    private ItemStack stack = ItemStack.EMPTY;
    // Since we don't know when the client ticks, we call updateHeldItem() when the held item changes,
    // but that means minTicksSinceLastSwing is incremented after it gets reset. This is wrong, so we
    // compensate for that by not incrementing minTicksSinceLastSwing if updateHeldItem() was called
    // (and the held item changed) before the tick packet.
    private boolean stackChanged;

    public AttackCooldownHandler(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(final PacketReceiveEvent event) {
        // Before via, where a 1.21.2+ client's tick ends reach us on an older server too
        if (event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END && player.supportsEndTickPreVia()
                && maxTicksSinceLastSwing != Integer.MAX_VALUE) {
            ++maxTicksSinceLastSwing;
        }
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
                resetMaximum();
            }
        }

        if (isTickPacket(event.getPacketType())) {
            if (!stackChanged) {
                ++minTicksSinceLastSwing;
            }
            updateHeldItem(true);
            stackChanged = false;
        }

        if (player.supportsEndTickPreVia()) {
            PacketTypeCommon type = event.getPacketType();
            if (type == PacketType.Play.Client.PLAYER_LOADED) {
                // A new LocalPlayer starts at 0 and doesn't tick until it has loaded. Only 1.21.4+ clients send this
                // once they have, on older ones skipping it only keeps the count higher
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_4)) resetMaximum();
            } else if (type == PacketType.Play.Client.ATTACK || type == PacketType.Play.Client.INTERACT_ENTITY
                    && new WrapperPlayClientInteractEntity(event).getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                // MultiPlayerGameMode#attack resets the charge right after it sends an attack. A 1.21.11 spectator's
                // click goes out as an attack but doesn't reset it
                if (player.gamemode != GameMode.SPECTATOR) resetMaximum();
            }
        }
    }

    public void reset() {
        minTicksSinceLastSwing = 0;
    }

    private void resetMaximum() {
        // With no tick ends to count it back up with, it stays unknown
        if (player.supportsEndTickPreVia()) maxTicksSinceLastSwing = 0;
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
        return progress(minTicksSinceLastSwing + 0.5F, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
    }

    /**
     * At the start of the client's tick, where it decides if it may attack or stab (Player#cannotAttackWithItem(stack, 0)):
     * no half tick on top, unlike the minimum
     */
    public float getMaximumProgress() {
        return progress(maxTicksSinceLastSwing, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
    }

    /** Player#getAttackStrengthScale: the ticks since the charge was reset over the attack delay, in the client's float math */
    public static float progress(float ticks, double attackSpeed) {
        return GrimMath.clamp(ticks / (float) (1d / attackSpeed * 20.0D), 0, 1);
    }
}
