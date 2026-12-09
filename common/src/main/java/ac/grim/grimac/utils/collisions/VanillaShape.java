package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.NoCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;

import java.util.List;

/** Block-local boxes are shared between states. Only translated copies leave this class. */
public final class VanillaShape {
    private final SimpleCollisionBox[] boxes;

    VanillaShape(SimpleCollisionBox... boxes) {
        this.boxes = boxes;
    }

    CollisionBox at(int x, int y, int z) {
        if (boxes.length == 0) return NoCollisionBox.INSTANCE;
        if (boxes.length == 1) return boxes[0].copy().offset(x, y, z);
        ComplexCollisionBox result = new ComplexCollisionBox(boxes.length);
        for (SimpleCollisionBox box : boxes) {
            result.add(box.copy().offset(x, y, z));
        }
        return result;
    }

    public void appendBoxes(List<SimpleCollisionBox> result, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) {
            result.add(box.copy().offset(x, y, z));
        }
    }

    int writeBoxes(SimpleCollisionBox[] result) {
        for (int i = 0; i < boxes.length; i++) result[i] = boxes[i].copy();
        return boxes.length;
    }

    public boolean isCollided(SimpleCollisionBox query, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) {
            if (box.isCollided(query, x, y, z)) return true;
        }
        return false;
    }

    public boolean isIntersected(SimpleCollisionBox query, int x, int y, int z) {
        for (SimpleCollisionBox box : boxes) {
            if (box.isIntersected(query, x, y, z)) return true;
        }
        return false;
    }
}
