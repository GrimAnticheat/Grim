package ac.grim.grimac.predictionengine.movementtick;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineLava;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineNormal;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineWater;
import ac.grim.grimac.predictionengine.predictions.PredictionEngineWaterLegacy;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

public class MovementTickerPlayer extends MovementTicker {
    public MovementTickerPlayer(GrimPlayer player) {
        super(player);
    }

    @Override
    public void doWaterMove(float swimSpeed, boolean isFalling, float swimFriction) {
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_13)) {
            new PredictionEngineWater().guessBestMovement(swimSpeed, player, isFalling, player.gravity, swimFriction);
        } else {
            new PredictionEngineWaterLegacy().guessBestMovement(swimSpeed, player, swimFriction);
        }
    }

    @Override
    public void doLavaMove() {
        new PredictionEngineLava().guessBestMovement(0.02F, player);
    }

    @Override
    public void doNormalMove(float blockFriction) {
        float speed = BlockProperties.getFrictionInfluencedSpeed(blockFriction, player);
        player.frictionSpeedPrimary = speed;
        if (!Float.isNaN(player.sprintBonusSlowSpeed)) {
            // The same speed without the sprint speed bonus (issue 838). In the air it's the same either way
            double primarySpeed = player.speed;
            player.speed = player.sprintBonusSlowSpeed;
            float slow = BlockProperties.getFrictionInfluencedSpeed(blockFriction, player);
            player.speed = primarySpeed;
            if (slow < speed) player.frictionSpeedSlow = slow;
        }
        new PredictionEngineNormal().guessBestMovement(speed, player);
    }
}
