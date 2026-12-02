package dev.pvpqt.xmas;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Reference-counted plugin chunk tickets so non-persistent displays never vanish with their chunk. */
final class ChunkKeeper {
    private record Key(UUID world, int x, int z) {}

    private final Plugin plugin;
    private final Map<Key, Integer> refs = new HashMap<>();

    ChunkKeeper(Plugin plugin) { this.plugin = plugin; }

    private Key key(Location l) { return new Key(l.getWorld().getUID(), l.getBlockX() >> 4, l.getBlockZ() >> 4); }

    void hold(Location l) {
        Key k = key(l);
        if (refs.merge(k, 1, Integer::sum) == 1) l.getWorld().addPluginChunkTicket(k.x(), k.z(), plugin);
    }

    void release(Location l) {
        Key k = key(l);
        Integer c = refs.get(k);
        if (c == null) return;
        if (c <= 1) {
            refs.remove(k);
            l.getWorld().removePluginChunkTicket(k.x(), k.z(), plugin);
        } else refs.put(k, c - 1);
    }

    void releaseAll() {
        for (Key k : refs.keySet()) {
            World w = Bukkit.getWorld(k.world());
            if (w != null) w.removePluginChunkTicket(k.x(), k.z(), plugin);
        }
        refs.clear();
    }
}
