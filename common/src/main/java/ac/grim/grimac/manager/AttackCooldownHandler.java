package ac.grim.grimac.manager;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.inventory.Inventory;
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
    // surely does: an attack (PacketPlayerAttack), a stab, a different item in its main hand once it has ticked with it,
    // a new player that has loaded. The client also resets after a miss and when it lets go of a half mined block,
    // which no packet tells us for sure, so this is never below the client's. It counts tick ends, so before 1.21.2
    // and until the first reset it stays at Integer.MAX_VALUE: the client could have any charge
    private int maxTicksSinceLastSwing = Integer.MAX_VALUE;
    private ItemStack stack = ItemStack.EMPTY;
    // Since we don't know when the client ticks, we call updateHeldItem() when the held item changes,
    // but that means minTicksSinceLastSwing is incremented after it gets reset. This is wrong, so we
    // compensate for that by not incrementing minTicksSinceLastSwing if updateHeldItem() was called
    // (and the held item changed) before the tick packet.
    private boolean stackChanged;
    // If the client sent a slot change since its last tick end
    private boolean slotChanged;
    // What the client surely had in its main hand on the last tick we can tell. null while we can't tell
    private ItemStack sureItem;
    // Tick ends since our copy first held a different item than that, -1 while it holds the same. Our copy has a
    // change no later than the client, so the client reset no earlier than this
    private int ticksSinceDifferent = -1;

    public AttackCooldownHandler(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (isAnimation(event.getPacketType())) {
            // FIXME: should only run when the click misses
            resetMinimum();
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
            if (packet.getAction() == DiggingAction.CANCELLED_DIGGING && packet.getBlockFace() == BlockFace.DOWN) {
                // FIXME: this could also be triggered by switching targets while looking at the bottom face of a block
                resetMinimum();
            }
        }

        // Before via, where a 1.21.2+ client's tick ends reach us on an older server too
        if (event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END && player.supportsEndTickPreVia()) {
            if (maxTicksSinceLastSwing != Integer.MAX_VALUE) ++maxTicksSinceLastSwing;
            updateMainHand();
        }
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        // The client sets its charge to 0 right after it sends a stab (Player#onAttack), and on 26.x no swing goes with
        // the stab. Not before via: FastStab reads the charge for this stab first, in its pre prediction listener
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING
                && new WrapperPlayClientPlayerDigging(event).getAction() == DiggingAction.STAB) {
            resetMinimum();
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
            stackChanged = false;
        }

        // A new LocalPlayer starts at 0 and doesn't tick until it has loaded, so both counts start over. Only 1.21.4+
        // clients send this once they have, on older ones skipping it only keeps the maximum higher
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_LOADED && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_4)) {
            resetMinimum();
            resetMaximum();
            sureItem = null;
            ticksSinceDifferent = -1;
        }
    }

    public void resetMinimum() {
        minTicksSinceLastSwing = 0;
    }

    // Player#tick resets the charge on a tick its main hand holds a different item than on the tick before, and a stab
    // sent earlier on that tick still has the last item's charge. Our copy has a change from the server before the
    // client does, and the client can miss one: an item that is back before its next tick never resets it. So the
    // maximum only takes a change at the end of a tick the client surely had the item on
    private void updateMainHand() {
        boolean slot = slotChanged;
        slotChanged = false;
        // The server's own inventory is ahead of the client's by its ping
        if (!player.inventory.isPacketInventoryActive) {
            sureItem = null;
            ticksSinceDifferent = -1;
            return;
        }

        Inventory inventory = player.inventory.inventory;
        ItemStack held = inventory.getHeldItem();
        if (ticksSinceDifferent >= 0) {
            ++ticksSinceDifferent;
        } else if (sureItem == null || isDifferentItem(sureItem, held)) {
            // The client ends the tick it resets on at 0. A hotbar key changes the slot a tick before its packet goes
            // out, the scroll wheel and every other change on the tick we see it
            ticksSinceDifferent = slot ? 1 : 0;
        }

        if (inventory.getInventoryStorage().isSlotOnClient(inventory.getSelected() + Inventory.HOTBAR_OFFSET)) {
            if (sureItem != null && isDifferentItem(sureItem, held)) {
                maxTicksSinceLastSwing = Math.min(maxTicksSinceLastSwing, ticksSinceDifferent);
            }
            sureItem = held.copy();
            ticksSinceDifferent = -1;
        }
    }

    public void resetMaximum() {
        // With no tick ends to count it back up with, it stays unknown
        if (player.supportsEndTickPreVia()) maxTicksSinceLastSwing = 0;
    }

    // called on client tick and whenever the slot gets updated
    public void updateHeldItem(boolean tick) {
        if (!tick && player.isTickingReliablyFor(3)) return;
        ItemStack held = player.inventory.getHeldItem().copy();

        if (isDifferentItem(stack, held)) {
            resetMinimum();
            stackChanged = true;
        }

        stack = held;
    }

    private static boolean isDifferentItem(ItemStack previous, ItemStack held) {
        return !(previous.isEmpty() && held.isEmpty() || previous.getType() == held.getType() && (previous.isDamageableItem() || previous.getLegacyData() == held.getLegacyData()));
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
