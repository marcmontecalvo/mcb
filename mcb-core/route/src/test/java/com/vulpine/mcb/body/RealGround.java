package com.vulpine.mcb.body;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.zip.GZIPInputStream;

/** The surface of a generated world, as scripts/analysis/world_tops.py wrote it: how high each column is, and what it ends in. */
final class RealGround implements GlideMotorTest.Ground {
    private final int west, north, wide, deep;
    private final int[] top;
    private final boolean[] wet;

    RealGround(String name) {
        try (var in = new DataInputStream(new GZIPInputStream(RealGround.class.getResourceAsStream("/flight/" + name + "-tops.gz")))) {
            String[] box = line(in).split(" ");
            west = Integer.parseInt(box[0]);
            north = Integer.parseInt(box[1]);
            wide = Integer.parseInt(box[2]);
            deep = Integer.parseInt(box[3]);
            var water = new java.util.ArrayList<Boolean>();
            for (String block = line(in); !block.isEmpty(); block = line(in)) {
                water.add(block.matches("minecraft:(water|.*seagrass|kelp.*|bubble_column).*") || block.contains("waterlogged=true"));
            }
            top = new int[wide * deep];
            wet = new boolean[wide * deep];
            for (int i = 0; i < top.length; i++) {
                int y = in.readShort();
                top[i] = y == -128 ? Skyline.UNKNOWN : y;
                wet[i] = water.get(in.readUnsignedByte());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String line(DataInputStream in) throws IOException {
        var line = new StringBuilder();
        for (int c = in.read(); c > 0 && c != '\n'; c = in.read()) line.append((char) c);
        return line.toString();
    }

    private int at(int x, int z) { return x < west || z < north || x >= west + wide || z >= north + deep ? -1 : (x - west) * deep + z - north; }

    @Override public int top(int x, int z) { return at(x, z) < 0 ? Skyline.UNKNOWN : top[at(x, z)]; }

    boolean wet(int x, int z) { return at(x, z) >= 0 && wet[at(x, z)]; }
}
