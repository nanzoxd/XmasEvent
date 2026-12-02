package dev.pvpqt.xmas;

import java.io.*;
import java.util.*;
import java.util.logging.Logger;

/** Note-block song: built-in melodies or Note Block Studio (.nbs) files. */
final class Song {
    final String name;
    final double tps;                       // song ticks per second
    final Map<Integer, List<int[]>> notes = new HashMap<>();   // tick -> {instrument, key, volume}
    int length;

    Song(String name, double tps) { this.name = name; this.tps = tps; }

    /** Pretty name for display: "we_wish_you_a_merry_christmas.nbs" -> "We Wish You A Merry Christmas". */
    String display() {
        String n = name.replaceAll("(?i)\\.nbs$", "").replace('_', ' ').replace('-', ' ').trim();
        StringBuilder sb = new StringBuilder();
        for (String w : n.split("\\s+")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.length() == 0 ? name : sb.toString();
    }

    void add(int tick, int instrument, int key, int volume) {
        notes.computeIfAbsent(tick, k -> new ArrayList<>()).add(new int[]{instrument, key, volume});
        length = Math.max(length, tick);
    }

    // ---- built-in -----------------------------------------------------------

    private static final String JINGLE = "E4:1 E4:1 E4:2 E4:1 E4:1 E4:2 E4:1 G4:1 C4:1.5 D4:0.5 E4:4 "
            + "F4:1 F4:1 F4:1.5 F4:0.5 F4:1 E4:1 E4:1 E4:0.5 E4:0.5 E4:1 D4:1 D4:1 E4:1 D4:2 G4:2 "
            + "E4:1 E4:1 E4:2 E4:1 E4:1 E4:2 E4:1 G4:1 C4:1.5 D4:0.5 E4:4 "
            + "F4:1 F4:1 F4:1.5 F4:0.5 F4:1 E4:1 E4:1 E4:0.5 E4:0.5 G4:1 G4:1 F4:1 D4:1 C4:4";

    static Song builtin(String name) {
        if (!name.equalsIgnoreCase("jingle-bells")) return null;
        Song s = new Song("jingle-bells", 5.0);   // 1 song tick = half a beat at 150 bpm
        int t = 0;
        for (String tok : JINGLE.split(" ")) {
            String[] p = tok.split(":");
            double beats = Double.parseDouble(p[1]);
            s.add(t, 0, midi(p[0]) - 21, 100);
            t += (int) Math.round(beats * 2);
        }
        s.length = t + 4;
        return s;
    }

    private static int midi(String n) {
        int semi = switch (n.charAt(0)) {
            case 'C' -> 0; case 'D' -> 2; case 'E' -> 4; case 'F' -> 5; case 'G' -> 7; case 'A' -> 9; default -> 11;
        };
        int i = 1;
        if (n.charAt(i) == '#') { semi++; i++; }
        return 12 * (Integer.parseInt(n.substring(i)) + 1) + semi;
    }

    // ---- NBS ------------------------------------------------------------------

    static Song fromNbs(File f, Logger log) {
        if (!f.isFile()) { log.warning("Song file not found: " + f.getName()); return null; }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            int length = us(in);
            int version = 0;
            if (length == 0) {
                version = in.readUnsignedByte();
                in.readUnsignedByte();
                if (version >= 3) length = us(in);
            }
            int layers = us(in);
            str(in); str(in); str(in); str(in);
            int tempo = us(in);
            in.readByte(); in.readByte(); in.readByte();
            for (int i = 0; i < 5; i++) il(in);
            str(in);
            if (version >= 4) { in.readByte(); in.readByte(); us(in); }

            Song s = new Song(f.getName(), Math.max(1, tempo) / 100.0);
            List<int[]> raw = new ArrayList<>();      // {tick, instr, key, vel, layer}
            int tick = -1;
            while (true) {
                int jump = us(in);
                if (jump == 0) break;
                tick += jump;
                int layer = -1;
                while (true) {
                    int lj = us(in);
                    if (lj == 0) break;
                    layer += lj;
                    int instr = in.readUnsignedByte(), key = in.readUnsignedByte(), vel = 100;
                    if (version >= 4) { vel = in.readUnsignedByte(); in.readUnsignedByte(); us(in); }
                    raw.add(new int[]{tick, instr, key, vel, layer});
                }
            }
            int[] lv = new int[Math.max(layers, 1)];
            Arrays.fill(lv, 100);
            try {
                for (int i = 0; i < layers; i++) {
                    str(in);
                    if (version >= 4) in.readByte();
                    lv[i] = in.readUnsignedByte();
                    if (version >= 2) in.readByte();
                }
            } catch (EOFException ignored) { }
            for (int[] r : raw) {
                int lvol = r[4] >= 0 && r[4] < lv.length ? lv[r[4]] : 100;
                s.add(r[0], r[1], r[2], r[3] * lvol / 100);
            }
            s.length += 6;
            return s;
        } catch (Exception e) {
            log.warning("Could not read " + f.getName() + ": " + e.getMessage());
            return null;
        }
    }

    private static int us(DataInputStream in) throws IOException { return in.readUnsignedByte() | (in.readUnsignedByte() << 8); }
    private static int il(DataInputStream in) throws IOException { return us(in) | (us(in) << 16); }
    private static void str(DataInputStream in) throws IOException {
        int len = il(in);
        if (len < 0 || len > 1_000_000) throw new IOException("bad string length");
        in.readFully(new byte[len]);
    }
}
