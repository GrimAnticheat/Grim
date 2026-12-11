package ac.grim.grimac.utils.latency;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.PacketWorld;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.change.BlockModification;
import ac.grim.grimac.utils.chunks.ChunkSectionCache;
import ac.grim.grimac.utils.chunks.Column;
import ac.grim.grimac.utils.collisions.CollisionData;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.BlockPrediction;
import ac.grim.grimac.utils.data.Pair;
import ac.grim.grimac.utils.data.PistonData;
import ac.grim.grimac.utils.data.ShulkerData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityShulker;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.Materials;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluid;
import com.github.retrooper.packetevents.protocol.world.generation.fluids.Fluids;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v1_16.Chunk_v1_9;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.DataPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.ListPalette;
import com.github.retrooper.packetevents.protocol.world.chunk.palette.PaletteType;
import com.github.retrooper.packetevents.protocol.world.chunk.storage.LegacyFlexibleStorage;
import com.github.retrooper.packetevents.protocol.world.dimension.DimensionType;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.enums.East;
import com.github.retrooper.packetevents.protocol.world.states.enums.Half;
import com.github.retrooper.packetevents.protocol.world.states.enums.North;
import com.github.retrooper.packetevents.protocol.world.states.enums.South;
import com.github.retrooper.packetevents.protocol.world.states.enums.West;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.protocol.world.states.type.StateValue;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientUseItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import lombok.Getter;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Inspired by https://github.com/GeyserMC/Geyser/blob/master/connector/src/main/java/org/geysermc/connector/network/session/cache/ChunkCache.java
public class CompensatedWorld implements PacketWorld {
    public static final ClientVersion blockVersion = PacketEvents.getAPI().getServerManager().getVersion().toClientVersion();
    private static final WrappedBlockState airData = WrappedBlockState.getByGlobalId(blockVersion, 0);
    public final GrimPlayer player;
    public final Long2ObjectMap<Column> chunks;
    // Packet locations for blocks
    public final Set<PistonData> activePistons = new HashSet<>();
    public final Set<ShulkerData> openShulkerBoxes = new HashSet<>();
    // 1.17 with datapacks, and 1.18, have negative world offset values
    @Getter
    private int minHeight = 0;
    @Getter
    private int maxHeight = 256;

    // When the player changes the blocks, they track what the server thinks the blocks are
    //
    // Pair of the block position and the owning list TO the actual block
    // The owning list is so that this info can be removed when the final list is processed
    private final Long2ObjectOpenHashMap<BlockPrediction> originalServerBlocks = new Long2ObjectOpenHashMap<>();
    // Blocks the client changed while placing or breaking blocks
    private @NotNull List<@NotNull Vector3i> currentlyChangedBlocks = new LinkedList<>();
    private final Int2ObjectMap<List<Vector3i>> serverIsCurrentlyProcessingThesePredictions = new Int2ObjectOpenHashMap<>();
    // The ones the server hasn't sent an acknowledgement for. The map above keeps a prediction until the client has it
    private final Int2ObjectMap<List<Vector3i>> unacknowledgedPredictions = new Int2ObjectOpenHashMap<>();
    // The server handles a packet at the start of a tick and acknowledges it at the end of that one. Counted from
    // off its thread, the third tick is the first that is sure to start after both
    private static final int TICKS_TO_ACKNOWLEDGE = 3;
    // World changes the client is yet to get. Its sequences start over in the new world, so until it has them all an
    // acknowledgement of ours for the world it is leaving would end what it predicts in the new one
    private int worldChangesInFlight;
    private final Object2ObjectLinkedOpenHashMap<Pair<Vector3i, DiggingAction>, Vector3d> unackedActions = new Object2ObjectLinkedOpenHashMap<>();
    private boolean isCurrentlyPredicting = false;
    public boolean isRaining = false;

    private final boolean noNegativeBlocks;

    public CompensatedWorld(@NotNull GrimPlayer player) {
        this.player = player;
        this.chunks = new Long2ObjectOpenHashMap<>(81, 0.5f);
        this.noNegativeBlocks = player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_16_4);
    }

    public void startPredicting() {
        if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_18_2)) return; // No predictions
        this.isCurrentlyPredicting = true;
    }

    public void handlePredictionConfirmation(int prediction) {
        if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_18_2)) return; // No predictions
        unacknowledgedPredictions.int2ObjectEntrySet().removeIf(unacknowledged -> unacknowledged.getIntKey() <= prediction);
        // Nothing predicted and nothing waiting to be
        if (serverIsCurrentlyProcessingThesePredictions.isEmpty() && player.placeUseItemPackets.isEmpty()) return;

        // A place or use item is only replayed at the client's next movement packet or transaction, so the server can
        // acknowledge it before we have predicted it. Look the predictions up once the client has this packet,
        // by then anything it acknowledges has been replayed
        player.sendTransaction();
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            for (Iterator<Int2ObjectMap.Entry<List<Vector3i>>> it = serverIsCurrentlyProcessingThesePredictions.int2ObjectEntrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Integer, List<Vector3i>> iter = it.next();
                if (iter.getKey() <= prediction) {
                    revertPredictions(iter.getValue());
                    it.remove();
                }
            }
        });
    }

    public void handleBlockBreakAck(@NotNull Vector3i blockPos, int blockState, DiggingAction action, boolean accepted) {
        Pair<Vector3i, DiggingAction> key = new Pair<>(blockPos, action);
        if (!accepted || action != DiggingAction.START_DIGGING || !unackedActions.containsKey(key)) {
            player.sendTransaction(); // This packet actually matters
            player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
                Vector3d playerPos = unackedActions.remove(key);
                // No entry for clients outside 1.14.4 - 1.18.2, or when an earlier ack for the same block and action took it
                if (playerPos == null) {
                    revertBlock(blockPos, blockState);
                } else {
                    handleAck(blockPos, blockState, playerPos.getX(), playerPos.getY(), playerPos.getZ());
                }
            });
        } else {
            unackedActions.remove(key);
        }

        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            while (unackedActions.size() >= 50) {
                this.unackedActions.removeFirst();
            }
        });
    }

    private void applyBlockChanges(@NotNull List<@NotNull Vector3i> toApplyBlocks) {
        player.sendTransaction();
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> revertPredictions(toApplyBlocks));
    }

    private void revertPredictions(@NotNull List<@NotNull Vector3i> toApplyBlocks) {
        toApplyBlocks.forEach(blockPos -> {
            BlockPrediction predictionData = originalServerBlocks.get(blockPos.getSerializedPosition());

            // We are the last to care about this prediction, remove it to stop memory leak
            // Block changes are allowed to execute out of order, because it actually doesn't matter
            if (predictionData != null && predictionData.getForBlockUpdate() == toApplyBlocks) {
                originalServerBlocks.remove(blockPos.getSerializedPosition());
                handleAck(blockPos, predictionData.getOriginalBlockId(), predictionData.getPlayerX(), predictionData.getPlayerY(), predictionData.getPlayerZ());
            }
        });
    }

    // Puts the server's block back, false if grim already had it
    private boolean revertBlock(@NotNull Vector3i blockPos, int originalBlockId) {
        // If we need to change the world block state
        if (getBlock(blockPos).getGlobalId() == originalBlockId) return false;

        player.blockHistory.add(
                new BlockModification(
                        getBlock(blockPos),
                        WrappedBlockState.getByGlobalId(blockVersion, originalBlockId),
                        blockPos,
                        GrimAPI.INSTANCE.getTickManager().currentTick,
                        BlockModification.Cause.HANDLE_NETTY_SYNC_TRANSACTION
                )
        );

        updateBlock(blockPos, originalBlockId);
        return true;
    }

    private void handleAck(@NotNull Vector3i blockPos, int originalBlockId, double playerX, double playerY, double playerZ) {
        if (!revertBlock(blockPos, originalBlockId)) return;

        WrappedBlockState state = WrappedBlockState.getByGlobalId(blockVersion, originalBlockId);

        // The player will teleport themselves if they get stuck in the reverted block
        if (isStuckInRevertedBlock(blockPos, state)) {
            player.lastX = player.x;
            player.lastY = player.y;
            player.lastZ = player.z;
            player.x = playerX;
            player.y = playerY;
            player.z = playerZ;
            player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z);
        }
    }

    // 1.16.2+ only goes back if the reverted block would leave it stuck, checked from where it is when the block comes back
    // (Player.isColliding). Older clients always go back
    private boolean isStuckInRevertedBlock(Vector3i pos, WrappedBlockState state) {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_16_2)) return true;

        // Shapes like scaffolding pick their box from lastY, which is still where the player broke the block from
        final double lastY = player.lastY;
        player.lastY = player.y;
        try {
            return CollisionData.getData(state.getType()).getMovementCollisionBox(player, player.getClientVersion(), state, pos.getX(), pos.getY(), pos.getZ()).isIntersected(player.boundingBox);
        } finally {
            player.lastY = lastY;
        }
    }

    public void handleBlockBreakPrediction(@NotNull WrapperPlayClientPlayerDigging digging) {
        // 1.14.4 intentional and correct, do not change it to 1.14
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14_4) && player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_18_2)) {
            unackedActions.put(new Pair<>(digging.getBlockPosition(), digging.getAction()), new Vector3d(player.x, player.y, player.z));
        }
    }

    public void stopPredicting(PacketWrapper<?> wrapper) {
        if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_18_2)) return; // No predictions
        this.isCurrentlyPredicting = false; // We aren't in a block place or use item

        if (this.currentlyChangedBlocks.isEmpty()) return; // Nothing to change

        List<Vector3i> toApplyBlocks = this.currentlyChangedBlocks; // We must now track the client applying the server predicted blocks
        this.currentlyChangedBlocks = new LinkedList<>(); // Reset variable without changing original

        // We don't need to simulate any packets, it is native to the version we are on
        if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_19)) {
            // Pull the confirmation ID out of the packet
            int confirmationId = 0;
            if (wrapper instanceof WrapperPlayClientPlayerBlockPlacement playerBlockPlacement) {
                confirmationId = playerBlockPlacement.getSequence();
            } else if (wrapper instanceof WrapperPlayClientUseItem useItem) {
                confirmationId = useItem.getSequence();
            } else if (wrapper instanceof WrapperPlayClientPlayerDigging playerDigging) {
                confirmationId = playerDigging.getSequence();
            }

            serverIsCurrentlyProcessingThesePredictions.put(confirmationId, toApplyBlocks);
            endIfNeverAcknowledged(confirmationId, toApplyBlocks);
        } else {
            // ViaVersion is updated and runs tasks with bukkit which is correct
            // So we must wait for the bukkit thread to start ticking so via can "confirm" it.
            //
            // no need to support Folia on this one because Folia is 1.19+ only
            GrimAPI.INSTANCE.getScheduler().getGlobalRegionScheduler().run(GrimAPI.INSTANCE.getGrimPlugin(), () -> {
                // And then we jump back to the netty thread to simulate that Via sent the confirmation
                player.runSafely(() -> applyBlockChanges(toApplyBlocks));
            });
        }
    }

    // The server only acknowledges a place, use item or dig it handles, and it doesn't handle them all: Paper drops the
    // tenth and later interactions a player sends inside 300ms, and any from a player that is dead or asleep. That
    // leaves the client with what it predicted until a later one is acknowledged, and us with it. So once the server
    // has had its ticks, end the prediction for the client ourselves. If the server acknowledged it before we had
    // predicted it and the client is yet to answer for that, ours is a second one the client has no use for
    private void endIfNeverAcknowledged(int sequence, List<Vector3i> predicted) {
        if (player.platformPlayer == null || worldChangesInFlight > 0) return;

        unacknowledgedPredictions.put(sequence, predicted);
        GrimAPI.INSTANCE.getScheduler().getEntityScheduler().runDelayed(player.platformPlayer, GrimAPI.INSTANCE.getGrimPlugin(), () -> player.runSafely(() -> {
            // Sequences start over in a new world, so go by the prediction
            if (unacknowledgedPredictions.get(sequence) == predicted && serverIsCurrentlyProcessingThesePredictions.get(sequence) == predicted
                    && player.user.getEncoderState() == ConnectionState.PLAY) {
                player.user.sendPacket(new WrapperPlayServerAcknowledgeBlockChanges(sequence));
            }
        }), null, TICKS_TO_ACKNOWLEDGE);
    }

    public void onWorldChangeSent() {
        worldChangesInFlight++;
        unacknowledgedPredictions.clear();
    }

    public void onWorldChangeReceived() {
        worldChangesInFlight--;
    }

    public void clearPredictions() {
        originalServerBlocks.clear();
        currentlyChangedBlocks = new LinkedList<>();
        serverIsCurrentlyProcessingThesePredictions.clear();
        unacknowledgedPredictions.clear();
        unackedActions.clear();
        isCurrentlyPredicting = false;
    }

    @Contract(pure = true)
    public static long chunkPositionToLong(int x, int z) {
        return ((x & 0xFFFFFFFFL) << 32L) | (z & 0xFFFFFFFFL);
    }

    public boolean isNearHardEntity(@NotNull SimpleCollisionBox playerBox) {
        for (PacketEntity entity : player.compensatedEntities.entityMap.values()) {
            if ((entity.isBoat || entity.getType() == EntityTypes.SHULKER || entity.isHappyGhast) && player.compensatedEntities.self.getRiding() != entity) {
                SimpleCollisionBox box = entity.getPossibleCollisionBoxes();
                if (box.isIntersected(playerBox)) {
                    return true;
                }
            }
        }

        // Also block entities
        for (ShulkerData data : openShulkerBoxes) {
            SimpleCollisionBox shulkerCollision = data.getCollision();
            if (playerBox.isCollided(shulkerCollision)) {
                return true;
            }
        }

        // Pistons are a block entity.
        for (PistonData data : activePistons) {
            for (SimpleCollisionBox box : data.boxes) {
                if (playerBox.isCollided(box)) {
                    return true;
                }
            }
        }

        return false;
    }

    @Contract(" -> new")
    private static @NotNull BaseChunk create() {
        if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_18)) {
            return new Chunk_v1_18();
        } else if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_16)) {
            return new Chunk_v1_9(0, DataPalette.createForChunk());
        }
        return new Chunk_v1_9(0, new DataPalette(new ListPalette(4), new LegacyFlexibleStorage(4, 4096), PaletteType.CHUNK));
    }

    public void updateBlock(@NotNull Vector3i pos, @NotNull WrappedBlockState state) {
        updateBlock(pos, state.getGlobalId());
    }

    public void updateBlock(int x, int y, int z, int combinedID) {
        updateBlock(new Vector3i(x, y, z), combinedID);
    }

    public void updateBlock(@NotNull Vector3i pos, int combinedID) {
        BlockPrediction prediction = originalServerBlocks.get(pos.getSerializedPosition());

        if (isCurrentlyPredicting) {
            if (prediction == null) {
                originalServerBlocks.put(pos.getSerializedPosition(), new BlockPrediction(currentlyChangedBlocks, getBlock(pos).getGlobalId(), player.x, player.y, player.z)); // Remember server controlled block type
            } else {
                prediction.setForBlockUpdate(currentlyChangedBlocks); // Block existing there was placed by client, mark block to have a new prediction
            }
            currentlyChangedBlocks.add(pos);
        }

        if (!isCurrentlyPredicting && prediction != null) {
            // Server has a more up-to-date block, although client is more recent, replace the original serialized position
            prediction.setOriginalBlockId(combinedID);
            return;
        }

        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();

        Column column = getChunk(x >> 4, z >> 4);

        // Apply 1.17 expanded world offset
        int offsetY = y - minHeight;

        if (column != null) {
            if (column.chunks().length <= (offsetY >> 4) || (offsetY >> 4) < 0) return;

            int sectionIndex = offsetY >> 4;
            BaseChunk chunk = column.chunks()[sectionIndex];

            if (chunk == null) {
                chunk = create();
                column.chunks()[sectionIndex] = chunk;
                column.sectionKeys()[sectionIndex] = 0L;

                // Sets entire chunk to air
                // This glitch/feature occurs due to the palette size being 0 when we first create a chunk section
                // Meaning that all blocks in the chunk will refer to palette #0, which we are setting to air
                chunk.set(0, 0, 0, 0);
            }

            WrappedBlockState previousState = chunk.get(blockVersion, x & 0xF, offsetY & 0xF, z & 0xF);
            WrappedBlockState newState = WrappedBlockState.getByGlobalId(blockVersion, combinedID);

            // A resync that rewrites the same block is not a change.
            // Treating it as one would hand out the wall-hit exemption, a point-three
            // recalculation and a geyser update for free, so only process real changes.
            if (previousState.getGlobalId() != combinedID) {
                // The method also gets called for the previous state before replacement
                player.pointThreeEstimator.handleChangeBlock(x, y, z, previousState);

                // Copy-on-write: never mutate a shared section in place
                chunk = ChunkSectionCache.detachSectionForWrite(column, sectionIndex, chunk);
                chunk.set(x & 0xF, offsetY & 0xF, z & 0xF, combinedID);
                player.compensatedGeysers.updateBlock(x, y, z, previousState, newState, minHeight);

                // Handle stupidity such as fluids changing in idle ticks.
                player.pointThreeEstimator.handleChangeBlock(x, y, z, newState);
            }
        }
    }

    public void tickOpenable(int blockX, int blockY, int blockZ) {
        final WrappedBlockState data = getBlock(blockX, blockY, blockZ);
        final StateType type = data.getType();
        if (Materials.isClientSideOpenableDoor(type, player.getClientVersion())) {
            WrappedBlockState otherDoor = getBlock(blockX,
                    blockY + (data.getHalf() == Half.LOWER ? 1 : -1), blockZ);

            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_13)) {
                if (BlockTags.DOORS.contains(otherDoor.getType())) {
                    otherDoor.setOpen(!otherDoor.isOpen());
                    updateBlock(blockX, blockY + (data.getHalf() == Half.LOWER ? 1 : -1), blockZ, otherDoor.getGlobalId());
                }
                data.setOpen(!data.isOpen());
                updateBlock(blockX, blockY, blockZ, data.getGlobalId());
            } else {
                // 1.12 attempts to change the bottom half of the door first
                if (data.getHalf() == Half.LOWER) {
                    data.setOpen(!data.isOpen());
                    updateBlock(blockX, blockY, blockZ, data.getGlobalId());
                } else if (BlockTags.DOORS.contains(otherDoor.getType()) && otherDoor.getHalf() == Half.LOWER) {
                    // Then tries setting the first bit of whatever is below it, disregarding its type
                    otherDoor.setOpen(!otherDoor.isOpen());
                    updateBlock(blockX, blockY - 1, blockZ, otherDoor.getGlobalId());
                }
            }
        } else if (Materials.isClientSideOpenableTrapdoor(type, player.getClientVersion()) || BlockTags.FENCE_GATES.contains(type)) {
            // Take 12 most significant bytes -> the material ID.  Combine them with the new block magic data.
            data.setOpen(!data.isOpen());
            updateBlock(blockX, blockY, blockZ, data.getGlobalId());
        } else if (BlockTags.BUTTONS.contains(type)) {
            data.setPowered(true);
        }
    }

    public void tickPlayerInPistonPushingArea() {
        player.uncertaintyHandler.tick();
        // Occurs on player login
        if (player.boundingBox == null) return;

        SimpleCollisionBox expandedBB = GetBoundingBox.getBoundingBoxFromPosAndSize(player, player.lastX, player.lastY, player.lastZ, 0.001f, 0.001f);
        expandedBB.expandToAbsoluteCoordinates(player.x, player.y, player.z);
        SimpleCollisionBox playerBox = expandedBB.copy().expand(1);

        double modX = 0;
        double modY = 0;
        double modZ = 0;

        for (PistonData data : activePistons) {
            for (SimpleCollisionBox box : data.boxes) {
                if (playerBox.isCollided(box)) {
                    modX = Math.max(modX, Math.abs(data.direction.getModX() * 0.51D));
                    modY = Math.max(modY, Math.abs(data.direction.getModY() * 0.51D));
                    modZ = Math.max(modZ, Math.abs(data.direction.getModZ() * 0.51D));

                    playerBox.expandMax(modX, modY, modZ);
                    playerBox.expandMin(modX * -1, modY * -1, modZ * -1);

                    if (data.hasSlimeBlock || (data.hasHoneyBlock && player.getClientVersion().isOlderThan(ClientVersion.V_1_15_2))) {
                        player.uncertaintyHandler.slimePistonBounces.add(data.direction);
                    }

                    break;
                }
            }
        }

        for (ShulkerData data : openShulkerBoxes) {
            SimpleCollisionBox shulkerCollision = data.getCollision();

            BlockFace direction;
            if (data.entity == null) {
                WrappedBlockState state = getBlock(data.blockPos.getX(), data.blockPos.getY(), data.blockPos.getZ());
                direction = state.getFacing();
            } else {
                direction = ((PacketEntityShulker) data.entity).facing.getOppositeFace();
            }

            if (direction == null) direction = BlockFace.UP; // default state

            // Change negative corner in expansion as the direction is negative
            // We don't bother differentiating shulker entities and shulker boxes
            // I guess players can cheat to get an extra 0.49 of Y height on shulker boxes, I don't care.
            if (direction.getModX() == -1 || direction.getModY() == -1 || direction.getModZ() == -1) {
                shulkerCollision.expandMin(direction.getModX(), direction.getModY(), direction.getModZ());
            } else {
                shulkerCollision.expandMax(direction.getModX(), direction.getModY(), direction.getModZ());
            }

            if (playerBox.isCollided(shulkerCollision)) {
                modX = Math.max(modX, Math.abs(direction.getModX() * 0.51D));
                modY = Math.max(modY, Math.abs(direction.getModY() * 0.51D));
                modZ = Math.max(modZ, Math.abs(direction.getModZ() * 0.51D));

                playerBox.expandMax(modX, modY, modZ);
                playerBox.expandMin(modX, modY, modZ);

                player.uncertaintyHandler.isSteppingNearShulker = true;
            }
        }

        player.uncertaintyHandler.pistonX.add(modX);
        player.uncertaintyHandler.pistonY.add(modY);
        player.uncertaintyHandler.pistonZ.add(modZ);

        removeInvalidPistonLikeStuff(0);
    }

    public void removeInvalidPistonLikeStuff(int transactionId) {
        // Tick the pistons and remove them if they can no longer exist
        if (transactionId != 0) {
            activePistons.removeIf(data -> data.lastTransactionSent < transactionId);
            openShulkerBoxes.removeIf(data -> data.isClosing && data.lastTransactionSent < transactionId);
        } else {
            activePistons.removeIf(PistonData::tickIfGuaranteedFinished);
            openShulkerBoxes.removeIf(ShulkerData::tickIfGuaranteedFinished);
        }
        // Remove if a shulker is not in this block position anymore
        openShulkerBoxes.removeIf(box -> {
            if (box.blockPos != null) { // Block is no longer valid
                return !Materials.isShulker(getBlock(box.blockPos).getType());
            } else { // Entity is no longer valid
                return !player.compensatedEntities.entityMap.containsValue(box.entity);
            }
        });
    }

    public WrappedBlockState getBlock(@NotNull Vector3i position) {
        return getBlock(position.x, position.y, position.z);
    }

    public WrappedBlockState getBlock(int x, int y, int z) {
        if (noNegativeBlocks && y < 0) return airData;

        try {
            Column column = getChunk(x >> 4, z >> 4);

            y -= minHeight;
            if (column == null || y < 0 || (y >> 4) >= column.chunks().length) return airData;

            BaseChunk chunk = column.chunks()[y >> 4];
            if (chunk != null) {
                return chunk.get(blockVersion, x & 0xF, y & 0xF, z & 0xF);
            }
        } catch (Exception ignored) {
        }

        return airData;
    }

    @Override
    public int getBlockStateId(int x, int y, int z) { // Logic copied from getBlock
        if (noNegativeBlocks && y < 0) return -1;

        try {
            Column column = getChunk(x >> 4, z >> 4);

            y -= minHeight;
            if (column == null || y < 0 || (y >> 4) >= column.chunks().length) return -2;

            BaseChunk chunk = column.chunks()[y >> 4];
            if (chunk != null) {
                return chunk.getBlockId(x & 0xF, y & 0xF, z & 0xF);
            }
        } catch (Exception ignored) {
        }
        return -3;
    }

    // Not direct power into a block
    // Trapped chests give power but there's no packet to the client to actually apply this... ignore trapped chests
    // just like mojang did!
    public int getRawPowerAtState(BlockFace face, int x, int y, int z) {
        WrappedBlockState block = getBlock(x, y, z);

        if (block.getType() == StateTypes.REDSTONE_BLOCK) {
            return 15;
        } else if (block.getType() == StateTypes.DETECTOR_RAIL) { // Rails have directional requirement
            return block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.REDSTONE_TORCH) {
            return face != BlockFace.UP && block.isLit() ? 15 : 0;
        } else if (block.getType() == StateTypes.REDSTONE_WIRE) {
            BlockFace needed = face.getOppositeFace();

            BlockFace badOne = needed.getCW();
            BlockFace badTwo = needed.getCCW();

            boolean isPowered = false;
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_13)) {
                switch (needed) {
                    case DOWN:
                        isPowered = true;
                        break;
                    case NORTH:
                        isPowered = block.getNorth() == North.TRUE;
                        if (isPowered && (badOne == BlockFace.NORTH || badTwo == BlockFace.NORTH)) {
                            return 0;
                        }
                        break;
                    case SOUTH:
                        isPowered = block.getSouth() == South.TRUE;
                        if (isPowered && (badOne == BlockFace.SOUTH || badTwo == BlockFace.SOUTH)) {
                            return 0;
                        }
                        break;
                    case WEST:
                        isPowered = block.getWest() == West.TRUE;
                        if (isPowered && (badOne == BlockFace.WEST || badTwo == BlockFace.WEST)) {
                            return 0;
                        }
                        break;
                    case EAST:
                        isPowered = block.getEast() == East.TRUE;
                        if (isPowered && (badOne == BlockFace.EAST || badTwo == BlockFace.EAST)) {
                            return 0;
                        }
                        break;
                }
            } else {
                isPowered = true; // whatever, just go off the block's power to see if it connects
            }

            return isPowered ? block.getPower() : 0;
        } else if (block.getType() == StateTypes.REDSTONE_WALL_TORCH) {
            return block.getFacing() != face && block.isLit() ? 15 : 0;
        } else if (block.getType() == StateTypes.DAYLIGHT_DETECTOR) {
            return block.getPower();
        } else if (block.getType() == StateTypes.OBSERVER) {
            return block.getFacing() == face && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.REPEATER) {
            return block.getFacing() == face && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.LECTERN) {
            return block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.TARGET) {
            return block.getPower();
        }

        return 0;
    }

    // Redstone can power blocks indirectly by directly powering a block next to the block to power
    public int getDirectSignalAtState(BlockFace face, int x, int y, int z) {
        WrappedBlockState block = getBlock(x, y, z);

        if (block.getType() == StateTypes.DETECTOR_RAIL) { // Rails hard power block below itself
            boolean isPowered = block.hasProperty(StateValue.POWERED) && block.isPowered();
            return face == BlockFace.UP && isPowered ? 15 : 0;
        } else if (block.getType() == StateTypes.REDSTONE_TORCH) {
            return face != BlockFace.UP && block.isLit() ? 15 : 0;
        } else if (block.getType() == StateTypes.LEVER || BlockTags.BUTTONS.contains(block.getType())) {
            return block.getFacing().getOppositeFace() == face && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.REDSTONE_WALL_TORCH) {
            return face == BlockFace.DOWN && block.isLit() ? 15 : 0;
        } else if (block.getType() == StateTypes.LECTERN) {
            return face == BlockFace.UP && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.OBSERVER) {
            return block.getFacing() == face && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.REPEATER) {
            return block.getFacing() == face && block.isPowered() ? 15 : 0;
        } else if (block.getType() == StateTypes.REDSTONE_WIRE) {
            BlockFace needed = face.getOppositeFace();

            BlockFace badOne = needed.getCW();
            BlockFace badTwo = needed.getCCW();

            boolean isPowered = false;
            switch (needed) {
                case DOWN:
                case UP:
                    break;
                case NORTH:
                    isPowered = block.getNorth() == North.TRUE;
                    if (isPowered && (badOne == BlockFace.NORTH || badTwo == BlockFace.NORTH)) {
                        return 0;
                    }
                    break;
                case SOUTH:
                    isPowered = block.getSouth() == South.TRUE;
                    if (isPowered && (badOne == BlockFace.SOUTH || badTwo == BlockFace.SOUTH)) {
                        return 0;
                    }
                    break;
                case WEST:
                    isPowered = block.getWest() == West.TRUE;
                    if (isPowered && (badOne == BlockFace.WEST || badTwo == BlockFace.WEST)) {
                        return 0;
                    }
                    break;
                case EAST:
                    isPowered = block.getEast() == East.TRUE;
                    if (isPowered && (badOne == BlockFace.EAST || badTwo == BlockFace.EAST)) {
                        return 0;
                    }
                    break;
            }

            return isPowered ? block.getPower() : 0;
        }

        return 0;
    }

    public Column getChunk(int chunkX, int chunkZ) {
        long chunkPosition = chunkPositionToLong(chunkX, chunkZ);
        return chunks.get(chunkPosition);
    }

    @Override
    public boolean isChunkLoaded(int chunkX, int chunkZ) {
        long chunkPosition = chunkPositionToLong(chunkX, chunkZ);
        return chunks.containsKey(chunkPosition);
    }

    public boolean areChunksUnloadedAt(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (maxY < minHeight || minY >= maxHeight) {
            return true;
        }

        minX >>= 4;
        minZ >>= 4;
        maxX >>= 4;
        maxZ >>= 4;

        for (int i = minX; i <= maxX; i++) {
            for (int j = minZ; j <= maxZ; j++) {
                if (!isChunkLoaded(i, j)) {
                    return true;
                }
            }
        }

        return false;
    }

    public void addToCache(Column chunk, int chunkX, int chunkZ, TileEntity[] tileEntities) {
        long chunkPosition = chunkPositionToLong(chunkX, chunkZ);
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            Column previous = chunks.put(chunkPosition, ChunkSectionCache.shareColumnSections(chunk));
            if (previous != null) ChunkSectionCache.releaseColumnSections(previous);
            player.compensatedGeysers.addChunkToCache(chunk, tileEntities, minHeight);
        });
    }

    public StateType getBlockType(double x, double y, double z) {
        return getBlock((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)).getType();
    }

    public WrappedBlockState getBlock(double x, double y, double z) {
        return getBlock((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    public float getFluidLevelAt(int x, int y, int z) {
        return Math.max(getWaterFluidLevelAt(x, y, z), getLavaFluidLevelAt(x, y, z));
    }

    public Fluid getFluidAt(int x, int y, int z) {
        WrappedBlockState block = getBlock(x, y, z);
        boolean unifiedFluids = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4);
        if (Materials.isWater(player.getClientVersion(), block)) {
            return unifiedFluids || Materials.isWaterSource(player.getClientVersion(), block) ? Fluids.WATER : Fluids.FLOWING_WATER;
        }

        if (block.getType() == StateTypes.LAVA) {
            return unifiedFluids || block.getLevel() == 0 ? Fluids.LAVA : Fluids.FLOWING_LAVA;
        }

        return Fluids.EMPTY;
    }

    public boolean isWaterSourceBlock(int x, int y, int z) {
        WrappedBlockState bukkitBlock = getBlock(x, y, z);
        return Materials.isWaterSource(player.getClientVersion(), bukkitBlock);
    }

    public boolean containsLiquid(SimpleCollisionBox box) {
        return Collisions.hasMaterial(player, box, (block, x, y, z) -> Materials.isWater(player.getClientVersion(), block) || block.getType() == StateTypes.LAVA);
    }

    public float getLavaFluidLevelAt(int x, int y, int z) {
        WrappedBlockState magicBlockState = getBlock(x, y, z);
        WrappedBlockState magicBlockStateAbove = getBlock(x, y + 1, z);

        if (magicBlockState.getType() != StateTypes.LAVA) return 0f;
        if (magicBlockStateAbove.getType() == StateTypes.LAVA) return 1f;

        int level = magicBlockState.getLevel();

        // If it is lava or flowing lava
        if (level >= 8) {
            // Falling lava has a level of 8
            return 8 / 9f;
        }

        return (8 - level) / 9f;
    }

    public boolean containsLava(SimpleCollisionBox box) {
        return Collisions.hasMaterial(player, box, (block, x, y, z) -> block.getType() == StateTypes.LAVA);
    }

    public float getWaterFluidLevelAt(double x, double y, double z) {
        return getWaterFluidLevelAt(GrimMath.floor(x), GrimMath.floor(y), GrimMath.floor(z));
    }

    public float getWaterFluidLevelAt(int x, int y, int z) {
        WrappedBlockState wrappedBlock = getBlock(x, y, z);
        boolean isWater = Materials.isWater(player.getClientVersion(), wrappedBlock);

        if (!isWater) return 0f;

        // If water has water above it, it's block height is 1, even if it's waterlogged
        if (Materials.isWater(player.getClientVersion(), getBlock(x, y + 1, z))) {
            return 1f;
        }

        // If it is water or flowing water
        if (wrappedBlock.getType() == StateTypes.WATER) {
            int level = wrappedBlock.getLevel();

            // Falling water has a level of 8
            if ((level & 0x8) == 8) return 8 / 9f;

            return (8 - level) / 9f;
        }

        // The block is water, isn't water material directly, and doesn't have block above, so it is waterlogged
        // or another source-like block such as kelp.
        return 8 / 9F;
    }

    public void removeChunkLater(int chunkX, int chunkZ) {
        long chunkPosition = chunkPositionToLong(chunkX, chunkZ);
        player.latencyUtils.addRealTimeTask(player.lastTransactionSent.get(), () -> {
            Column column = chunks.remove(chunkPosition);
            if (column != null) {
                ChunkSectionCache.releaseColumnSections(column);
                player.compensatedGeysers.removeChunk(chunkX, chunkZ, column.chunks().length);
            }
        });
    }

    public void setDimension(DimensionType dimension, User user) {
        // No world height NBT
        if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_17)) return;

        minHeight = dimension.getMinY();
        maxHeight = minHeight + dimension.getHeight();
    }

    public WrappedBlockState getBlock(@NotNull Vector3dm blockPos) {
        return getBlock(blockPos.getX(), blockPos.getY(), blockPos.getZ());
    }
}
