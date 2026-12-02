package dev.pvpqt.xmas;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.time.Duration;

public final class XmasPlugin extends JavaPlugin {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private File dataFile;
    private YamlConfiguration data = new YamlConfiguration();
    private ChunkKeeper chunks;
    private MusicManager music;
    private LightManager lights;
    private SnowfallManager snow;
    private RideManager ride;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        if (dataFile.exists()) data = YamlConfiguration.loadConfiguration(dataFile);
        new File(getDataFolder(), "songs").mkdirs();
        for (String song : new String[]{"we_wish_you_a_merry_christmas.nbs", "lastchristmas.nbs", "jingle_bells.nbs"})
            if (!new File(getDataFolder(), "songs/" + song).exists()) saveResource("songs/" + song, false);

        chunks = new ChunkKeeper(this);
        music = new MusicManager(this);
        lights = new LightManager(this);
        snow = new SnowfallManager(this);
        ride = new RideManager(this);

        XmasCommand xc = new XmasCommand(this);
        getCommand("xmas").setExecutor(xc);
        getCommand("xmas").setTabCompleter(xc);
        SnowfallCommand sc = new SnowfallCommand(this);
        getCommand("snowfall").setExecutor(sc);
        getCommand("snowfall").setTabCompleter(sc);
        getCommand("leavequeue").setExecutor((s, c, l, a) -> {
            if (s instanceof Player p) ride.leaveQueue(p);
            return true;
        });
        getServer().getPluginManager().registerEvents(new XmasListener(this), this);
        getServer().getScheduler().runTask(this, this::startAll);
    }

    @Override
    public void onDisable() {
        shutdownAll();
        chunks.releaseAll();
    }

    private void startAll() {
        music.load();
        lights.loadAll();
        snow.load();
        ride.load();
    }

    private void shutdownAll() {
        ride.shutdown();
        lights.shutdown();
        snow.shutdown();
        music.stopAll();
    }

    void reloadAll() {
        reloadConfig();
        shutdownAll();
        startAll();
    }

    ChunkKeeper chunks() { return chunks; }
    MusicManager music() { return music; }
    LightManager lights() { return lights; }
    SnowfallManager snow() { return snow; }
    RideManager ride() { return ride; }
    YamlConfiguration data() { return data; }

    void saveData() {
        try { data.save(dataFile); } catch (IOException e) { getLogger().warning("Could not save data.yml: " + e.getMessage()); }
    }

    void setLoc(String path, Location l) {
        data.set(path + ".world", l.getWorld().getName());
        data.set(path + ".x", l.getX());
        data.set(path + ".y", l.getY());
        data.set(path + ".z", l.getZ());
        data.set(path + ".yaw", (double) l.getYaw());
        data.set(path + ".pitch", (double) l.getPitch());
    }

    Location getLoc(String path) {
        String wn = data.getString(path + ".world");
        if (wn == null) return null;
        World w = Bukkit.getWorld(wn);
        if (w == null) return null;
        return new Location(w, data.getDouble(path + ".x"), data.getDouble(path + ".y"), data.getDouble(path + ".z"),
                (float) data.getDouble(path + ".yaw"), (float) data.getDouble(path + ".pitch"));
    }

    Component mm(String s, String... kv) {
        for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", kv[i + 1]);
        return MM.deserialize(s);
    }

    void send(CommandSender to, String key, String... kv) {
        to.sendMessage(mm(getConfig().getString("messages." + key, key), kv));
    }

    void title(Player p, String key) {
        ConfigurationSection s = getConfig().getConfigurationSection("titles." + key);
        if (s == null) return;
        p.showTitle(Title.title(mm(s.getString("title", "")), mm(s.getString("subtitle", "")),
                Title.Times.times(ticks(s.getInt("fade-in", 10)), ticks(s.getInt("stay", 60)), ticks(s.getInt("fade-out", 20)))));
    }

    private static Duration ticks(int t) { return Duration.ofMillis(t * 50L); }
}
