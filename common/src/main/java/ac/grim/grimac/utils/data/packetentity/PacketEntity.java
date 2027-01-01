// This file was designed and is an original check for GrimAC
// Copyright (C) 2021 DefineOutside
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License
// along with this program.  If not, see <http://www.gnu.org/licenses/>.
package ac.grim.grimac.utils.data.packetentity;

import com.github.retrooper.packetevents.protocol.vector.positionpath.PositionPath;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.interpolation.EntityInterpolation;
import ac.grim.grimac.utils.data.interpolation.EntityInterpolations;
import ac.grim.grimac.utils.data.TrackedPosition;
import ac.grim.grimac.utils.data.VehicleLerp;
import ac.grim.grimac.utils.data.attribute.ValuedAttribute;
import ac.grim.grimac.utils.enums.Pose;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import com.github.retrooper.packetevents.protocol.attribute.Attribute;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.util.Vector3d;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

// You may not copy this check unless your anticheat is licensed under GPL
public class PacketEntity extends TypedPacketEntity {

    public final TrackedPosition trackedServerPosition;
    // What the server said, or what the client had when it last controlled this
    public boolean onGround;
    // Whether the client was interpolating it in the last tick
    public boolean wasInterpolated;
    protected final Map<Attribute, ValuedAttribute> attributeMap = new IdentityHashMap<>();
    // TODO in what cases is UUID null in 1.9+?
    @Getter
    private final UUID uuid; // NULL ON VERSIONS BELOW 1.9 (or for some entities, apparently??)
    @Getter
    public PacketEntity riding;
    public final List<PacketEntity> passengers = new ArrayList<>(0);
    public boolean isDead = false;
    public boolean isBaby = false;
    public boolean hasGravity = true;
    protected final GrimPlayer player;
    private EntityInterpolation interpolation;
    private Object2IntMap<PotionType> potionsMap = null;
    public boolean trackEntityEquipment = false;
    private EnumMap<EquipmentSlot, ItemStack> equipment = null;
    public Pose currentPose = Pose.STANDING;
    public Pose transitionalPose = null;

    public PacketEntity(GrimPlayer player, EntityType type) {
        super(type);
        this.player = player;
        this.uuid = null;
        initAttributes(player);
        this.trackedServerPosition = new TrackedPosition();
    }

    public PacketEntity(GrimPlayer player, UUID uuid, EntityType type, double x, double y, double z) {
        super(type);
        this.player = player;
        this.uuid = uuid;
        initAttributes(player);
        this.trackedServerPosition = new TrackedPosition();
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_9)) { // Thanks ViaVersion
            trackedServerPosition.setPos(new Vector3d(((int) (x * 32)) / 32d, ((int) (y * 32)) / 32d, ((int) (z * 32)) / 32d));
        } else {
            this.trackedServerPosition.setPos(new Vector3d(x, y, z));
        }
        final Vector3d pos = trackedServerPosition.getPos();
        this.interpolation = EntityInterpolations.create(player, this, new SimpleCollisionBox(pos.x, pos.y, pos.z, pos.x, pos.y, pos.z, false));
    }

    protected void trackAttribute(@NotNull Attribute attribute, @NotNull ValuedAttribute valuedAttribute) {
        if (attributeMap.containsKey(attribute)) {
            throw new IllegalArgumentException("Attribute already exists on entity!");
        }

        attributeMap.put(attribute, valuedAttribute);
    }

    protected void initAttributes(GrimPlayer player) {
        trackAttribute(Attributes.SCALE, ValuedAttribute.ranged(1.0, 0.0625, 16)
                .requiredVersion(player, ClientVersion.V_1_20_5)
                .withGetRewriter(this::clampScale));
        trackAttribute(Attributes.STEP_HEIGHT, ValuedAttribute.ranged(0.6f, 0, 10)
                .requiredVersion(player, ClientVersion.V_1_20_5));
        trackAttribute(Attributes.GRAVITY, ValuedAttribute.ranged(isBoat ? 0.04 : 0.08, -1, 1)
                .requiredVersion(player, ClientVersion.V_1_20_5));
        trackAttribute(Attributes.AIR_DRAG_MODIFIER, ValuedAttribute.ranged(isBoat ? 0.0 : 1.0, 0, 2048)
                .requiredVersion(player, ClientVersion.V_26_2));
        trackAttribute(Attributes.BOUNCINESS, ValuedAttribute.ranged(0.0, 0, 1)
                .requiredVersion(player, ClientVersion.V_26_2));
        trackAttribute(Attributes.FRICTION_MODIFIER, ValuedAttribute.ranged(1.0, 0, 2048)
                .requiredVersion(player, ClientVersion.V_26_2));
    }

    public double clampScale(double scale) {
        return scale;
    }

    public Optional<ValuedAttribute> getAttribute(Attribute attribute) {
        if (attribute == null) return Optional.empty();
        return Optional.ofNullable(attributeMap.get(attribute));
    }

    public void setAttribute(Attribute attribute, double value) {
        ValuedAttribute property = attributeMap.get(attribute);
        if (property == null) {
            throw new IllegalArgumentException("Cannot set attribute " + attribute.getName() + " for entity " + getType().getName() + "!");
        }
        property.override(value);
    }

    public void beginPoseTransition(Pose targetPose) {
        this.transitionalPose = targetPose;
    }

    public void completePoseTransition(Pose finalPose) {
        this.currentPose = finalPose;
        this.transitionalPose = null;
    }

    public double getAttributeValue(Attribute attribute) {
        final ValuedAttribute property = attributeMap.get(attribute);
        if (property == null) {
            throw new IllegalArgumentException("Cannot get attribute " + attribute.getName() + " for entity " + getType().getName() + "!");
        }
        return property.get();
    }

    public void resetAttributes() {
        attributeMap.values().forEach(ValuedAttribute::reset);
    }

    // Set the old packet location to the new one
    // Set the new packet location to the updated packet location
    public void onFirstTransaction(boolean relative, boolean hasPos, double relX, double relY, double relZ,
                                   @Nullable Float packetXRot, @Nullable Float packetYRot, GrimPlayer player, @Nullable PositionPath path, boolean positionSync, int transaction) {
        if (path != null) {
            trackedServerPosition.setPos(path.getEndPosition());
        } else if (hasPos) {
            if (relative) {
                // This only matters for 1.9+ clients, but it won't hurt 1.8 clients either... align for imprecision
                final double scale = trackedServerPosition.getScale();
                Vector3d vec3d;
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16)) {
                    vec3d = trackedServerPosition.withDelta(TrackedPosition.pack(relX, scale), TrackedPosition.pack(relY, scale), TrackedPosition.pack(relZ, scale));
                } else {
                    vec3d = trackedServerPosition.withDeltaLegacy(TrackedPosition.packLegacy(relX, scale), TrackedPosition.packLegacy(relY, scale), TrackedPosition.packLegacy(relZ, scale));
                }
                trackedServerPosition.setPos(vec3d);
            } else {
                // ViaVersion desync's here for teleports
                // It simply teleports the entity with its position divided by 32... ignoring the offset this causes.
                // Thanks a lot ViaVersion!  Please don't fix this, or it will be a pain to support.
                if (player.getClientVersion().isOlderThan(ClientVersion.V_1_9)) {
                    trackedServerPosition.setPos(new Vector3d(((int) (relX * 32)) / 32d, ((int) (relY * 32)) / 32d, ((int) (relZ * 32)) / 32d));
                } else {
                    trackedServerPosition.setPos(new Vector3d(relX, relY, relZ));
                }
            }
        }

        interpolation.begin(path, relative, hasPos, relX, relY, relZ, packetXRot, packetYRot, positionSync, transaction);
    }

    public void onSecondTransaction(int transaction) {
        if (interpolation != null) {
            interpolation.confirm(transaction);
        }
    }

    public void initializeInterpolationRotation(float yaw, float pitch) {
        if (interpolation != null) {
            interpolation.initializeRotation(yaw, pitch);
        }
    }

    public void onMovement(boolean tickingReliably) {
        wasInterpolated = interpolation != null && interpolation.tick(tickingReliably);
    }

    public boolean isInterpolating() {
        return wasInterpolated && interpolation.hasStepsLeft();
    }

    public boolean hasPassenger(PacketEntity entity) {
        return passengers.contains(entity);
    }

    // Vanilla's Entity#getRootVehicle, two entities share a vehicle stack when their roots match
    public PacketEntity getRootVehicle() {
        PacketEntity root = this;
        while (root.riding != null) root = root.riding;
        return root;
    }

    public void mount(PacketEntity vehicle) {
        if (riding != null) eject();
        vehicle.passengers.add(this);
        riding = vehicle;
    }

    public void eject() {
        if (riding != null) {
            riding.passengers.remove(this);
        }
        this.riding = null;
    }

    // This is for handling riding and entities attached to one another.
    public void setPositionRaw(GrimPlayer player, SimpleCollisionBox box) {
        // I'm disappointed in you mojang.  Please don't set the packet position as it desyncs it...
        // But let's follow this flawed client-sided logic! (1.21.2 finally fixed it)
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2)) {
            this.trackedServerPosition.setPos(new Vector3d((box.maxX - box.minX) / 2 + box.minX, box.minY, (box.maxZ - box.minZ) / 2 + box.minZ));
        }
        // This disables interpolation
        if (interpolation == null) {
            interpolation = EntityInterpolations.create(player, this, box);
        }
        interpolation.reset(box);
    }

    public SimpleCollisionBox getPossibleLocationBoxes() {
        return interpolation.position();
    }

    // The client has control of this now, but it still finishes the interpolation
    public VehicleLerp takeControl(boolean tickedAlready) {
        final Vector3dm earliest = interpolation.earliestPosition();
        final List<SimpleCollisionBox> locations = new ArrayList<>();
        locations.add(getPossibleLocationBoxes());
        interpolation.confirm(Integer.MAX_VALUE); // It most likely got the last packet too
        final boolean hadStepsLeft = interpolation.hasStepsLeft();
        for (onMovement(true); wasInterpolated && locations.size() <= 10; onMovement(true)) locations.add(getPossibleLocationBoxes());
        int steps = locations.size() - 1;
        // If it was there already they send where it really is. 26.4+ can still have some rounding left then
        final boolean isInterpolated = hadStepsLeft && steps > 0;
        // It ends up exactly there, 26.4+ has some room for rounding around it
        final Vector3d serverPosition = trackedServerPosition.getPos();
        final Vector3dm target = VectorUtils.cutBoxToVector(serverPosition.getX(), serverPosition.getY(), serverPosition.getZ(), locations.get(steps));
        // It most likely started as early as it could, so go by the first tick it could be there
        while (steps > 0 && VectorUtils.cutBoxToVector(target, locations.get(steps - 1)).distance(target) < 1e-6) steps--;
        Vector3dm start = earliest != null ? earliest : VectorUtils.cutBoxToVector(target, locations.get(0));
        List<Vector3dm> path = null;
        if (earliest == null) {
            path = new ArrayList<>();
            for (int i = tickedAlready ? 0 : 1; i <= steps; i++) {
                final Vector3dm straight = target.clone().subtract(start).multiply((double) i / Math.max(1, steps)).add(start);
                path.add(VectorUtils.cutBoxToVector(straight, locations.get(i)).subtract(target));
            }
        }
        if (tickedAlready && steps > 0) {
            start = start.clone().subtract(target.clone().subtract(start).multiply(1D / steps));
            steps++;
        }
        return new VehicleLerp(start, target, steps, isInterpolated ? Math.max(steps, 3) : 0, onGround, path);
    }

    public SimpleCollisionBox getPossibleCollisionBoxes() {
        return interpolation.hitbox(player, this);
    }

    public OptionalInt getPotionEffectLevel(PotionType effect) {
        // A signed legacy amplifier can itself be -1.
        return hasPotionEffect(effect) ? OptionalInt.of(potionsMap.getInt(effect)) : OptionalInt.empty();
    }

    public boolean hasPotionEffect(PotionType effect) {
        return potionsMap != null && potionsMap.containsKey(effect);
    }

    public void addPotionEffect(PotionType effect, int amplifier) {
        if (potionsMap == null) {
            potionsMap = new Object2IntOpenHashMap<>();
        }
        potionsMap.put(effect, amplifier);
    }

    public void removePotionEffect(PotionType effect) {
        if (potionsMap == null) return;
        potionsMap.removeInt(effect);
    }

    // Mojang makes this default to true and overrides it for everything where it isn't
    // That's too much work for us to replicate...
    // This is temporary hack and technically wrong
    /* By Default every entity in the game cannot be hit by player crosshair. This is overwritten as follows as of 1.21.1:
      Most Boats, Minecart's, TNT, Falling Blocks, and LivingEntities can only be hit if they're not removed
      Every single BlockAttachedEntity can be hit (Leashes and other decorations)
      End Crystals and IntersecetionEntities can be hit
      Ender Dragon entity itself cannot be hit but its parts can be
      ArmorStands can only be hit if they're not removed AND they're not markers.
      Of all Projectiles, only redirectable ones (Fireballs - not blaze fireballs, Wind Charge, and Breeze Wind charges) can be hit
      Persistent Projectiles can only be hit if they're not on the ground and redirectable
    */
    // TLDR If we want to get 90% of the way there everything can be hit except for fishing rod bobbers, arrows, and marker armor stands
    public boolean canHit() {
        return !this.isDead;
    }

    public void setItemBySlot(EquipmentSlot slot, ItemStack item) {
        if (item == ItemStack.EMPTY && getItemBySlot(slot) == ItemStack.EMPTY) {
            return;
        }

        if (equipment == null) {
            equipment = new EnumMap<>(EquipmentSlot.class);
        }

        equipment.put(slot, item);
    }

    public ItemStack getItemBySlot(EquipmentSlot slot) {
        if (equipment == null) {
            return ItemStack.EMPTY;
        }

        return equipment.getOrDefault(slot, ItemStack.EMPTY);
    }

    public boolean hasItemInSlot(EquipmentSlot slot) {
        if (equipment == null) {
            return false;
        }

        ItemStack item = equipment.get(slot);
        return item != null && !item.isEmpty();
    }

}
