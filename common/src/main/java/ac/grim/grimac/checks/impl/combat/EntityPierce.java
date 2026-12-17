package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;

@CheckData(name = "EntityPierce", stableKey = "grim.combat.entity_pierce", configName = "EntityPierce", setback = 30, description = "Attacked an entity through another entity")
public class EntityPierce extends Check {
    public EntityPierce(GrimPlayer player) {
        super(player);
    }
}
