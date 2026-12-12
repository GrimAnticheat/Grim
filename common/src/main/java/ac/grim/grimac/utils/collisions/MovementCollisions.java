package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.nmsutil.Collisions.Axis;
import it.unimi.dsi.fastutil.floats.FloatArraySet;
import it.unimi.dsi.fastutil.floats.FloatArrays;
import it.unimi.dsi.fastutil.floats.FloatSet;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Objects;

/**
 * One movement sweep, in traversal order. Keep each shared shape at its block position
 * throughout axis and step retries. Dynamic parts and borders arrive in world coordinates.
 */
public final class MovementCollisions extends AbstractList<SimpleCollisionBox> {
    // A single block, even a compound shape, needs no extra storage.
    private SimpleCollisionBox[] first;
    private int firstX, firstY, firstZ;
    private SimpleCollisionBox[][] more;
    private int[] offsets;
    private int count;
    private int size;

    void add(SimpleCollisionBox[] shape, int x, int y, int z) {
        if (shape.length == 0) return;
        size += shape.length;
        if (first == null) {
            first = shape;
            firstX = x;
            firstY = y;
            firstZ = z;
            return;
        }
        if (more == null) {
            more = new SimpleCollisionBox[4][];
            offsets = new int[12];
        } else if (count == more.length) {
            more = Arrays.copyOf(more, count * 2);
            offsets = Arrays.copyOf(offsets, count * 6);
        }
        int index = count * 3;
        offsets[index] = x;
        offsets[index + 1] = y;
        offsets[index + 2] = z;
        more[count++] = shape;
    }

    @Override
    public boolean add(SimpleCollisionBox part) {
        add(new SimpleCollisionBox[]{part}, 0, 0, 0);
        return true;
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public SimpleCollisionBox get(int index) {
        Objects.checkIndex(index, size);
        if (index < first.length) return first[index].copy().offset(firstX, firstY, firstZ);
        index -= first.length;
        int i = 0;
        while (index >= more[i].length) {
            index -= more[i].length;
            i++;
        }
        int j = i * 3;
        return more[i][index].copy().offset(offsets[j], offsets[j + 1], offsets[j + 2]);
    }

    public float[] stepHeights(double feetY, float maxStep, float collideY) {
        if (first == null) return FloatArrays.EMPTY_ARRAY;
        FloatSet result = new FloatArraySet(4);
        for (SimpleCollisionBox part : first) {
            part.addStepHeights(result, feetY, maxStep, collideY, firstX, firstY, firstZ);
        }
        for (int i = 0; i < count; i++) {
            int j = i * 3;
            for (SimpleCollisionBox part : more[i]) {
                part.addStepHeights(result, feetY, maxStep, collideY, offsets[j], offsets[j + 1], offsets[j + 2]);
            }
        }
        float[] heights = result.toFloatArray();
        FloatArrays.unstableSort(heights);
        return heights;
    }

    public double collide(Axis axis, SimpleCollisionBox moving, double distance) {
        if (first == null || distance == 0) return distance;
        distance = collide(axis, moving, distance, first, firstX, firstY, firstZ);
        for (int i = 0; i < count && distance != 0; i++) {
            int j = i * 3;
            distance = collide(axis, moving, distance, more[i], offsets[j], offsets[j + 1], offsets[j + 2]);
        }
        return distance;
    }

    private static double collide(Axis axis, SimpleCollisionBox moving, double distance, SimpleCollisionBox[] shape,
                                  int x, int y, int z) {
        if (shape.length == 1) return clip(axis, moving, distance, shape[0], x, y, z);
        for (SimpleCollisionBox part : shape) {
            distance = clip(axis, moving, distance, part, x, y, z);
            if (distance == 0) break;
        }
        return distance;
    }

    private static double clip(Axis axis, SimpleCollisionBox moving, double distance, SimpleCollisionBox part,
                               int x, int y, int z) {
        return switch (axis) {
            case X -> part.collideX(moving, distance, x, y, z);
            case Y -> part.collideY(moving, distance, x, y, z);
            case Z -> part.collideZ(moving, distance, x, y, z);
        };
    }
}
