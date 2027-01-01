package ac.grim.grimac.events.packets;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.checks.impl.badpackets.BadPacketsB;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.PlayerBaseTick;
import ac.grim.grimac.utils.anticheat.update.*;
import ac.grim.grimac.utils.blockplace.BlockPlaceResult;
import ac.grim.grimac.utils.blockplace.ConsumesBlockPlace;
import ac.grim.grimac.utils.change.BlockModification;
import ac.grim.grimac.utils.data.*;
import ac.grim.grimac.utils.data.tags.SyncedTags;
import ac.grim.grimac.utils.inventory.Inventory;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.VectorUtils;
import ac.grim.grimac.utils.nmsutil.*;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.protocol.world.states.type.StateValue;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.configuration.client.WrapperConfigClientPluginMessage;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

public class CheckManagerListener extends PacketListenerAbstract {
    private static final boolean TELEPORT_CONTAINS_POSITION = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_26_3);

    public CheckManagerListener() {
        super(PacketListenerPriority.LOW);
    }

    private static void placeWaterLavaSnowBucket(@NotNull GrimPlayer player, @NotNull ItemStack held, @NotNull StateType toPlace, @NotNull InteractionHand hand, int sequence) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(held, "held");
        Objects.requireNonNull(toPlace, "toPlace");
        Objects.requireNonNull(hand, "hand");

        HitData data = WorldRayTrace.getNearestBlockHitResult(player, StateTypes.AIR, false, true, true);
        if (data != null) {
            BlockPlace blockPlace = new BlockPlace(player, hand, data.position(), data.closestDirection().getFaceValue(), data.closestDirection(), held, data, sequence);

            boolean didPlace = false;

            // Powder snow, lava, and water all behave like placing normal blocks after checking for waterlogging (replace clicked always false though)
            // If we hit a waterloggable block, then the bucket is directly placed
            // Otherwise, use the face to determine where to place the bucket
            if (Materials.isPlaceableWaterBucket(blockPlace.itemStack.getType()) && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_13)) {
                blockPlace.replaceClicked = true; // See what's in the existing place
                WrappedBlockState existing = blockPlace.getExistingBlockData();
                if (existing.hasProperty(StateValue.WATERLOGGED) && !existing.isWaterlogged()) {
                    // Strangely, the client does not predict waterlogged placements
                    didPlace = true;
                }
            }

            if (!didPlace) {
                // Powder snow, lava, and water all behave like placing normal blocks after checking for waterlogging (replace clicked always false though)
                blockPlace.replaceClicked = false;
                blockPlace.set(toPlace);
                resyncUseItemBlock(player, blockPlace.getPlacedBlockPos(), sequence);
            }

            if (player.gamemode != GameMode.CREATIVE) {
                player.inventory.markSlotAsResyncing(blockPlace);
                if (hand == InteractionHand.MAIN_HAND) {
                    player.inventory.inventory.setHeldItem(ItemStack.builder().type(ItemTypes.BUCKET).amount(1).build());
                } else {
                    player.inventory.inventory.setPlayerInventoryItem(Inventory.SLOT_OFFHAND, ItemStack.builder().type(ItemTypes.BUCKET).amount(1).build());
                }
            }
        }
    }

    public static void handleQueuedPlaces(@NotNull GrimPlayer player, boolean hasLook, float pitch, float yaw, long now) {
        Objects.requireNonNull(player, "player");

        // Handle queued block places
        BlockPlaceSnapshot snapshot;
        while ((snapshot = player.placeUseItemPackets.poll()) != null) {
            double lastX = player.x;
            double lastY = player.y;
            double lastZ = player.z;

            player.x = player.packetStateData.lastClaimedPosition.getX();
            player.y = player.packetStateData.lastClaimedPosition.getY();
            player.z = player.packetStateData.lastClaimedPosition.getZ();

            boolean lastSneaking = player.isSneaking;
            player.isSneaking = snapshot.sneaking();

            if (player.inVehicle()) {
                Vector3d posFromVehicle = BoundingBoxSize.getRidingOffsetFromVehicle(player.compensatedEntities.self.getRiding(), player);
                player.x = posFromVehicle.getX();
                player.y = posFromVehicle.getY();
                player.z = posFromVehicle.getZ();
            }

            // Less than 15 milliseconds ago means this is likely (fix all look vectors being a tick behind server sided)
            // Or mojang had the idle packet... for the 1.7/1.8 clients
            // No idle packet on 1.9+
            final float beforeYaw = player.yaw;
            final float beforePitch = player.pitch;
            if ((now - player.lastBlockPlaceUseItem < 15 || player.getClientVersion().isOlderThan(ClientVersion.V_1_9)) && hasLook) {
                player.yaw = yaw;
                player.pitch = pitch;
            }

            // The client ran its ray with one of two looks, the one it had before this packet or the one in it, and
            // the check above can only guess which. Send what the other one would have changed again as well
            if (hasLook && (beforeYaw != yaw || beforePitch != pitch) && snapshot.wrapper() instanceof WrapperPlayClientUseItem use) {
                boolean tookNew = player.yaw == yaw && player.pitch == pitch;
                resyncUseItemRay(player, use, tookNew ? beforeYaw : yaw, tookNew ? beforePitch : pitch);
            }

            // 1.21 put the rotation the item is used with in the packet, and the server turns the player to it first
            final float lookYaw = player.yaw;
            final float lookPitch = player.pitch;
            boolean packetRotation = false;
            if (snapshot.wrapper() instanceof WrapperPlayClientUseItem useItem
                    && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21)
                    && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21)
                    && Float.isFinite(useItem.getYaw()) && Float.isFinite(useItem.getPitch())) {
                packetRotation = true;
                player.yaw = useItem.getYaw();
                player.pitch = GrimMath.clamp(useItem.getPitch(), -90, 90);
            }

            player.compensatedWorld.startPredicting();
            handleBlockPlaceOrUseItem(player, snapshot.wrapper());
            player.compensatedWorld.stopPredicting(snapshot.wrapper());

            if (packetRotation) {
                player.yaw = lookYaw;
                player.pitch = lookPitch;
            }

            player.x = lastX;
            player.y = lastY;
            player.z = lastZ;
            player.isSneaking = lastSneaking;
        }
    }

    public static void handleQueuedBreaks(@NotNull GrimPlayer player, boolean hasLook, float pitch, float yaw) {
        Objects.requireNonNull(player, "player");

        BlockBreak blockBreak;
        while ((blockBreak = player.queuedBreaks.poll()) != null) {
            double lastX = player.x;
            double lastY = player.y;
            double lastZ = player.z;

            player.x = player.packetStateData.lastClaimedPosition.getX();
            player.y = player.packetStateData.lastClaimedPosition.getY();
            player.z = player.packetStateData.lastClaimedPosition.getZ();

            if (player.inVehicle()) {
                Vector3d posFromVehicle = BoundingBoxSize.getRidingOffsetFromVehicle(player.compensatedEntities.self.getRiding(), player);
                player.x = posFromVehicle.getX();
                player.y = posFromVehicle.getY();
                player.z = posFromVehicle.getZ();
            }

            // The client dug with this look, or with the one before it if it sent nothing on that tick. How far apart the
            // two packets got here doesn't tell which, and RotationBreak tries both
            if (hasLook) {
                player.yaw = yaw;
                player.pitch = pitch;
            }

            player.checkManager.onPostFlyingBlockBreak(blockBreak);

            player.x = lastX;
            player.y = lastY;
            player.z = lastZ;
        }
    }

    // A client before 1.19 keeps a block it predicted until the server sends that position again, and for a use item the
    // server only updates the block its own ray hit. Its ray can end somewhere else: a 1.20.5+ server stops at the block
    // interaction range (4.5) where these clients go 5, and before 1.17 it runs from a rotation a tick old. The block is
    // then changed in the client's world and in ours and never on the server, so have the server send it again
    private static void resyncUseItemBlock(@NotNull GrimPlayer player, @NotNull Vector3i pos, int sequence) {
        if (player.getClientVersion().isNewerThan(ClientVersion.V_1_18_2)) return;
        player.resyncPosition(pos.getX(), pos.getY(), pos.getZ(), sequence);
    }

    private static void resyncUseItemRay(@NotNull GrimPlayer player, @NotNull WrapperPlayClientUseItem use, float yaw, float pitch) {
        if (player.getClientVersion().isNewerThan(ClientVersion.V_1_18_2)) return;
        ItemType item = (use.getHand() == InteractionHand.MAIN_HAND ? player.inventory.getHeldItem() : player.inventory.getOffHand()).getType();
        boolean fills = Materials.transformBucketMaterial(item) != null;
        if (!fills && item != ItemTypes.BUCKET && item != ItemTypes.LILY_PAD) return;

        final float lookYaw = player.yaw;
        final float lookPitch = player.pitch;
        player.yaw = yaw;
        player.pitch = pitch;
        HitData data = fills
                ? WorldRayTrace.getNearestBlockHitResult(player, StateTypes.AIR, false, true, true)
                : WorldRayTrace.getNearestBlockHitResult(player, null, true, false, true);
        player.yaw = lookYaw;
        player.pitch = lookPitch;
        if (data == null) return;

        // An empty bucket changes the block it hit, a full one that block or the one on the face it hit, a lily pad the one above
        Vector3i pos = data.position();
        BlockFace face = data.closestDirection();
        resyncUseItemBlock(player, pos, use.getSequence());
        if (fills) resyncUseItemBlock(player, pos.add(face.getModX(), face.getModY(), face.getModZ()), use.getSequence());
        if (item == ItemTypes.LILY_PAD) resyncUseItemBlock(player, pos.add(0, 1, 0), use.getSequence());
    }

    private static void handleUseItem(@NotNull GrimPlayer player, @NotNull ItemStack placedWith, @NotNull InteractionHand hand, int sequence) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(placedWith, "placedWith");
        Objects.requireNonNull(hand, "hand");

        // Lilypads are USE_ITEM (THIS CAN DESYNC, WTF MOJANG)
        if (placedWith.getType() == ItemTypes.LILY_PAD) {
            placeLilypad(player, hand, sequence); // Pass a block place because lily pads have a hitbox
            return;
        }

        StateType toBucketMat = Materials.transformBucketMaterial(placedWith.getType());
        if (toBucketMat != null) {
            placeWaterLavaSnowBucket(player, placedWith, toBucketMat, hand, sequence);
        }

        if (placedWith.getType() == ItemTypes.BUCKET) {
            placeBucket(player, hand, sequence);
        }
    }

    private static void handleBlockPlaceOrUseItem(@NotNull GrimPlayer player, @NotNull PacketWrapper<?> packet) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(packet, "packet");

        if (packet instanceof WrapperPlayClientUseItem place) {
            if (player.gamemode == GameMode.SPECTATOR || player.gamemode == GameMode.ADVENTURE)
                return;

            ItemStack placedWith = place.getHand() == InteractionHand.MAIN_HAND
                    ? player.inventory.getHeldItem()
                    : player.inventory.getOffHand();

            handleUseItem(player, placedWith, place.getHand(), place.getSequence());
        } else if (packet instanceof WrapperPlayClientPlayerBlockPlacement place) {
            // Check for interactable first (door, etc)
            ItemStack placedWith = player.inventory.getHeldItem();

            // Legacy "use item" packet
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_9)) {
                if (player.gamemode == GameMode.SPECTATOR || player.gamemode == GameMode.ADVENTURE)
                    return;

                if (place.getFaceId() == 255) {
                    handleUseItem(player, placedWith, InteractionHand.MAIN_HAND, 0);
                    return;
                }
            }

            ItemStack offhand = player.inventory.getOffHand();
            Vector3i blockPosition = place.getBlockPosition();
            BlockFace face = place.getFace();
            InteractionHand hand = place.getHand();

            boolean onlyAir = placedWith.isEmpty() && offhand.isEmpty();

            // The offhand is unable to interact with blocks like this... try to stop some desync points before they happen
            if ((!player.isSneaking || onlyAir) && hand == InteractionHand.MAIN_HAND) {
                BlockPlace blockPlace = new BlockPlace(player, hand, blockPosition, place.getFaceId(), face, placedWith, WorldRayTrace.getNearestBlockHitResult(player, null, true, false, false), place.getSequence());

                // Right-clicking a trapdoor/door/etc.
                StateType placedAgainst = blockPlace.getPlacedAgainstMaterial();
                if (player.getClientVersion().isOlderThan(ClientVersion.V_1_11) && (placedAgainst == StateTypes.IRON_TRAPDOOR
                        || placedAgainst == StateTypes.IRON_DOOR || BlockTags.FENCES.contains(placedAgainst))
                        || player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_8) && BlockTags.CAULDRONS.contains(placedAgainst)
                        || Materials.isClientSideInteractable(placedAgainst)) {
                    player.checkManager.onPostFlyingBlockPlace(blockPlace);
                    Vector3i location = blockPlace.position;
                    player.compensatedWorld.tickOpenable(location.x, location.y, location.z);
                    return;
                }

                // This also has side effects
                // This method is for when the block doesn't always consume the click
                // This causes a ton of desync's but mojang doesn't seem to care...
                if (ConsumesBlockPlace.consumesPlace(player, player.compensatedWorld.getBlock(blockPlace.position), blockPlace)) {
                    player.checkManager.onPostFlyingBlockPlace(blockPlace);
                    return;
                }
            }

            if (player.gamemode == GameMode.SPECTATOR || player.gamemode == GameMode.ADVENTURE)
                return;

            if (hand == InteractionHand.OFF_HAND) {
                placedWith = offhand;
            }

            BlockPlace blockPlace = new BlockPlace(player, hand, blockPosition, place.getFaceId(), face, placedWith, WorldRayTrace.getNearestBlockHitResult(player, null, true, false, false), place.getSequence());
            // At this point, it is too late to cancel, so we can only flag, and cancel subsequent block places more aggressively
            player.checkManager.onPostFlyingBlockPlace(blockPlace);

            blockPlace.isInside = place.getInsideBlock().orElse(false);

            if (placedWith.getType().getPlacedType() != null || placedWith.getType() == ItemTypes.FLINT_AND_STEEL || placedWith.getType() == ItemTypes.FIRE_CHARGE) {
                BlockPlaceResult.getMaterialData(placedWith.getType()).applyBlockPlaceToWorld(player, blockPlace);
            }
        }
    }

    private static void placeBucket(@NotNull GrimPlayer player, @NotNull InteractionHand hand, int sequence) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(hand, "hand");

        HitData data = WorldRayTrace.getNearestBlockHitResult(player, null, true, false, true);

        if (data != null) {
            BlockPlace blockPlace = new BlockPlace(player, hand, data.position(), data.closestDirection().getFaceValue(), data.closestDirection(), ItemStack.EMPTY, data, sequence);
            blockPlace.replaceClicked = true; // Replace the block clicked, not the block in the direction

            boolean placed = false;
            ItemType type = null;

            if (data.state().getType() == StateTypes.POWDER_SNOW) {
                blockPlace.set(StateTypes.AIR);
                type = ItemTypes.POWDER_SNOW_BUCKET;
                placed = true;
            }

            if (data.state().getType() == StateTypes.LAVA) {
                blockPlace.set(StateTypes.AIR);
                type = ItemTypes.LAVA_BUCKET;
                placed = true;
            }

            // We didn't hit fluid source
            if (!placed && !player.compensatedWorld.isWaterSourceBlock(data.position().getX(), data.position().getY(), data.position().getZ()))
                return;

            // We can't replace plants with a water bucket
            if (data.state().getType() == StateTypes.KELP || data.state().getType() == StateTypes.SEAGRASS || data.state().getType() == StateTypes.TALL_SEAGRASS) {
                return;
            }

            if (!placed) {
                type = ItemTypes.WATER_BUCKET;
            }

            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_13)) {
                WrappedBlockState existing = blockPlace.getExistingBlockData();
                if (existing.hasProperty(StateValue.WATERLOGGED)) { // waterloggable
                    existing.setWaterlogged(false);
                    blockPlace.set(existing);
                    placed = true;
                }
            }

            // Therefore, not waterlogged and is a fluid, and is therefore a source block
            if (!placed) {
                blockPlace.set(StateTypes.AIR);
            }
            resyncUseItemBlock(player, data.position(), sequence);

            if (player.gamemode != GameMode.CREATIVE) {
                player.inventory.markSlotAsResyncing(blockPlace);
                setPlayerItem(player, hand, type);
            }
        }
    }

    public static void setPlayerItem(@NotNull GrimPlayer player, @NotNull InteractionHand hand, @NotNull ItemType type) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(hand, "hand");
        Objects.requireNonNull(type, "type");

        // Give the player a water bucket
        if (player.gamemode != GameMode.CREATIVE) {
            if (hand == InteractionHand.MAIN_HAND) {
                if (player.inventory.getHeldItem().getAmount() == 1) {
                    player.inventory.inventory.setHeldItem(ItemStack.builder().type(type).amount(1).build());
                } else { // Give the player a water bucket
                    player.inventory.inventory.add(ItemStack.builder().type(type).amount(1).build());
                    // and reduce the held item
                    player.inventory.getHeldItem().setAmount(player.inventory.getHeldItem().getAmount() - 1);
                }
            } else {
                if (player.inventory.getOffHand().getAmount() == 1) {
                    player.inventory.inventory.setPlayerInventoryItem(Inventory.SLOT_OFFHAND, ItemStack.builder().type(type).amount(1).build());
                } else { // Give the player a water bucket
                    player.inventory.inventory.add(Inventory.SLOT_OFFHAND, ItemStack.builder().type(type).amount(1).build());
                    // and reduce the held item
                    player.inventory.getOffHand().setAmount(player.inventory.getOffHand().getAmount() - 1);
                }
            }
        }
    }

    private static void placeLilypad(@NotNull GrimPlayer player, @NotNull InteractionHand hand, int sequence) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(hand, "hand");

        HitData data = WorldRayTrace.getNearestBlockHitResult(player, null, true, false, true);

        if (data != null) {
            // A lilypad cannot replace a fluid
            if (player.compensatedWorld.getFluidLevelAt(data.position().getX(), data.position().getY() + 1, data.position().getZ()) > 0)
                return;

            BlockPlace blockPlace = new BlockPlace(player, hand, data.position(), data.closestDirection().getFaceValue(), data.closestDirection(), ItemStack.EMPTY, data, sequence);
            blockPlace.replaceClicked = false; // Not possible with use item

            // We checked for a full fluid block below here.
            if (player.compensatedWorld.getWaterFluidLevelAt(data.position().getX(), data.position().getY(), data.position().getZ()) > 0
                    || player.tagManager.block(SyncedTags.SUPPORTS_LILY_PAD).contains(data.state().getType())) {
                Vector3i pos = data.position();
                pos = pos.add(0, 1, 0);

                blockPlace.set(pos, StateTypes.LILY_PAD.createBlockState(CompensatedWorld.blockVersion));
                resyncUseItemBlock(player, pos, sequence);

                if (player.gamemode != GameMode.CREATIVE) {
                    player.inventory.markSlotAsResyncing(blockPlace);
                    if (hand == InteractionHand.MAIN_HAND) {
                        player.inventory.inventory.getHeldItem().setAmount(player.inventory.inventory.getHeldItem().getAmount() - 1);
                    } else {
                        player.inventory.getOffHand().setAmount(player.inventory.getOffHand().getAmount() - 1);
                    }
                }
            }
        }
    }

    public static boolean isNonVanillaPluginMessage(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLUGIN_MESSAGE) {
            WrapperPlayClientPluginMessage wrapper = new WrapperPlayClientPluginMessage(event);
            return isNonVanillaPluginMessageChannel(wrapper.getChannelName());
        } else if (event.getPacketType() == PacketType.Configuration.Client.PLUGIN_MESSAGE) {
            WrapperConfigClientPluginMessage wrapper = new WrapperConfigClientPluginMessage(event);
            return isNonVanillaPluginMessageChannel(wrapper.getChannelName());
        } else {
            return false;
        }
    }

    public static boolean isNonVanillaPluginMessageChannel(@NotNull String channel) {
        return !channel.startsWith("minecraft:") && !channel.startsWith("MC|");
    }

    @Override
    public void onPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getConnectionState() != ConnectionState.PLAY) {
            // Allow checks to listen to configuration packets
            if (event.getConnectionState() != ConnectionState.CONFIGURATION) return;

            GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
            if (player == null) return;

            if (isNonVanillaPluginMessage(event)) return; // we don't care about this packet

            player.checkManager.onPacketReceive(event);
            return;
        }

        if (event.isCancelled() && (WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())
                || event.getPacketType() == PacketType.Play.Client.VEHICLE_MOVE
                || event.getPacketType() == PacketType.Play.Client.TELEPORT_CONFIRM)) {
            return;
        }

        GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
        if (player == null) return;

        if (isNonVanillaPluginMessage(event)) return; // we don't care about this packet

        // Determine if teleport BEFORE we call the pre-prediction vehicle
        if (event.getPacketType() == PacketType.Play.Client.VEHICLE_MOVE) {
            WrapperPlayClientVehicleMove move = new WrapperPlayClientVehicleMove(event);
            Vector3d position = move.getPosition();
            player.packetStateData.lastPacketWasTeleport = player.getSetbackTeleportUtil().checkVehicleTeleportQueue(position.getX(), position.getY(), position.getZ());
        }

        TeleportAcceptData teleportData = null;
        WrapperPlayClientTeleportConfirm teleportConfirm = null;
        if (TELEPORT_CONTAINS_POSITION && event.getPacketType() == PacketType.Play.Client.TELEPORT_CONFIRM) {
            teleportConfirm = new WrapperPlayClientTeleportConfirm(event);

            if (!Double.isFinite(teleportConfirm.getX()) || !Double.isFinite(teleportConfirm.getY()) || !Double.isFinite(teleportConfirm.getZ()) || !Float.isFinite(teleportConfirm.getYaw()) || !Float.isFinite(teleportConfirm.getPitch())) {
                event.setCancelled(true);
                player.onPacketCancel();
                return;
            }

            Vector3d position = VectorUtils.clampVector(teleportConfirm.getX(), teleportConfirm.getY(), teleportConfirm.getZ());
            teleportData = player.getSetbackTeleportUtil().checkTeleportQueue(position.getX(), position.getY(), position.getZ(), teleportConfirm.getYaw(), teleportConfirm.getPitch());
            player.packetStateData.lastPacketWasTeleport = teleportData.isTeleport();
        }

        boolean isFlying = WrapperPlayClientPlayerFlying.isFlying(event.getPacketType());

        if (isFlying) {
            player.serverOpenedInventoryThisTick = false;

            WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);

            Location location = flying.getLocation();
            Vector3d position = VectorUtils.clampVector(location.getPosition());
            // Teleports must be POS LOOK
            teleportData = !TELEPORT_CONTAINS_POSITION && flying.hasPositionChanged() && flying.hasRotationChanged() ? player.getSetbackTeleportUtil().checkTeleportQueue(position.getX(), position.getY(), position.getZ(), location.getYaw(), location.getPitch()) : new TeleportAcceptData();
            player.packetStateData.lastPacketWasTeleport = teleportData.isTeleport();

            RotationData pendingRotation = player.getPendingRotation(flying);
            if (pendingRotation != null) {
                player.pendingRotations.remove();
                if (pendingRotation.allowRotation(location.getYaw(), location.getPitch())) {
                    player.packetStateData.lastPacketWasTeleport = true;
                } else {
                    player.checkManager.get(BadPacketsB.class).flag();
                }
            }

            player.packetStateData.lastPacketWasOnePointSeventeenDuplicate = isDuplicatePacket(player, flying);
        }

        if ((teleportConfirm != null && teleportData.isTeleport()) || (player.inVehicle() ? event.getPacketType() == PacketType.Play.Client.VEHICLE_MOVE : isFlying && !player.packetStateData.lastPacketWasOnePointSeventeenDuplicate)) {
            updateKnockbackAndExplosions(player);
        }

        player.checkManager.onPrePredictionReceivePacket(event);

        // Only commit movement after the pre-prediction checks accept the packet.
        if (event.isCancelled() && (teleportConfirm != null || isFlying || event.getPacketType() == PacketType.Play.Client.VEHICLE_MOVE)) {
            player.packetStateData.cancelDuplicatePacket = false;
            player.packetStateData.lastPacketWasOnePointSeventeenDuplicate = false;
            player.packetStateData.lastPacketWasTeleport = false;
            return;
        }

        if (teleportConfirm != null && teleportData.isTeleport()) {
            player.serverOpenedInventoryThisTick = false;
            handleFlying(player, teleportConfirm.getX(), teleportConfirm.getY(), teleportConfirm.getZ(), teleportConfirm.getYaw(), teleportConfirm.getPitch(), true, true, false, teleportData);
        }

        if (isFlying) {
            WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
            if (player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
                handleDuplicatePacket(player, event, flying);
            }
            Location pos = flying.getLocation();
            boolean ignoreRotation = player.packetStateData.lastPacketWasOnePointSeventeenDuplicate && player.isIgnoreDuplicatePacketRotation();
            // That tick can still send its rotation or ground status, just no position. Any client from 1.18.2 on, tick
            // end or not, before that the 0.03 a tick without a position gets already covers where it ended
            boolean unsentPosition = !flying.hasPositionChanged() && !player.isPointThree()
                    && !player.packetStateData.lastPacketWasTeleport && !player.packetStateData.lastPacketWasOnePointSeventeenDuplicate
                    && endsOnLastSentPositionAfterTeleport(player);
            Vector3d position = unsentPosition ? player.packetStateData.lastSentPosition : pos.getPosition();
            handleFlying(player, position.getX(), position.getY(), position.getZ(), ignoreRotation ? 0 : pos.getYaw(), ignoreRotation ? 0 : pos.getPitch(), flying.hasPositionChanged() || unsentPosition, flying.hasRotationChanged() && !ignoreRotation, flying.isOnGround(), teleportData);
            // It still didn't send one, so it can be anywhere within the movement threshold of that position
            if (unsentPosition) player.packetStateData.didLastMovementIncludePosition = false;
        }

        if (event.getPacketType() == PacketType.Play.Client.VEHICLE_MOVE && player.inVehicle()) {
            WrapperPlayClientVehicleMove move = new WrapperPlayClientVehicleMove(event);
            Vector3d position = move.getPosition();

            player.lastX = player.x;
            player.lastY = player.y;
            player.lastZ = player.z;

            Vector3d clamp = VectorUtils.clampVector(position);
            player.x = clamp.getX();
            player.y = clamp.getY();
            player.z = clamp.getZ();

            player.yaw = move.getYaw();
            player.pitch = move.getPitch();

            final VehiclePositionUpdate update = new VehiclePositionUpdate(clamp, position, move.getYaw(), move.getPitch(), move.isOnGround(), player.packetStateData.lastPacketWasTeleport);
            player.checkManager.onVehiclePositionUpdate(update);

            player.packetStateData.receivedSteerVehicle = false;
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            handleDigging(player, event);
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            WrapperPlayClientPlayerBlockPlacement packet = new WrapperPlayClientPlayerBlockPlacement(event);
            player.lastBlockPlaceUseItem = System.currentTimeMillis();

            ItemStack placedWith = player.inventory.getHeldItem();
            if (packet.getHand() == InteractionHand.OFF_HAND) {
                placedWith = player.inventory.getOffHand();
            }

            // This is the use item packet
            if (packet.getFace() == BlockFace.OTHER && PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_9)) {
                player.placeUseItemPackets.add(new BlockPlaceSnapshot(packet, player.isSneaking));
            } else {
                // Anti-air place
                BlockPlace blockPlace = new BlockPlace(player, packet.getHand(), packet.getBlockPosition(), packet.getFaceId(), packet.getFace(), placedWith, WorldRayTrace.getNearestBlockHitResult(player, null, true, false, false), packet.getSequence());
                blockPlace.cursor = packet.getCursorPosition();

                if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_11) && player.getClientVersion().isOlderThan(ClientVersion.V_1_11)) {
                    // ViaRewind is stupid and divides the byte by 15 to get the float
                    // We must undo this to get the correct block place... why?
                    if (packet.getCursorPosition().getX() * 15 % 1 == 0 && packet.getCursorPosition().getY() * 15 % 1 == 0 && packet.getCursorPosition().getZ() * 15 % 1 == 0) {
                        // This is impossible to occur without ViaRewind, fix their stupidity
                        int trueByteX = (int) (packet.getCursorPosition().getX() * 15);
                        int trueByteY = (int) (packet.getCursorPosition().getY() * 15);
                        int trueByteZ = (int) (packet.getCursorPosition().getZ() * 15);

                        blockPlace.cursor = new Vector3f(trueByteX / 16f, trueByteY / 16f, trueByteZ / 16f);
                    }
                }

                player.checkManager.onBlockPlace(blockPlace);

                if (event.isCancelled() || blockPlace.isCancelled() || player.getSetbackTeleportUtil().shouldBlockMovement()) { // The player tried placing blocks in air/water

                    if (!event.isCancelled()) {
                        event.setCancelled(true);
                        player.onPacketCancel();
                    }

                    // Ends the client prediction introduced in 1.19+
                    if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_19) && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_19)) {
                        player.user.sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(packet.getSequence()));
                    } else { // The client isn't smart enough to revert changes
                        player.resyncPosition(packet.getBlockPosition());
                        player.resyncPosition(
                                packet.getBlockPosition().getX() + packet.getFace().getModX(),
                                packet.getBlockPosition().getY() + packet.getFace().getModY(),
                                packet.getBlockPosition().getZ() + packet.getFace().getModZ()
                        );
                    }

                    // Stop inventory desync from cancelling place
                    if (player.platformPlayer != null) {
                        if (packet.getHand() == InteractionHand.MAIN_HAND) {
                            ItemStack mainHand = player.platformPlayer.getInventory().getItemInHand();
                            player.user.sendPacket(new WrapperPlayServerSetSlot(0, player.inventory.stateID, 36 + player.packetStateData.lastSlotSelected, mainHand));
                        } else {
                            ItemStack offHand = player.platformPlayer.getInventory().getItemInOffHand();
                            player.user.sendPacket(new WrapperPlayServerSetSlot(0, player.inventory.stateID, 45, offHand));
                        }
                    }

                } else { // Legit place
                    player.placeUseItemPackets.add(new BlockPlaceSnapshot(packet, player.isSneaking));
                }
            }
        }

        if (event.getPacketType() == PacketType.Play.Client.USE_ITEM) {
            WrapperPlayClientUseItem packet = new WrapperPlayClientUseItem(event);
            player.placeUseItemPackets.add(new BlockPlaceSnapshot(packet, player.isSneaking));
            player.lastBlockPlaceUseItem = System.currentTimeMillis();
        }

        // Call the packet checks last as they can modify the contents of the packet
        // Such as the NoFall check setting the player to not be on the ground
        player.checkManager.onPacketReceive(event);

        if (player.packetStateData.cancelDuplicatePacket) {
            event.setCancelled(true);
            player.packetStateData.cancelDuplicatePacket = false;
        }

        if (isFlying && player.packetStateData.lastPacketWasTeleport) {
            WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
            SetBackData setback = teleportData.getSetback();

            if (flying.hasPositionChanged() && setback != null && !setback.isPlugin()) {
                flying.setOnGround(setback.isOnGround());
                event.markForReEncode(true);
            }
        }

        if (event.getPacketType() == PacketType.Play.Client.CLIENT_TICK_END && player.supportsEndTick()) {
            player.serverOpenedInventoryThisTick = false;
            if (!player.packetStateData.didSendMovementBeforeTickEnd) handleUnsentTickAfterTeleport(player);
            if (player.packetStateData.tickEndsSinceBaseTick < 2) player.packetStateData.tickEndsSinceBaseTick++;
            if (!player.packetStateData.didSendMovementBeforeTickEnd) {
                // The player didn't send a movement packet, so we can predict this like we had idle tick on 1.8
                player.packetStateData.didLastLastMovementIncludePosition = player.packetStateData.didLastMovementIncludePosition;
                player.packetStateData.didLastMovementIncludePosition = false;

                // Track dash cooldown
                if (!player.inVehicle()) {
                    player.dashableEntities.tick();
                    // The client still updates its pose on ticks it sends no movement for, so a crouch
                    // released while standing still has to reach the pose here or the next move uses a stale hitbox
                    PlayerBaseTick.updatePlayerPose(player);
                    player.wasSneaking = player.isSneaking;
                    Collisions.updateStuckSpeed(player);
                }

                player.lastTickYaw = player.yaw;
                player.lastTickPitch = player.pitch;
            }
            player.packetStateData.didSendMovementBeforeTickEnd = false;
        }

        // Finally, remove the packet state variables on this packet
        player.packetStateData.lastPacketWasOnePointSeventeenDuplicate = false;
        player.packetStateData.lastPacketWasTeleport = false;
    }

    @Override
    public void onPacketSend(@NotNull PacketSendEvent event) {
        if (event.getConnectionState() != ConnectionState.PLAY) return;
        GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(event.getUser());
        if (player == null) return;
        player.checkManager.onPacketSend(event);
    }

    private static boolean isDuplicatePacket(@NotNull GrimPlayer player, @NotNull WrapperPlayClientPlayerFlying flying) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(flying, "flying");

        // teleports are not duplicate packets
        if (player.packetStateData.lastPacketWasTeleport) return false;

        // duplicate packets were added in 1.17 and removed in 1.21
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_17)
                // Mojang has become less stupid!
                || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21)) return false;

        // EVEN A BUNCH OF MONKEYS ON A TYPEWRITER COULDNT WRITE WORSE NETCODE THAN MOJANG

        // duplicate packets always have position and rotation
        if (!flying.hasPositionChanged() || !flying.hasRotationChanged()) return false;

        // if the player was in a vehicle, has position and look, and wasn't a teleport, then this was a duplicate packet
        if (player.inVehicle()) return true;

        final Vector3d position = flying.getLocation().getPosition();
        final double threshold = player.getMovementThreshold();

        // ground status will never change in duplicate packets
        return flying.isOnGround() == player.packetStateData.packetPlayerOnGround
                // due to 0.03, we can't check exact position, only within 0.03
                && player.filterMojangStupidityOnMojangStupidity.distanceSquared(position) < threshold * threshold;
    }

    private static void handleDuplicatePacket(
            @NotNull GrimPlayer player,
            @NotNull PacketReceiveEvent event,
            @NotNull WrapperPlayClientPlayerFlying flying) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(flying, "flying");

        final float yaw = flying.getLocation().getYaw();
        final float pitch = flying.getLocation().getPitch();
        final Vector3d position = flying.getLocation().getPosition();

        // Mark that we want this packet to be cancelled from reaching the server
        // Additionally, only yaw and pitch matters: https://github.com/GrimAnticheat/Grim/issues/1275#issuecomment-1872444018
        // 1.9+ isn't impacted by this packet as much.
        if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_9) && player.isCancelDuplicatePacket()) {
            player.packetStateData.cancelDuplicatePacket = true;
        } else {
            // Override location to force it to use the last real position of the player. Prevents position-related bypasses like NoFall.
            flying.setLocation(new Location(
                    player.filterMojangStupidityOnMojangStupidity.getX(),
                    player.filterMojangStupidityOnMojangStupidity.getY(),
                    player.filterMojangStupidityOnMojangStupidity.getZ(),
                    yaw,
                    pitch
            ));
            event.markForReEncode(true);
        }

        if (!player.isIgnoreDuplicatePacketRotation()) {
            final float clampedPitch = GrimMath.clamp(pitch, -90, 90);
            if (player.yaw != yaw || player.pitch != clampedPitch) {
                player.lastYaw = player.lastTickYaw = player.yaw;
                player.lastPitch = player.lastTickPitch = player.pitch;
            }

            // Take the pitch and yaw, just in case we were wrong about this being a duplicate packet
            player.yaw = yaw;
            player.pitch = clampedPitch;
        }

        player.packetStateData.lastClaimedPosition = position;
    }

    // Update knockback and explosions immediately, before anything can setback
    private static void updateKnockbackAndExplosions(GrimPlayer player) {
        int kbEntityId = player.inVehicle() ? player.getRidingVehicleId() : player.entityID;

        VelocityData calculatedFirstBreadKb = player.checkManager.getKnockbackHandler().calculateFirstBreadKnockback(kbEntityId, player.lastTransactionReceived.get());
        VelocityData calculatedRequireKb = player.checkManager.getKnockbackHandler().calculateRequiredKB(kbEntityId, player.lastTransactionReceived.get(), false);
        player.firstBreadKB = calculatedFirstBreadKb == null ? player.firstBreadKB : calculatedFirstBreadKb;
        player.likelyKB = calculatedRequireKb == null ? player.likelyKB : calculatedRequireKb;

        VelocityData calculateFirstBreadExplosion = player.checkManager.getExplosionHandler().getFirstBreadAddedExplosion(player.lastTransactionReceived.get());
        VelocityData calculateRequiredExplosion = player.checkManager.getExplosionHandler().getPossibleExplosions(player.lastTransactionReceived.get(), false);
        player.firstBreadExplosion = calculateFirstBreadExplosion == null ? player.firstBreadExplosion : calculateFirstBreadExplosion;
        player.likelyExplosions = calculateRequiredExplosion == null ? player.likelyExplosions : calculateRequiredExplosion;
    }

    // The client sends its position when it differs from the last one it sent, and a teleport doesn't change what it
    // remembers sending. Teleported back to a spot it has already taken one tick from, its first tick ends on that
    // last sent position again and no position is sent for it. The tick still moved the client there, so it gets that
    // position. Without it the next packet holds two ticks of movement and is predicted as one
    private static boolean endsOnLastSentPositionAfterTeleport(GrimPlayer player) {
        if (!player.packetStateData.isBackWhereLastSentTickBegan() || player.inVehicle()) return false;

        double threshold = player.getMovementThreshold();
        // It didn't leave the spot on that tick either, the tick is idle like any other
        return VectorUtils.distanceSquared(player.x, player.y, player.z, player.packetStateData.lastSentPosition) > threshold * threshold;
    }

    private static void handleUnsentTickAfterTeleport(GrimPlayer player) {
        if (!endsOnLastSentPositionAfterTeleport(player)) return;

        Vector3d sent = player.packetStateData.lastSentPosition;
        updateKnockbackAndExplosions(player);
        // No ground status packet either, so it is the one it sent last
        handleFlying(player, sent.getX(), sent.getY(), sent.getZ(), player.yaw, player.pitch, true, false, player.packetStateData.packetPlayerOnGround, new TeleportAcceptData());
        // It still didn't send one, so it can be anywhere within the movement threshold of that position
        player.packetStateData.didLastMovementIncludePosition = false;
    }

    private static void handleFlying(GrimPlayer player, double x, double y, double z, float yaw, float pitch, boolean hasPosition, boolean hasLook, boolean onGround, @NotNull TeleportAcceptData teleportData) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(teleportData, "teleportData");

        player.lastTickYaw = player.yaw;
        player.lastTickPitch = player.pitch;

        long now = System.currentTimeMillis();

        if (!hasPosition) {
            // This may need to be secured later, although nothing that is very important relies on this
            // 1.8 ghost clients can't abuse this anyway
            player.uncertaintyHandler.lastPointThree.reset();
        }

        // Checks can be configured to observe a packet without modifying it.
        if (hasLook && !player.packetStateData.lastPacketWasTeleport) pitch = GrimMath.clamp(pitch, -90, 90);

        // We can't set the look if this is actually a duplicate packet
        // If the last packet wasn't stupid, then ignore this logic
        // If it was stupid, only change the look if it's different
        // Otherwise, reach and fireworks can false
        if (hasLook && (!player.packetStateData.lastPacketWasOnePointSeventeenDuplicate ||
                player.yaw != yaw || player.pitch != pitch)) {
            player.lastYaw = player.yaw;
            player.lastPitch = player.pitch;
        }

        CheckManagerListener.handleQueuedPlaces(player, hasLook, pitch, yaw, now);
        CheckManagerListener.handleQueuedBreaks(player, hasLook, pitch, yaw);
        player.sneakOffset = player.packetStateData.lastPacketWasTeleport ? 0 : (player.isSneaking ? 0.2f : player.sneakOffset) * 0.4f;

        // We can set the new pos after the places
        if (hasPosition) {
            player.packetStateData.lastClaimedPosition = new Vector3d(x, y, z);
            if (player.packetStateData.lastPacketWasTeleport) {
                player.packetStateData.onTeleported(player.packetStateData.lastClaimedPosition);
            } else if (!player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
                player.packetStateData.onSentPosition(player.packetStateData.lastClaimedPosition);
            }
        }

        // This stupid mechanic has been measured with 0.03403409022229198 y velocity... DAMN IT MOJANG, use 0.06 to be safe...
        // Rotation responses (ClientboundPlayerRotationPacket) always carry onGround=false, ignore them
        if (!hasPosition && !player.packetStateData.lastPacketWasTeleport
                && onGround != player.packetStateData.packetPlayerOnGround && !player.inVehicle()) {
            // Check for blocks within 0.03 of the player's position before allowing ground to be true - if 0.03
            // Cannot use collisions like normal because stepping messes it up :(
            //
            // This may need to be secured better, but limiting the new setback positions seems good enough for now...
            boolean canFeasiblyPointThree = Collisions.slowCouldPointThreeHitGround(player, player.x, player.y, player.z);
            if (!canFeasiblyPointThree && !player.compensatedWorld.isNearHardEntity(player.boundingBox.copy().expand(4))
                    || player.clientVelocity.getY() > 0.06 && !player.uncertaintyHandler.wasAffectedByStuckSpeed()) { // TODO: still needed?
                // Ghost block/0.03 abuse
                player.getSetbackTeleportUtil().executeForceResync();
            } else {
                // Accept the new ground status
                player.lastOnGround = onGround;
                player.clientClaimsLastOnGround = onGround;
                player.uncertaintyHandler.onGroundUncertain = true;
            }
        }

        if (!player.packetStateData.lastPacketWasTeleport) {
            player.packetStateData.packetPlayerOnGround = onGround;
        }

        if (hasLook) {
            player.yaw = yaw;
            player.pitch = pitch;
            player.vehicleData.playerPitch = pitch;
            player.vehicleData.playerYaw = yaw;

            final RotationUpdate update = new RotationUpdate(player.lastYaw, player.lastPitch, player.yaw, player.pitch);
            player.checkManager.onRotationUpdate(update);
        }

        if (hasPosition) {
            Vector3d position = new Vector3d(x, y, z);
            Vector3d clampVector = VectorUtils.clampVector(position);
            final PositionUpdate update = new PositionUpdate(new Vector3d(player.x, player.y, player.z), position, onGround, teleportData.getSetback(), teleportData.getTeleportData(), teleportData.isTeleport());

            // Duplicate packets don't care about 0.03
            if (!player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
                player.filterMojangStupidityOnMojangStupidity.copy(clampVector);
            }

            if (!player.inVehicle() && !player.packetStateData.lastPacketWasOnePointSeventeenDuplicate) {
                player.lastX = player.x;
                player.lastY = player.y;
                player.lastZ = player.z;

                player.x = clampVector.getX();
                player.y = clampVector.getY();
                player.z = clampVector.getZ();

                player.checkManager.onPositionUpdate(update);
            } else if (update.isTeleport()) { // Mojang doesn't use their own exit vehicle field to leave vehicles, manually call the setback handler
                player.getSetbackTeleportUtil().onPredictionComplete(new PredictionComplete(0, update, true));
            }
        }

        player.packetStateData.didLastLastMovementIncludePosition = player.packetStateData.didLastMovementIncludePosition;
        player.packetStateData.didLastMovementIncludePosition = hasPosition;

        if (!player.packetStateData.lastPacketWasTeleport) {
            player.packetStateData.didSendMovementBeforeTickEnd = true;
        }

        player.packetStateData.horseInteractCausedForcedRotation = false;
    }

    // Manual filter on FINISH_DIGGING to prevent clients setting non-breakable blocks to air
    private static boolean isBreakable(@NotNull StateType type) {
        return !type.isAir() && type.getHardness() != -1.0f && type != StateTypes.WATER && type != StateTypes.LAVA;
    }

    private static void handleDigging(@NotNull GrimPlayer player, @NotNull PacketReceiveEvent event) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(event, "event");

        final WrapperPlayClientPlayerDigging packet = new WrapperPlayClientPlayerDigging(event);
        final DiggingAction action = packet.getAction();

        if (action != DiggingAction.START_DIGGING
                && action != DiggingAction.FINISHED_DIGGING
                && action != DiggingAction.CANCELLED_DIGGING) {
            return;
        }

        final BlockBreak blockBreak = new BlockBreak(player, packet.getBlockPosition(), packet.getBlockFace(), packet.getBlockFaceId(), action, packet.getSequence(), player.compensatedWorld.getBlock(packet.getBlockPosition()));

        player.checkManager.onBlockBreak(blockBreak);

        if (blockBreak.isCancelled()) {
            event.setCancelled(true);
            player.onPacketCancel();
            player.resyncPosition(blockBreak.position, packet.getSequence());
            return;
        }

        player.queuedBreaks.add(blockBreak);

        if (action == DiggingAction.FINISHED_DIGGING && isBreakable(blockBreak.block.getType())) {
            player.compensatedWorld.startPredicting();
            player.compensatedWorld.updateBlock(blockBreak.position, 0);
            player.compensatedWorld.stopPredicting(packet);
        }

        if (action == DiggingAction.START_DIGGING) {
            // FIXME: getBlockDamage might not return the correct value if the player switched slots before this
            double damage = BlockBreakSpeed.getBlockDamage(player, blockBreak.block);

            // Instant breaking, no damage means it is unbreakable by creative players (with swords)
            if (damage >= 1) {
                player.compensatedWorld.startPredicting();
                player.blockHistory.add(
                        new BlockModification(
                                player.compensatedWorld.getBlock(blockBreak.position),
                                WrappedBlockState.getByGlobalId(0),
                                blockBreak.position,
                                GrimAPI.INSTANCE.getTickManager().currentTick,
                                BlockModification.Cause.START_DIGGING
                        )
                );
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13) && Materials.isWaterSource(player.getClientVersion(), blockBreak.block)) {
                    // Vanilla uses a method to grab water flowing, but as you can't break flowing water
                    // We can simply treat all waterlogged blocks or source blocks as source blocks
                    player.compensatedWorld.updateBlock(blockBreak.position, StateTypes.WATER.createBlockState(CompensatedWorld.blockVersion));
                } else {
                    player.compensatedWorld.updateBlock(blockBreak.position, 0);
                }
                player.compensatedWorld.stopPredicting(packet);
            }
        }

        player.compensatedWorld.handleBlockBreakPrediction(packet);
    }
}
