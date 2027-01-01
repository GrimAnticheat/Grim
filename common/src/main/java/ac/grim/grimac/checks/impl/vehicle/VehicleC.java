package ac.grim.grimac.checks.impl.vehicle;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

@CheckData(name = "VehicleC", stableKey = "grim.vehicle.vehicle_control", description = "Moved a vehicle in a way that did not match predicted vehicle control")
public class VehicleC extends Check {
    private boolean lastWasWrong;

    public VehicleC(GrimPlayer player) {
        super(player);
    }

    public void check(boolean holdsRightItem, boolean tookControl) {
        // The hotbar keys change the slot after it was sent, so we only know about it one tick later
        if (holdsRightItem || tookControl && !lastWasWrong) {
            reward();
        } else {
            flag(); // Entity control cheats!
        }

        lastWasWrong = !holdsRightItem;
    }
}
