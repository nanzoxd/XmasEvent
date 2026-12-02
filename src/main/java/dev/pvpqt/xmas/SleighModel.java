package dev.pvpqt.xmas;

import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Sleigh + reindeer as 1:1 block boxes. Local frame: +Z is forward, X is sideways, Y is up,
 * origin is the dock point at the bottom of the runners. Every part shares one origin; only its
 * transformation differs, so moving the sleigh is just teleporting every display to one point.
 */
final class SleighModel {
    record Part(String block, float x0, float y0, float z0, float x1, float y1, float z1) {
        Transformation transform() {
            return new Transformation(new Vector3f(x0, y0, z0), new AxisAngle4f(),
                    new Vector3f(x1 - x0, y1 - y0, z1 - z0), new AxisAngle4f());
        }
    }

    private static final String RED = "minecraft:red_concrete", GOLD = "minecraft:gold_block",
            WHITE = "minecraft:white_concrete", WOOD = "minecraft:dark_oak_planks", LEG = "minecraft:spruce_planks";

    static List<Part> parts() {
        List<Part> l = new ArrayList<>();
        // body
        box(l, RED, -0.75, 0.25, -1.5, 0.75, 0.45, 1.1);          // floor
        mirror(l, RED, 0.55, 0.45, -1.5, 0.75, 1.0, 1.1);         // side walls
        box(l, RED, -0.55, 0.45, 0.9, 0.55, 1.1, 1.1);            // front
        box(l, RED, -0.55, 0.45, -1.5, 0.55, 1.35, -1.3);         // back rest
        mirror(l, GOLD, 0.7, 1.0, -1.5, 0.8, 1.08, 1.1);          // top rails
        mirror(l, GOLD, 0.8, 0.0, -2.3, 0.95, 0.1, 1.7);          // runners
        mirror(l, GOLD, 0.8, 0.1, 1.6, 0.95, 0.45, 1.75);         // runner curl
        mirror(l, GOLD, 0.75, 0.1, -1.0, 0.85, 0.45, -0.9);       // struts
        mirror(l, GOLD, 0.75, 0.1, 0.5, 0.85, 0.45, 0.6);
        // rear deck with a pile of gifts behind the seat
        box(l, RED, -0.75, 0.25, -2.3, 0.75, 0.45, -1.5);
        mirror(l, GOLD, 0.75, 0.1, -2.1, 0.85, 0.45, -2.0);
        box(l, "minecraft:blue_concrete", 0.05, 0.45, -2.25, 0.7, 1.05, -1.65);
        box(l, WHITE, 0.33, 0.45, -2.25, 0.42, 1.07, -1.65);
        box(l, WHITE, 0.05, 0.45, -2.0, 0.7, 1.07, -1.9);
        box(l, "minecraft:magenta_concrete", -0.7, 0.45, -2.2, -0.1, 0.9, -1.7);
        box(l, WHITE, -0.43, 0.45, -2.2, -0.37, 0.92, -1.7);
        box(l, WHITE, -0.7, 0.45, -1.97, -0.1, 0.92, -1.93);
        box(l, "minecraft:green_concrete", -0.6, 0.9, -2.05, -0.2, 1.25, -1.75);
        box(l, WHITE, -0.42, 0.9, -2.05, -0.38, 1.27, -1.75);
        box(l, WHITE, 0.2, 1.05, -2.1, 0.55, 1.35, -1.8);
        box(l, RED, 0.33, 1.05, -2.1, 0.42, 1.37, -1.8);
        // lantern post
        box(l, WOOD, -0.9, 1.0, -1.5, -0.8, 2.1, -1.4);
        box(l, WOOD, -0.9, 2.0, -1.5, -0.8, 2.1, -0.9);
        box(l, "minecraft:lantern[hanging=true]", -1.35, 1.0, -1.5, -0.35, 2.0, -0.5);
        // reins
        box(l, GOLD, -0.33, 0.95, 1.1, -0.26, 1.02, 8.9);
        box(l, GOLD, 0.26, 0.95, 1.1, 0.33, 1.02, 8.9);
        // three reindeer
        for (double zb : new double[]{3.0, 5.4, 7.8}) reindeer(l, zb);
        return l;
    }

    private static void reindeer(List<Part> l, double zb) {
        box(l, WOOD, -0.3, 0.85, zb, 0.3, 1.45, zb + 1.2);                 // body
        mirror(l, LEG, 0.1, 0.2, zb, 0.3, 0.85, zb + 0.2);                 // front legs
        mirror(l, LEG, 0.1, 0.2, zb + 1.0, 0.3, 0.85, zb + 1.2);           // back legs
        box(l, WOOD, -0.12, 1.3, zb + 1.1, 0.12, 1.85, zb + 1.3);          // neck
        box(l, WOOD, -0.18, 1.7, zb + 1.2, 0.18, 2.05, zb + 1.65);         // head
        box(l, RED, -0.14, 1.35, zb + 1.05, 0.14, 1.5, zb + 1.35);         // collar
        box(l, "minecraft:dead_bush", -0.57, 2.0, zb + 0.9, 0.33, 2.9, zb + 1.8);  // antlers
        box(l, "minecraft:dead_bush", -0.33, 2.0, zb + 0.9, 0.57, 2.9, zb + 1.8);
    }

    private static void box(List<Part> l, String b, double x0, double y0, double z0, double x1, double y1, double z1) {
        l.add(new Part(b, (float) x0, (float) y0, (float) z0, (float) x1, (float) y1, (float) z1));
    }

    /** Adds the box and its X-mirrored twin; pass the positive-X range. */
    private static void mirror(List<Part> l, String b, double x0, double y0, double z0, double x1, double y1, double z1) {
        box(l, b, x0, y0, z0, x1, y1, z1);
        box(l, b, -x1, y0, z0, -x0, y1, z1);
    }
}
