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
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.jetbrains.annotations.NotNull;

public class AttackCooldownHandler extends GrimProcessor implements PreViaPacketReceiveListener, PacketReceiveListener {
    // Resets on every swing and held item change, so it runs low, which is what the attack slowdown needs
    private int minTicksSinceLastSwing;
    // The client's own count (Player#attackStrengthTicker) as far as its packets show it. It only resets where the client
    // surely does: an attack (PacketPlayerAttack), a stab, a slot change to a different item, a new player that has loaded.
    // The client also resets after a miss, when it lets go of a half mined block and when the item in its slot turns into
    // a different one, which no packet tells us for sure, so this is never below the client's. It counts tick ends, so
    // before 1.21.2 and until the first reset it stays at Integer.MAX_VALUE: the client could have any charge
    private int maxTicksSinceLastSwing = Integer.MAX_VALUE;
    private ItemStack stack = ItemStack.EMPTY;
    // Since we don't know when the client ticks, we call updateHeldItem() when the held item changes,
    // but that means minTicksSinceLastSwing is incremented after it gets reset. This is wrong, so we
    // compensate for that by not incrementing minTicksSinceLastSwing if updateHeldItem() was called
    // (and the held item changed) before the tick packet.
    private boolean stackChanged;
    // If the client sent a slot change since its last tick
    private boolean slotChanged;

    public AttackCooldownHandler(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (isAnimation(event.getPacketType())) {
            // FIXME: should only run when the click misses
            reset();
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
            if (packet.getAction() == DiggingAction.CANCELLED_DIGGING && packet.getBlockFace() == BlockFace.DOWN) {
                // FIXME: this could also be triggered by switching targets while looking at the bottom face of a block
                reset();
            }
        }

        // Before via, where a 1.21.2+ client's tick ends reach us on an older server too
        if (event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END && player.supportsEndTickPreVia()
                && maxTicksSinceLastSwing != Integer.MAX_VALUE) {
            ++maxTicksSinceLastSwing;
        }
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        // The client sets its charge to 0 right after it sends a stab (Player#onAttack), and on 26.x no swing goes with
        // the stab. Not before via: FastStab reads the charge for this stab first, in its pre prediction listener
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING
                && new WrapperPlayClientPlayerDigging(event).getAction() == DiggingAction.STAB) {
            reset();
            resetMaximum();
        }

        if (event.getPacketType() == PacketType.Play.Client.HELD_ITEM_CHANGE) {
            slotChanged = true;
        }

        if (isTickPacket(event.getPacketType())) {
            if (!stackChanged) {
                ++minTicksSinceLastSwing;
            }
            updateHeldItem(true);
            // Player#tick resets the charge once the main hand holds a different item. The slot change goes out on that
            // same tick (scroll wheel, or a click behind it) or on the next one (hotbar key), so the client ends this
            // tick at 0 or 1. Not on the slot change itself, a stab right behind it still has the last item's charge
            if (stackChanged && slotChanged && player.supportsEndTickPreVia()) {
                // A movement packet gets here ahead of its tick end, which still adds 1
                boolean beforeTickEnd = player.supportsEndTick() && event.getPacketType() != PacketType.Play.Client.CLIENT_TICK_END;
                maxTicksSinceLastSwing = Math.min(maxTicksSinceLastSwing, beforeTickEnd ? 0 : 1);
            }
            stackChanged = false;
            slotChanged = false;
        }

        // A new LocalPlayer starts at 0 and doesn't tick until it has loaded, so both counts start over. Only 1.21.4+
        // clients send this once they have, on older ones skipping it only keeps the maximum higher
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_LOADED && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_4)) {
            reset();
            resetMaximum();
        }
    }

    public void reset() {
        minTicksSinceLastSwing = 0;
    }

    public void resetMaximum() {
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

    /** Player#getAttackStrengthScale(partialTick) on the lowest count the client could have */
    public float getMinimumProgress(float partialTick) {
        return progress(minTicksSinceLastSwing, partialTick, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
    }

    /** Player#getAttackStrengthScale(partialTick) on the highest count the client could have */
    public float getMaximumProgress(float partialTick) {
        return progress(maxTicksSinceLastSwing, partialTick, player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED));
    }

    /** Player#getAttackStrengthScale(partialTick), in the client's float math */
    public static float progress(int ticks, float partialTick, double attackSpeed) {
        return GrimMath.clamp((ticks + partialTick) / (float) (1d / attackSpeed * 20.0D), 0, 1);
    }
}
