package ac.grim.grimac.utils.math;

import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import lombok.Getter;

public class TrigHandler {
    private final GrimPlayer player;
    private double buffer = 0;
    @Getter
    private boolean isVanillaMath = true;

    public TrigHandler(GrimPlayer player) {
        this.player = player;
    }

    public void toggleShitMath() {
        isVanillaMath = !isVanillaMath;
    }

    public Vector3dm getVanillaMathMovement(Vector3dm wantedMovement, float f, float f2) {
        float f3;
        float f4;
        float radians = GrimMath.movementInputYawRadians(f2, player.getClientVersion());
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
            f3 = V26_4VanillaMath.sin(radians);
            f4 = V26_4VanillaMath.cos(radians);
        } else if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)) {
            f3 = V1_21_11VanillaMath.sin(radians);
            f4 = V1_21_11VanillaMath.cos(radians);
        } else {
            f3 = VanillaMath.sin(radians);
            f4 = VanillaMath.cos(radians);
        }

        float bestTheoreticalX = (float) (f3 * wantedMovement.getZ() + f4 * wantedMovement.getX()) / (f3 * f3 + f4 * f4) / f;
        float bestTheoreticalZ = (float) (-f3 * wantedMovement.getX() + f4 * wantedMovement.getZ()) / (f3 * f3 + f4 * f4) / f;

        return new Vector3dm(bestTheoreticalX, 0, bestTheoreticalZ);
    }

    public Vector3dm getShitMathMovement(Vector3dm wantedMovement, float f, float f2) {
        ClientVersion version = player.getClientVersion();
        float radians = GrimMath.movementInputYawRadians(f2, version);
        float f3;
        float f4;
        if (version.isNewerThanOrEquals(ClientVersion.V_1_21_11)) {
            f3 = V1_21_11OptifineFastMath.sin(radians);
            f4 = V1_21_11OptifineFastMath.cos(radians);
        } else if (version.isNewerThanOrEquals(ClientVersion.V_1_8)) {
            f3 = OptifineFastMath.sin(radians);
            f4 = OptifineFastMath.cos(radians);
        } else {
            f3 = LegacyFastMath.sin(radians);
            f4 = LegacyFastMath.cos(radians);
        }

        float bestTheoreticalX = (float) (f3 * wantedMovement.getZ() + f4 * wantedMovement.getX()) / (f3 * f3 + f4 * f4) / f;
        float bestTheoreticalZ = (float) (-f3 * wantedMovement.getX() + f4 * wantedMovement.getZ()) / (f3 * f3 + f4 * f4) / f;

        return new Vector3dm(bestTheoreticalX, 0, bestTheoreticalZ);
    }

    public void setOffset(double offset) {
        // Offset too high, this is an outlier, ignore
        // We are checking in the range of 1e-3 to 5e-5, around what using the wrong trig system results in
        //
        // Ignore if 0 offset
        if (offset == 0 || offset > 1e-3) {
            return;
        }

        if (offset > 1e-5) {
            Vector3dm trueMovement = player.actualMovement.clone().subtract(player.startTickClientVel);
            Vector3dm correctMath = getVanillaMathMovement(trueMovement, 0.1f, player.yaw);
            Vector3dm fastMath = getShitMathMovement(trueMovement, 0.1f, player.yaw);

            correctMath = new Vector3dm(Math.abs(correctMath.getX()), 0, Math.abs(correctMath.getZ()));
            fastMath = new Vector3dm(Math.abs(fastMath.getX()), 0, Math.abs(fastMath.getZ()));

            double minCorrectHorizontal = Math.min(correctMath.getX(), correctMath.getZ());
            // Support diagonal inputs
            minCorrectHorizontal = Math.min(minCorrectHorizontal, Math.abs(correctMath.getX() - correctMath.getZ()));

            double minFastMathHorizontal = Math.min(fastMath.getX(), fastMath.getZ());
            // Support diagonal inputs
            minFastMathHorizontal = Math.min(minFastMathHorizontal, Math.abs(fastMath.getX() - fastMath.getZ()));

            // Both tables give the exact same sin and cos at some yaws, so a tie says nothing about which one the client uses
            if (minCorrectHorizontal == minFastMathHorizontal) return;

            boolean newVanilla = minCorrectHorizontal < minFastMathHorizontal;

            buffer += newVanilla != this.isVanillaMath ? 1 : -0.25;

            if (buffer > 5) {
                buffer = 0;
                this.isVanillaMath = !this.isVanillaMath;
            }

            buffer = Math.max(0, buffer);
        }
    }

    public float sin(float value) {
        if (isVanillaMath) {
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
                return V26_4VanillaMath.sin(value);
            }

            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)
                    ? V1_21_11VanillaMath.sin(value)
                    : VanillaMath.sin(value);
        }

        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)) {
            return V1_21_11OptifineFastMath.sin(value);
        }

        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)
                ? OptifineFastMath.sin(value)
                : LegacyFastMath.sin(value);
    }

    public float cos(float value) {
        if (isVanillaMath) {
            if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_26_4)) {
                return V26_4VanillaMath.cos(value);
            }

            return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)
                    ? V1_21_11VanillaMath.cos(value)
                    : VanillaMath.cos(value);
        }

        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_11)) {
            return V1_21_11OptifineFastMath.cos(value);
        }

        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_8)
                ? OptifineFastMath.cos(value)
                : LegacyFastMath.cos(value);
    }
}
