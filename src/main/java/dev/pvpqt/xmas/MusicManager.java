package dev.pvpqt.xmas;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Plays note-block songs to individual riders (one task per active rider, started/stopped with the ride). */
final class MusicManager {
    private static final Sound[] SOUNDS = {
            Sound.BLOCK_NOTE_BLOCK_HARP, Sound.BLOCK_NOTE_BLOCK_BASS, Sound.BLOCK_NOTE_BLOCK_BASEDRUM,
            Sound.BLOCK_NOTE_BLOCK_SNARE, Sound.BLOCK_NOTE_BLOCK_HAT, Sound.BLOCK_NOTE_BLOCK_GUITAR,
            Sound.BLOCK_NOTE_BLOCK_FLUTE, Sound.BLOCK_NOTE_BLOCK_BELL, Sound.BLOCK_NOTE_BLOCK_CHIME,
            Sound.BLOCK_NOTE_BLOCK_XYLOPHONE, Sound.BLOCK_NOTE_BLOCK_IRON_XYLOPHONE, Sound.BLOCK_NOTE_BLOCK_COW_BELL,
            Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO, Sound.BLOCK_NOTE_BLOCK_BIT, Sound.BLOCK_NOTE_BLOCK_BANJO,
            Sound.BLOCK_NOTE_BLOCK_PLING};

    private final XmasPlugin pl;
    private final List<Song> songs = new ArrayList<>();
    private final Map<UUID, Session> sessions = new HashMap<>();

    MusicManager(XmasPlugin pl) { this.pl = pl; }

    void load() {
        songs.clear();
        for (String n : pl.getConfig().getStringList("music.songs")) {
            Song s = n.toLowerCase().endsWith(".nbs")
                    ? Song.fromNbs(new File(new File(pl.getDataFolder(), "songs"), n), pl.getLogger())
                    : Song.builtin(n);
            if (s != null) songs.add(s);
            else pl.getLogger().warning("Unknown song '" + n + "'");
        }
        if (songs.isEmpty()) songs.add(Song.builtin("jingle-bells"));
    }

    List<String> songNames() {
        List<String> l = new ArrayList<>();
        for (Song s : songs) l.add(s.name);
        return l;
    }

    void start(Player p) {
        stop(p.getUniqueId());
        if (!pl.getConfig().getBoolean("music.enabled", true) || songs.isEmpty()) return;
        Song song = songs.get(ThreadLocalRandom.current().nextInt(songs.size()));
        Session s = new Session(p, song);
        s.task = Bukkit.getScheduler().runTaskTimer(pl, s, 1L, 1L);
        sessions.put(p.getUniqueId(), s);
    }

    void stop(UUID id) {
        Session s = sessions.remove(id);
        if (s != null && s.task != null) s.task.cancel();
    }

    void stopAll() {
        for (Session s : sessions.values()) if (s.task != null) s.task.cancel();
        sessions.clear();
    }

    private final class Session implements Runnable {
        final Player p;
        final Song song;
        BukkitTask task;
        double acc;
        int tick;
        int barTimer;
        final Component nowPlaying;

        Session(Player p, Song song) {
            this.p = p; this.song = song;
            this.nowPlaying = pl.mm(pl.getConfig().getString("music.actionbar", "<gold>♪ <gray>Now playing: <white>{song}"),
                    "song", song.display());
        }

        // cached per session: config values and the nearby-listener list (refreshed once a second, not per note)
        final float master = (float) pl.getConfig().getDouble("music.volume", 1.0);
        final double radius = pl.getConfig().getDouble("music.nearby-radius", 40.0);
        final boolean nearbyOn = pl.getConfig().getBoolean("music.nearby", true) && radius > 0;
        final boolean bar = pl.getConfig().getBoolean("music.show-actionbar", true);
        final float rangeScale = (float) Math.max(1.0, radius / 16.0);   // volume > 1 widens the audible range
        final List<Player> near = new ArrayList<>();
        int nearTimer;

        private void refreshNear() {
            near.clear();
            if (!nearbyOn) return;
            Location at = pl.ride().flyingLocation();
            if (at == null) return;
            double r2 = radius * radius;
            for (Player o : at.getWorld().getPlayers())
                if (!o.getUniqueId().equals(p.getUniqueId()) && o.getLocation().distanceSquared(at) <= r2) near.add(o);
        }

        /** Hotbar (action bar) "now playing" for the rider and everybody near the flying sleigh. */
        private void showBar() {
            if (!bar) return;
            p.sendActionBar(nowPlaying);
            for (Player o : near) if (o.isOnline()) o.sendActionBar(nowPlaying);
        }

        @Override
        public void run() {
            if (!p.isOnline()) { stop(p.getUniqueId()); return; }
            if (nearTimer-- <= 0) { nearTimer = 20; refreshNear(); }
            if (barTimer-- <= 0) { barTimer = 30; showBar(); }   // action bar fades after ~3s, refresh every 1.5s
            acc += song.tps / 20.0;
            while (acc >= 1.0) {
                acc -= 1.0;
                play();
                if (++tick > song.length) tick = 0;   // loop until the ride ends
            }
        }

        private void play() {
            List<int[]> list = song.notes.get(tick);
            if (list == null) return;
            // Bystanders only hear it while the sleigh is flying (never while parked at the dock).
            Location at = near.isEmpty() ? null : pl.ride().flyingLocation();

            for (int[] n : list) {
                Sound snd = SOUNDS[n[0] >= 0 && n[0] < SOUNDS.length ? n[0] : 0];
                int key = n[1];
                while (key < 33) key += 12;
                while (key > 57) key -= 12;
                float pitch = (float) Math.pow(2.0, (key - 45) / 12.0);
                float vol = master * n[2] / 100f;
                p.playSound(p, snd, SoundCategory.RECORDS, vol, pitch);
                if (at != null)
                    for (Player o : near) if (o.isOnline()) o.playSound(at, snd, SoundCategory.RECORDS, vol * rangeScale, pitch);
            }
        }
    }
}
