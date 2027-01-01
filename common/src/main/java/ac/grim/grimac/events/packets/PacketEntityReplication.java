package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PacketSendListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.data.SprintingState;
import ac.grim.grimac.utils.data.TrackerData;
import ac.grim.grimac.utils.data.interpolation.EntityMovementTransaction;
import ac.grim.grimac.utils.data.packetentity.DashableEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityHook;
import ac.grim.grimac.utils.data.packetentity.PacketEntityShulker;
import ac.grim.grimac.utils.enums.Pose;
import ac.grim.grimac.utils.nmsutil.EntityMetadataPoseUtil;
import ac.grim.grimac.utils.nmsutil.WatchableIndexUtil;
import ac.grim.grimac.utils.viaversion.ViaMovementTranslator;
import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.vector.positionpath.LinearPositionPath;
import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.LinearVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAttachEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfo;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRemoveEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnLivingEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPainting;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class PacketEntityReplication extends GrimProcessor implements PacketReceiveListener, PacketSendListener {

    private final AtomicBoolean hasSentPreWavePacket = new AtomicBoolean(true);
    // Shulkers the server has told this player have no AI
    private final Set<Integer> noAiShulkers = ConcurrentHashMap.newKeySet();

    // Let's imagine the player is on a boat.
    // The player breaks this boat
    // If we were to despawn the boat without an extra transaction, then the boat would disappear before
    // it disappeared on the client side, creating a ghost boat to flag checks with
    //
    // If we were to despawn the tick after, spawning must occur the transaction before to stop the same exact
    // problem with ghost boats in reverse.
    //
    // Therefore, we despawn the transaction after, and spawn the tick before.
    //
    // If we despawn then spawn an entity in the same transaction, then this solution would despawn the new entity
    // instead of the old entity, so we wouldn't see the boat at all
    //
    // Therefore, if the server sends a despawn and then a spawn in the same transaction for the same entity,
    // We should simply add a transaction (which will clear this list!)
    //
    // Another valid solution is to simply spam more transactions, but let's not waste bandwidth.
    private final List<Integer> despawnedEntitiesThisTransaction = new ArrayList<>();

    // Maximum ping when a firework boost is removed from the player.
    private int maxFireworkBoostPing = 1000;

    public PacketEntityReplication(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        // Teleports don't interpolate, duplicate 1.17 packets don't interpolate
        if (!isTickPacket(event.getPacketType())) return;
        player.compensatedEntities.entitiesRemovedThisTick.clear();
        boolean isTickingReliably = player.isTickingReliablyFor(3);

        PacketEntity playerVehicle = player.compensatedEntities.self.getRiding();
        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if (entity == playerVehicle && !player.vehicleData.lastDummy) {
                // The player has this as their vehicle, so they aren't interpolating it.
                // And it isn't a dummy position
                entity.setPositionRaw(player, entity.getPossibleLocationBoxes());
            } else {
                entity.onMovement(isTickingReliably);
            }
        }

        if (player.vehicleData.camelSprintingState == SprintingState.STOPPING) {
            player.vehicleData.camelSprintingState = SprintingState.STOPPED;
        } else if (player.vehicleData.camelSprintingState == SprintingState.STOPPED && player.isSprinting) { // For sprint desyncs
            player.vehicleData.camelSprintingState = SprintingState.STARTED;
        }
    }

    @Override
    public void onPacketSend(@NotNull PacketSendEvent event) {
        // ensure grim is the one that sent the transaction
        if ((event.getPacketType() == PacketType.Play.Server.PING || event.getPacketType() == PacketType.Play.Server.WINDOW_CONFIRMATION) && player.packetStateData.lastServerTransWasValid) {
            despawnedEntitiesThisTransaction.clear();
        } else if (event.getPacketType() == PacketType.Play.Server.SPAWN_LIVING_ENTITY) {
            WrapperPlayServerSpawnLivingEntity packetOutEntity = new WrapperPlayServerSpawnLivingEntity(event);
            addEntity(packetOutEntity.getEntityId(), packetOutEntity.getEntityUUID(), packetOutEntity.getEntityType(), packetOutEntity.getPosition(), packetOutEntity.getYaw(), packetOutEntity.getPitch(), packetOutEntity.getEntityMetadata(), 0);
            if (packetOutEntity.getEntityType() == EntityTypes.SHULKER) closeShulkerBracket(event);
        } else if (event.getPacketType() == PacketType.Play.Server.SPAWN_ENTITY) {
            WrapperPlayServerSpawnEntity packetOutEntity = new WrapperPlayServerSpawnEntity(event);
            addEntity(packetOutEntity.getEntityId(), packetOutEntity.getUUID().orElse(null), packetOutEntity.getEntityType(), packetOutEntity.getPosition(), packetOutEntity.getYaw(), packetOutEntity.getPitch(), null, packetOutEntity.getData());
            if (packetOutEntity.getEntityType() == EntityTypes.SHULKER) closeShulkerBracket(event);
        } else if (event.getPacketType() == PacketType.Play.Server.SPAWN_PLAYER) {
            WrapperPlayServerSpawnPlayer packetOutEntity = new WrapperPlayServerSpawnPlayer(event);
            addEntity(packetOutEntity.getEntityId(), packetOutEntity.getUUID(), EntityTypes.PLAYER, packetOutEntity.getPosition(), packetOutEntity.getYaw(), packetOutEntity.getPitch(), packetOutEntity.getEntityMetadata(), 0);
        } else if (event.getPacketType() == PacketType.Play.Server.SPAWN_PAINTING) {
            WrapperPlayServerSpawnPainting packetOutEntity = new WrapperPlayServerSpawnPainting(event);
            addEntity(packetOutEntity.getEntityId(), packetOutEntity.getUUID(), EntityTypes.PAINTING, packetOutEntity.getPosition().toVector3d(), 0, 0f, null, packetOutEntity.getDirection().getHorizontalIndex());
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            WrapperPlayServerEntityRelativeMove move = new WrapperPlayServerEntityRelativeMove(event);
            double deltaX = move.getDeltaX();
            double deltaY = move.getDeltaY();
            double deltaZ = move.getDeltaZ();
            VecDelta delta = null;

            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
                delta = ViaMovementTranslator.convert(player.getClientVersion(), move.getServerVersion(), trackedEntityType(move.getEntityId()), move.getDelta());
            } else if (move.getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_3)) {
                LinearVecDelta legacyDelta = ViaMovementTranslator.modernToLegacy(move.getDelta());
                deltaX = legacyDelta.dx();
                deltaY = legacyDelta.dy();
                deltaZ = legacyDelta.dz();
            }

            handleMoveEntity(event, move.getEntityId(), deltaX, deltaY, deltaZ, null, null, true, true, delta, null);
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            WrapperPlayServerEntityRelativeMoveAndRotation move = new WrapperPlayServerEntityRelativeMoveAndRotation(event);
            double deltaX = move.getDeltaX();
            double deltaY = move.getDeltaY();
            double deltaZ = move.getDeltaZ();
            VecDelta delta = null;

            float rotationScale = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3) ? 1F : 0.7111111F;
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
                delta = ViaMovementTranslator.convert(player.getClientVersion(), move.getServerVersion(), trackedEntityType(move.getEntityId()), move.getDelta());
            } else if (move.getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_3)) {
                LinearVecDelta legacyDelta = ViaMovementTranslator.modernToLegacy(move.getDelta());
                deltaX = legacyDelta.dx();
                deltaY = legacyDelta.dy();
                deltaZ = legacyDelta.dz();
            }

            handleMoveEntity(event, move.getEntityId(), deltaX, deltaY, deltaZ, move.getYaw() * rotationScale, move.getPitch() * rotationScale, true, true, delta, null);
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_TELEPORT) {
            WrapperPlayServerEntityTeleport move = new WrapperPlayServerEntityTeleport(event);
            Vector3d pos = move.getPosition();
            PositionPath path = null;
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
                // ViaVersion sends the teleports of servers older than 1.21.2 as position syncs, which 26.3 makes stepped
                path = move.getServerVersion().isOlderThan(ServerVersion.V_1_21_2)
                        ? ViaMovementTranslator.convert(player.getClientVersion(), move.getServerVersion(), trackedEntityType(move.getEntityId()), new LinearPositionPath(pos))
                        : new LinearPositionPath(pos);
            }
            handleMoveEntity(event, move.getEntityId(), pos.getX(), pos.getY(), pos.getZ(), move.getYaw(), move.getPitch(), false, true, null, path);
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            // ENTITY_TELEPORT but without relative flags
            WrapperPlayServerEntityPositionSync move = new WrapperPlayServerEntityPositionSync(event);
            final Vector3d pos;
            PositionPath path = null;
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
                path = ViaMovementTranslator.convert(player.getClientVersion(), move.getServerVersion(), trackedEntityType(move.getId()), move.getPosition());
                pos = path.getEndPosition();
            } else if (move.getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_3)) {
                pos = ViaMovementTranslator.modernToLegacy(move.getPosition()).getEndPosition();
            } else {
                pos = move.getValues().getPosition();
            }

            handleMoveEntity(event, move.getId(), pos.getX(), pos.getY(), pos.getZ(), move.getYRot(), move.getXRot(), false, true, null, path);
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_ROTATION) { // Affects interpolation
            WrapperPlayServerEntityRotation move = new WrapperPlayServerEntityRotation(event);
            float rotationScale = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3) ? 1F : 0.7111111F;
            handleMoveEntity(event, move.getEntityId(), 0, 0, 0, move.getYaw() * rotationScale, move.getPitch() * rotationScale, true, false, null, null);
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_METADATA) {
            WrapperPlayServerEntityMetadata entityMetadata = new WrapperPlayServerEntityMetadata(event);
            schedulePoseTransition(entityMetadata, event);
            final boolean shulker = isShulker(entityMetadata.getEntityId()); // its lid and AI flag change what the player collides with
            if (shulker && isBoxShulkerMetadata(entityMetadata)) bracketShulkerPacket(event);
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.compensatedEntities.updateEntityMetadata(entityMetadata.getEntityId(), entityMetadata.getEntityMetadata()));
            if (shulker) trackShulkerMetadata(entityMetadata.getEntityId(), player.lastTransactionSent.get());
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            WrapperPlayServerEntityEquipment equipment = new WrapperPlayServerEntityEquipment(event);
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.compensatedEntities.updateEntityEquipment(equipment.getEntityId(), equipment.getEquipment()));
        }

        // 1.19.3+
        else if (event.getPacketType() == PacketType.Play.Server.PLAYER_INFO_UPDATE) {
            WrapperPlayServerPlayerInfoUpdate info = new WrapperPlayServerPlayerInfoUpdate(event);
            if (info.getActions().contains(WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER)) {
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                    for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry : info.getEntries()) {
                        final UserProfile gameProfile = entry.getGameProfile();
                        final UUID uuid = gameProfile.getUUID();
                        player.compensatedEntities.profiles.put(uuid, gameProfile);
                    }
                });
            }
        } else if (event.getPacketType() == PacketType.Play.Server.PLAYER_INFO_REMOVE) {
            WrapperPlayServerPlayerInfoRemove remove = new WrapperPlayServerPlayerInfoRemove(event);
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> remove.getProfileIds().forEach(player.compensatedEntities.profiles::remove));
        } else if (event.getPacketType() == PacketType.Play.Server.PLAYER_INFO) {
            WrapperPlayServerPlayerInfo info = new WrapperPlayServerPlayerInfo(event);
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                if (info.getAction() == WrapperPlayServerPlayerInfo.Action.ADD_PLAYER) {
                    for (WrapperPlayServerPlayerInfo.PlayerData entry : info.getPlayerDataList()) {
                        final UserProfile gameProfile = entry.getUserProfile();
                        final UUID uuid = gameProfile.getUUID();
                        player.compensatedEntities.profiles.put(uuid, gameProfile);
                    }
                } else if (info.getAction() == WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER) {
                    info.getPlayerDataList().forEach(profile -> player.compensatedEntities.profiles.remove(profile.getUserProfile().getUUID()));
                }
            });
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_EFFECT) {
            WrapperPlayServerEntityEffect effect = new WrapperPlayServerEntityEffect(event);

            PotionType type = effect.getPotionType();

            // ViaVersion tries faking levitation effects and fails badly lol, flagging the anticheat
            // Block other effects just in case ViaVersion gets any ideas
            //
            // Set to 24 so ViaVersion blocks it
            // 24 is the levitation effect
            if (player.getClientVersion().isOlderThan(ClientVersion.V_1_9) && ViaVersionUtil.isAvailable && type.getId(player.getClientVersion()) > 23) {
                event.setCancelled(true);
                return;
            }

            // ViaVersion dolphin's grace also messes us up, set it to a potion effect that doesn't exist on 1.12
            // Effect 31 is bad omen
            if (player.getClientVersion().isOlderThan(ClientVersion.V_1_13) && ViaVersionUtil.isAvailable && type.getId(player.getClientVersion()) == 30) {
                event.setCancelled(true);
                return;
            }

            if (isDirectlyAffectingPlayer(player, effect.getEntityId())) player.sendTransaction();

            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                PacketEntity entity = player.compensatedEntities.getEntity(effect.getEntityId());
                if (entity == null) return;

                entity.addPotionEffect(type, effect.getEffectAmplifier());
            });
        } else if (event.getPacketType() == PacketType.Play.Server.REMOVE_ENTITY_EFFECT) {
            WrapperPlayServerRemoveEntityEffect effect = new WrapperPlayServerRemoveEntityEffect(event);

            if (isDirectlyAffectingPlayer(player, effect.getEntityId())) player.sendTransaction();

            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                PacketEntity entity = player.compensatedEntities.getEntity(effect.getEntityId());
                if (entity == null) return;

                entity.removePotionEffect(effect.getPotionType());
            });
        } else if (event.getPacketType() == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
            WrapperPlayServerUpdateAttributes attributes = new WrapperPlayServerUpdateAttributes(event);

            int entityID = attributes.getEntityId();

            // The attributes for this entity is active, currently
            if (isDirectlyAffectingPlayer(player, entityID)) player.sendTransaction();

            final int transaction = player.lastTransactionSent.get();
            player.latencyUtils.addRealTimeTask(transaction,
                    () -> player.compensatedEntities.updateAttributes(entityID, attributes.getProperties()));
            if (entityID == player.entityID) {
                player.latencyUtils.addRealTimeTask(transaction + 1, player.compensatedEntities::confirmSpeedUpdate);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_STATUS) {
            WrapperPlayServerEntityStatus status = new WrapperPlayServerEntityStatus(event);
            // This hasn't changed from 1.7.2 to 1.17
            // Needed to exempt players on dead vehicles, as dead entities have strange physics.
            if (status.getStatus() == 3) {
                PacketEntity entity = player.compensatedEntities.getEntity(status.getEntityId());

                if (entity == null) return;
                entity.isDead = true;
            }

            if (status.getStatus() == 9) {
                if (status.getEntityId() != player.entityID) return;

                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.packetStateData.setSlowedByUsingItem(false));
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, () -> player.packetStateData.setSlowedByUsingItem(false));
            }

            if (status.getStatus() == 31) {
                PacketEntity hook = player.compensatedEntities.getEntity(status.getEntityId());
                if (!(hook instanceof PacketEntityHook hookEntity)) return;

                if (hookEntity.attached == player.entityID) {
                    player.sendTransaction();
                    // We don't transaction sandwich this, it's too rare to be a real problem.
                    player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.uncertaintyHandler.fishingRodPulls.add(hookEntity.owner));
                }
            }

            if (status.getStatus() >= 24 && status.getStatus() <= 28 && status.getEntityId() == player.entityID) {
                player.compensatedEntities.self.opLevel = status.getStatus() - 24;
            }
        } else if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
            WrapperPlayServerSetSlot slot = new WrapperPlayServerSetSlot(event);

            if (slot.getWindowId() == 0) {
                Runnable task = () -> {
                    if (slot.getSlot() - 36 == player.packetStateData.lastSlotSelected && (
                            !player.inventory.getHeldItem().is(slot.getItem().getType()) || player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8)
                    ) || slot.getSlot() == 45 && !player.inventory.getOffHand().is(slot.getItem().getType())) {
                        InteractionHand hand = slot.getSlot() == 45 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                        if (hand == player.packetStateData.getItemInUseHand()) {
                            player.packetStateData.setSlowedByUsingItem(false);
                        }

                        if (player.isResetItemUsageOnItemUpdate()) {
                            GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                                    GrimAPI.INSTANCE.getGrimPlugin(),
                                    player.platformPlayer,
                                    () -> {
                                        if (hand == GrimAPI.INSTANCE.getItemResetHandler().getItemUsageHand(player.platformPlayer)) {
                                            GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
                                        }
                                    }
                            );
                        }
                    }
                };

                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), task);
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, task);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
            WrapperPlayServerWindowItems items = new WrapperPlayServerWindowItems(event);

            if (items.getWindowId() == 0) { // Player inventory
                Runnable task = () -> {
                    if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8)) {
                        player.packetStateData.setSlowedByUsingItem(false);
                        if (player.isResetItemUsageOnItemUpdate()) {
                            GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                                    GrimAPI.INSTANCE.getGrimPlugin(),
                                    player.platformPlayer,
                                    () -> GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer)
                            );
                        }
                    } else {
                        if (items.getItems().size() > 45 && !player.inventory.getOffHand().is(items.getItems().get(45).getType())) {
                            if (player.packetStateData.isUsingItemInOffHand()) {
                                player.packetStateData.setSlowedByUsingItem(false);
                            }

                            if (player.isResetItemUsageOnItemUpdate()) {
                                GrimAPI.INSTANCE.getScheduler().getPacketLoopScheduler().run(
                                        GrimAPI.INSTANCE.getGrimPlugin(),
                                        player.platformPlayer,
                                        () -> {
                                            if (GrimAPI.INSTANCE.getItemResetHandler().getItemUsageHand(player.platformPlayer) == InteractionHand.OFF_HAND) {
                                                GrimAPI.INSTANCE.getItemResetHandler().resetItemUsage(player.platformPlayer);
                                            }
                                        }
                                );
                            }
                        }

                        if (!player.inventory.getHeldItem().is(items.getItems().get(player.packetStateData.lastSlotSelected + 36).getType())) {
                            if (!player.packetStateData.isUsingItemInOffHand()) {
                                player.packetStateData.setSlowedByUsingItem(false);
                            }

                            if (player.isResetItemUsageOnItemUpdate()) {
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
                        }
                    }
                };

                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), task);
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, task);
            }
        }

        // 1.8 clients fail to send the RELEASE_USE_ITEM packet when a window is opened client sided while using an item
        else if (event.getPacketType() == PacketType.Play.Server.OPEN_WINDOW) {
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.packetStateData.setSlowedByUsingItem(false));
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, () -> player.packetStateData.setSlowedByUsingItem(false));
        } else if (event.getPacketType() == PacketType.Play.Server.OPEN_HORSE_WINDOW) {
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> player.packetStateData.setSlowedByUsingItem(false));
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, () -> player.packetStateData.setSlowedByUsingItem(false));
        } else if (event.getPacketType() == PacketType.Play.Server.SET_PASSENGERS) {
            WrapperPlayServerSetPassengers mount = new WrapperPlayServerSetPassengers(event);

            int vehicleID = mount.getEntityId();
            int[] passengers = mount.getPassengers();

            handleMountVehicle(event, vehicleID, passengers);
        } else if (event.getPacketType() == PacketType.Play.Server.ATTACH_ENTITY) {
            WrapperPlayServerAttachEntity attach = new WrapperPlayServerAttachEntity(event);

            // This packet was replaced by the mount packet on 1.9+ servers - to support multiple passengers on one vehicle
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9))
                return;

            // If this is mounting rather than leashing
            if (!attach.isLeash()) {
                // Alright, let's convert this to the 1.9+ format to make it easier for grim
                int vehicleID = attach.getHoldingId();
                int attachID = attach.getAttachedId();
                TrackerData trackerData = player.compensatedEntities.getTrackedEntity(attachID);

                if (trackerData != null) {
                    // 1.8 sends a vehicle ID of -1 to dismount the entity from its vehicle
                    // This is opposite of the 1.9+ format, which sends the vehicle ID and then an empty array.
                    if (vehicleID == -1) { // Dismounting
                        vehicleID = trackerData.getLegacyPointEightMountedUpon();
                        handleMountVehicle(event, vehicleID, new int[]{}); // The vehicle is empty
                    } else { // Mounting
                        trackerData.setLegacyPointEightMountedUpon(vehicleID);
                        handleMountVehicle(event, vehicleID, new int[]{attachID});
                    }
                } else {
                    // I don't think we can recover from this... warn and move on as this shouldn't happen.
                    LogUtil.warn("Server sent an invalid attach entity packet for entity " + attach.getHoldingId() + " with passenger " + attach.getAttachedId() + "! The client ignores this.");
                }
            }
        } else if (event.getPacketType() == PacketType.Play.Server.DESTROY_ENTITIES) {
            WrapperPlayServerDestroyEntities destroy = new WrapperPlayServerDestroyEntities(event);

            int[] destroyEntityIds = destroy.getEntityIds();

            boolean removesShulker = false; // one we collide with as a box
            for (int entityID : destroyEntityIds) {
                removesShulker |= noAiShulkers.remove(entityID);
            }
            // Before the IDs go on the list below, a transaction of ours empties it
            if (removesShulker) bracketShulkerPacket(event);

            for (int entityID : destroyEntityIds) {
                despawnedEntitiesThisTransaction.add(entityID);
                player.compensatedEntities.serverPositionsMap.remove(entityID);
                // Remove the tracked vehicle (handling tracking knockback) if despawned
                if (player.compensatedEntities.serverPlayerVehicle != null && player.compensatedEntities.serverPlayerVehicle == entityID) {
                    player.compensatedEntities.serverPlayerVehicle = null;
                }
            }

            if (removesShulker) {
                // The client stops colliding with a shulker when it reads this, which is before the entity is gone for us
                player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                    for (int entityId : destroyEntityIds) {
                        if (player.compensatedEntities.getEntity(entityId) instanceof PacketEntityShulker shulker) shulker.removing = true;
                    }
                });
            }

            final int destroyTransaction = player.lastTransactionSent.get() + 1;
            player.latencyUtils.addRealTimeTask(destroyTransaction, () -> {
                for (int entityId : destroyEntityIds) {
                    player.compensatedEntities.removeEntity(entityId);
                    player.dashableEntities.removeEntity(entityId);
                    player.fireworks.removeFirework(entityId);
                    player.compensatedEntities.entitiesRemovedThisTick.add(entityId);
                }
            });

            // Don't let the player freeze transactions to keep the firework boost velocity + uncertainty
            // Also generally prevents people with high ping gaining too high an advantage in firework use
            if (maxFireworkBoostPing > 0) {
                player.runNettyTaskInMs(() -> {
                    if (player.lastTransactionReceived.get() >= destroyTransaction) return;
                    for (int entityID : destroyEntityIds) {
                        // If the player has a firework boosting them, setback
                        if (player.fireworks.hasFirework(entityID)) {
                            player.getSetbackTeleportUtil().executeViolationSetback();
                            break;
                        }
                    }
                }, maxFireworkBoostPing);
            }
        }
    }

    private void handleMountVehicle(PacketSendEvent event, int vehicleID, int @NotNull [] passengers) {
        Objects.requireNonNull(passengers, "passengers");

        boolean wasInVehicle = player.compensatedEntities.serverPlayerVehicle != null && player.compensatedEntities.serverPlayerVehicle == vehicleID;
        boolean inThisVehicle = false;

        for (int passenger : passengers) {
            inThisVehicle = passenger == player.entityID;
            if (inThisVehicle) break;
        }

        if (inThisVehicle && !wasInVehicle) {
            player.handleMountVehicle(vehicleID);
        }

        if (!inThisVehicle && wasInVehicle) {
            player.handleDismountVehicle(event);
        }
        // Better lag compensation if we were affected by this
        if (wasInVehicle || inThisVehicle) {
            player.sendTransaction();
        }
        final boolean mounted = inThisVehicle;
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            PacketEntity vehicle = player.compensatedEntities.getEntity(vehicleID);

            if (mounted) {
                player.compensatedEntities.untrackedVehicle = vehicle == null ? vehicleID : null;
            } else if (player.compensatedEntities.untrackedVehicle != null && player.compensatedEntities.untrackedVehicle == vehicleID) {
                player.compensatedEntities.untrackedVehicle = null;
            }

            // Vanilla likes sending null vehicles, so we must ignore those like the client ignores them
            if (vehicle == null) return;

            // Eject existing passengers for this vehicle
            for (PacketEntity passenger : new ArrayList<>(vehicle.passengers)) {
                passenger.eject();
            }

            // Add the entities as vehicles
            for (int entityID : passengers) {
                PacketEntity passenger = player.compensatedEntities.getEntity(entityID);
                if (passenger == null) continue;
                passenger.mount(vehicle);
            }
        });
    }

    private @Nullable EntityType trackedEntityType(int entityId) {
        TrackerData data = player.compensatedEntities.getTrackedEntity(entityId);
        return data == null ? null : data.getEntityType();
    }

    private void handleMoveEntity(PacketSendEvent event, int entityId, double deltaX, double deltaY, double deltaZ, Float yaw, Float pitch, boolean isRelative, boolean hasPos, @Nullable VecDelta delta, @Nullable PositionPath path) {
        TrackerData data = player.compensatedEntities.getTrackedEntity(entityId);
        if (data == null) return;

        final boolean didNotSendPreWave = hasSentPreWavePacket.compareAndSet(false, true);
        if (hasPos && noAiShulkers.contains(entityId)) {
            bracketShulkerPacket(event);
        } else if (didNotSendPreWave) {
            player.sendTransaction();
        }

        if (delta != null) {
            path = delta.applyAsPath(new Vector3d(data.getX(), data.getY(), data.getZ()));
        }

        if (isRelative) {
            // There is a bug where vehicles may start flying due to mojang setting packet position on the client
            // (Works at 0 ping but causes funny bugs at any higher ping)
            // As we don't want vehicles to fly, we need to replace it with a teleport if it is player vehicle
            //
            // Don't bother with client controlled vehicles though
            boolean vanillaVehicleFlight = player.compensatedEntities.serverPlayerVehicle != null
                    && player.compensatedEntities.serverPlayerVehicle == entityId
                    && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9)
                    // TODO: https://discord.com/channels/721686193061888071/721686193515003966/1310659538831020123
                    // Why does the server now send an entity rel move packet matching the player's vehicle movement every time?
                    && PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_2)
                    && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9);

            // ViaVersion sends two relative packets when moving more than 4 blocks
            // This is broken and causes the client to interpolate like (0, 4) and (1, 3) instead of (1, 7)
            // This causes impossible hits, so grim must replace this with a teleport entity packet
            // Not ideal, but neither is 1.8 players on a 1.9+ server.
            if (vanillaVehicleFlight ||
                    ((Math.abs(deltaX) >= 3.9375 || Math.abs(deltaY) >= 3.9375 || Math.abs(deltaZ) >= 3.9375) && player.getClientVersion().isOlderThan(ClientVersion.V_1_9) && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9))) {
                Vector3d targetPosition = path != null ? path.getEndPosition() : new Vector3d(data.getX() + deltaX, data.getY() + deltaY, data.getZ() + deltaZ);
                player.user.writePacket(new WrapperPlayServerEntityTeleport(entityId, targetPosition, yaw == null ? data.getXRot() : yaw, pitch == null ? data.getYRot() : pitch, false));
                event.setCancelled(true);
                return;
            }
        }

        if (path != null) {
            Vector3d endPosition = path.getEndPosition();
            data.setX(endPosition.x);
            data.setY(endPosition.y);
            data.setZ(endPosition.z);
        } else if (isRelative) {
            data.setX(data.getX() + deltaX);
            data.setY(data.getY() + deltaY);
            data.setZ(data.getZ() + deltaZ);
        } else {
            data.setX(deltaX);
            data.setY(deltaY);
            data.setZ(deltaZ);
        }
        if (yaw != null) {
            data.setXRot(yaw);
            data.setYRot(pitch);
        }

        // We can't hang two relative moves on one transaction
        if (data.getLastTransactionHung() == player.lastTransactionSent.get()) {
            player.sendTransaction();
        }
        data.setLastTransactionHung(player.lastTransactionSent.get());

        int lastTrans = player.lastTransactionSent.get();

        // ViaVersion turns the teleports of older servers into position syncs
        boolean positionSync = event.getPacketType() == PacketType.Play.Server.ENTITY_POSITION_SYNC
                || event.getPacketType() == PacketType.Play.Server.ENTITY_TELEPORT && PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_2);
        EntityMovementTransaction task = new EntityMovementTransaction(player, entityId, path, yaw, pitch, isRelative, hasPos, deltaX, deltaY, deltaZ, positionSync, lastTrans);
        player.latencyUtils.addRealTimeTask(lastTrans, task);
        player.latencyUtils.addRealTimeTask(lastTrans + 1, task);
    }

    public void addEntity(int entityID, UUID uuid, EntityType type, Vector3d position, float xRot, float yRot, List<EntityData<?>> entityMetadata, int extraData) {
        noAiShulkers.remove(entityID); // not known of a new entity until its metadata says so
        // A shulker gets one as well, the client can collide with it from the tick it arrives
        if (despawnedEntitiesThisTransaction.contains(entityID) || type == EntityTypes.SHULKER) {
            player.sendTransaction();
        }

        player.compensatedEntities.serverPositionsMap.put(entityID, new TrackerData(position.getX(), position.getY(), position.getZ(), xRot, yRot, type, player.lastTransactionSent.get()));

        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            PacketEntity entity = player.compensatedEntities.addEntity(entityID, uuid, type, position, xRot, extraData);
            if (entity != null) {
                entity.initializeInterpolationRotation(xRot, yRot);
                entity.onSecondTransaction(player.lastTransactionReceived.get());
            }
            if (entity instanceof DashableEntity dashable) {
                player.dashableEntities.addEntity(entityID, dashable);
            }

            if (entityMetadata != null) {
                if (EntityMetadataPoseUtil.usesPoseMetadata(entity) && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14)) {
                    Pose initialPose = EntityMetadataPoseUtil.getPoseFromMetadata(entityMetadata);
                    if (initialPose != null) {
                        entity.currentPose = initialPose;
                    }
                }

                player.compensatedEntities.updateEntityMetadata(entityID, entityMetadata);
            }
        });

        if (type == EntityTypes.SHULKER) { // the client has it for sure from the transaction after
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get() + 1, () -> {
                if (player.compensatedEntities.getEntity(entityID) instanceof PacketEntityShulker shulker) shulker.onSpawnArrived();
            });
        }
    }

    private void schedulePoseTransition(WrapperPlayServerEntityMetadata entityMetadata, PacketSendEvent event) {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14)) return;

        int entityId = entityMetadata.getEntityId();
        if (entityId == player.entityID) return;

        Pose newPose = EntityMetadataPoseUtil.getPoseFromMetadata(entityMetadata.getEntityMetadata());
        if (newPose == null) return;

        boolean shouldTrackPoseTransition = false;
        PacketEntity entity = player.compensatedEntities.getEntity(entityId);
        if (entity != null) {
            shouldTrackPoseTransition = EntityMetadataPoseUtil.usesPoseMetadata(entity);
        } else {
            // If the client didn't respond to the spawn packet yet, we need to check if we should track the pose transition based on the entity type
            // is there a better way to do this?
            TrackerData trackedEntity = player.compensatedEntities.getTrackedEntity(entityId);
            if (trackedEntity != null) {
                shouldTrackPoseTransition = EntityMetadataPoseUtil.usesPoseMetadata(trackedEntity.getEntityType());
            }
        }

        if (!shouldTrackPoseTransition) return;

        player.sendTransaction();
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            PacketEntity target = player.compensatedEntities.getEntity(entityId);
            if (target == null) {
                return;
            }

            target.beginPoseTransition(newPose);
        });

        event.getTasksAfterSend().add(() -> {
            player.sendTransaction();
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                PacketEntity target = player.compensatedEntities.getEntity(entityId);
                if (target == null) {
                    return;
                }

                target.completePoseTransition(newPose);
            });
        });
    }

    @Contract(pure = true)
    private boolean isDirectlyAffectingPlayer(@NotNull GrimPlayer player, int entityID) {
        // The attributes for this entity is active, currently
        return (player.compensatedEntities.serverPlayerVehicle == null && entityID == player.entityID) ||
                (player.compensatedEntities.serverPlayerVehicle != null && entityID == player.compensatedEntities.serverPlayerVehicle);
    }

    // A transaction right before and right after a shulker packet. The client reads the three in one go, so its box
    // changes on a tick we know. Between the ones we send anyway there can be a tick or more (a plugin that sends from
    // a move event does it after the tick's last one), and the box is in doubt for that long each time it moves
    private void bracketShulkerPacket(PacketSendEvent event) {
        player.sendTransaction();
        closeShulkerBracket(event);
    }

    private void closeShulkerBracket(PacketSendEvent event) {
        event.getTasksAfterSend().add(() -> {
            player.sendTransaction();
            player.user.flushPackets(); // written alone it would wait for the next packet to this player
        });
    }

    // Metadata of a shulker with no AI, or that turns its AI off or on. Only those are ever a box here
    // (PacketEntityShulker#isBox), so only their packets get the two transactions. Shulkers with AI send lid metadata
    // all the time and are left as they were
    private boolean isBoxShulkerMetadata(WrapperPlayServerEntityMetadata metadata) {
        if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_17)
                || player.getClientVersion().isOlderThan(ClientVersion.V_1_17)) return false;

        // Mob's flags, the field before Shulker's own (16 from 1.17 on). 1 is no AI
        EntityData<?> mobFlags = WatchableIndexUtil.getIndex(metadata.getEntityMetadata(), 15);
        if (mobFlags != null && mobFlags.getValue() instanceof Byte flags) {
            if ((flags & 1) != 0) {
                noAiShulkers.add(metadata.getEntityId());
            } else {
                noAiShulkers.remove(metadata.getEntityId());
            }
            return true;
        }
        return noAiShulkers.contains(metadata.getEntityId());
    }

    // A shulker eases its lid towards the peek in its metadata from the tick the client reads the packet, which is
    // somewhere between the transaction before it and the one after
    private void trackShulkerMetadata(int entityId, int transaction) {
        player.latencyUtils.addRealTimeTask(transaction, () -> {
            if (player.compensatedEntities.getEntity(entityId) instanceof PacketEntityShulker shulker) shulker.onMetadataSent();
        });
        player.latencyUtils.addRealTimeTask(transaction + 1, () -> {
            if (player.compensatedEntities.getEntity(entityId) instanceof PacketEntityShulker shulker) shulker.onMetadataArrived();
        });
    }

    private boolean isShulker(int entityId) {
        TrackerData data = player.compensatedEntities.serverPositionsMap.get(entityId);
        return data != null && data.getEntityType() == EntityTypes.SHULKER;
    }

    public void onEndOfTickEvent(boolean async, boolean flush) {
        // Only send a transaction at the end of the tick if we are tracking players
        player.sendTransaction(async);
        if (flush) player.user.flushPackets();
    }

    public void tickStartTick() {
        hasSentPreWavePacket.set(false);
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        maxFireworkBoostPing = config.getIntElse("max-ping-firework-boost", 1000);
    }

}
