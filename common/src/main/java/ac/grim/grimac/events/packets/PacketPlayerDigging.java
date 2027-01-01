package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.platform.api.player.PlatformInventory;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.item.ItemBehaviour;
import ac.grim.grimac.utils.item.ItemBehaviourRegistry;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.enchantment.type.EnchantmentTypes;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientHeldItemChange;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUseItem;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

public class PacketPlayerDigging extends PacketListenerAbstract {

    public PacketPlayerDigging() {
        super(PacketListenerPriority.LOW);
    }

    private static final boolean SERVER_HAS_OFFHAND = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9);
    private static final boolean SERVER_HAS_SPECTATOR = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_8);
    // TridentItem#releaseUsing does nothing before the trident has been in use for this many ticks
    private static final int TRIDENT_USE_TICKS = 10;

    public static void handleUseItem(@NotNull GrimPlayer player, @NotNull InteractionHand hand) {
        ItemStack item = player.inventory.getItemInHand(hand);
        player.packetStateData.ticksUntilUseReset = 0;
        player.packetStateData.mayHaveStoppedUsing = player.lastTransactionReceived.get() < player.packetStateData.heldItemUpdateTransaction;
        player.packetStateData.lastUseItem.onUseItem(hand == InteractionHand.MAIN_HAND, item == null ? ItemTypes.AIR : item.getType());

        if (item == null) {
            player.packetStateData.setSlowedByUsingItem(false);
            return;
        }

        if (player.checkManager.getCompensatedCooldown().hasItem(item)) {
            boolean valid = !player.packetStateData.isSlowedByUsingItem() || player.packetStateData.getItemInUseHand() == hand;
            if (valid) player.packetStateData.setSlowedByUsingItem(false); // resync, not required
            return; // The player has a cooldown, and therefore cannot use this item!
        }

        final ItemType material = item.getType();
        final ItemBehaviour itemBehaviour = ItemBehaviourRegistry.getItemBehaviour(player, material);

        if (itemBehaviour.canUse(item, player.compensatedWorld, player, hand)) {
            player.packetStateData.slowedByUsingItemTransaction = player.lastTransactionReceived.get();
            player.packetStateData.setSlowedByUsingItem(true);
            player.packetStateData.setItemInUseHand(hand);

            if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8)) {
                player.packetStateData.remainingItemUsageTicks = getLegacyItemUseTicks(item);
            }
        }
    }

    @Contract(pure = true)
    private static int getLegacyItemUseTicks(ItemStack itemStack) {
        ItemType material = itemStack.getType();

        if (material == ItemTypes.BOW || material.hasAttribute(ItemTypes.ItemAttribute.SWORD)) return 72000;

        if (material.hasAttribute(ItemTypes.ItemAttribute.EDIBLE)
                || material == ItemTypes.POTION
                || material == ItemTypes.MILK_BUCKET) {
            return 32;
        }

        return 0;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging dig = new WrapperPlayClientPlayerDigging(event);
            if (dig.getAction() == DiggingAction.CANCEL_USE_ITEM) {
                final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
                if (player == null) return;

                player.packetStateData.setSlowedByUsingItem(false);
                player.packetStateData.slowedByUsingItemTransaction = player.lastTransactionReceived.get();
                return;
            }

            if (dig.getAction() != DiggingAction.RELEASE_USE_ITEM) return;

            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            boolean wasUsingItem = player.packetStateData.isSlowedByUsingItem();
            player.packetStateData.setSlowedByUsingItem(false);
            player.packetStateData.slowedByUsingItemTransaction = player.lastTransactionReceived.get();

            if (wasUsingItem && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_13)) {
                ItemStack hand = player.inventory.getItemInHand(player.packetStateData.getItemInUseHand());

                // With no tick ends the slot the client told us of after the server's word may still be unheard
                if (!player.supportsEndTick() && !player.packetStateData.isUsingItemInOffHand()) {
                    player.packetStateData.lastUseItem.onRelease(hand.getType());
                }

                // The client only launches from a trident it has been using for 10 ticks. We count those in tick
                // ends, so a client that doesn't send them is only held to having started the use with a trident
                if (hand.getType() == ItemTypes.TRIDENT && hand.getEnchantmentLevel(EnchantmentTypes.RIPTIDE) > 0) {
                    boolean mainHand = !player.packetStateData.isUsingItemInOffHand();
                    int ticks = player.supportsEndTick() ? TRIDENT_USE_TICKS : 0;
                    if (player.packetStateData.lastUseItem.clientStarted(mainHand, ItemTypes.TRIDENT, ticks)) {
                        player.packetStateData.tryingToRiptide = true;
                        player.packetStateData.riptideUseUnproven = false;
                    } else if (player.packetStateData.lastUseItem.serverMayHaveStarted(mainHand, ItemTypes.TRIDENT, ticks)) {
                        // Only a client that went ticks without hearing the server stop the use gets here, and it looks
                        // like one that holds its answers back. Claimed, so the movement check resyncs it without a flag
                        player.packetStateData.tryingToRiptide = true;
                        player.packetStateData.riptideUseUnproven = true;
                    }
                }
            }
        } else if (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType()) || event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END) {
            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;
            // Flying packets stand in for ticks on a client with no tick end, whose ticks we don't count on
            if (player.supportsEndTick() == (event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END)) {
                player.packetStateData.lastUseItem.onTick(player.inventory.getHeldItem().getType());
            }
            if (!player.packetStateData.isSlowedByUsingItem()) return;

            if (!player.packetStateData.lastPacketWasTeleport && !player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
                boolean slotChanged = !player.packetStateData.isUsingItemInOffHand()
                        && player.packetStateData.getSlowedByUsingItemSlot() != player.packetStateData.lastSlotSelected;

                if (slotChanged) {
                    player.packetStateData.setSlowedByUsingItem(false);
                    player.checkManager.getNoSlow().didSlotChangeLastTick = true;
                }

                if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8)
                        && player.packetStateData.remainingItemUsageTicks > 0
                        && --player.packetStateData.remainingItemUsageTicks == 0) {
                    player.packetStateData.setSlowedByUsingItem(false);
                }
            }
        } else if (event.getPacketType() == PacketType.Play.Client.HELD_ITEM_CHANGE) {
            final int slot = new WrapperPlayClientHeldItemChange(event).getSlot();

            // Stop people from spamming the server with out-of-bounds exceptions
            if (slot > 8 || slot < 0) return;

            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            // TODO: do we need to do this with block breaks too?
            // Prevent issues if the player switches slots, while lagging, standing still, and is placing blocks
            CheckManagerListener.handleQueuedPlaces(player, false, 0, 0, System.currentTimeMillis());

            if (player.packetStateData.lastSlotSelected != slot) {
                if (player.isResetItemUsageOnSlotChange()) {
                    GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                            GrimAPI.INSTANCE.getGrimPlugin(),
                            player.platformPlayer,
                            () -> {
                                if (GrimAPI.INSTANCE.getItemResetHandler().getItemUsageHand(player.platformPlayer) == InteractionHand.MAIN_HAND) {
                                    GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
                                }
                            }
                    );
                }

                boolean usingInMainHand = player.packetStateData.isSlowedByUsingItem() && !player.packetStateData.isUsingItemInOffHand();
                if (usingInMainHand && player.canSkipTicks() && !player.isTickingReliablyFor(3)) {
                    player.packetStateData.setSlowedByUsingItem(false);
                }

                player.checkManager.getNoSlow().didSlotChangeLastTick = true;
            }
            player.packetStateData.lastSlotSelected = (byte) slot;
        } else if (event.getPacketType() == PacketType.Play.Client.USE_ITEM || (event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT && new WrapperPlayClientPlayerBlockPlacement(event).getFace() == BlockFace.OTHER)) {
            final GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;
            if (SERVER_HAS_SPECTATOR && player.gamemode == GameMode.SPECTATOR) return;

            final InteractionHand hand = SERVER_HAS_OFFHAND && event.getPacketType() == PacketType.Play.Client.USE_ITEM
                    ? new WrapperPlayClientUseItem(event).getHand()
                    : InteractionHand.MAIN_HAND;

            if (player.isResetItemUsageOnItemUse()) {
                GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                        GrimAPI.INSTANCE.getGrimPlugin(),
                        player.platformPlayer,
                        () -> GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer)
                );
            }

            handleUseItem(player, hand);
            // Not in the post tasks, those run before the server gets the packet, so this would be queued before the use
            player.runSafely(() -> {
                if (player.platformPlayer == null || !player.isResetItemUsageOnItemDesync()) return;

                final ItemType held = player.inventory.getItemInHand(hand).getType();
                GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                        GrimAPI.INSTANCE.getGrimPlugin(),
                        player.platformPlayer,
                        () -> {
                            if (GrimAPI.INSTANCE.getItemResetHandler().getItemUsageHand(player.platformPlayer) != hand) return;

                            final PlatformInventory inventory = player.platformPlayer.getInventory();
                            final ItemStack item = hand == InteractionHand.MAIN_HAND ? inventory.getItemInHand() : inventory.getItemInOffHand();
                            if (item.getType() != held) {
                                GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
                                player.inventory.markHandAsDesynced(hand);
                            }
                        }
                );
            });
        }
    }
}
