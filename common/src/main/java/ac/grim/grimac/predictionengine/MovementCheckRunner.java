package ac.grim.grimac.predictionengine;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.impl.prediction.Phase;
import ac.grim.grimac.checks.impl.vehicle.VehicleC;
import ac.grim.grimac.manager.SetbackTeleportUtil;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerCamel;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerHappyGhast;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerHorse;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerNautilus;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerPig;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerPlayer;
import ac.grim.grimac.predictionengine.movementtick.MovementTickerStrider;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineElytra;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineNormal;
import ac.grim.grimac.predictionengine.predictions.rideable.PredictionEngineBoat;
import ac.grim.grimac.predictionengine.predictions.rideable.PredictionEngineRideableUtils;
import ac.grim.grimac.utils.anticheat.update.PositionUpdate;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.IndexedVector3d;
import ac.grim.grimac.utils.data.SetBackData;
import ac.grim.grimac.utils.data.TeleportData;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.VehicleLerp;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityCamel;
import ac.grim.grimac.utils.data.packetentity.PacketEntityHappyGhast;
import ac.grim.grimac.utils.data.packetentity.PacketEntityHorse;
import ac.grim.grimac.utils.data.packetentity.PacketEntityNautilus;
import ac.grim.grimac.utils.data.packetentity.PacketEntityRideable;
import ac.grim.grimac.utils.data.packetentity.PacketEntityTrackXRot;
import ac.grim.grimac.utils.enums.Pose;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Location;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.BoundingBoxSize;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.MainSupportingBlockPosFinder;
import ac.grim.grimac.utils.nmsutil.ReachUtils;
import ac.grim.grimac.utils.nmsutil.Riptide;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import org.jetbrains.annotations.NotNull;

public class MovementCheckRunner extends GrimProcessor {
    // Averaged over 500 predictions (Defaults set slightly above my 3600x results)
    public static double predictionNanos = 0.3 * 1e6;
    // Averaged over 20000 predictions
    public static double longPredictionNanos = 0.3 * 1e6;
    private boolean allowSprintJumpingWithElytra = true;

    public MovementCheckRunner(GrimPlayer player) {
        super(player);
    }

    public void processAndCheckMovementPacket(PositionUpdate data) {
        // The player is in an unloaded chunk and didn't teleport
        // OR
        // This teleport wasn't valid as the player STILL hasn't loaded this damn chunk.
        // Keep re-teleporting until they load the chunk!
        if (player.getSetbackTeleportUtil().insideUnloadedChunk()) {
            // The player doesn't control this vehicle, we don't care
            final boolean invalidVehicle = player.inVehicle() &&
                    (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_9) ||
                            player.getClientVersion().isOlderThan(ClientVersion.V_1_9));

            if (!invalidVehicle && !data.isTeleport()) {
                // Teleport the player back to avoid players being able to simply ignore transactions
                // We shouldn't simulate movement in unloaded chunks
                player.getSetbackTeleportUtil().executeNonSimulatingForceResync();
            }
        }

        long start = System.nanoTime();
        check(data);
        long length = System.nanoTime() - start;

        if (!player.disableGrim) {
            predictionNanos = (predictionNanos * 499 / 500d) + (length / 500d);
            longPredictionNanos = (longPredictionNanos * 19999 / 20000d) + (length / 20000d);
        }
    }

    // Whether this tick's move is one more step of a glide from the velocity it starts with (the step is the one
    // SetbackTeleportUtil simulates), and not what the tick does without gliding
    private boolean movedLikeAGlide() {
        Vector3dm start = player.clientVelocity;
        Vector3dm step = PredictionEngineElytra.getElytraMovement(player, start.clone(),
                ReachUtils.getLook(player, player.yaw, player.pitch))
                .multiply(player.stuckSpeedMultiplier).multiply(0.99F, 0.98F, 0.99F);
        // collide() marks a step when it finds one. That mark belongs to the tick itself, a probe must not leave it
        final boolean isStepMovement = player.uncertaintyHandler.isStepMovement;
        Vector3dm glided = Collisions.collide(player, step.getX(), step.getY(), step.getZ());
        Vector3dm plain = Collisions.collide(player, start.getX(), start.getY(), start.getZ());
        player.uncertaintyHandler.isStepMovement = isStepMovement;
        return glided.distanceSquared(player.actualMovement) < 1e-8 && plain.distanceSquared(player.actualMovement) > 1e-8;
    }

    /**
     * Moves the vehicle to where the client's interpolation puts it this tick, before it moves by itself
     */
    private void tickVehicleLerp(PacketEntity riding, VehicleLerp lerp) {
        final Vector3dm movement = lerp.lastPosition == null ? new Vector3dm() : lerp.position.clone().subtract(lerp.lastPosition);
        final Vector3dm sent = new Vector3dm(player.x, player.y, player.z);
        // 1.21.5+ moves the target along if there's room, 26.3+ only if it moved far enough
        final Vector3dm target = lerp.target.clone().add(movement);
        final boolean movesTarget = lerp.lastPosition != null && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5)
                && (movement.lengthSquared() > 1.0E-5F || player.getClientVersion().isOlderThan(ClientVersion.V_26_3))
                && Collisions.isEmpty(player, GetBoundingBox.getCollisionBoxForPlayer(player, target.getX(), target.getY(), target.getZ()).expand(-1e-6));
        // If it's still there it didn't move by itself. Like a camel that sits, or if the knockback wasn't there yet
        if (lerp.lastPosition != null && (movesTarget || lerp.hiddenTicksLeft <= 0) && !lerp.wasHit && lerp.target.distance(sent) < 1e-6) {
            lerp.position.subtract(movement);
            movement.multiply(0);
            player.clientVelocity.setX(0).setZ(0);
        } else if (movesTarget) {
            lerp.target = target;
        }

        // It only sends the target if there's at least one more step, we could be one off
        // After a hidden tick we only know the target as well as we predicted that one
        final double precision = lerp.steps > 1 ? Math.max(1e-4, Math.min(1e-2, movement.length() * 0.5)) : Math.max(1e-6, movement.length() * 2e-4 + (lerp.lastPosition == null ? 0 : lerp.uncertainty));
        player.vehicleData.isMovementHidden = lerp.target.distance(sent) < precision && lerp.hiddenTicksLeft-- > 0;
        if (!player.vehicleData.isMovementHidden) {
            lerp.steps = 1;
        } else {
            // It shows how far the vehicle really got in the last one
            final Vector3dm error = sent.clone().subtract(lerp.target).setY(0);
            final double moved = movement.setY(0).lengthSquared();
            if (moved > 0) {
                final double friction = GrimMath.clamp(player.clientVelocity.clone().dot(movement) / moved, 0, 1);
                lerp.position.add(error);
                player.clientVelocity.add(error.multiply(friction));
                lerp.uncertainty = 0;
            }
            lerp.target = sent;
            lerp.steps = Math.max(lerp.steps, 2);
            if (riding.isBoat) {
                // The player only hands it their keys after its first tick
                if (lerp.lastPosition == null) player.vehicleData.vehicleForward = player.vehicleData.vehicleHorizontal = 0;
            } else if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5)) {
                // This is the rotation of the target too, but animals already turned to where the player looks
                if (riding.isHappyGhast || riding instanceof PacketEntityNautilus) {
                    lerp.turn(player.yaw, player.vehicleData.playerYaw, riding.isHappyGhast ? 0.08F : 0.5F);
                    player.yaw = lerp.yaw;
                } else {
                    player.yaw = player.vehicleData.playerYaw % 360; // Not wrapped, a full turn apart gives slightly different sines
                }
                player.pitch = player.vehicleData.playerPitch * 0.5F;
            }
        }

        lerp.step();
        lerp.lastPosition = lerp.position;
        setVehicleStart(lerp.position);
        player.actualMovement = new Vector3dm(player.x - player.lastX, player.y - player.lastY, player.z - player.lastZ);
    }

    private void setVehicleStart(Vector3dm position) {
        player.lastX = position.getX();
        player.lastY = position.getY();
        player.lastZ = position.getZ();
        player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
        player.checkManager.get(Phase.class).setStart(player.boundingBox);
    }

    private void endVehicleLerpTick(VehicleLerp lerp, boolean wasChecked) {
        if (lerp.steps <= 0 || !wasChecked) {
            player.vehicleData.lerp = null;
            return;
        }

        lerp.position = new Vector3dm(player.x, player.y, player.z);
        // Everything else goes by the packet
        if (player.vehicleData.isMovementHidden) {
            player.x = lerp.target.getX();
            player.y = lerp.target.getY();
            player.z = lerp.target.getZ();
        }
    }

    private void handleTeleport(PositionUpdate update) {
        // This cancels it, but not if it's going there anyway
        if (player.vehicleData.lerp != null && player.vehicleData.lerp.target.distance(new Vector3dm(player.x, player.y, player.z)) > 1.0E-5F) {
            player.vehicleData.lerp = null;
        }

        player.lastX = player.x;
        player.lastY = player.y;
        player.lastZ = player.z;

        // Reset velocities
        // Teleporting a vehicle does not reset its velocity
        //
        // In version 1.21.2+, the new teleport system can modify the player's velocity
        // even while the player is in a vehicle
        //
        // However, for some reason, this behaviour does not work correctly in Grim
        // to work around this, we remove the velocity data from the teleport packet
        // in PacketServerTeleport#onPacketSend
        if (!player.inVehicle()) {
            if (update.getTeleportData() == null) {
                player.clientVelocity.setX(0);
                player.clientVelocity.setY(0);
                player.clientVelocity.setZ(0);
                player.lastWasClimbing = 0; // Vertical movement reset
                player.canSwimHop = false; // Vertical movement reset
            } else {
                final SetBackData setback = update.getSetback();
                if (setback == null || setback.getVelocity() == null) {
                    update.getTeleportData().modifyVector(player, player.clientVelocity);
                } else {
                    // Enforce setback velocity?
                    player.clientVelocity.setX(setback.getVelocity().getX());
                    player.clientVelocity.setY(setback.getVelocity().getY());
                    player.clientVelocity.setZ(setback.getVelocity().getZ());
                }

                final TeleportData teleport = update.getTeleportData();
                final boolean resetX = setback != null || !teleport.keepsVelocityX(player);
                final boolean resetY = setback != null || !teleport.keepsVelocityY(player);
                final boolean resetZ = setback != null || !teleport.keepsVelocityZ(player);
                player.checkManager.get(SneakingEstimator.class).onVelocityReset(resetX, resetZ);
                if (resetY) {
                    player.uncertaintyHandler.onGroundUncertain = false;
                    player.uncertaintyHandler.lastPacketWasGroundPacket = false;
                }
                if (resetX && resetY && resetZ) {
                    player.uncertaintyHandler.lastHardCollidingLerpingEntity.clear();
                }
            }
        }

        player.uncertaintyHandler.lastTeleportTicks.reset();
        player.fireworks.possibleVelocities.clear();

        // Teleports OVERRIDE explosions and knockback
        player.checkManager.getExplosionHandler().forceExempt();
        player.checkManager.getKnockbackHandler().forceExempt();

        player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z);

        // Manually call prediction complete to handle teleport
        PredictionComplete predictionComplete = new PredictionComplete(0, update, true);
        player.getSetbackTeleportUtil().onPredictionComplete(predictionComplete);
        player.checkManager.get(Phase.class).onPredictionComplete(predictionComplete);

        player.uncertaintyHandler.lastHorizontalOffset = 0;
        player.uncertaintyHandler.lastVerticalOffset = 0;
    }

    private boolean isEdge(double x, double z) {
        Vector3dm movement = new Vector3dm(x, 0, z);
        return !Collisions.maybeBackOffFromEdge(movement, player, true).equals(movement);
    }

    private void check(PositionUpdate update) {
        player.vehicleData.isMovementHidden = false;
        if (update.isTeleport()) {
            handleTeleport(update);
            return;
        }

        player.intersectedWithNetherPortal = false;
        player.onGround = update.isOnGround();

        // This is here to prevent abuse of sneaking
        // Without this, players could sneak on a flat plane to avoid velocity
        // That would be bad so this prevents it
        if (!player.isFlying && player.isSneaking && Collisions.isAboveGround(player)) {
            // 16 - Magic number to stop people from crashing the server
            // 0.05 - Mojang's magic value that they use to calculate precision of sneaking
            // They move the position back by 0.05 blocks repeatedly until they are above ground
            // So by going forwards 0.05 blocks, we can determine if the player was influenced by this

            // actualMovement is still last tick's here, the edge cuts this tick's movement
            double movedX = GrimMath.clamp(player.x - player.lastX, -16, 16);
            double movedZ = GrimMath.clamp(player.z - player.lastZ, -16, 16);
            double posX = Math.max(0.05, movedX + 0.05);
            double posZ = Math.max(0.05, movedZ + 0.05);
            double negX = Math.min(-0.05, movedX - 0.05);
            double negZ = Math.min(-0.05, movedZ - 0.05);

            Vector3dm NE = Collisions.maybeBackOffFromEdge(new Vector3dm(posX, 0, negZ), player, true);
            Vector3dm NW = Collisions.maybeBackOffFromEdge(new Vector3dm(negX, 0, negZ), player, true);
            Vector3dm SE = Collisions.maybeBackOffFromEdge(new Vector3dm(posX, 0, posZ), player, true);
            Vector3dm SW = Collisions.maybeBackOffFromEdge(new Vector3dm(negX, 0, posZ), player, true);

            // The gap between a fence and a wall is only 0.025 wide, 0.05 steps over it
            boolean isEast = NE.getX() != posX || SE.getX() != posX || isEdge(posX - 0.025, 0);
            boolean isWest = NW.getX() != negX || SW.getX() != negX || isEdge(negX + 0.025, 0);
            boolean isNorth = NE.getZ() != negZ || NW.getZ() != negZ || isEdge(0, negZ + 0.025);
            boolean isSouth = SE.getZ() != posZ || SW.getZ() != posZ || isEdge(0, posZ - 0.025);

            if (isEast) player.uncertaintyHandler.lastStuckEast.reset();
            if (isWest) player.uncertaintyHandler.lastStuckWest.reset();
            if (isNorth) player.uncertaintyHandler.lastStuckNorth.reset();
            if (isSouth) player.uncertaintyHandler.lastStuckSouth.reset();

            if (isEast || isWest || isSouth || isNorth) {
                player.uncertaintyHandler.stuckOnEdge.reset();
            }
        }

        player.compensatedWorld.tickPlayerInPistonPushingArea();
        player.compensatedEntities.tick();

        // The game's movement is glitchy when switching between vehicles
        // This is due to mojang not telling us where the new vehicle's location is
        // meaning the first move gets hidden... beautiful
        //
        // Exiting vehicles does not suffer the same issue
        //
        // It is also glitchy when switching between client vs server vehicle control
        if (player.vehicleData.wasVehicleSwitch || player.vehicleData.lastDummy) {
            player.uncertaintyHandler.lastVehicleSwitch.reset();
        }

        if (player.vehicleData.lastDummy && player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2)) {
            player.clientVelocity.multiply(0.98); // This is vanilla, do not touch
        }

        final PacketEntity riding = player.compensatedEntities.self.getRiding();
        if (player.vehicleData.wasVehicleSwitch || player.vehicleData.lastDummy) {
            update.setTeleport(true);

            // The server moved it until now
            if (riding != null && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2)) {
                if (player.vehicleData.lerp == null) {
                    player.vehicleData.lerp = riding.takeControl(true);
                    // It slows down by 2% per tick until the interpolation starts, and that could have been one tick earlier or later
                    if (riding.isLivingEntity) player.vehicleData.lerp.uncertainty = Math.hypot(player.clientVelocity.getX(), player.clientVelocity.getZ()) * 0.021;
                }
                player.lastOnGround = player.vehicleData.lerp.onGround;
                final Vector3dm position = player.vehicleData.lerp.position;
                player.mainSupportingBlockData = MainSupportingBlockPosFinder.findMainSupportingBlockPos(player, position, player.mainSupportingBlockData, null,
                        GetBoundingBox.getCollisionBoxForPlayer(player, position.getX(), position.getY(), position.getZ()), player.lastOnGround);
            }

            player.vehicleData.lastDummy = false;
            player.vehicleData.wasVehicleSwitch = false;

            if (riding != null) {
                SimpleCollisionBox interTruePositions = riding.getPossibleCollisionBoxes();

                // We shrink the expanded bounding box to what the packet positions can be, for a smaller box
                final float scale = (float) riding.getAttributeValue(Attributes.SCALE);
                float width = BoundingBoxSize.getWidth(player, riding) * scale;
                float height = BoundingBoxSize.getHeight(player, riding) * scale;
                interTruePositions.expand(-width, 0, -width);
                interTruePositions.expandMax(0, -height, 0);

                Vector3dm cutTo = VectorUtils.cutBoxToVector(player.x, player.y, player.z, interTruePositions);

                // Now we need to simulate a tick starting at the most optimal position
                // The start position is never sent, so we assume the most optimal start position
                //
                // Value patching this is not allowed.
                // NoCheatPlus suffers from this type of exploit, so attacks against
                // their similar code may also work on grim.
                //
                // This is the best I can do, but I think it might just work.
                player.lastX = cutTo.getX();
                player.lastY = cutTo.getY();
                player.lastZ = cutTo.getZ();

                player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
            } else {
                // Server always teleports the player when they eject anyways,
                // so just let the player control where they eject within reason, they get set back anyways
                if (VectorUtils.distance(player.lastX, player.lastY, player.lastZ, player.x, player.y, player.z) > 3) {
                    player.getSetbackTeleportUtil().executeForceResync(); // Too far! (I think this value is sane)
                }

                handleTeleport(update);

                if (player.isClimbing) {
                    Vector3dm ladder = player.clientVelocity.clone().setY(0.2);
                    PredictionEngineNormal.staticVectorEndOfTick(player, ladder, player.clientVelocity.getY());
                    player.lastWasClimbing = ladder.getY();
                }
                return;
            }
        }

        final VehicleLerp lerp = riding == null ? null : player.vehicleData.lerp;
        if (lerp != null) setVehicleStart(lerp.position);

        if (player.isInBed != player.lastInBed) {
            update.setTeleport(true);
        }
        player.lastInBed = player.isInBed;

        // Don't check sleeping players
        if (player.isInBed) return;

        if (!player.inVehicle()) {
            if (player.hasGravity != player.playerEntityHasGravity) {
                player.pointThreeEstimator.updatePlayerGravity();
            }
            player.hasGravity = player.playerEntityHasGravity;
        }

        // Check if the player can control their horse, if they are on a horse
        //
        // Player cannot control entities if other players are doing so, although the server will just
        // ignore these bad packets
        // Players cannot control stacked vehicles
        // Again, the server knows to ignore this
        //
        // Therefore, we just assume that the client and server are modded or whatever.
        if (player.inVehicle()) {
            // Players are unable to take explosions in vehicles
            player.checkManager.getExplosionHandler().forceExempt();

            // When in control of the entity, the player sets the entity position to their current position
            riding.setPositionRaw(player, new SimpleCollisionBox(player.x, player.y, player.z, player.x, player.y, player.z));

            if (riding instanceof PacketEntityTrackXRot boat) {
                boat.packetYaw = player.yaw;
                boat.interpYaw = player.yaw;
                boat.steps = 0;
            }

            if (player.hasGravity != riding.hasGravity) {
                player.pointThreeEstimator.updatePlayerGravity();
            }
            player.hasGravity = riding.hasGravity;

            // For whatever reason the vehicle move packet occurs AFTER the player changes slots...
            if (riding instanceof PacketEntityRideable) {
                VehicleC vehicleC = player.checkManager.get(VehicleC.class);

                ItemType requiredItem = riding.getType() == EntityTypes.PIG ? ItemTypes.CARROT_ON_A_STICK : ItemTypes.WARPED_FUNGUS_ON_A_STICK;
                ItemStack mainHand = player.inventory.getHeldItem();
                ItemStack offHand = player.inventory.getOffHand();

                boolean correctMainHand = mainHand.getType() == requiredItem;
                boolean correctOffhand = offHand.getType() == requiredItem;

                if (!correctMainHand && !correctOffhand) {
                    // Entity control cheats!  Set the player back
                    vehicleC.flag();
                } else {
                    vehicleC.reward();
                }
            }
        }

        if (player.isFlying) {
            player.fallDistance = 0;
            player.uncertaintyHandler.lastFlyingTicks.reset();
        }

        player.isClimbing = Collisions.onClimbable(player, player.lastX, player.lastY, player.lastZ);

        player.clientControlledVerticalCollision = Math.abs(player.y % (1 / 64D)) < 0.00001;

        // This isn't the final velocity of the player in the tick, only the one applied to the player
        player.actualMovement = new Vector3dm(player.x - player.lastX, player.y - player.lastY, player.z - player.lastZ);

        player.compensatedEntities.tickSprintingAttribute();

        player.lastJumping = player.isJumping;
        player.isJumping = player.packetStateData.knownInput.jump();

        boolean oldFlying = player.isFlying;
        boolean oldGliding = player.isGliding;
        boolean oldSprinting = player.isSprinting;
        boolean oldSneaking = player.isSneaking;

        // A client starts or stops gliding on the server's say once it has that metadata, and the ping that told us
        // went out in front of the packet. Until it answers a later ping it can have ticked with the ping and without
        // the packet, and that tick still moves the old way. Taken the new way it fits as well (a gliding change gets
        // 0.03 of room) and the next tick then starts from the wrong velocity
        final boolean glidingChangePending = !player.inVehicle()
                && player.lastTransactionReceived.get() == player.packetStateData.glidingChangeTransaction;
        // Starting, before 1.15 only (later clients start a glide themselves): a plain fall moves down by the velocity
        // it started with
        final boolean fellBeforeGliding = glidingChangePending && player.isGliding && !player.wasGliding
                && player.getClientVersion().isOlderThan(ClientVersion.V_1_15)
                // a tick in water or lava moves the same with or without the flag and never gets to the glide
                && !player.wasTouchingWater && !player.wasTouchingLava
                && Math.abs(player.actualMovement.getY() - player.clientVelocity.getY()) < 1e-9;
        // Stopping: one more step of the glide lands on the move
        final boolean glidedAfterStop = glidingChangePending && !player.isGliding && player.wasGliding && movedLikeAGlide();
        if (fellBeforeGliding) player.isGliding = false;
        if (glidedAfterStop) player.isGliding = true;

        // Stop stuff like clients using elytra in a vehicle...
        // Interesting, on a pig or strider, a player can climb a ladder
        if (player.inVehicle()) {
            // Reset fall distance when riding
            //player.fallDistance = 0;
            player.isFlying = false;
            player.isGliding = false;
            player.isSprinting &= riding instanceof PacketEntityCamel; // camels can sprint
            player.isSneaking = false;

            if (riding.getType() != EntityTypes.PIG && riding.getType() != EntityTypes.STRIDER) {
                player.isClimbing = false;
            }
        }

        // The player updates their attribute if it doesn't match the last value
        // This last value can be changed by the server, however.
        //
        // Sprinting status itself does not desync, only the attribute as mojang forgot that the server
        // can change the attribute
        if (!player.inVehicle()) {
            player.speed = player.compensatedEntities.getPlayerSpeed(player.compensatedEntities.hasSprintingAttributeEnabled);
        }

        boolean clientClaimsRiptide = player.packetStateData.tryingToRiptide;
        if (player.packetStateData.tryingToRiptide) {
            long currentTime = System.currentTimeMillis();
            // The client checks this before its tick, with the in water state its last tick's base tick left. That is
            // ours too if that tick was our last base tick. After a tick we ran none for (no movement, a teleport,
            // flying), or on a client that can skip ticks, ours can be older than the client's: those keep the wider check
            boolean isInWater = player.packetStateData.tickEndsSinceBaseTick == 1
                    ? player.compensatedWorld.isRaining || player.wasTouchingWater
                    : player.isInWaterOrRain();

            if (currentTime - player.packetStateData.lastRiptide < 450 || !isInWater || player.packetStateData.riptideUseUnproven) {
                player.packetStateData.tryingToRiptide = false;
            }
            player.packetStateData.riptideUseUnproven = false;

            player.packetStateData.lastRiptide = currentTime;
        }

        SimpleCollisionBox steppingOnBB = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ)
                .expand(player.getMovementThreshold())
                .offset(0.0, player.getClientVersion().isOlderThan(ClientVersion.V_1_15) ? -1.0 : -0.2, 0.0);
        Collisions.forEachCollisionBox(player, steppingOnBB, (block, x, y, z) -> {
            if (block.getType() == StateTypes.SLIME_BLOCK && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)) {
                double blockHeight = 1D;
                double blockAboveHeight = BlockProperties.getBlockCollisionHeight(player, player.compensatedWorld.getBlock(x, y + 1, z));
                if (blockAboveHeight > 0D && blockAboveHeight < 1D) {
                    blockHeight += blockAboveHeight;
                }
                if (Math.abs((y + blockHeight) - player.lastY) <= player.getMovementThreshold()) {
                    player.uncertaintyHandler.isSteppingOnSlime = true;
                    player.uncertaintyHandler.isSteppingOnBouncyBlock = true;
                }
            }

            if (block.getType() == StateTypes.HONEY_BLOCK) {
                if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_14)
                        && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)) {
                    // TODO: is stepping on slime = true?
//                    player.uncertaintyHandler.isSteppingOnSlime = true;
                    player.uncertaintyHandler.isSteppingOnBouncyBlock = true;
                }
                player.uncertaintyHandler.isSteppingOnHoney = true;
            }

            if (BlockTags.BEDS.contains(block.getType()) && Math.abs((y + 0.5625D) - player.lastY) <= player.getMovementThreshold() && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_12)) {
                player.uncertaintyHandler.isSteppingOnBouncyBlock = true;
            }

            if (block.getType() == StateTypes.SHELF_MUSHROOM && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)
                    && (Math.abs((y + 0.6875) - player.lastY) <= player.getMovementThreshold()
                    || Math.abs((y + (block.getAge() == 0 ? 0.5625 : 0.5)) - player.lastY) <= player.getMovementThreshold())) {
                player.uncertaintyHandler.isSteppingOnBouncyBlock = true;
            }

            if (BlockTags.ICE.contains(block.getType())) {
                player.uncertaintyHandler.isSteppingOnIce = true;
            }

            if (block.getType() == StateTypes.BUBBLE_COLUMN && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13)) {
                player.uncertaintyHandler.isSteppingNearBubbleColumn = true;
            }

            if (block.getType() == StateTypes.SCAFFOLDING) {
                player.uncertaintyHandler.isSteppingNearScaffolding = true;
            }
        });

        player.uncertaintyHandler.thisTickSlimeBlockUncertainty = player.uncertaintyHandler.nextTickSlimeBlockUncertainty;
        player.uncertaintyHandler.nextTickSlimeBlockUncertainty = 0;

        SimpleCollisionBox expandedBB = GetBoundingBox.getBoundingBoxFromPosAndSize(player, player.lastX, player.lastY, player.lastZ, 0.001f, 0.001f);

        // Don't expand if the player moved more than 50 blocks this tick (stop netty crash exploit)
        if (player.actualMovement.lengthSquared() < 2500)
            expandedBB.expandToAbsoluteCoordinates(player.x, player.y, player.z);

        expandedBB.expand(Pose.STANDING.width / 2, 0, Pose.STANDING.width / 2);
        expandedBB.expandMax(0, Pose.STANDING.height, 0);

        // if the player is using a version with glitched chest and anvil bounding boxes,
        // and they are intersecting with these glitched bounding boxes
        // give them a decent amount of uncertainty and don't ban them for mojang's stupid mistake
        boolean isGlitchy = player.uncertaintyHandler.isNearGlitchyBlock;

        player.uncertaintyHandler.isNearGlitchyBlock = player.getClientVersion().isOlderThan(ClientVersion.V_1_9)
                && Collisions.hasMaterial(player, expandedBB.copy().expand(0.2),
                (block, x, y, z) -> BlockTags.ANVIL.contains(block.getType())
                        || block.getType() == StateTypes.CHEST || block.getType() == StateTypes.TRAPPED_CHEST);

        player.uncertaintyHandler.isOrWasNearGlitchyBlock = isGlitchy || player.uncertaintyHandler.isNearGlitchyBlock;
        player.uncertaintyHandler.checkForHardCollision();

        if (player.isFlying != player.wasFlying)
            player.uncertaintyHandler.lastFlyingStatusChange.reset();

        if (!player.inVehicle() && (Math.abs(player.x) == 2.9999999E7D || Math.abs(player.z) == 2.9999999E7D)) {
            player.uncertaintyHandler.lastThirtyMillionHardBorder.reset();
        }

        if (player.isFlying && player.getClientVersion().isOlderThan(ClientVersion.V_1_13) && player.compensatedWorld.containsLiquid(player.boundingBox)) {
            player.uncertaintyHandler.lastUnderwaterFlyingHack.reset();
        }

        IndexedVector3d stuckSpeed = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2) ? player.lastStuckSpeedMultiplier : player.stuckSpeedMultiplier;

        int stuckSpeedIndex = stuckSpeed.getIndex();
        int maxStuckSpeed = StuckSpeed.checkStuckSpeed(player, player.getMovementThreshold());
        int minStuckSpeed = StuckSpeed.checkStuckSpeed(player, -player.getMovementThreshold());

        boolean couldBeStuckSpeed = maxStuckSpeed != StuckSpeed.NONE.getIndex();
        boolean hasDifferentStuckSpeeds = maxStuckSpeed != minStuckSpeed; // if 0.03 does not equal
        boolean hasMultipleStuckSpeeds = Integer.bitCount(maxStuckSpeed) > 1; // or there are multiple possible stuck speeds
        boolean lastStuckSpeedNotIncluded = (minStuckSpeed & stuckSpeedIndex) == 0 && (stuckSpeed != StuckSpeed.NONE); // or there is possibility of change since last tick

        player.uncertaintyHandler.shouldSimulateStuckSpeed = hasDifferentStuckSpeeds || hasMultipleStuckSpeeds || lastStuckSpeedNotIncluded;
        player.uncertaintyHandler.stuckSpeedMultiplierMask = maxStuckSpeed;
        player.uncertaintyHandler.minimumStuckSpeedMultiplierMask = minStuckSpeed;

        if (couldBeStuckSpeed) {
            player.uncertaintyHandler.lastStuckSpeedMultiplier.reset();
        }

        player.startTickClientVel = player.clientVelocity;

        boolean wasChecked = false;

        // Exempt if the player is dead or is riding a dead entity
        if (player.compensatedEntities.self.isDead || (riding != null && riding.isDead)) {
            // Dead players can't cheat, if you find a way how they could, open an issue
            player.predictedVelocity = new VectorData(new Vector3dm(), VectorData.VectorType.Dead);
            player.clientVelocity = new Vector3dm();
        } else if (player.disableGrim || (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_8) && player.gamemode == GameMode.SPECTATOR) || player.isFlying || (player.isExemptElytra() && player.isGliding)) {
            // We could technically check spectator but what's the point...
            // Added complexity to analyze a gamemode used mainly by moderators
            //
            // TODO: Re-implement flying support, although LUNAR HAS FLYING CHEATS!!! HOW CAN I CHECK WHEN HALF THE PLAYER BASE IS USING CHEATS???
            player.predictedVelocity = new VectorData(player.actualMovement, VectorData.VectorType.Spectator);
            player.clientVelocity = player.actualMovement.clone();
            player.gravity = 0;
            player.friction = BlockProperties.getModifiedAirDrag(0.91f, player);
            PredictionEngineNormal.staticVectorEndOfTick(player, player.clientVelocity);
            // Nothing else moves the box here, so when they land it would still be where they took off
            if (riding == null) PlayerBaseTick.updatePlayerPose(player);
        } else if (riding == null) {
            wasChecked = true;

            player.depthStriderLevel = (float) player.compensatedEntities.self.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY);
            player.sneakingSpeedMultiplier = (float) player.compensatedEntities.self.getAttributeValue(Attributes.SNEAKING_SPEED);

            // This is wrong and the engine was not designed around stuff like this
            player.verticalCollision = false;

            // Riptiding while on the ground moves the hitbox upwards before any movement code runs
            // It's a pain to support and this is my best attempt
            if (player.lastOnGround && player.packetStateData.tryingToRiptide && !player.inVehicle()) {
                Vector3dm pushingMovement = Collisions.collide(player, 0, 1.1999999F, 0);
                player.verticalCollision = pushingMovement.getY() != 1.1999999F;
                double currentY = player.clientVelocity.getY();

                if (likelyGroundRiptide(pushingMovement)) {
                    player.uncertaintyHandler.thisTickSlimeBlockUncertainty = Math.abs(Riptide.getRiptideVelocity(player).getY()) + (currentY > 0 ? currentY : 0);
                    player.uncertaintyHandler.nextTickSlimeBlockUncertainty = Math.abs(Riptide.getRiptideVelocity(player).getY()) + (currentY > 0 ? currentY : 0);

                    player.lastOnGround = false;
                    player.lastY += pushingMovement.getY();
                    PlayerBaseTick.updatePlayerPose(player);
                    player.boundingBox = GetBoundingBox.getPlayerBoundingBox(player, player.lastX, player.lastY, player.lastZ);
                    player.actualMovement = new Vector3dm(player.x - player.lastX, player.y - player.lastY, player.z - player.lastZ);

                    player.couldSkipTick = true;

                    Collisions.handleInsideBlocks(player);
                }
            }

            PlayerBaseTick.doBaseTick(player);
            new MovementTickerPlayer(player).livingEntityAIStep();
            PlayerBaseTick.updatePowderSnow(player);
            PlayerBaseTick.updatePlayerPose(player);
        } else if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9) && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9)) {
            wasChecked = true;
            player.depthStriderLevel = 0f;
            // The player and server are both on a version with client controlled entities
            // If either or both of the client server version has server controlled entities
            // The player can't use entities (or the server just checks the entities)
            // Up to 26.2 they look for water before they interpolate
            final boolean lerpsFirst = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3);
            if (lerp != null && lerpsFirst) tickVehicleLerp(riding, lerp);
            PlayerBaseTick.doBaseTick(player);
            final PredictionEngineBoat boatEngine = riding.isBoat ? new PredictionEngineBoat(player) : null;
            if (lerp != null && !lerpsFirst) tickVehicleLerp(riding, lerp);
            if (boatEngine != null) {
                // Speed doesn't affect anything with boat movement
                boatEngine.guessBestMovement(0.1f, player);
            } else if (riding instanceof PacketEntityNautilus) {
                new MovementTickerNautilus(player).livingEntityAIStep();
            } else if (riding instanceof PacketEntityCamel) {
                new MovementTickerCamel(player).livingEntityAIStep();
            } else if (riding instanceof PacketEntityHappyGhast) {
                new MovementTickerHappyGhast(player).livingEntityAIStep();
            } else if (riding instanceof PacketEntityHorse) {
                new MovementTickerHorse(player).livingEntityAIStep();
            } else if (riding.getType() == EntityTypes.PIG) {
                new MovementTickerPig(player).livingEntityAIStep();
            } else if (riding.getType() == EntityTypes.STRIDER) {
                new MovementTickerStrider(player).livingEntityAIStep();
                MovementTickerStrider.floatStrider(player);
                Collisions.handleInsideBlocks(player);
            } else {
                wasChecked = false;
            }
        } // If it isn't any of these cases, the player is on a mob they can't control and therefore is exempt

        // No, don't comment about the sqrt call.  It doesn't matter unless you run sqrt thousands of times a second.
        double offset = player.predictedVelocity.vector.distance(player.actualMovement);
        offset = player.uncertaintyHandler.reduceOffset(offset);
        if (player.vehicleData.isMovementHidden) offset = 0;

        if (player.packetStateData.tryingToRiptide != clientClaimsRiptide) {
            player.getSetbackTeleportUtil().executeForceResync(); // Could technically be lag due to packet timings.
        }

        // If the player is abusing a setback in order to gain the onGround status of true.
        // and the player then jumps from this position in the air.
        // Fixes LiquidBounce Jesus NCP, and theoretically AirJump bypass
        //
        // Checking for oldClientVel being too high fixes BleachHack vertical scaffold
        if (player.getSetbackTeleportUtil().getRequiredSetBack() != null && player.getSetbackTeleportUtil().getRequiredSetBack().getTicksComplete() == 1) {
            Vector3dm setbackVel = player.getSetbackTeleportUtil().getRequiredSetBack().getVelocity();
            // A player must have velocity going INTO the ground to be able to jump
            // Otherwise they could ignore upwards velocity that isn't useful into more useful upwards velocity (towering)
            // So if they are supposed to be going upwards, or are supposed to be off the ground, resync
            if (player.predictedVelocity.isJump()
                    && !player.wasTouchingLava && !player.wasTouchingWater
                    && ((setbackVel != null && setbackVel.getY() >= 0) || !Collisions.slowCouldPointThreeHitGround(player, player.lastX, player.lastY, player.lastZ))) {
                player.getSetbackTeleportUtil().executeForceResync();
            }
            boolean lavaBugFix = player.wasTouchingLava && player.predictedVelocity.isJump() &&
                    player.predictedVelocity.vector.getY() < 0.06 && player.predictedVelocity.vector.getY() > -0.02;
            // Player ignored the knockback or is delaying it a tick... bad!
            // A setback without velocity sends no velocity packet, so there is no knockback to take
            if (!player.predictedVelocity.isKnockback() && !lavaBugFix && setbackVel != null && setbackVel.lengthSquared() > 0) {
                // And then send it again!
                player.getSetbackTeleportUtil().executeForceResync();
            }
        }

        // Let's hope this doesn't desync :)
        if (player.getSetbackTeleportUtil().blockOffsets) offset = 0;

        // A tick hidden right before knockback lands is folded into the knockback's move. getOffsetHorizontal gives a
        // knockback vector the movement threshold of room for that (newVectorPointThree), so it still wins the
        // prediction and nothing else marks that a tick may have been skipped
        boolean hiddenBeforeKnockback = wasChecked && player.couldSkipTick
                && player.predictedVelocity.isKnockback() && !player.predictedVelocity.isSetbackKb(player);

        if (player.skippedTickInActualMovement || !wasChecked || hiddenBeforeKnockback)
            player.uncertaintyHandler.lastPointThree.reset();

        // We shouldn't attempt to send this prediction analysis into checks if we didn't predict anything
        player.checkManager.onPredictionFinish(new PredictionComplete(offset, update, wasChecked));

        player.wasLastPredictionCompleteChecked = wasChecked;

        // Patch sprint jumping with elytra exploit
        if (player.platformPlayer != null && player.isGliding && player.predictedVelocity.isJump() && player.isSprinting && !allowSprintJumpingWithElytra) {
            SetbackTeleportUtil.SetbackPosWithVector lastKnownGoodPosition = player.getSetbackTeleportUtil().lastKnownGoodPosition;
            lastKnownGoodPosition.setVector(lastKnownGoodPosition.getVector().multiply(0.6 * 0.91, 1, 0.6 * 0.91));
            player.getSetbackTeleportUtil().executeNonSimulatingSetback();
        }

        if (!wasChecked) {
            // The player wasn't checked, explosion and knockback status unknown
            player.checkManager.getExplosionHandler().forceExempt();
            player.checkManager.getKnockbackHandler().forceExempt();
        }

        player.lastOnGround = player.onGround;
        player.lastSprinting = player.isSprinting;
        player.lastSprintingForSpeed = player.isSprinting;
        player.wasFlying = player.isFlying;
        player.wasGliding = player.isGliding;
        if (fellBeforeGliding) player.isGliding = true;
        if (glidedAfterStop) player.isGliding = false;
        player.wasSwimming = player.isSwimming;
        player.wasSneaking = player.isSneaking;
        player.packetStateData.tryingToRiptide = false;

        // Don't overwrite packet values
        if (player.inVehicle()) {
            player.isFlying = oldFlying;
            player.isGliding = oldGliding;
            player.isSprinting = oldSprinting;
            player.isSneaking = oldSneaking;
        }

        // Has to stop somewhere, it is a byte and would be positive again after 128 ticks
        if (player.riptideSpinAttackTicks >= 0) player.riptideSpinAttackTicks--;
        if (player.predictedVelocity.isTrident())
            player.riptideSpinAttackTicks = 20;

        player.uncertaintyHandler.lastMovementWasZeroPointZeroThree = !player.inVehicle() && player.skippedTickInActualMovement;
        player.uncertaintyHandler.lastMovementWasUnknown003VectorReset = !player.inVehicle() && player.couldSkipTick
                && player.predictedVelocity.isKnockback()
                // Don't let setbacks count
                && !player.predictedVelocity.isSetbackKb(player);
        player.couldSkipTick = false;

        // Logic is if the player was directly 0.03 and the player could control vertical movement in 0.03
        // Or some state of the player changed, so we can no longer predict this vertical movement
        // Or gravity made the player enter 0.03 movement
        // TODO: This needs to be secured better.  isWasAlwaysCertain() seems like a bit of a hack.
        player.uncertaintyHandler.wasZeroPointThreeVertically = !player.inVehicle() &&
                ((player.uncertaintyHandler.lastMovementWasZeroPointZeroThree && player.pointThreeEstimator.controlsVerticalMovement())
                        || !player.pointThreeEstimator.canPredictNextVerticalMovement() || !player.pointThreeEstimator.isWasAlwaysCertain());

        player.uncertaintyHandler.couldHaveHiddenStuckReset = !player.inVehicle() && player.uncertaintyHandler.lastMovementWasZeroPointZeroThree && stuckSpeed.getIndex() != player.predictedVelocity.stuckSpeedMultiplier.getIndex();
        player.uncertaintyHandler.lastPacketWasGroundPacket = player.uncertaintyHandler.onGroundUncertain;
        player.uncertaintyHandler.onGroundUncertain = false;

        PredictionEngineRideableUtils.applyPendingJumps(player);

        player.vehicleData.takeNextInput(player);

        player.dashableEntities.tick();

        player.minAttackSlow = 0;
        player.maxAttackSlow = 0;

        if (lerp != null) {
            // They have to take a hit if they had it for sure, small pushes don't move a camel that sits
            lerp.wasHit = player.likelyKB != null && !player.predictedVelocity.isFirstBreadKb()
                    && Math.hypot(player.likelyKB.vector.getX(), player.likelyKB.vector.getZ()) > 0.1;
        }
        player.likelyKB = null;
        player.firstBreadKB = null;
        player.firstBreadExplosion = null;
        player.likelyExplosions = null;

        player.trigHandler.setOffset(offset);
        player.pointThreeEstimator.endOfTickTick();
        if (lerp != null) endVehicleLerpTick(lerp, wasChecked);
    }

    /**
     * Computes the movement from the riptide, and then uses it to determine whether the player
     * was more likely to be on or off of the ground when they started to riptide
     * <p>
     * A player on ground when riptiding will move upwards by 1.2f
     * We don't know whether the player was on the ground, however, which is why
     * we must attempt to guess here
     * <p>
     * Very reliable.
     *
     * @param pushingMovement The collision result when trying to move the player upwards by 1.2f
     * @return Whether it is more likely that this player was on the ground the tick they riptided
     */
    private boolean likelyGroundRiptide(Vector3dm pushingMovement) {
        // Y velocity gets reset if the player collides vertically
        double riptideYResult = Riptide.getRiptideVelocity(player).getY();

        double riptideDiffToBase = Math.abs(player.actualMovement.getY() - riptideYResult);
        double riptideDiffToGround = Math.abs(player.actualMovement.getY() - riptideYResult - pushingMovement.getY());

        // If the player was very likely to have used riptide on the ground
        // (Patches issues with slime and other desync's)
        return riptideDiffToGround < riptideDiffToBase;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        allowSprintJumpingWithElytra = config.getBooleanElse("exploit.allow-sprint-jumping-when-using-elytra", true);
    }
}
