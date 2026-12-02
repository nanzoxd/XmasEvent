package dev.pvpqt.xmas;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/** Santa NPC, sleigh, flight route, queue, cooldowns and rider recovery. */
final class RideManager {
    private final XmasPlugin pl;
    private final NamespacedKey santaKey;

    private Location santaLoc, dock;
    private ArmorStand santaStand;
    private Interaction santaHit;
    private Entity santaNpc;          // Mannequin (real player model) or armor-stand fallback
    private BukkitTask lookTask;
    private double lookRange = 12.0;
    private FakePlayerNpc fake;       // packet-only player NPC (default)
    private TextDisplay santaText;
    private Location heldSanta, heldDock;

    private final List<BlockDisplay> parts = new ArrayList<>();
    private BlockDisplay seat;
    private double[] seatOff = {0, 1.05, -0.3};

    private UUID rider;
    private Location boardLoc;
    private boolean flying;
    boolean systemDismount;
    private long lastFinish;

    private final Deque<UUID> queue = new ArrayDeque<>();
    private final Map<UUID, Location> queued = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    private BukkitTask flightTask, queueTask;
    private int elapsed, totalTicks, interval = 2;
    private double rideR, rideH, rideSide;
    private BossBar bar;
    private final List<Particle> trail = new ArrayList<>();

    RideManager(XmasPlugin pl) {
        this.pl = pl;
        this.santaKey = new NamespacedKey(pl, "santa");
    }

    // ---- lifecycle -------------------------------------------------------------

    void load() {
        santaLoc = pl.getLoc("santa");
        dock = pl.getLoc("dock");
        spawnSanta();
        spawnSleigh();
        if (queueTask != null) queueTask.cancel();
        queueTask = Bukkit.getScheduler().runTaskTimer(pl, this::queueTick, 20L, 20L);
    }

    void shutdown() {
        if (flightTask != null) { flightTask.cancel(); flightTask = null; }
        if (queueTask != null) { queueTask.cancel(); queueTask = null; }
        if (rider != null) {
            Player p = Bukkit.getPlayer(rider);
            if (p != null) {
                hideBar(p);
                dismount(p);
                if (boardLoc != null) { p.teleport(boardLoc); p.setFallDistance(0); }
            }
            clearPending(rider);
        }
        rider = null; boardLoc = null; flying = false; bar = null;
        queue.clear(); queued.clear();
        despawnSleigh();
        despawnSanta();
    }

    // ---- Santa -----------------------------------------------------------------

    private void spawnSanta() {
        despawnSanta();
        if (santaLoc == null) return;
        pl.chunks().hold(santaLoc);
        heldSanta = santaLoc.clone();
        World w = santaLoc.getWorld();
        FileConfiguration c = pl.getConfig();
        if (c.getString("santa.npc-type", "mannequin").equalsIgnoreCase("external")) {
            pl.getLogger().info("Santa NPC type 'external': spawn the NPC with the NpcPlugin and set its click action to /xmas ride");
            return;   // NPC (body, name, skin, look-at) comes from another plugin
        }

        String type = c.getString("santa.npc-type", "player").toLowerCase();
        if (type.equals("player")) {
            fake = new FakePlayerNpc(pl, santaLoc);
            fake.start(c.getString("santa.skin", ""), c.getString("santa.skin-texture", ""), c.getString("santa.skin-signature", ""));
        } else spawnBody(type, w);

        Component text = pl.mm(c.getString("santa.name", "Santa")).append(Component.newline())
                .append(pl.mm(c.getString("santa.hologram", "")));
        santaText = w.spawn(santaLoc.clone().add(0, 2.2, 0), TextDisplay.class, t -> {
            t.text(text);
            t.setBillboard(Display.Billboard.CENTER);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setPersistent(false);
        });

        santaHit = w.spawn(santaLoc, Interaction.class, i -> {
            i.setInteractionWidth(0.9f);
            i.setInteractionHeight(2.1f);
            i.setResponsive(true);
            i.setPersistent(false);
            i.getPersistentDataContainer().set(santaKey, PersistentDataType.BYTE, (byte) 1);
        });

        // Santa turns to face whoever is standing near him.
        lookRange = c.getDouble("santa.look-radius", 12.0);
        long li = Math.max(1, c.getInt("santa.look-interval", 3));
        lookTask = Bukkit.getScheduler().runTaskTimer(pl, this::lookAtNearest, 5L, li);
    }

    private void spawnBody(String type, World w) {
        try {
            santaNpc = type.equals("armorstand") ? null : spawnMannequin(w);
        } catch (Throwable t) {   // server older than 1.21.9: no Mannequin entity
            pl.getLogger().warning("Mannequin NPC unavailable (" + t.getClass().getSimpleName() + "), using armor stand.");
            santaNpc = null;
        }
        if (santaNpc == null) spawnStand(w);
        pl.getLogger().info("Santa NPC: " + santaNpc.getType() + " at " + fmtLoc(santaLoc) + " (server " + Bukkit.getMinecraftVersion() + ")");
    }

    /** Called by the packet NPC when it cannot be built: fall back to a Mannequin / armor stand. */
    void npcFailed() {
        if (santaLoc == null || fake == null) return;
        fake.remove(); fake = null;
        if (santaNpc == null) spawnBody("mannequin", santaLoc.getWorld());
    }

    /** Real player-model NPC; the skin is taken from a premium (Mojang) account name. */
    private Entity spawnMannequin(World w) {
        FileConfiguration c = pl.getConfig();
        String skin = c.getString("santa.skin", "").trim();
        String tex = c.getString("santa.skin-texture", "").trim();
        String sig = c.getString("santa.skin-signature", "").trim();
        return w.spawn(santaLoc, Mannequin.class, m -> {
            ResolvableProfile.Builder pb = ResolvableProfile.resolvableProfile();
            if (!tex.isEmpty()) {
                pb.name("Santa").uuid(UUID.nameUUIDFromBytes(("xmas-santa-" + tex).getBytes()));
                pb.addProperty(sig.isEmpty() ? new ProfileProperty("textures", tex) : new ProfileProperty("textures", tex, sig));
            } else if (!skin.isEmpty()) {
                pb.name(skin);                    // server resolves the premium account's equipped skin
            } else pb.name("Santa");
            m.setProfile(pb.build());
            m.setDescription(null);               // hide the default "NPC" subtitle
            m.setImmovable(true);
            m.setGravity(false);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setPersistent(false);
            m.setCanPickupItems(false);
            m.getPersistentDataContainer().set(santaKey, PersistentDataType.BYTE, (byte) 1);
        });
    }

    private void spawnStand(World w) {
        santaStand = w.spawn(santaLoc, ArmorStand.class, s -> {
            s.setPersistent(false);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setSilent(true);
            s.setArms(true);
            s.setBasePlate(false);
            s.setCanPickupItems(false);
            EntityEquipment eq = s.getEquipment();
            eq.setHelmet(head());
            eq.setChestplate(leather(Material.LEATHER_CHESTPLATE, 0xC41E1E));
            eq.setLeggings(leather(Material.LEATHER_LEGGINGS, 0xC41E1E));
            eq.setBoots(leather(Material.LEATHER_BOOTS, 0x1E1E1E));
            s.setDisabledSlots(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
                    EquipmentSlot.HAND, EquipmentSlot.OFF_HAND);
            s.getPersistentDataContainer().set(santaKey, PersistentDataType.BYTE, (byte) 1);
        });
        santaNpc = santaStand;
        loadSkinHead(santaStand);
    }

    /** Armor-stand mode: put the premium account's skin head on the stand (looked up off the main thread). */
    private void loadSkinHead(ArmorStand stand) {
        String skin = pl.getConfig().getString("santa.skin", "").trim();
        if (skin.isEmpty() || !pl.getConfig().getString("santa.head-texture", "").isBlank()) return;
        Bukkit.getScheduler().runTaskAsynchronously(pl, () -> {
            PlayerProfile prof = Bukkit.createProfile(skin);
            try { prof.complete(true); } catch (Exception ignored) { return; }
            Bukkit.getScheduler().runTask(pl, () -> {
                if (!stand.isValid()) return;
                ItemStack it = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta m = (SkullMeta) it.getItemMeta();
                m.setPlayerProfile(prof);
                it.setItemMeta(m);
                stand.getEquipment().setHelmet(it);
            });
        });
    }

    private final Location lookTmp = new Location(null, 0, 0, 0);

    private void lookAtNearest() {
        if (fake != null) { fake.tick(); return; }
        if (santaNpc == null || !santaNpc.isValid() || santaLoc == null) return;
        List<Player> players = santaNpc.getWorld().getPlayers();
        if (players.isEmpty()) return;
        double range = lookRange;
        double ex = santaNpc.getLocation(lookTmp).getX(), ey = lookTmp.getY() + 1.62, ez = lookTmp.getZ();
        double bd = range * range, bx = 0, by = 0, bz = 0;
        boolean found = false;
        for (Player p : players) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            p.getLocation(lookTmp);
            double dx = lookTmp.getX() - ex, dy = lookTmp.getY() - ey, dz = lookTmp.getZ() - ez;
            double d = dx * dx + dy * dy + dz * dz;
            if (d <= bd) { bd = d; bx = dx; by = dy + p.getEyeHeight(); bz = dz; found = true; }
        }
        float yaw = santaLoc.getYaw(), pitch = 0f;
        if (found) {
            yaw = (float) Math.toDegrees(Math.atan2(-bx, bz));
            pitch = (float) -Math.toDegrees(Math.atan2(by, Math.hypot(bx, bz)));
        }
        if (Math.abs(santaNpc.getYaw() - yaw) > 1f || Math.abs(santaNpc.getPitch() - pitch) > 1f)
            santaNpc.setRotation(yaw, pitch);
    }

    private ItemStack head() {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        String tex = pl.getConfig().getString("santa.head-texture", "");
        if (tex != null && !tex.isBlank()) {
            SkullMeta m = (SkullMeta) it.getItemMeta();
            PlayerProfile prof = Bukkit.createProfile(UUID.randomUUID(), "Santa");
            prof.setProperty(new ProfileProperty("textures", tex.trim()));
            m.setPlayerProfile(prof);
            it.setItemMeta(m);
        }
        return it;
    }

    private static ItemStack leather(Material m, int rgb) {
        ItemStack it = new ItemStack(m);
        LeatherArmorMeta lm = (LeatherArmorMeta) it.getItemMeta();
        lm.setColor(Color.fromRGB(rgb));
        it.setItemMeta(lm);
        return it;
    }

    private void despawnSanta() {
        if (lookTask != null) { lookTask.cancel(); lookTask = null; }
        if (fake != null) { fake.remove(); fake = null; }
        if (santaNpc != null) santaNpc.remove();
        if (santaStand != null) santaStand.remove();
        if (santaHit != null) santaHit.remove();
        if (santaText != null) santaText.remove();
        santaStand = null; santaNpc = null; santaHit = null; santaText = null;
        if (heldSanta != null) { pl.chunks().release(heldSanta); heldSanta = null; }
    }

    // ---- sleigh ----------------------------------------------------------------

    private Location dockPoint() {
        Location l = dock.clone();
        l.setPitch(0);
        return l;
    }

    private void spawnSleigh() {
        despawnSleigh();
        if (dock == null) return;
        FileConfiguration c = pl.getConfig();
        interval = Math.max(1, Math.min(4, c.getInt("sleigh.update-interval", 2)));
        List<Double> so = c.getDoubleList("sleigh.seat-offset");
        if (so.size() == 3) seatOff = new double[]{so.get(0), so.get(1), so.get(2)};

        pl.chunks().hold(dock);
        heldDock = dock.clone();
        World w = dock.getWorld();
        Location at = dockPoint();
        for (SleighModel.Part p : SleighModel.parts()) {
            BlockDisplay d = w.spawn(at, BlockDisplay.class, e -> {
                e.setBlock(Bukkit.createBlockData(p.block()));
                e.setTransformation(p.transform());
                e.setPersistent(false);
                e.setTeleportDuration(interval);
                e.setInterpolationDuration(0);
            });
            parts.add(d);
        }
        seat = w.spawn(seatLoc(at), BlockDisplay.class, e -> {
            e.setBlock(Material.AIR.createBlockData());
            e.setPersistent(false);
            e.setTeleportDuration(interval);
        });
    }

    private void despawnSleigh() {
        for (BlockDisplay d : parts) d.remove();
        parts.clear();
        if (seat != null) { seat.remove(); seat = null; }
        if (heldDock != null) { pl.chunks().release(heldDock); heldDock = null; }
    }

    /** Seat world position for a sleigh origin: local offset rotated by the sleigh's yaw. */
    private Location seatLoc(Location pt) {
        double y = Math.toRadians(pt.getYaw());
        double cos = Math.cos(y), sin = Math.sin(y);
        double ox = seatOff[0], oz = seatOff[2];
        return new Location(pt.getWorld(), pt.getX() + ox * cos - oz * sin, pt.getY() + seatOff[1],
                pt.getZ() + ox * sin + oz * cos, pt.getYaw(), 0f);
    }

    private void moveTo(Location pt) {
        for (BlockDisplay d : parts) if (d.isValid()) d.teleport(pt);
        if (seat != null && seat.isValid())
            seat.teleport(seatLoc(pt), PlayerTeleportEvent.TeleportCause.PLUGIN, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    // ---- flight ----------------------------------------------------------------

    private void startFlight() {
        FileConfiguration c = pl.getConfig();
        rideR = Math.max(5, c.getDouble("sleigh.radius", 60));
        rideH = c.getDouble("sleigh.height", 25);
        rideSide = c.getString("sleigh.turn", "right").equalsIgnoreCase("left") ? -1 : 1;
        double v = Math.max(1, c.getDouble("sleigh.speed", 12));
        totalTicks = Math.max(40, (int) Math.round(2 * Math.PI * rideR / v * 20));
        elapsed = 0;
        trail.clear();
        List<String> names = c.getStringList("sleigh.trail.particles");
        if (names.isEmpty()) names = List.of("FIREWORK", "FLAME");
        if (c.getBoolean("sleigh.trail.enabled", true))
            for (String n : names) {
                try { trail.add(Particle.valueOf(n.toUpperCase())); } catch (IllegalArgumentException ignored) { }
            }
        flightTask = Bukkit.getScheduler().runTaskTimer(pl, this::tickFlight, interval, interval);
    }

    private void tickFlight() {
        elapsed += interval;
        double s = Math.min(1.0, (double) elapsed / totalTicks);
        if (s >= 1.0) { finish(true); return; }
        Location pt = pointAt(s);
        moveTo(pt);
        trail(pt);
        if (bar != null) bar.progress((float) s);
    }

    /** Rocket-style sparks behind the sleigh, spawned at its rear (local z = -2.5). */
    private void trail(Location pt) {
        if (trail.isEmpty()) return;
        double y = Math.toRadians(pt.getYaw()), cos = Math.cos(y), sin = Math.sin(y), oz = -2.5;
        Location at = new Location(pt.getWorld(), pt.getX() - oz * sin, pt.getY() + 0.6, pt.getZ() + oz * cos);
        int count = pl.getConfig().getInt("sleigh.trail.count", 4);
        for (Particle p : trail) pt.getWorld().spawnParticle(p, at, count, 0.1, 0.1, 0.1, 0.02);
    }

    /** Point on a full circle that is tangent to the dock heading at the dock, so s=0 and s=1 are both the dock. */
    private Location pointAt(double s) {
        double yaw = Math.toRadians(dock.getYaw());
        double hx = -Math.sin(yaw), hz = Math.cos(yaw);
        double nx = -hz * rideSide, nz = hx * rideSide;
        double cx = dock.getX() + rideR * nx, cz = dock.getZ() + rideR * nz;
        double vx = -rideR * nx, vz = -rideR * nz;
        double th = 2 * Math.PI * s * rideSide;
        double cos = Math.cos(th), sin = Math.sin(th);
        double px = cx + vx * cos - vz * sin, pz = cz + vx * sin + vz * cos;
        double tx = rideSide * (-vx * sin - vz * cos), tz = rideSide * (vx * cos - vz * sin);
        float yw = (float) Math.toDegrees(Math.atan2(-tx, tz));
        double climb = 0.15;
        double y = dock.getY() + rideH * Math.min(smooth(s / climb), smooth((1 - s) / climb));
        return new Location(dock.getWorld(), px, y, pz, yw, 0f);
    }

    private static double smooth(double x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    // ---- boarding / finishing ---------------------------------------------------

    /** Called by /xmas ride (e.g. an NpcPlugin click action): only works close to Santa's spot. */
    void rideCommand(Player p) {
        double max = pl.getConfig().getDouble("santa.ride-command-radius", 8.0);
        if (santaLoc == null || !santaLoc.getWorld().equals(p.getWorld())
                || p.getLocation().distanceSquared(santaLoc) > max * max) return;
        click(p);
    }

    void click(Player p) {
        if (!p.hasPermission("xmas.ride")) { pl.send(p, "no-permission"); return; }
        if (dock == null || seat == null || !seat.isValid()) { pl.send(p, "not-ready"); return; }
        UUID id = p.getUniqueId();
        if (id.equals(rider)) return;
        if (queue.contains(id)) { pl.send(p, "already-queued", "pos", "" + position(id)); return; }
        long left = cooldownLeft(id);
        if (left > 0) { pl.send(p, "cooldown", "time", fmt(left)); return; }
        Location click = p.getLocation().clone();
        if (!flying && queue.isEmpty()) {
            board(p, click);
        } else {
            queue.addLast(id);
            queued.put(id, click);
            pl.title(p, "click");
            pl.send(p, "queue-joined", "pos", "" + queue.size());
        }
    }

    private void board(Player p, Location click) {
        rider = p.getUniqueId();
        boardLoc = click.clone();
        flying = true;
        pl.setLoc("pending." + rider, boardLoc);
        pl.saveData();

        Location sl = seatLoc(dockPoint());
        p.teleport(sl);
        p.setFallDistance(0);
        seat.teleport(sl);
        seat.addPassenger(p);

        pl.title(p, "start");
        pl.music().start(p);
        FileConfiguration bc = pl.getConfig();
        if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() < bc.getDouble("broadcast.chance", 0.3)) {
            String m = bc.getString("broadcast.message", "");
            if (!m.isBlank()) Bukkit.broadcast(pl.mm(m, "player", p.getName()));
        }
        FileConfiguration c = pl.getConfig();
        if (c.getBoolean("bossbar.enabled", true)) {
            bar = BossBar.bossBar(pl.mm(c.getString("bossbar.text", "")), 0f, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
            p.showBossBar(bar);
        }
        startFlight();
    }

    private void finish(boolean normal) {
        if (flightTask != null) { flightTask.cancel(); flightTask = null; }
        moveTo(dockPoint());
        UUID id = rider;
        Location back = boardLoc;
        if (id != null) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                hideBar(p);
                dismount(p);
                if (back != null) { p.teleport(back); p.setFallDistance(0); }
                if (normal) pl.title(p, "end");
                setCooldown(id);
            }
            pl.music().stop(id);
            clearPending(id);
        }
        rider = null; boardLoc = null; bar = null; flying = false;
        lastFinish = System.currentTimeMillis();
        Bukkit.getScheduler().runTaskLater(pl, this::boardNext, Math.max(1, pl.getConfig().getInt("ride.queue-delay-ticks", 40)));
    }

    private void boardNext() {
        if (flying || dock == null || seat == null) return;
        double maxD = pl.getConfig().getDouble("ride.max-board-distance", 25);
        while (!queue.isEmpty()) {
            UUID id = queue.pollFirst();
            Location click = queued.remove(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || click == null) continue;
            if (cooldownLeft(id) > 0) continue;
            if (!p.getWorld().equals(click.getWorld()) || p.getLocation().distanceSquared(click) > maxD * maxD) {
                pl.send(p, "too-far");
                continue;
            }
            board(p, click);
            return;
        }
    }

    /** Rider left mid-flight: stop the flight, put the sleigh back on the dock and let the queue continue. */
    private void recallSleigh() {
        if (flightTask != null) { flightTask.cancel(); flightTask = null; }
        moveTo(dockPoint());
        flying = false;
        lastFinish = System.currentTimeMillis();
        Bukkit.getScheduler().runTaskLater(pl, this::boardNext, Math.max(1, pl.getConfig().getInt("ride.queue-delay-ticks", 40)));
    }

    /** Rider sneaked / was dismounted mid-flight: send them straight back to where they boarded. */
    void eject(Player p) {
        UUID id = p.getUniqueId();
        if (!id.equals(rider)) return;
        Location back = boardLoc;
        hideBar(p);
        pl.music().stop(id);
        rider = null; boardLoc = null; bar = null;
        recallSleigh();
        if (pl.getConfig().getBoolean("ride.cooldown-on-early-exit", true)) setCooldown(id);
        // teleport after the dismount has fully finished, then once more in case the client/server still had the player riding
        Runnable tp = () -> {
            if (!p.isOnline() || p.isDead() || back == null) return;
            p.teleport(back);
            p.setFallDistance(0);
        };
        Bukkit.getScheduler().runTask(pl, () -> {
            tp.run();
            clearPending(id);
            pl.send(p, "exited");
        });
        Bukkit.getScheduler().runTaskLater(pl, tp, 3L);
    }

    void onQuit(Player p) {
        UUID id = p.getUniqueId();
        queue.remove(id);
        queued.remove(id);
        if (!id.equals(rider)) return;
        Location back = boardLoc;
        hideBar(p);
        pl.music().stop(id);
        rider = null; boardLoc = null; bar = null;   // pending entry stays for the rejoin
        recallSleigh();
        dismount(p);
        if (back != null) { p.teleport(back); p.setFallDistance(0); }
    }

    void onJoin(Player p) {
        UUID id = p.getUniqueId();
        if (!pl.data().contains("pending." + id)) return;
        Location back = pl.getLoc("pending." + id);
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            if (!p.isOnline() || id.equals(rider)) return;
            Location t = back != null ? back : (santaLoc != null ? santaLoc : p.getWorld().getSpawnLocation());
            p.teleport(t);
            p.setFallDistance(0);
            clearPending(id);
            pl.send(p, "restored");
        }, 5L);
    }

    void leaveQueue(Player p) {
        UUID id = p.getUniqueId();
        if (queue.remove(id)) { queued.remove(id); pl.send(p, "queue-left"); }
        else pl.send(p, "not-queued");
    }

    private void dismount(Player p) {
        systemDismount = true;
        try { if (seat != null) seat.removePassenger(p); } finally { systemDismount = false; }
    }

    private void hideBar(Player p) { if (bar != null) p.hideBossBar(bar); }

    private void clearPending(UUID id) {
        pl.data().set("pending." + id, null);
        pl.saveData();
    }

    // ---- queue / cooldown ------------------------------------------------------

    private int position(UUID id) {
        int i = 1;
        for (UUID u : queue) { if (u.equals(id)) return i; i++; }
        return -1;
    }

    private void setCooldown(UUID id) {
        cooldowns.put(id, System.currentTimeMillis() + pl.getConfig().getLong("ride.cooldown-seconds", 60) * 1000L);
    }

    private long cooldownLeft(UUID id) {
        Long until = cooldowns.get(id);
        if (until == null) return 0;
        long left = (until - System.currentTimeMillis() + 999) / 1000;
        if (left <= 0) { cooldowns.remove(id); return 0; }
        return left;
    }

    private static String fmt(long sec) {
        return sec >= 60 ? (sec / 60) + "m " + String.format("%02d", sec % 60) + "s" : sec + "s";
    }

    private void queueTick() {
        if (queue.isEmpty()) return;
        if (!flying && System.currentTimeMillis() - lastFinish > 4000) boardNext();   // safety net
        Component msg = pl.mm(pl.getConfig().getString("messages.queue-status", ""));
        for (UUID id : queue) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendActionBar(msg);
        }
    }

    // ---- admin API -------------------------------------------------------------

    void setSanta(Location l) {
        santaLoc = l.clone();
        pl.setLoc("santa", santaLoc);
        pl.saveData();
        spawnSanta();
    }

    void removeSanta() {
        santaLoc = null;
        pl.data().set("santa", null);
        pl.saveData();
        despawnSanta();
    }

    void respawnSanta() { spawnSanta(); }

    boolean setDock(Location l) {
        if (flying) return false;
        dock = l.clone();
        dock.setPitch(0);
        pl.setLoc("dock", dock);
        pl.saveData();
        spawnSleigh();
        return true;
    }

    boolean respawnSleigh() {
        if (flying) return false;
        spawnSleigh();
        return true;
    }

    boolean forceStop() {
        if (!flying) return false;
        finish(false);
        return true;
    }

    String info() {
        FileConfiguration c = pl.getConfig();
        return "<gold>Santa: <white>" + fmtLoc(santaLoc) + "\n<gold>Dock: <white>" + fmtLoc(dock)
                + "\n<gold>Route: <white>radius " + c.getDouble("sleigh.radius") + ", height " + c.getDouble("sleigh.height")
                + ", speed " + c.getDouble("sleigh.speed") + " b/s, turn " + c.getString("sleigh.turn")
                + "\n<gold>State: <white>" + (flying ? "flying" : "docked") + ", queue " + queue.size()
                + ", cooldown " + c.getLong("ride.cooldown-seconds") + "s";
    }

    private static String fmtLoc(Location l) {
        return l == null ? "not set" : l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
    }

    // ---- entity checks ---------------------------------------------------------

    /** Current sleigh position while it is airborne on a ride; null when parked at the dock. */
    Location flyingLocation() {
        return (flying && seat != null && seat.isValid()) ? seat.getLocation() : null;
    }

    boolean isSanta(Entity e) { return e.getPersistentDataContainer().has(santaKey, PersistentDataType.BYTE); }
    boolean isSeat(Entity e) { return seat != null && seat.getUniqueId().equals(e.getUniqueId()); }
    boolean isRider(Entity e) { return rider != null && rider.equals(e.getUniqueId()); }
}
