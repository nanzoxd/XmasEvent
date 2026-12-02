package dev.pvpqt.xmas;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Christmas light strings made of Block Displays. Bulbs grow/shrink via client-side interpolation. */
final class LightManager {
    private static final float BW = 0.2f, BH = 0.3f;

    private static final class Bulb {
        final UUID id, coreId;
        BlockDisplay e, core;      // e = glass shell, core = coloured concrete inside it
        long next;

        Bulb(BlockDisplay e, BlockDisplay core, long next) {
            this.e = e; this.core = core; this.id = e.getUniqueId();
            this.coreId = core == null ? null : core.getUniqueId(); this.next = next;
        }

        BlockDisplay get() {
            if (e != null && e.isValid()) return e;
            Entity x = Bukkit.getEntity(id);
            if (x instanceof BlockDisplay d) { e = d; return d; }
            return null;
        }

        BlockDisplay getCore() {
            if (coreId == null) return null;
            if (core != null && core.isValid()) return core;
            Entity x = Bukkit.getEntity(coreId);
            if (x instanceof BlockDisplay d) { core = d; return d; }
            return null;
        }
    }

    private static final class LightString {
        final String id;
        final Location a, b;
        final List<String> colors;
        final List<Bulb> bulbs = new ArrayList<>();
        final List<BlockDisplay> segs = new ArrayList<>();
        final List<Location> held = new ArrayList<>();
        Location center;
        double reach;

        LightString(String id, Location a, Location b, List<String> colors) {
            this.id = id; this.a = a; this.b = b; this.colors = colors;
        }
    }

    private final XmasPlugin pl;
    private final Map<String, LightString> strings = new LinkedHashMap<>();
    private final Map<UUID, Location[]> sel = new HashMap<>();
    private BukkitTask task;
    private long tick;

    private final NamespacedKey toolKey;
    private final Map<UUID, Location> chain = new HashMap<>();
    private final Map<UUID, Deque<String>> history = new HashMap<>();

    LightManager(XmasPlugin pl) {
        this.pl = pl;
        this.toolKey = new NamespacedKey(pl, "light_tool");
    }

    static String glass(String c) {
        return switch (c.toUpperCase()) {
            case "RED" -> "minecraft:red_stained_glass";
            case "BLUE" -> "minecraft:blue_stained_glass";
            case "GREEN" -> "minecraft:lime_stained_glass";
            case "YELLOW" -> "minecraft:yellow_stained_glass";
            case "PURPLE" -> "minecraft:purple_stained_glass";
            case "ORANGE" -> "minecraft:orange_stained_glass";
            default -> null;
        };
    }

    static String concrete(String c) {
        return switch (c.toUpperCase()) {
            case "RED" -> "minecraft:red_concrete";
            case "BLUE" -> "minecraft:blue_concrete";
            case "GREEN" -> "minecraft:lime_concrete";
            case "YELLOW" -> "minecraft:yellow_concrete";
            case "PURPLE" -> "minecraft:purple_concrete";
            case "ORANGE" -> "minecraft:orange_concrete";
            default -> null;
        };
    }

    // ---- selection / commands -------------------------------------------------

    void setPos(Player p, int idx) {
        Location loc = p.getLocation();
        RayTraceResult r = p.rayTraceBlocks(25);
        if (r != null) {
            loc = r.getHitPosition().toLocation(p.getWorld());
            if (r.getHitBlockFace() != null) loc.add(r.getHitBlockFace().getDirection().multiply(0.05));
        }
        sel.computeIfAbsent(p.getUniqueId(), k -> new Location[2])[idx] = loc;
    }

    /** Command path: uses the two saved pos1/pos2 selections. @return error message or null on success */
    String create(Player p, String id, List<String> colorArgs) {
        Location[] s = sel.get(p.getUniqueId());
        if (s == null || s[0] == null || s[1] == null) return "Set both positions first: /xmas light pos1 and /xmas light pos2.";
        return add(id, s[0], s[1], colorArgs);
    }

    /** @return error message or null on success */
    String add(String id, Location a, Location b, List<String> colorArgs) {
        if (strings.containsKey(id)) return "A light string named '" + id + "' already exists.";
        if (!Objects.equals(a.getWorld(), b.getWorld())) return "Both positions must be in the same world.";
        if (a.distance(b) < 1.0) return "The positions are too close together.";
        if (a.distance(b) > 200) return "Maximum string length is 200 blocks.";
        LightString ls = new LightString(id, a.clone(), b.clone(), cleanColors(colorArgs));
        build(ls);
        strings.put(id, ls);
        saveAll();
        return null;
    }

    List<String> cleanColors(List<String> in) {
        List<String> c = new ArrayList<>();
        for (String x : in) if (glass(x.trim()) != null) c.add(x.trim().toUpperCase());
        if (c.isEmpty()) c = new ArrayList<>(pl.getConfig().getStringList("lights.default-colors"));
        if (c.isEmpty()) c = new ArrayList<>(List.of("RED", "GREEN", "YELLOW", "BLUE", "ORANGE", "PURPLE"));
        return c;
    }

    // ---- placer tool: click points, strings are created between consecutive points ----

    ItemStack tool(List<String> colors) {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta m = it.getItemMeta();
        m.displayName(pl.mm("<!italic><gold>Light Placer"));
        m.lore(List.of(
                pl.mm("<!italic><gray>Right-click a block: add a point"),
                pl.mm("<!italic><gray>Lights are created between points"),
                pl.mm("<!italic><gray>Left-click: finish the chain"),
                pl.mm("<!italic><gray>Sneak + right-click: undo last")));
        m.getPersistentDataContainer().set(toolKey, PersistentDataType.STRING, String.join(",", colors));
        it.setItemMeta(m);
        return it;
    }

    boolean isTool(ItemStack it) {
        return it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(toolKey, PersistentDataType.STRING);
    }

    List<String> toolColors(ItemStack it) {
        String v = it.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING);
        return v == null || v.isBlank() ? List.of() : Arrays.asList(v.split(","));
    }

    void toolPlace(Player p, Location loc, List<String> colors) {
        UUID id = p.getUniqueId();
        Location start = chain.get(id);
        p.spawnParticle(Particle.END_ROD, loc, 6, 0.05, 0.05, 0.05, 0.01);
        if (start == null) {
            chain.put(id, loc);
            p.sendActionBar(pl.mm("<gold>Start set <gray>- click the next point"));
            return;
        }
        int i = strings.size() + 1;
        while (strings.containsKey("lights-" + i)) i++;
        String name = "lights-" + i;
        String err = add(name, start, loc, colors);
        if (err != null) { p.sendActionBar(pl.mm("<red>" + err)); return; }
        history.computeIfAbsent(id, k -> new ArrayDeque<>()).push(name);
        chain.put(id, loc);
        p.sendActionBar(pl.mm("<green>Placed " + name + " <gray>- keep clicking to continue, left-click to finish"));
    }

    void toolUndo(Player p) {
        UUID id = p.getUniqueId();
        Deque<String> h = history.get(id);
        String name = h == null ? null : h.poll();
        while (name != null && !strings.containsKey(name)) name = h.poll();   // skip already-removed strings
        if (name == null) {
            chain.remove(id);
            p.sendActionBar(pl.mm("<yellow>Nothing to undo - chain cleared"));
            return;
        }
        chain.put(id, strings.get(name).a.clone());
        remove(name);
        p.sendActionBar(pl.mm("<yellow>Removed " + name));
    }

    void toolEnd(Player p) {
        if (chain.remove(p.getUniqueId()) != null) p.sendActionBar(pl.mm("<gold>Chain finished"));
    }

    boolean remove(String id) {
        LightString ls = strings.remove(id);
        if (ls == null) return false;
        destroy(ls);
        saveAll();
        return true;
    }

    Set<String> ids() { return strings.keySet(); }

    // ---- build / destroy -------------------------------------------------------

    private void build(LightString ls) {
        FileConfiguration c = pl.getConfig();
        World w = ls.a.getWorld();
        Vector A = ls.a.toVector(), B = ls.b.toVector();
        double len = A.distance(B);
        int n = Math.max(2, (int) Math.round(len / Math.max(0.3, c.getDouble("lights.spacing", 0.8))));
        double sag = Math.min(c.getDouble("lights.max-sag", 1.5), len * c.getDouble("lights.sag-factor", 0.06));

        Location[] pts = new Location[n + 1];
        for (int i = 0; i <= n; i++) {
            double t = i / (double) n;
            Vector v = A.clone().add(B.clone().subtract(A).multiply(t));
            v.setY(v.getY() - 4 * sag * t * (1 - t));
            pts[i] = v.toLocation(w);
        }
        for (Location p : pts) { pl.chunks().hold(p); ls.held.add(p); }

        float th = (float) c.getDouble("lights.string-thickness", 0.04);
        float vr = (float) c.getDouble("lights.view-range", 0.5);
        BlockData stringBlock = Bukkit.createBlockData(c.getString("lights.string-block", "minecraft:white_concrete"));

        for (int i = 0; i < n; i++) {
            Location p0 = pts[i].clone();
            Vector dir = pts[i + 1].toVector().subtract(pts[i].toVector());
            final float len2 = (float) dir.length();
            p0.setDirection(dir);
            BlockDisplay d = w.spawn(p0, BlockDisplay.class, e -> {
                e.setBlock(stringBlock);
                e.setTransformation(new Transformation(new Vector3f(-th / 2, -th / 2, 0), new AxisAngle4f(),
                        new Vector3f(th, th, len2 + 0.01f), new AxisAngle4f()));
                e.setPersistent(false);
                e.setViewRange(vr);
            });
            ls.segs.add(d);
        }

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        float min = (float) c.getDouble("lights.min-scale", 0.7), max = (float) c.getDouble("lights.max-scale", 1.4);
        final boolean withCore = c.getBoolean("lights.core", true);   // false = glass only, half the entities
        int ci = 0;
        boolean randomMix = c.getString("lights.color-mode", "pattern").equalsIgnoreCase("random");
        String prev = "";
        for (int i = 1; i < n; i++) {
            String colorName;
            if (randomMix && ls.colors.size() > 1) {      // mixed, never the same colour twice in a row
                do { colorName = ls.colors.get(rnd.nextInt(ls.colors.size())); } while (colorName.equals(prev));
            } else colorName = ls.colors.get(ci++ % ls.colors.size());   // pattern: cycles through the list
            prev = colorName;
            final String mat = glass(colorName), core = concrete(colorName);
            if (mat == null || core == null) continue;
            final float f0 = min + rnd.nextFloat() * (max - min);
            BlockDisplay d = w.spawn(pts[i], BlockDisplay.class, e -> {
                e.setBlock(Bukkit.createBlockData(mat));
                e.setTransformation(bulbT(f0));
                e.setBrightness(new Display.Brightness(15, 15));
                e.setPersistent(false);
                e.setViewRange(vr);
                e.setInterpolationDuration(0);
            });
            BlockDisplay inner = !withCore ? null : w.spawn(pts[i], BlockDisplay.class, e -> {
                e.setBlock(Bukkit.createBlockData(core));
                e.setTransformation(coreT(f0));
                e.setBrightness(new Display.Brightness(15, 15));
                e.setPersistent(false);
                e.setViewRange(vr);
                e.setInterpolationDuration(0);
            });
            ls.bulbs.add(new Bulb(d, inner, tick + rnd.nextInt(40)));
        }
        ls.center = A.clone().add(B).multiply(0.5).toLocation(w);
        ls.reach = len / 2 + 2;
    }

    private void destroy(LightString ls) {
        for (BlockDisplay d : ls.segs) if (d.isValid()) d.remove();
        for (Bulb b : ls.bulbs) {
            BlockDisplay d = b.get(); if (d != null) d.remove();
            BlockDisplay c = b.getCore(); if (c != null) c.remove();
        }
        for (Location l : ls.held) pl.chunks().release(l);
        ls.segs.clear(); ls.bulbs.clear(); ls.held.clear();
    }

    private static Transformation bulbT(float f) {
        float w = BW * f, h = BH * f;
        return new Transformation(new Vector3f(-w / 2, -h, -w / 2), new AxisAngle4f(), new Vector3f(w, h, w), new AxisAngle4f());
    }

    /** Concrete core, centred inside the glass shell. */
    private static Transformation coreT(float f) {
        float w = BW * f, h = BH * f, k = 0.55f;
        float iw = w * k, ih = h * k;
        return new Transformation(new Vector3f(-iw / 2, -h + (h - ih) / 2, -iw / 2), new AxisAngle4f(),
                new Vector3f(iw, ih, iw), new AxisAngle4f());
    }

    // ---- persistence -----------------------------------------------------------

    private void saveAll() {
        pl.data().set("lights", null);
        for (LightString ls : strings.values()) {
            String base = "lights." + ls.id;
            pl.setLoc(base + ".a", ls.a);
            pl.setLoc(base + ".b", ls.b);
            pl.data().set(base + ".colors", ls.colors);
        }
        pl.saveData();
    }

    void loadAll() {
        shutdown();
        ConfigurationSection sec = pl.data().getConfigurationSection("lights");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                Location a = pl.getLoc("lights." + id + ".a"), b = pl.getLoc("lights." + id + ".b");
                if (a == null || b == null) continue;
                List<String> colors = pl.data().getStringList("lights." + id + ".colors");
                if (colors.isEmpty()) colors = List.of("RED", "GREEN", "YELLOW", "BLUE", "ORANGE", "PURPLE");
                LightString ls = new LightString(id, a, b, colors);
                build(ls);
                strings.put(id, ls);
            }
        }
        cacheConfig();
        int interval = Math.max(1, pl.getConfig().getInt("lights.update-interval", 4));
        task = Bukkit.getScheduler().runTaskTimer(pl, () -> animate(interval), 20L, interval);
    }

    void shutdown() {
        if (task != null) { task.cancel(); task = null; }
        for (LightString ls : strings.values()) destroy(ls);
        strings.clear();
    }

    // ---- animation -------------------------------------------------------------

    // cached config + reusable player snapshot (no config lookups / allocations in the hot loop)
    private float cMin, cMax;
    private int cdMin, cdMax;
    private double cNear;
    private World[] sw = new World[0];
    private double[] sx = new double[0], sy = new double[0], sz = new double[0];
    private int sn;
    private final Location tmp = new Location(null, 0, 0, 0);

    private void cacheConfig() {
        FileConfiguration c = pl.getConfig();
        cMin = (float) c.getDouble("lights.min-scale", 0.7);
        cMax = (float) c.getDouble("lights.max-scale", 1.4);
        cdMin = Math.max(2, c.getInt("lights.min-duration", 20));
        cdMax = Math.max(cdMin, c.getInt("lights.max-duration", 50));
        cNear = c.getDouble("lights.active-distance", 48);
    }

    private void snapshotPlayers() {
        Collection<? extends Player> all = Bukkit.getOnlinePlayers();
        int n = all.size();
        if (sw.length < n) { sw = new World[n]; sx = new double[n]; sy = new double[n]; sz = new double[n]; }
        sn = 0;
        for (Player p : all) {
            p.getLocation(tmp);
            sw[sn] = tmp.getWorld(); sx[sn] = tmp.getX(); sy[sn] = tmp.getY(); sz[sn] = tmp.getZ();
            sn++;
        }
    }

    private void animate(int interval) {
        tick += interval;
        if (strings.isEmpty()) return;
        snapshotPlayers();
        if (sn == 0) return;                       // nobody online: nothing to animate
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        for (LightString ls : strings.values()) {
            if (!playerNear(ls)) continue;
            for (Bulb b : ls.bulbs) {
                if (tick < b.next) continue;
                BlockDisplay d = b.get();
                if (d == null) continue;
                float f = cMin + rnd.nextFloat() * (cMax - cMin);
                int dur = cdMin + rnd.nextInt(cdMax - cdMin + 1);
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(dur);
                d.setTransformation(bulbT(f));
                BlockDisplay core = b.getCore();
                if (core != null) {
                    core.setInterpolationDelay(0);
                    core.setInterpolationDuration(dur);
                    core.setTransformation(coreT(f));
                }
                b.next = tick + dur + rnd.nextInt(10);
            }
        }
    }

    private boolean playerNear(LightString ls) {
        if (ls.center == null) return false;
        double r = ls.reach + cNear, r2 = r * r;
        double cx = ls.center.getX(), cy = ls.center.getY(), cz = ls.center.getZ();
        World w = ls.center.getWorld();
        for (int i = 0; i < sn; i++) {
            if (sw[i] != w) continue;
            double dx = sx[i] - cx, dy = sy[i] - cy, dz = sz[i] - cz;
            if (dx * dx + dy * dy + dz * dz <= r2) return true;
        }
        return false;
    }
}
