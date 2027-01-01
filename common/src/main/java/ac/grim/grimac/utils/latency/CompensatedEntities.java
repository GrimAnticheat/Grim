package ac.grim.grimac.utils.latency;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.ShulkerData;
import ac.grim.grimac.utils.data.TrackerData;
import ac.grim.grimac.utils.data.attribute.ValuedAttribute;
import ac.grim.grimac.utils.data.packetentity.*;
import ac.grim.grimac.utils.data.packetentity.dragon.PacketEntityEnderDragon;
import ac.grim.grimac.utils.nmsutil.BoundingBoxSize;
import ac.grim.grimac.utils.nmsutil.WatchableIndexUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attribute;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.Direction;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.floats.FloatList;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArraySet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

public class CompensatedEntities {

    public static final UUID SPRINTING_MODIFIER_UUID = UUID.fromString("662A6B8D-DA3E-4C1C-8813-96EA6097278D");
    public static final UUID SNOW_MODIFIER_UUID = UUID.fromString("1eaf83ff-7207-4596-b37a-d7a07b3ec4ce");

    public final Int2ObjectOpenHashMap<PacketEntity> entityMap = new Int2ObjectOpenHashMap<>(40, 0.7f);
    // Collisions look at these on every query, so they aren't looked up in entityMap. Almost always empty, and read
    // far more than written
    public final List<PacketEntityShulker> shulkers = new CopyOnWriteArrayList<>();
    public final IntArraySet entitiesRemovedThisTick = new IntArraySet();
    public final Int2ObjectOpenHashMap<TrackerData> serverPositionsMap = new Int2ObjectOpenHashMap<>(40, 0.7f);
    public final Object2ObjectOpenHashMap<UUID, UserProfile> profiles = new Object2ObjectOpenHashMap<>();
    public Integer serverPlayerVehicle = null;
    public @Nullable Integer untrackedVehicle = null;
    public boolean hasSprintingAttributeEnabled = false;
    // Sprinting again right before an update without the bonus loses it, right after one keeps it, and we don't see which one it was
    private boolean isSprintingAttributeUnknown;
    // Since their last movement
    private boolean wasSpeedUpdated;
    private boolean didUpdateHaveBonus;
    // They can tick between a transaction and the update behind it, so until the next one they might still have one of these
    private final FloatList speedsBeforeUpdate = new FloatArrayList();
    // Reused by getPossiblePlayerSpeeds
    private final FloatList possibleSpeeds = new FloatArrayList();
    public TrackerData selfTrackedEntity;
    public PacketEntitySelf self;
    private final GrimPlayer player;

    public CompensatedEntities(GrimPlayer player) {
        this.player = player;
        this.self = new PacketEntitySelf(player);
        this.selfTrackedEntity = new TrackerData(0, 0, 0, 0, 0, EntityTypes.PLAYER, player.lastTransactionSent.get());
    }

    public int getPacketEntityID(PacketEntity entity) {
        for (Map.Entry<Integer, PacketEntity> entry : entityMap.int2ObjectEntrySet()) {
            if (entry.getValue() == entity) {
                return entry.getKey();
            }
        }
        return Integer.MIN_VALUE;
    }

    public void tick() {
        this.self.setPositionRaw(player, new SimpleCollisionBox(player.x, player.y, player.z, player.x, player.y, player.z));
        for (PacketEntity vehicle : entityMap.values()) {
            for (PacketEntity passenger : vehicle.passengers) {
                tickPassenger(vehicle, passenger);
            }
        }
    }

    public void removeEntity(int entityID) {
        if (untrackedVehicle != null && untrackedVehicle == entityID) untrackedVehicle = null;

        PacketEntity entity = entityMap.remove(entityID);
        if (entity == null) return;

        if (entity instanceof PacketEntityShulker) shulkers.remove(entity);

        if (entity instanceof PacketEntityEnderDragon dragon) {
            for (int i = 1; i < dragon.getParts().size() + 1; i++) {
                entityMap.remove(entityID + i);
            }
        }

        for (PacketEntity passenger : new ArrayList<>(entity.passengers)) {
            passenger.eject();
        }
    }

    public OptionalInt getSlowFallingAmplifier() {
        return player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_12_2) ? OptionalInt.empty() : getPotionLevelForPlayer(PotionTypes.SLOW_FALLING);
    }

    public OptionalInt getPotionLevelForPlayer(PotionType type) {
        return getEntityInControl().getPotionEffectLevel(type);
    }

    public OptionalInt getPotionLevelForSelfPlayer(PotionType type) {
        return self.getPotionEffectLevel(type);
    }

    public boolean hasPotionEffect(PotionType type) {
        return getEntityInControl().hasPotionEffect(type);
    }

    public PacketEntity getEntityInControl() {
        return self.getRiding() != null ? self.getRiding() : self;
    }

    // The client only sets this if it changes sprinting by itself, not if the server did right before that
    public void setSprintingAttribute(boolean enabled) {
        final boolean isChange = isSprintingAttributeUnknown || hasSprintingAttributeEnabled != enabled;
        final boolean didServerChangeSprinting = player.lastSprinting != player.lastSprintingForSpeed;
        // An update that's still on its way can overwrite it too
        final boolean isUpdateDifferent = !speedsBeforeUpdate.isEmpty() && didUpdateHaveBonus != enabled;
        isSprintingAttributeUnknown = isChange && didServerChangeSprinting || isUpdateDifferent;
        hasSprintingAttributeEnabled = enabled;
    }

    public void removeSprintingAttribute() {
        isSprintingAttributeUnknown = false;
        hasSprintingAttributeEnabled = false;
    }

    public void tickSprintingAttribute() {
        if (player.isSprinting != player.lastSprinting) {
            setSprintingAttribute(player.isSprinting);
        } else if (player.isSprinting != player.lastSprintingForSpeed) {
            // The server did it, so they keep what they had. Only an update without the bonus takes it for sure
            if (hasSprintingAttributeEnabled != player.isSprinting) {
                isSprintingAttributeUnknown = true;
            } else if (wasSpeedUpdated && !player.isSprinting) {
                isSprintingAttributeUnknown = false;
            }
        }
        wasSpeedUpdated = false;
    }

    public void confirmSpeedUpdate() {
        speedsBeforeUpdate.clear();
    }

    public float getPlayerSpeed(boolean sprinting) {
        // Multiplying by 1.3 or 1.3f results in precision loss, you must multiply by 0.3
        final double speed = self.getAttributeValue(Attributes.MOVEMENT_SPEED);
        return (float) (sprinting ? speed + speed * 0.3F : speed);
    }

    // Only valid until the next call
    public FloatList getPossiblePlayerSpeeds() {
        possibleSpeeds.clear();
        possibleSpeeds.addAll(speedsBeforeUpdate);
        addPossibleSpeed(getPlayerSpeed(hasSprintingAttributeEnabled));
        if (isSprintingAttributeUnknown) addPossibleSpeed(getPlayerSpeed(!hasSprintingAttributeEnabled));
        return possibleSpeeds;
    }

    private void addPossibleSpeed(float speed) {
        if (!possibleSpeeds.contains(speed)) possibleSpeeds.add(speed);
    }

    public void updateAttributes(int entityID, List<WrapperPlayServerUpdateAttributes.Property> objects) {
        if (entityID == player.entityID) {
            // Check for sprinting attribute. Note that this value can desync: https://bugs.mojang.com/browse/MC-69459
            for (WrapperPlayServerUpdateAttributes.Property snapshotWrapper : objects) {
                final Attribute attribute = snapshotWrapper.getAttribute();
                if (attribute != Attributes.MOVEMENT_SPEED) continue;

                boolean found = false;
                List<WrapperPlayServerUpdateAttributes.PropertyModifier> modifiers = snapshotWrapper.getModifiers();
                for (WrapperPlayServerUpdateAttributes.PropertyModifier modifier : modifiers) {
                    final ResourceLocation name = modifier.getName();
                    if (name.getKey().equals(SPRINTING_MODIFIER_UUID.toString()) || name.getKey().equals("sprinting")) {
                        found = true;
                        break;
                    }
                }

                // The server can set the player's sprinting attribute
                final FloatList speeds = getPossiblePlayerSpeeds();
                speedsBeforeUpdate.clear();
                speedsBeforeUpdate.addAll(speeds);
                hasSprintingAttributeEnabled = found;
                isSprintingAttributeUnknown = found != player.isSprinting;
                wasSpeedUpdated = true;
                didUpdateHaveBonus = found;
                break;
            }
        }

        PacketEntity entity = player.compensatedEntities.getEntity(entityID);
        if (entity == null) return;

        for (WrapperPlayServerUpdateAttributes.Property snapshotWrapper : objects) {
            Attribute attribute = snapshotWrapper.getAttribute();
            if (attribute == null)
                continue; // TODO: Warn if this happens? Either modded server or bug in packetevents.

            // Rewrite horse.jumpStrength -> modern equivalent
            if (attribute == Attributes.HORSE_JUMP_STRENGTH) {
                attribute = Attributes.JUMP_STRENGTH;
            }

            final Optional<ValuedAttribute> valuedAttribute = entity.getAttribute(attribute);
            if (valuedAttribute.isEmpty()) {
                // Not an attribute we want to track
                continue;
            }

            valuedAttribute.get().with(snapshotWrapper);
        }
    }

    private void tickPassenger(PacketEntity riding, PacketEntity passenger) {
        if (riding == null || passenger == null) {
            return;
        }

        // TODO: is this correct?
        double offset = BoundingBoxSize.getMyRidingOffset(passenger) + BoundingBoxSize.getPassengerRidingOffset(player, riding);
        passenger.setPositionRaw(player, riding.getPossibleLocationBoxes().offset(0, offset, 0));

        for (PacketEntity passengerPassenger : passenger.passengers) {
            tickPassenger(passenger, passengerPassenger);
        }
    }

    public PacketEntity addEntity(int entityID, UUID uuid, EntityType entityType, Vector3d position, float xRot, int data) {
        // Dropped items are all server sided and players can't interact with them (except create them!), save the performance
        // A spawn packet for an ID the client already has replaces that entity, whatever the new one is
        if (entityMap.get(entityID) instanceof PacketEntityShulker replaced) shulkers.remove(replaced);

        if (entityType == EntityTypes.ITEM) return null;

        PacketEntity packetEntity;
        if (EntityTypes.isTypeInstanceOf(entityType, EntityTypes.ABSTRACT_NAUTILUS)) {
            packetEntity = new PacketEntityNautilus(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (EntityTypes.HAPPY_GHAST.equals(entityType)) {
            packetEntity = new PacketEntityHappyGhast(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), xRot);
        } else if (EntityTypes.isTypeInstanceOf(entityType, EntityTypes.CAMEL)) {
            packetEntity = new PacketEntityCamel(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), xRot);
        } else if (EntityTypes.isTypeInstanceOf(entityType, EntityTypes.ABSTRACT_HORSE)) {
            packetEntity = new PacketEntityHorse(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), xRot);
        } else if (entityType == EntityTypes.SULFUR_CUBE) {
            packetEntity = new PacketEntitySizeable(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (entityType == EntityTypes.SLIME || entityType == EntityTypes.MAGMA_CUBE || entityType == EntityTypes.PHANTOM) {
            packetEntity = new PacketEntitySizeable(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (EntityTypes.PIG.equals(entityType)) {
            packetEntity = new PacketEntityRideable(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (EntityTypes.SHULKER.equals(entityType)) {
            packetEntity = new PacketEntityShulker(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
            shulkers.add((PacketEntityShulker) packetEntity);
        } else if (EntityTypes.STRIDER.equals(entityType)) {
            packetEntity = new PacketEntityStrider(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (EntityTypes.isTypeInstanceOf(entityType, EntityTypes.BOAT) || EntityTypes.CHICKEN.equals(entityType)) {
            packetEntity = new PacketEntityTrackXRot(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), xRot);
        } else if (EntityTypes.FISHING_BOBBER.equals(entityType)) {
            packetEntity = new PacketEntityHook(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), data);
        } else if (EntityTypes.ENDER_DRAGON.equals(entityType)) {
            packetEntity = new PacketEntityEnderDragon(player, uuid, entityID, position.getX(), position.getY(), position.getZ());
        } else if (
                EntityTypes.isTypeInstanceOf(entityType, EntityTypes.ABSTRACT_ARROW)
                || EntityTypes.FIREWORK_ROCKET.equals(entityType)
                || EntityTypes.BLOCK_DISPLAY.equals(entityType)
                || EntityTypes.TEXT_DISPLAY.equals(entityType)
                || EntityTypes.LIGHTNING_BOLT.equals(entityType)
                || EntityTypes.EXPERIENCE_BOTTLE.equals(entityType)
                || EntityTypes.EXPERIENCE_ORB.equals(entityType)
                || EntityTypes.EVOKER_FANGS.equals(entityType)
        ) {
            packetEntity = new PacketEntityUnHittable(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        } else if (EntityTypes.ARMOR_STAND.equals(entityType)) {
            packetEntity = new PacketEntityArmorStand(player, uuid, entityType, position.getX(), position.getY(), position.getZ(), data);
        } else if (EntityTypes.PAINTING.equals(entityType)) {
            packetEntity = new PacketEntityPainting(player, uuid, position.x, position.y, position.z, Direction.values()[data]);
        } else if (EntityTypes.GUARDIAN.equals(entityType)) {
            packetEntity = new PacketEntityGuardian(player, uuid, entityType, position.x, position.y, position.z, false); // can still be an Elder Guardian in 1.8-1.10.2 from entity metadata updates
        } else if (EntityTypes.ELDER_GUARDIAN.equals(entityType)) {
            packetEntity = new PacketEntityGuardian(player, uuid, entityType, position.x, position.y, position.z, true);
        } else if (EntityTypes.SKELETON == entityType) {
            packetEntity = new PacketEntitySkeleton(player, uuid, entityType, position.x, position.y, position.z);
        } else {
            packetEntity = new PacketEntity(player, uuid, entityType, position.getX(), position.getY(), position.getZ());
        }

        entityMap.put(entityID, packetEntity);
        return packetEntity;
    }

    public PacketEntity getEntity(int entityID) {
        if (entityID == player.entityID) {
            return self;
        }
        return entityMap.get(entityID);
    }

    public TrackerData getTrackedEntity(int id) {
        if (id == player.entityID) {
            return selfTrackedEntity;
        }
        return serverPositionsMap.get(id);
    }

    // TODO optimize into if-else chain instead of individual ifs
    public void updateEntityMetadata(int entityID, List<EntityData<?>> watchableObjects) {
        PacketEntity entity = player.compensatedEntities.getEntity(entityID);
        if (entity == null) return;

        // 26.1 added AGE_LOCKED to AgeableMob after BABY, shifting all descendant field indices +1.
        // Only affects entities extending AgeableMob (horses, pigs, striders, tamables, etc.)
        final int ageableOffset = PacketEvents.getAPI().getServerManager().getVersion()
                .isNewerThanOrEquals(ServerVersion.V_26_1) ? 1 : 0;

        if (entity.isAgeable) {
            int id;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_8_8)) {
                id = 12;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                id = 11;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                id = 12;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                id = 14;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                id = 15;
            } else {
                id = 16 + (EntityTypes.isTypeInstanceOf(entity.getType(), EntityTypes.ABSTRACT_PIGLIN) ? 1 : 0); // BABY is still at 16 in 26.1 (AGE_LOCKED is 17, after BABY), for some reason, piglins have their own age metadata??
            }

            // 1.14 good
            EntityData<?> ageableObject = WatchableIndexUtil.getIndex(watchableObjects, id);
            if (ageableObject != null) {
                Object value = ageableObject.getValue();
                // Required because bukkit Ageable doesn't align with minecraft's ageable
                if (value instanceof Boolean) {
                    entity.isBaby = (boolean) value;
                } else if (value instanceof Byte) {
                    entity.isBaby = ((Byte) value) < 0;
                }
            }
        }

        if (entity instanceof PacketEntitySizeable sizeable) {
            int id;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_8_8)) {
                id = 16;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                id = 11;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                id = 12;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                id = 14;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                id = 15;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_26_2)) {
                id = 16;
            } else {
                final EntityType type = sizeable.getType();
                // 26.2 cube mobs have different index (phantoms and others still retain old index)
                final boolean cubeMob = type == EntityTypes.SLIME || type == EntityTypes.MAGMA_CUBE || type == EntityTypes.SULFUR_CUBE;
                if (cubeMob) {
                    id = 18;
                } else {
                    id = 16;
                }
            }

            EntityData<?> sizeObject = WatchableIndexUtil.getIndex(watchableObjects, id);
            if (sizeObject != null) {
                Object value = sizeObject.getValue();
                if (value instanceof Integer) {
                    sizeable.size = (int) value;
                } else if (value instanceof Byte) {
                    sizeable.size = (byte) value;
                }
            }
        }

        if (entity instanceof PacketEntityShulker shulker) {
            int id;

            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                id = 11;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                id = 12;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                id = 14;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                id = 15;
            } else {
                id = 16;
            }

            // Mob's flags are the field before Shulker's own, 1 is no AI
            EntityData<?> mobFlags = WatchableIndexUtil.getIndex(watchableObjects, id - 1);
            if (mobFlags != null && mobFlags.getValue() instanceof Byte flags) {
                shulker.noAI = (flags & 1) != 0;
                // A shulker we collide with exactly tracks its own lid
                if (shulker.isBox()) player.compensatedWorld.openShulkerBoxes.removeIf(data -> data.entity == shulker);
            }

            EntityData<?> shulkerAttached = WatchableIndexUtil.getIndex(watchableObjects, id);

            if (shulkerAttached != null) {
                // This NMS -> Bukkit conversion is great and works in all 11 versions.
                shulker.setFacing(BlockFace.valueOf(shulkerAttached.getValue().toString().toUpperCase()));
            }

            // ATTACH_POS was removed in 1.17, shifting PEEK from id+2 to id+1
            int peekOffset = PacketEvents.getAPI().getServerManager().getVersion()
                    .isNewerThanOrEquals(ServerVersion.V_1_17) ? 1 : 2;
            EntityData<?> height = WatchableIndexUtil.getIndex(watchableObjects, id + peekOffset);
            if (height != null) {
                shulker.setPeek((byte) height.getValue());
                ShulkerData data = new ShulkerData(shulker, player.lastTransactionSent.get(), (byte) height.getValue() == 0);
                player.compensatedWorld.openShulkerBoxes.remove(data);
                if (!shulker.isBox()) player.compensatedWorld.openShulkerBoxes.add(data);
            }
        }

        if (entity instanceof PacketEntityRideable rideable) {
            int offset = 0;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_8_8)) {
                if (entity.getType() == EntityTypes.PIG) {
                    EntityData<?> pigSaddle = WatchableIndexUtil.getIndex(watchableObjects, 16);
                    if (pigSaddle != null) {
                        rideable.hasSaddle = ((byte) pigSaddle.getValue()) != 0;
                    }
                }
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                offset = 5;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                offset = 4;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                offset = 2;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                offset = 1;
            }

            if (entity.getType() == EntityTypes.PIG) {
                // SADDLE removed in 1.21.5, shifting BOOST_TIME from 18→17.
                // ageableOffset naturally cancels this out in 26.1 (BOOST_TIME back at 18).
                if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_5))
                    offset = 1;

                // SADDLE removed in 1.21.5; now handled via equipment
                if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_5)) {
                    EntityData<?> pigSaddle = WatchableIndexUtil.getIndex(watchableObjects, 17 - offset + ageableOffset);
                    if (pigSaddle != null) {
                        rideable.hasSaddle = (boolean) pigSaddle.getValue();
                    }
                }

                EntityData<?> pigBoost = WatchableIndexUtil.getIndex(watchableObjects, 18 - offset + ageableOffset);
                if (pigBoost != null) { // What does 1.9-1.10 do here? Is this feature even here?
                    rideable.boostTimeMax = (int) pigBoost.getValue();
                    rideable.currentBoostTime = 0;
                }
            } else if (entity instanceof PacketEntityStrider) {
                EntityData<?> striderBoost = WatchableIndexUtil.getIndex(watchableObjects, 17 - offset + ageableOffset);
                if (striderBoost != null) {
                    rideable.boostTimeMax = (int) striderBoost.getValue();
                    rideable.currentBoostTime = 0;
                }

                EntityData<?> striderShaking = WatchableIndexUtil.getIndex(watchableObjects, 18 - offset + ageableOffset);
                if (striderShaking != null) {
                    ((PacketEntityStrider) rideable).isShaking = (boolean) striderShaking.getValue();
                }

                // SADDLE removed in 1.21.5; now handled via equipment
                if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_5)) {
                    EntityData<?> striderSaddle = WatchableIndexUtil.getIndex(watchableObjects, 19 - offset + ageableOffset);
                    if (striderSaddle != null) {
                        rideable.hasSaddle = (boolean) striderSaddle.getValue();
                    }
                }
            }
        }

        if (entity instanceof PacketEntityHorse horse) {
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9_4)) {
                int offset = 0;

                if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                    offset = 5;
                } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                    offset = 4;
                } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                    offset = 2;
                } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                    offset = 1;
                }

                EntityData<?> horseByte = WatchableIndexUtil.getIndex(watchableObjects, 17 - offset + ageableOffset);
                if (horseByte != null) {
                    byte info = (byte) horseByte.getValue();

                    horse.isTame = (info & 0x02) != 0;
                    horse.hasSaddle = (info & 0x04) != 0;
                    horse.isRearing = (info & 0x20) != 0;
                }

                // track camel dashing
                if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_20)) {
                    if (entity instanceof PacketEntityCamel camel) {
                        EntityData<?> entityData = WatchableIndexUtil.getIndex(watchableObjects, 18 + ageableOffset);
                        if (entityData != null) {
                            camel.setDashing((boolean) entityData.getValue());

                            // TODO there is: if (!this.firstTick && DASH.equals(accessor)) {
                            // !firstTick condition
                            camel.setDashCooldown(camel.getDashCooldown() == 0 ? 55 : camel.getDashCooldown());
                        }
                    }
                }
            } else {
                EntityData<?> horseByte = WatchableIndexUtil.getIndex(watchableObjects, 16);
                if (horseByte != null) {
                    int info = (int) horseByte.getValue();

                    horse.isTame = (info & 0x02) != 0;
                    // TODO: Check this
                    horse.hasSaddle = (info & 0x04) != 0;
                    // horse.hasSaddle = (info & 0x08) != 0; // 0x08 should be hasChest
                    horse.isRearing = (info & 0x40) != 0;
                }
            }
        }

        if (entity instanceof PacketEntityNautilus nautilus) {
            EntityData<?> entityData = WatchableIndexUtil.getIndex(watchableObjects, 19 + ageableOffset);
            if (entityData != null) {
                nautilus.setDashing((boolean) entityData.getValue());

                // TODO there is: if (!this.firstTick && DASH.equals(accessor)) {
                // !firstTick condition
                nautilus.setDashCooldown(nautilus.getDashCooldown() == 0 ? 40 : nautilus.getDashCooldown());
            }
        }

        if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9_4)) {
            EntityData<?> gravity = WatchableIndexUtil.getIndex(watchableObjects, 5);

            if (gravity != null) {
                Object gravityObject = gravity.getValue();

                if (gravityObject instanceof Boolean) {
                    // Vanilla uses hasNoGravity, which is a bad name IMO
                    // hasGravity > hasNoGravity
                    entity.hasGravity = !((Boolean) gravityObject);
                }
            }
        }

        if (entity.getType() == EntityTypes.FIREWORK_ROCKET) {
            int offset = 0;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_12_2)) {
                offset = 2;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                offset = 1;
            }

            EntityData<?> fireworkWatchableObject = WatchableIndexUtil.getIndex(watchableObjects, 9 - offset);
            if (fireworkWatchableObject == null) return;

            if (fireworkWatchableObject.getValue() instanceof Integer) { // Pre 1.14
                int attachedEntityID = (Integer) fireworkWatchableObject.getValue();
                if (attachedEntityID == player.entityID) {
                    player.fireworks.addNewFirework(entityID);
                }
            } else if (fireworkWatchableObject.getValue() instanceof Optional<?> optional
                    && optional.isPresent() && optional.get() instanceof Integer attachedEntityID
                    && attachedEntityID.equals(player.entityID)) { // 1.14+
                player.fireworks.addNewFirework(entityID);
            }
        }

        if (entity instanceof PacketEntityHook hook) {
            int index;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                index = 5;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                index = 6;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                index = 7;
            } else {
                index = 8;
            }

            EntityData<?> hookWatchableObject = WatchableIndexUtil.getIndex(watchableObjects, index);
            if (hookWatchableObject == null) return;

            Integer attachedEntityID = (Integer) hookWatchableObject.getValue();
            hook.attached = attachedEntityID - 1; // the server adds 1 to the ID
        }

        if (entity instanceof PacketEntityArmorStand) {
            int index;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_9_4)) {
                index = 10;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_13_2)) {
                index = 11;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_14_4)) {
                index = 13;
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_16_5)) {
                index = 14;
            } else {
                index = 15;
            }

            EntityData<?> armorStandByte = WatchableIndexUtil.getIndex(watchableObjects, index);
            if (armorStandByte != null) {
                byte info = (Byte) armorStandByte.getValue();

                entity.isBaby = (info & 0x01) != 0; // technically this is IsSmall which is a different tag, but it has the same effect for us
                ((PacketEntityArmorStand) entity).isMarker = (info & 0x10) != 0;
            }
        }

        if (entity instanceof PacketEntityGuardian && PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_11)) {
            int index;
            int isElderlyBitMask;
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_9)) {
                index = 16;
                isElderlyBitMask = 0x04; // the wiki is wrong 0x02 is not "Is Elderly"
            } else if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_10)) {
                index = 11;
                isElderlyBitMask = 0x04;
            } else {
                index = 12;
                isElderlyBitMask = 0x04;
            }

            EntityData<?> guardianByte = WatchableIndexUtil.getIndex(watchableObjects, index);
            if (guardianByte != null) {
                int info = (Integer) guardianByte.getValue(); // wiki says this is a byte but testing on 1.8 shows it's an integer
                ((PacketEntityGuardian) entity).isElder = (info & isElderlyBitMask) != 0;
            }
        }

        if (entity instanceof PacketEntitySkeleton skeleton && PacketEvents.getAPI().getServerManager().getVersion().isOlderThanOrEquals(ServerVersion.V_1_8_8)) {
            EntityData<?> skeletonTypeObject = WatchableIndexUtil.getIndex(watchableObjects, 13);
            if (skeletonTypeObject != null && skeletonTypeObject.getValue() instanceof Byte skeletonType) {
                skeleton.isWitherSkeleton = skeletonType == 1;
            }
        }
    }

    public void updateEntityEquipment(int entityId, List<Equipment> equipment) {
        PacketEntity entity = player.compensatedEntities.getEntity(entityId);
        if (entity == null || !entity.trackEntityEquipment) return;

        for (Equipment equipmentItem : equipment) {
            entity.setItemBySlot(equipmentItem.getSlot(), equipmentItem.getItem());
        }
    }

}
