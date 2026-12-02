package dev.pvpqt.xmas;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.ThreadLocalRandom;

/** Per-player snowflake particles clipped to a circular region. Never touches blocks. */
final class SnowfallManager {
    private final XmasPlugin pl;
    Location center;
    int radius = 30, density = 10, height = 25;
    double speed = 1.0;
    boolean active;
    private BukkitTask task;

    SnowfallManager(XmasPlugin pl) { this.pl = pl; }

    void load() {
        FileConfiguration c = pl.getConfig();
        center = pl.getLoc("snow.center");
        radius = pl.data().getInt("snow.radius", c.getInt("snowfall.default-radius", 30));
        density = pl.data().getInt("snow.density", c.getInt("snowfall.default-density", 10));
        speed = pl.data().getDouble("snow.speed", c.getDouble("snowfall.default-speed", 1.0));
        height = pl.data().getInt("snow.height", c.getInt("snowfall.default-height", 25));
        active = pl.data().getBoolean("snow.active", false);
        if (active && center != null) run();
    }

    void save() {
        if (center != null) pl.setLoc("snow.center", center);
        pl.data().set("snow.radius", radius);
        pl.data().set("snow.density", density);
        pl.data().set("snow.speed", speed);
        pl.data().set("snow.height", height);
        pl.data().set("snow.active", active);
        pl.saveData();
    }

    boolean start() {
        if (center == null) return false;
        active = true;
        save();
        run();
        return true;
    }

    void stop() {
        active = false;
        save();
        cancel();
    }

    void shutdown() { cancel(); }

    private void cancel() { if (task != null) { task.cancel(); task = null; } }

    private void run() {
        cancel();
        int interval = Math.max(1, pl.getConfig().getInt("snowfall.interval", 2));
        task = Bukkit.getScheduler().runTaskTimer(pl, this::tick, 20L, interval);
    }

    private void tick() {
        if (center == null || center.getWorld() == null) return;
        FileConfiguration c = pl.getConfig();
        World w = center.getWorld();
        double view = c.getDouble("snowfall.view-distance", 24);
        boolean skipCovered = c.getBoolean("snowfall.skip-covered", true);
        double wind = c.getDouble("snowfall.wind", 0.01);
        double cx = center.getX(), cz = center.getZ(), r2 = (double) radius * radius, reach = radius + view;
        double yMin = center.getY() - 10, yMax = center.getY() + height;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();

        for (Player p : w.getPlayers()) {
            Location pos = p.getLocation();
            double dx = pos.getX() - cx, dz = pos.getZ() - cz;
            if (dx * dx + dz * dz > reach * reach) continue;
            double lo = Math.max(yMin, pos.getY() - 4), hi = Math.min(yMax, pos.getY() + 16);
            if (hi <= lo) continue;

            int spawned = 0, tries = density * 3;
            while (spawned < density && tries-- > 0) {
                double a = rnd.nextDouble() * Math.PI * 2, d = Math.sqrt(rnd.nextDouble()) * view;
                double x = pos.getX() + Math.cos(a) * d, z = pos.getZ() + Math.sin(a) * d;
                double ex = x - cx, ez = z - cz;
                if (ex * ex + ez * ez > r2) continue;                       // stay inside the region
                double y = lo + rnd.nextDouble() * (hi - lo);
                if (skipCovered && w.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z), HeightMap.MOTION_BLOCKING) + 1 > y) continue;
                p.spawnParticle(Particle.SNOWFLAKE, x, y, z, 0,
                        (rnd.nextDouble() - 0.5) * 2 * wind, -0.02 * speed, (rnd.nextDouble() - 0.5) * 2 * wind, 1.0);
                spawned++;
            }
        }
    }
}
