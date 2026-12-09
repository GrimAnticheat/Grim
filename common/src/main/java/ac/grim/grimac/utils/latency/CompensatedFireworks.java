package ac.grim.grimac.utils.latency;

import ac.grim.grimac.checks.GrimProcessor;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.ReachUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class CompensatedFireworks extends GrimProcessor implements PostPredictionListener {

    // As this is sync to one player, this does not have to be concurrent
    private final Set<Integer> activeFireworks = new HashSet<>();
    public final List<Vector3dm> possibleVelocities = new ArrayList<>();
    public float lastTickYaw;

    public CompensatedFireworks(GrimPlayer player) {
        super(player, false);
    }

    public void clear() {
        activeFireworks.clear();
        fireworksToRemoveNextTick.clear();
    }

    public static Vector3dm boost(Vector3dm velocity, Vector3dm look) {
        return velocity.add(
                look.getX() * 0.1 + (look.getX() * 1.5 - velocity.getX()) * 0.5,
                look.getY() * 0.1 + (look.getY() * 1.5 - velocity.getY()) * 0.5,
                look.getZ() * 0.1 + (look.getZ() * 1.5 - velocity.getZ()) * 0.5);
    }

    @Override
    public void onPredictionComplete(final PredictionComplete predictionComplete) {
        possibleVelocities.clear();
        lastTickYaw = player.yaw;
        if (!player.isGliding || activeFireworks.isEmpty()) return;

        Vector3dm unboosted = player.clientVelocity;
        possibleVelocities.add(unboosted);
        for (int shitmath = 0; shitmath <= 1; shitmath++, player.trigHandler.toggleShitMath()) {
            Vector3dm look = ReachUtils.getLook(player, player.yaw, player.pitch);
            Vector3dm velocity = unboosted.clone();
            for (int i = 0; i < activeFireworks.size(); i++) {
                possibleVelocities.add(boost(velocity, look).clone());
            }
            if (shitmath == 0) player.clientVelocity = velocity;
        }
    }

    public boolean hasFirework(int entityId) {
        return activeFireworks.contains(entityId);
    }

    public void addNewFirework(int entityID) {
        activeFireworks.add(entityID);
    }

    public void removeFirework(int entityID) {
        activeFireworks.remove(entityID);
    }

    public int getMaxFireworksAppliedPossible() {
        return activeFireworks.size();
    }
}
