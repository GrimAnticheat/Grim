package ac.grim.grimac.predictionengine.movementtick;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.PlayerBaseTick;
import ac.grim.grimac.predictionengine.blockeffects.PotentSulfurGeyser;
import ac.grim.grimac.predictionengine.predictions.PredictionEngine;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineElytra;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.EntityPush;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.data.packetentity.PacketEntityShulker;
import ac.grim.grimac.utils.data.packetentity.PacketEntityStrider;
import ac.grim.grimac.utils.data.tags.SyncedTags;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.math.GrimMath;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.EntityTypeTags;
import ac.grim.grimac.utils.nmsutil.FluidFallingAdjustedMovement;
import ac.grim.grimac.utils.nmsutil.GetBoundingBox;
import ac.grim.grimac.utils.nmsutil.MainSupportingBlockPosFinder;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import ac.grim.grimac.utils.team.EntityPredicates;
import ac.grim.grimac.utils.team.EntityTeam;
import ac.grim.grimac.utils.team.TeamHandler;
import ac.grim.grimac.utils.viaversion.ViaVersionUtil;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.states.defaulttags.BlockTags;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.google.common.collect.Iterables;
import com.viaversion.viaversion.api.Via;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Set;

@RequiredArgsConstructor
public class MovementTicker {
    private static final double MINIMUM_CURRENT = 0.0045000000000000005;

    public final GrimPlayer player;

    public static void handleEntityCollisions(GrimPlayer player) {
        handleEntityCollisions(player, player.x, player.y, player.z);
    }

    public static void handleEntityCollisions(GrimPlayer player, double x, double y, double z) {
        // 1.7 and 1.8 do not have player collision
        final boolean serverSupported = PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_9);
        boolean hasEntityPushing = !(player.getClientVersion().isOlderThan(ClientVersion.V_1_9)
                // Check that ViaVersion disables all collisions on a 1.8 server for 1.9+ clients
                || (!serverSupported
                && (!ViaVersionUtil.isAvailable || Via.getConfig().isPreventCollision())));
        if (!hasEntityPushing) return;

        EntityPush push = EntityPush.NONE;
        int possibleCollidingEntities = 0;
        int possibleRiptideEntities = 0;

        // Players in vehicles do not have collisions
        if (!player.inVehicle() && player.gamemode != GameMode.SPECTATOR) {
            // Calculate the offset of the player to colliding other stuff
            SimpleCollisionBox playerBox = GetBoundingBox.getBoundingBoxFromPosAndSize(player, player.lastX, player.lastY, player.lastZ, 0.6f, 1.8f);
            playerBox.encompass(GetBoundingBox.getBoundingBoxFromPosAndSize(player, x, y, z, 0.6f, 1.8f).expand(player.getMovementThreshold()));
            playerBox.expand(0.2);

            final TeamHandler teamHandler = player.checkManager.get(TeamHandler.class);
            final EntityTeam playerTeam = teamHandler != null ? teamHandler.getPlayerTeam() : null;
            for (PacketEntity entity : Iterables.concat(player.compensatedEntities.entityMap.values(), player.compensatedEntities.removedEntities)) {
                SimpleCollisionBox entityBox = entity.getPossibleCollisionBoxes();
                if (entity instanceof PacketEntityShulker shulker) {
                    entityBox.expandToward(shulker.facing.getOppositeFace(), player.uncertaintyHandler.getLidLength(shulker, GetBoundingBox.getEntityDimensions(player, shulker)[0]));
                }
                if (!playerBox.isCollided(entityBox)) continue;

                possibleRiptideEntities++;

                if (!entity.isPushable()) continue;

                // Filters out entities that can't be pushed/collided because of team collision rules
                // Also handles 1.9+ player on 1.8- server with ViaVersion prevent-collision disabled.
                if (serverSupported) {
                    final EntityTeam entityTeam = teamHandler != null ? teamHandler.getEntityTeam(entity) : null;
                    if (!EntityPredicates.canBePushedBy(entityTeam, playerTeam)) continue;
                }

                possibleCollidingEntities++;
                push = push.add(EntityPush.from(player, entity, player.uncertaintyHandler.shulkerPushes));
            }
        }

        if (possibleCollidingEntities > 0) {
            push = push.add(getWeakCurrentPush(player));
        }

        if (player.isGliding && possibleCollidingEntities > 0) {
            // Horizontal starting movement affects vertical movement with elytra, hack around this.
            // This can likely be reduced but whatever, I don't see this as too much of a problem
            player.uncertaintyHandler.yNegativeUncertainty -= 0.05;
            player.uncertaintyHandler.yPositiveUncertainty += 0.05;
            push = push.expand(push.length() * 0.1);
        }

        player.uncertaintyHandler.riptideEntities.add(possibleRiptideEntities);
        player.uncertaintyHandler.entityPush = push.add(player.uncertaintyHandler.carriedEntityPush);
        player.uncertaintyHandler.carriedEntityPush = EntityPush.NONE;
    }

    private static EntityPush getWeakCurrentPush(GrimPlayer player) {
        Vector3dm current = player.baseTickWaterPushing;
        double length = current.length();
        if (length == 0 || length >= MINIMUM_CURRENT || player.getClientVersion().isOlderThan(ClientVersion.V_1_13)) {
            return EntityPush.NONE;
        }

        boolean strengthened = Math.abs(player.baseTickApplied.getX()) > Math.abs(current.getX())
                || Math.abs(player.baseTickApplied.getZ()) > Math.abs(current.getZ());
        Vector3dm missing = current.clone().multiply((strengthened ? -1 : 1) * (MINIMUM_CURRENT / length - 1));
        player.uncertaintyHandler.yNegativeUncertainty += Math.min(0, missing.getY());
        player.uncertaintyHandler.yPositiveUncertainty += Math.max(0, missing.getY());
        return EntityPush.between(missing);
    }

    private boolean isHorizontalCollisionSoft(Vector3dm collide) {
        double horizontalLengthSquared = collide.getX() * collide.getX() + collide.getZ() * collide.getZ();
        if (horizontalLengthSquared < 1E-5F) return false;

        float yawInRadians = player.yaw * (float) (Math.PI / 180.0);
        double sin = player.trigHandler.sin(yawInRadians);
        double cos = player.trigHandler.cos(yawInRadians);

        Vector3dm input = player.predictedVelocity.input;
        if (input != null) {
            return isHorizontalCollisionSoft(collide, horizontalLengthSquared, sin, cos, (float) input.getX(), (float) input.getZ());
        } else { // elytra
            ArrayList<VectorData> results = new ArrayList<>();
            new PredictionEngine().loopVectors(
                    player,
                    Set.of(new VectorData(new Vector3dm(), VectorData.VectorType.Normal)),
                    0,
                    results,
                    false
            );

            for (VectorData data : results) {
                if (isHorizontalCollisionSoft(
                        collide, horizontalLengthSquared,
                        sin, cos,
                        (float) data.input.getX(), (float) data.input.getZ())) {
                    return true;
                }
            }

            return false;
        }
    }

    private boolean isHorizontalCollisionSoft(
            Vector3dm collide, double horizontalLengthSquared,
            double sin, double cos,
            float xxa, float zza) {
        double g = xxa * cos - zza * sin;
        double h = zza * cos + xxa * sin;
        double i = g * g + h * h;
        return i >= 1E-5F && Math.acos((g * collide.getX() + h * collide.getZ()) / Math.sqrt(i * horizontalLengthSquared)) < 0.13962634F;
    }

    private boolean wasStoppedVertically(Vector3dm inputVel, double wantedY) {
        if (player.uncertaintyHandler.wasStoppedVerticallyByEntity()) return true;
        if (wantedY == inputVel.getY()) return false;

        final boolean isStepMovement = player.uncertaintyHandler.isStepMovement;
        final boolean stopped = Collisions.collide(player, inputVel.getX(), wantedY, inputVel.getZ()).getY() != wantedY;
        player.uncertaintyHandler.isStepMovement = isStepMovement;
        return stopped;
    }

    public void move(Vector3dm inputVel, Vector3dm collide) {
        if (player.stuckSpeedMultiplier.getX() < 0.99) {
            player.clientVelocity = new Vector3dm();
            player.uncertaintyHandler.lastStuckSpeedMultiplier.reset();
        }

        player.resetStuckSpeedMultiplier();

        double deltaX = player.clientVelocity.getX(), deltaY = player.clientVelocity.getY(), deltaZ = player.clientVelocity.getZ();
        final boolean xAxis;
        final boolean zAxis;
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_18_2)) {
            xAxis = !GrimMath.equal(inputVel.getX(), collide.getX());
            zAxis = !GrimMath.equal(inputVel.getZ(), collide.getZ());

            player.horizontalCollision = xAxis || zAxis;
            player.softHorizontalCollision = player.horizontalCollision && isHorizontalCollisionSoft(collide);
        } else {
            xAxis = inputVel.getX() != collide.getX();
            zAxis = inputVel.getZ() != collide.getZ();
            player.horizontalCollision = xAxis || zAxis;
        }

        final VectorData start = player.inVehicle() ? player.predictedVelocity.preUncertainty : null;
        final boolean stopped = inputVel.getY() != collide.getY();
        final boolean stoppedBeforeUncertainty = start != null && wasStoppedVertically(inputVel, start.vector.getY());
        player.verticalCollision = stopped || stoppedBeforeUncertainty;

        // Avoid order of collisions being wrong because 0.03 movements
        // Stepping movement USUALLY means the vehicle in on the ground as vehicles can't jump
        // Can be wrong with swim hopping into step, but this is rare and difficult to pull off
        // and would require a huge rewrite to support this rare edge case
        boolean calculatedOnGround = stopped && inputVel.getY() < 0.0D || stoppedBeforeUncertainty && start.vector.getY() < 0.0D;

        // If the player is on the ground with a y velocity of 0, let the player decide (too close to call)
        if (inputVel.getY() == -SimpleCollisionBox.COLLISION_EPSILON && collide.getY() > -SimpleCollisionBox.COLLISION_EPSILON && collide.getY() <= 0 && !player.inVehicle())
            calculatedOnGround = player.onGround;
        player.clientClaimsLastOnGround = player.onGround;

        // Fix step movement inside of water
        // Swim hop into step is very unlikely, as step requires y < 0, while swim hop forces y = 0.3
        if (player.inVehicle() && player.clientControlledVerticalCollision && player.uncertaintyHandler.isStepMovement &&
                (inputVel.getY() <= 0 || player.predictedVelocity.isSwimHop())) {
            calculatedOnGround = true;
        }

        // We can't tell the difference between stepping and swim hopping, so just let the player's onGround status be the truth
        // Pistons/shulkers are a bit glitchy so just trust the client when they are affected by them
        // The player's onGround status isn't given when riding a vehicle, so we don't have a choice in whether we calculate or not
        //
        // Trust the onGround status if the player is near the ground and they sent a ground packet
        if (player.inVehicle() || !player.exemptOnGround()) {
            player.onGround = calculatedOnGround;
        }

        // This is around the place where the new bounding box gets set
        player.boundingBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.x, player.y, player.z);
        // This is how the player checks for fall damage
        // By running fluid pushing for the player
        final PacketEntity riding = player.compensatedEntities.self.getRiding();
        // 1.21.4 never checks its own player for fall damage, and 26.4 no longer does this
        if (player.getClientVersion() != ClientVersion.V_1_21_4 && player.getClientVersion().isOlderThan(ClientVersion.V_26_4)
                && (!player.wasTouchingWater && (riding == null || (!riding.isBoat && !riding.isHappyGhast)))) {
            if (player.getClientVersion().isOlderThanOrEquals(ClientVersion.V_1_21_11)) {
                PlayerBaseTick.updateInWaterStateAndDoWaterCurrentPushing(player);
            } else {
                PlayerBaseTick.updateFluidInteraction(player);
            }
        }

        if (!player.onGround && collide.getY() < 0) {
            player.vehicleData.lastYd = collide.getY();
        }

        // 26.4 counts it after the block effects
        if (player.getClientVersion().isOlderThan(ClientVersion.V_26_4)) {
            Collisions.updateFallDistance(player, collide.getY());
        }

        if (xAxis) player.clientVelocity.setX(BlockProperties.getVelocityAfterHorizontalCollision(player, player.clientVelocity.getX()));
        if (zAxis) player.clientVelocity.setZ(BlockProperties.getVelocityAfterHorizontalCollision(player, player.clientVelocity.getZ()));

        // Striders call the method for inside blocks AGAIN!
        if (riding instanceof PacketEntityStrider) {
            Collisions.handleInsideBlocks(player);
        }

        player.mainSupportingBlockData = MainSupportingBlockPosFinder.findMainSupportingBlockPos(player, player.mainSupportingBlockData, new Vector3d(collide.getX(), collide.getY(), collide.getZ()), player.boundingBox, player.onGround);
        StateType onBlock = BlockProperties.getOnPos(player, player.mainSupportingBlockData, new Vector3d(player.x, player.y, player.z));

        // Hack with 1.14+ poses issue
        if (player.verticalCollision) {
            float blockRestitution = BlockProperties.getBlockBounceRestitution(onBlock, player);
            boolean suppressesBounce = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_2) && BlockTags.SUPPRESSES_BOUNCE.contains(onBlock);
            if (blockRestitution > 0.0F || !suppressesBounce && BlockProperties.getEntityBounciness(player) > 0.0F) {
                applyBlockBounce(blockRestitution, collide, riding);
            } else {
                player.clientVelocity.setY(0);
            }
        }

        collide = PredictionEngine.clampMovementToHardBorder(player, collide);

        // The game disregards movements smaller than 1e-7 (such as in boats)
        if (collide.lengthSquared() <= 1e-7
                // New condition added in 1.21.2
                && (player.getClientVersion().isOlderThan(ClientVersion.V_1_21_2) || inputVel.lengthSquared() - collide.lengthSquared() >= 1e-7)) {
            collide = new Vector3dm();
        } else if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5)) {
            Vector3d from = new Vector3d(player.lastX, player.lastY, player.lastZ);
            Vector3d to = new Vector3d(player.x, player.y, player.z);

            player.addMovementThisTick(new GrimPlayer.Movement(from, to, new Vector3d(deltaX, deltaY, deltaZ)));
        }

        // This is where vanilla moves the bounding box and sets it
        player.predictedVelocity = new VectorData(collide.clone(), player.predictedVelocity.lastVector, player.predictedVelocity.vectorType);

        float f = BlockProperties.getBlockSpeedFactor(player, player.mainSupportingBlockData, new Vector3d(player.x, player.y, player.z));
        player.clientVelocity.multiply(f, 1, f);

        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2)) {
            return;
        }

        // 1.15 and older clients use the handleInsideBlocks method for lava
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_16))
            player.wasTouchingLava = false;

        Collisions.handleInsideBlocks(player);

        if (player.stuckSpeedMultiplier.getX() < 0.9) {
            // Reset fall distance if stuck in block
            player.fallDistance = 0;
        }

        // Flying players are not affected by cobwebs/sweet berry bushes
        if (player.isFlying) {
            player.stuckSpeedMultiplier = StuckSpeed.NONE;
        }
    }

    public void livingEntityAIStep() {
        handleEntityCollisions(player);

        SimpleCollisionBox oldBB = player.boundingBox.copy();

        if (!player.inVehicle()) {
            playerEntityTravel();
        } else {
            livingEntityTravel();
        }

        player.uncertaintyHandler.xNegativeUncertainty = 0;
        player.uncertaintyHandler.xPositiveUncertainty = 0;
        player.uncertaintyHandler.yNegativeUncertainty = 0;
        player.uncertaintyHandler.yPositiveUncertainty = 0;
        player.uncertaintyHandler.zNegativeUncertainty = 0;
        player.uncertaintyHandler.zPositiveUncertainty = 0;

        // A 1.8 player may spawn and get -0.1 gravity instead of -0.08 gravity
        if (player.uncertaintyHandler.lastTeleportTicks.hasOccurredSince(0)) {
            player.uncertaintyHandler.yNegativeUncertainty -= 0.02;
        }

        if (player.isFlying) {
            SimpleCollisionBox playerBox = GetBoundingBox.getCollisionBoxForPlayer(player, player.lastX, player.lastY, player.lastZ);
            if (!Collisions.isEmpty(player, playerBox.copy().offset(0, 0.1, 0))) {
                player.uncertaintyHandler.yPositiveUncertainty = player.flySpeed * 5;
            }

            if (!Collisions.isEmpty(player, playerBox.copy().offset(0, -0.1, 0))) {
                player.uncertaintyHandler.yNegativeUncertainty = player.flySpeed * -5;
            }
        }

        // Work around a bug introduced in 1.14 where a player colliding with an X and Z wall maintains X momentum
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_14) || player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_18_2)) // 1.18.2 fixes this.
            return;

        // YXZ or YZX collision order
        // Except 0.03 causing apparent XZY or ZXY collision order
        // Meaning we should scan upwards!
        oldBB.expand(-SimpleCollisionBox.COLLISION_EPSILON);

        double posX = Math.max(0, player.predictedVelocity.vector.getX()) + SimpleCollisionBox.COLLISION_EPSILON;
        double negX = Math.min(0, player.predictedVelocity.vector.getX()) - SimpleCollisionBox.COLLISION_EPSILON;
        double posZ = Math.max(0, player.predictedVelocity.vector.getZ()) + SimpleCollisionBox.COLLISION_EPSILON;
        double negZ = Math.min(0, player.predictedVelocity.vector.getZ()) - SimpleCollisionBox.COLLISION_EPSILON;

        boolean xAxisCollision = !Collisions.isEmpty(player, oldBB.expandMin(negX, 0, 0).expandMax(posX, 0, 0));
        boolean zAxisCollision = !Collisions.isEmpty(player, oldBB.expandMin(0, 0, negZ).expandMax(0, 0, posZ));

        // Stupid game!  It thinks you are colliding on the Z axis when your Z movement is below 1e-7
        // (This code is rounding the small movements causing this bug)
        // if (Math.abs(p_2124373) < 1.0E-7D) {
        //     return 0.0D;
        // }
        //
        // While there likely is a better implementation to detect this, have fun with fastmath!
        //
        // This combines with the XZ axis bug to create some strange behavior
        zAxisCollision = zAxisCollision || player.actualMovement.getZ() == 0;
        xAxisCollision = xAxisCollision || player.actualMovement.getX() == 0 && player.uncertaintyHandler.lastHardCollidingLerpingEntity.hasOccurredSince(0);

        // Technically we should only give uncertainty on the axis of which this occurs
        // Unfortunately, for some reason, riding entities break this.
        //
        // Also use magic value for gliding, as gliding isn't typical player movement
        if (zAxisCollision && xAxisCollision) {
            double playerSpeed = player.speed;

            if (player.wasTouchingWater) {
                float swimSpeed = 0.02F;
                if (player.depthStriderLevel > 0.0F) {
                    swimSpeed += (((float) player.speed) - swimSpeed) * player.depthStriderLevel / 3.0F;
                }
                playerSpeed = swimSpeed;
            } else if (player.wasTouchingLava) {
                playerSpeed = 0.02F;
            } else if (player.isGliding) {
                playerSpeed = 0.4;
                // Horizontal movement affects vertical movement with elytra, hack around this.
                // This can likely be reduced but whatever, I don't see this as too much of a problem
                player.uncertaintyHandler.yNegativeUncertainty -= 0.05;
                player.uncertaintyHandler.yPositiveUncertainty += 0.05;
            }

            player.uncertaintyHandler.xNegativeUncertainty -= playerSpeed * 3;
            player.uncertaintyHandler.xPositiveUncertainty += playerSpeed * 3;
        }
    }

    public void playerEntityTravel() {
        if (player.isFlying && !player.inVehicle()) {
            double oldY = player.clientVelocity.getY();
            double oldYJumping = oldY + player.flySpeed * 3;
            livingEntityTravel();

            if (player.predictedVelocity.isKnockback() || player.predictedVelocity.isTrident()
                    || player.uncertaintyHandler.yPositiveUncertainty != 0 || player.uncertaintyHandler.yNegativeUncertainty != 0 || player.isGliding) {
                player.clientVelocity.setY(player.actualMovement.getY() * 0.6);
            } else if (Math.abs(oldY - player.actualMovement.getY()) < (oldYJumping - player.actualMovement.getY())) {
                player.clientVelocity.setY(oldY * 0.6);
            } else {
                player.clientVelocity.setY(oldYJumping * 0.6);
            }

        } else {
            livingEntityTravel();
        }
    }

    public void doWaterMove(float swimSpeed, boolean isFalling, float swimFriction) {
    }

    public void doLavaMove() {
    }

    public void doNormalMove(float blockFriction) {
    }

    private void applyBlockBounce(float blockRestitution, Vector3dm movement, PacketEntity riding) {
        if (player.isSneaking) {
            player.clientVelocity.setY(0);
            return;
        }

        double currentY = player.clientVelocity.getY();
        if (currentY >= 0.0) {
            return;
        }

        // Bounce off the fall speed that was simulated. Lenience moves it towards the landing, which only says how far
        // the player fell, so it can come out slower (head hit in a 2 high gap over slime, 0.03 of room on the landing tick)
        VectorData preUncertainty = player.predictedVelocity.preUncertainty;
        if (preUncertainty != null && preUncertainty.vector.getY() < currentY) {
            currentY = preUncertainty.vector.getY();
        }

        double restitution = blockRestitution;
        if (riding != null && !riding.isLivingEntity) {
            restitution = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_2) ? blockRestitution * 0.8F : blockRestitution * 0.8;
        }

        if (player.getClientVersion().isOlderThan(ClientVersion.V_26_2)) {
            player.clientVelocity.setY(-currentY * restitution);
            return;
        }

        restitution = Math.max(restitution, BlockProperties.getEntityBounciness(player));
        player.clientVelocity.setY(BlockProperties.getVelocityAfterVerticalCollision(
                player, currentY, movement.getY(), restitution));
    }

    public void livingEntityTravel() {
        double playerGravity = !player.inVehicle()
                ? player.compensatedEntities.self.getAttributeValue(Attributes.GRAVITY)
                : player.compensatedEntities.self.getRiding().getAttributeValue(Attributes.GRAVITY);

        boolean isFalling = player.actualMovement.getY() <= 0.0;
        if (isFalling && player.compensatedEntities.getSlowFallingAmplifier().isPresent()) {
            playerGravity = player.getClientVersion().isOlderThan(ClientVersion.V_1_20_5) ? 0.01 : Math.min(playerGravity, 0.01);
            // Set fall distance to 0 if the player has slow falling
            player.fallDistance = 0;
        }

        player.gravity = playerGravity;

        float swimFriction;

        double lavaLevel = 0;
        if (canStandOnLava())
            lavaLevel = player.compensatedWorld.getLavaFluidLevelAt(GrimMath.floor(player.lastX), GrimMath.floor(player.lastY), GrimMath.floor(player.lastZ));

        if (player.wasTouchingWater && !player.isFlying) {
            // 0.8F seems hardcoded in
            // 1.13+ players on skeleton horses swim faster! Cool feature.
            boolean isSkeletonHorse = player.inVehicle() && player.compensatedEntities.self.getRiding().getType() == EntityTypes.SKELETON_HORSE && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13);
            swimFriction = player.isSprinting && player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13) ? 0.9F : (isSkeletonHorse ? 0.96F : 0.8F);
            float swimSpeed = 0.02F;

            if (player.getClientVersion().isOlderThan(ClientVersion.V_1_21) && player.depthStriderLevel > 3.0F) {
                player.depthStriderLevel = 3.0F;
            }

            if (!player.lastOnGround) {
                player.depthStriderLevel *= 0.5F;
            }

            if (player.depthStriderLevel > 0.0F) {
                final float divisor = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21) ? 1.0F : 3.0F;
                swimFriction += (0.54600006F - swimFriction) * player.depthStriderLevel / divisor;
                swimSpeed += (((float) player.speed) - swimSpeed) * player.depthStriderLevel / divisor;
            }

            if (player.compensatedEntities.getPotionLevelForPlayer(PotionTypes.DOLPHINS_GRACE).isPresent()) {
                swimFriction = 0.96F;
            }

            player.friction = swimFriction; // Not vanilla, just useful for other grim stuff
            doWaterMove(swimSpeed, isFalling, swimFriction);
            isFalling = player.preMoveY <= 0;
            playerGravity = BlockProperties.getEffectiveGravity(player, player.preMoveY);

            player.isClimbing = Collisions.onClimbable(player, player.x, player.y, player.z);

            // 1.13 and below players can't climb ladders while touching water
            // yes, 1.13 players cannot climb ladders underwater
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_14) && player.isClimbing) {
                player.lastWasClimbing = FluidFallingAdjustedMovement.getFluidFallingAdjustedMovement(player, playerGravity, isFalling, player.clientVelocity.clone().setY(0.2D * 0.8F)).getY();
            }

            floatInLiquidWhileRidden();
        } else {
            player.canFloatWhileRidden = false;
            if (player.wasTouchingLava && !player.isFlying && !(lavaLevel > 0 && canStandOnLava())) {
                player.friction = 0.5F; // Not vanilla, just useful for other grim stuff

                doLavaMove();
                isFalling = player.preMoveY <= 0;
                playerGravity = BlockProperties.getEffectiveGravity(player, player.preMoveY);

                // Lava movement changed in 1.16
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_16) && player.getFluidHeight(FluidTag.LAVA) <= 0.4D) {
                    player.clientVelocity = player.clientVelocity.multiply(0.5D, 0.800000011920929D, 0.5D);
                    player.clientVelocity = FluidFallingAdjustedMovement.getFluidFallingAdjustedMovement(player, playerGravity, isFalling, player.clientVelocity);
                } else {
                    player.clientVelocity.multiply(0.5D);
                }

                if (player.hasGravity)
                    player.clientVelocity.add(0.0D, -playerGravity / 4.0D, 0.0D);

                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)) {
                    floatInLiquidWhileRidden();
                }
            } else if (player.isGliding) {
                if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5) && Collisions.onClimbable(player, player.lastX, player.lastY, player.lastZ)) {
                    float blockFriction = BlockProperties.getFriction(player, player.mainSupportingBlockData, new Vector3d(player.lastX, player.lastY, player.lastZ));
                    float airDrag = BlockProperties.getModifiedAirDrag(0.91F, player);
                    player.friction = player.lastOnGround ? BlockProperties.getModifiedFriction(blockFriction, player) * airDrag : airDrag;

                    doNormalMove(blockFriction);

                    player.isGliding = false;
                    player.pointThreeEstimator.updatePlayerGliding();
                } else {
                    player.friction = 0.99F; // Not vanilla, just useful for other grim stuff
                    // Set fall distance to 1 if the player’s y velocity is greater than -0.5 when falling
                    if (player.clientVelocity.getY() > -0.5) {
                        player.fallDistance = 1;
                    }

                    new PredictionEngineElytra().guessBestMovement(0, player);
                }
            } else {
                float blockFriction = BlockProperties.getFriction(player, player.mainSupportingBlockData, new Vector3d(player.lastX, player.lastY, player.lastZ));
                float airDrag = BlockProperties.getModifiedAirDrag(0.91F, player);
                player.friction = player.lastOnGround ? BlockProperties.getModifiedFriction(blockFriction, player) * airDrag : airDrag;

                doNormalMove(blockFriction);
            }
        }

        Collisions.applyEffectsFromBlocks(player);
        PotentSulfurGeyser.launchEntityTicker(player, player.clientVelocity, true);
    }

    private boolean canFloatWhileRidden() {
        if (player.getClientVersion().isOlderThan(ClientVersion.V_1_21_11) || !player.inVehicle()) return false;

        PacketEntity vehicle = player.getVehicle();
        double fluidHeight = player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_3)
                ? player.fluidInteraction.getFluidHeight(player.tagManager.fluid(SyncedTags.ENTITY_FLOATABLE))
                : player.getFluidHeight(FluidTag.WATER);
        return EntityTypeTags.CAN_FLOAT_WHILE_RIDDEN.anyOf(vehicle.getType()) && fluidHeight > 0.4;
    }

    private void floatInLiquidWhileRidden() {
        player.canFloatWhileRidden = canFloatWhileRidden();
        if (player.canFloatWhileRidden) {
            player.clientVelocity.add(0.0, 0.03999999910593033, 0.0);
        }
    }

    public boolean canStandOnLava() {
        return false;
    }
}
