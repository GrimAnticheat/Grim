package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.checks.impl.combat.InvalidInteractTarget;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityHorse;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.enchantment.type.EnchantmentTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientSpectateEntity;
import org.jetbrains.annotations.NotNull;

public class PacketPlayerAttack extends PacketListenerAbstract {

    public PacketPlayerAttack() {
        super(PacketListenerPriority.LOW);
    }

    @Override
    public boolean isPreVia() {
        return true;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.INTERACT_ENTITY) {
            GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            WrapperPlayClientInteractEntity interact = new WrapperPlayClientInteractEntity(event);
            int entityId = interact.getEntityId();

            if (interact.getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                onAttack(event, player, entityId);
            } else {
                if (isInvalidEntity(event, player, entityId)) return;

                if (interact.getAction() == WrapperPlayClientInteractEntity.InteractAction.INTERACT) {
                    // Interacting with a horse in versions 1.13- will cause the client to
                    // set the player's rotation to the horse's rotation
                    if (player.compensatedEntities.getEntity(entityId) instanceof PacketEntityHorse
                            && player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_13)) {
                        player.packetStateData.horseInteractCausedForcedRotation = true;
                    }
                }
            }
        } else if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
            if (packet.getAction() != DiggingAction.STAB) return;

            GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            if (player.isResetItemUsageOnAttack()) {
                GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
            }
        } else if (event.getPacketType() == PacketType.Play.Client.ATTACK) {
            GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            WrapperPlayClientAttack packet = new WrapperPlayClientAttack(event);
            onAttack(event, player, packet.getEntityId());
        } else if (event.getPacketType() == PacketType.Play.Client.SPECTATE_ENTITY) {
            GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null || player.gamemode != GameMode.SPECTATOR) return;

            WrapperPlayClientSpectateEntity packet = new WrapperPlayClientSpectateEntity(event);
            if (!packet.hasEntityId()) return;
            onAttack(event, player, packet.getEntityId());
        }
    }

    private static void onAttack(@NotNull PacketReceiveEvent event, @NotNull GrimPlayer player, int entityId) {
        if (isInvalidEntity(event, player, entityId)) return;

        if (player.isResetItemUsageOnAttack()) {
            GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
        }

        // This is not vanilla behaviour as the attack damage attribute is marked as not synced to the client
        // However, plugins can still set this by sending an attributes packet
        if (player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_DAMAGE) <= 0) return;

        ItemStack heldItem = player.inventory.getHeldItem();
        PacketEntity entity = player.compensatedEntities.getEntity(entityId);

        if (shouldPredictAttackSlow(player, entity)) {
            int knockbackLevel = player.getClientVersion().isOlderThan(ClientVersion.V_1_21) && heldItem != null
                    ? heldItem.getEnchantmentLevel(EnchantmentTypes.KNOCKBACK)
                    : 0;
            final boolean hasNegativeKB = knockbackLevel < 0;

            final boolean isLegacyPlayer = player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8);
            // assume cooldown is full on 1.8 servers. Player#attack reads getAttackStrengthScale(0.5F)
            final boolean sufficientCooldownProgress = isLegacyPlayer || player.attackCooldown.getMinimumProgress(0.5F) > 0.9F;

            if (!isLegacyPlayer) {
                knockbackLevel = Math.max(knockbackLevel, 0);
            }

            // 1.8 players who are packet sprinting WILL get slowed
            // 1.9+ players who are packet sprinting might not, based on attack cooldown
            // Players with knockback enchantments always get slowed

            if (player.lastSprinting && !hasNegativeKB && sufficientCooldownProgress || knockbackLevel > 0) {
                if (player.minAttackSlow != Byte.MAX_VALUE) player.minAttackSlow++;
                if (player.maxAttackSlow != Byte.MAX_VALUE) player.maxAttackSlow++;

                // Players cannot slow themselves twice in one tick without a knockback sword
                if (knockbackLevel == 0) {
                    player.maxAttackSlow = player.minAttackSlow = 1;
                }

                // A sprinting client's own hit turns sprint off and, with the key still held, back on in the same tick,
                // which puts its sprint speed bonus back without sending anything. A hit on another player
                // always gets that far. A hit on anything else depends on the target and the version (on 1.8 boats,
                // minecarts, end crystals and fireballs do, primed TNT doesn't), so then we try both speeds instead
                if (player.lastSprinting && player.isSprinting && player.gamemode != GameMode.SPECTATOR) {
                    // The hit is a client tick, so it can land inside a speed update's window as well
                    player.updateSprintBonusWindows();
                    if (entity.getType() == EntityTypes.PLAYER) {
                        player.compensatedEntities.hasSprintingAttributeEnabled = true;
                        if (!player.insideSprintBonusWindow) player.sprintBonusAmbiguous = false;
                    } else if (!player.compensatedEntities.hasSprintingAttributeEnabled) {
                        // Never more than a sprinting player's own speed, and the slower one stays on offer until a
                        // clean ground movement settles which one the client has
                        player.compensatedEntities.hasSprintingAttributeEnabled = true;
                        player.sprintBonusAmbiguous = true;
                    }
                }
            } else if (!isLegacyPlayer && player.lastSprinting) {
                // 1.9+ players who have attack speed cannot slow themselves twice in one tick because their attack cooldown gets reset on swing.
                if (player.maxAttackSlow > 0
                        && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9)
                        && player.compensatedEntities.self.getAttributeValue(Attributes.ATTACK_SPEED) < 16) { // 16 is a reasonable limit
                    return;
                }

                // 1.9+ player who might have been slowed, but we can't be sure
                if (player.maxAttackSlow != Byte.MAX_VALUE) player.maxAttackSlow++;
            }
        }

        // MultiPlayerGameMode#attack resets the charge right after it sends an attack. A 1.21.11 spectator's click goes
        // out as an attack but doesn't reset it
        if (player.gamemode != GameMode.SPECTATOR) {
            player.attackCooldown.resetMinimum();
            player.attackCooldown.resetMaximum();
        }
    }

    private static boolean shouldPredictAttackSlow(@NotNull GrimPlayer player, PacketEntity entity) {
        if (entity == null) return false;

        // Hanging entities (item frames, paintings, leash knots) handle the hit themselves
        // and the client returns from the attack before it gets to the slowdown
        if (EntityTypes.isTypeInstanceOf(entity.getType(), EntityTypes.ABSTRACT_HANGING)) return false;

        // The client never slows down after hitting an interaction entity: without the response tag it returns
        // from the attack early, and with it the client-side hurt still returns false
        if (entity.getType() == EntityTypes.INTERACTION) return false;

        return !entity.isLivingEntity || entity.getType() == EntityTypes.PLAYER
                || entity.getType() == EntityTypes.ENDER_DRAGON && player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2);
    }

    private static boolean isInvalidEntity(@NotNull PacketReceiveEvent event, @NotNull GrimPlayer player, int entityId) {
        // The entity does not exist
        if (!player.compensatedEntities.entityMap.containsKey(entityId) && !player.compensatedEntities.serverPositionsMap.containsKey(entityId)
                // the list of entities used to raytrace isn't the same as the list of entities in the world in pre-1.14 (wtf mojang)
                && (!player.compensatedEntities.entitiesRemovedThisTick.contains(entityId) || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14))) {
            final InvalidInteractTarget check = player.checkManager.get(InvalidInteractTarget.class);
            if (check.flag("entityId=" + entityId) && check.shouldModifyPackets()) {
                event.setCancelled(true);
                player.onPacketCancel();
            }
            return true;
        }
        return false;
    }
}
