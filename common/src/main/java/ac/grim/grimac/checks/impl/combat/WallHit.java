package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

@CheckData(name = "WallHit", stableKey = "grim.combat.wall_hit", configName = "WallHit", setback = 20, description = "Attacked an entity through a block")
public class WallHit extends Check {
    public WallHit(GrimPlayer player) {
        super(player);
    }
}
