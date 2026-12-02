package dev.pvpqt.xmas;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Packet-only fake player (real player model + premium skin), no other plugin needed.
 * Everything NMS is reached by reflection with Mojang names (Paper 1.21+ is Mojang-mapped), so this
 * compiles against the plain Paper API. Each nearby player gets the spawn packets and Santa is turned
 * individually to face that player.
 */
final class FakePlayerNpc {
    private static final String NAME = "XmasSanta";

    private final XmasPlugin pl;
    private final Location loc;
    private final double viewDistance;
    private final double lookRadius;

    private Object handle;                 // net.minecraft.server.level.ServerPlayer
    private int id;
    private UUID uuid;
    private boolean ready, removed;
    private final Set<UUID> viewers = new HashSet<>();
    private final Map<UUID, float[]> lastRot = new HashMap<>();
    private final Location tmp = new Location(null, 0, 0, 0);

    // cached reflection
    private Class<?> cPacket;
    private Method mGetHandle, mSend;
    private Field fConnection;

    FakePlayerNpc(XmasPlugin pl, Location loc) {
        this.pl = pl;
        this.loc = loc.clone();
        this.viewDistance = pl.getConfig().getDouble("santa.view-distance", 48.0);
        this.lookRadius = pl.getConfig().getDouble("santa.look-radius", 12.0);
    }

    boolean isReady() { return ready && !removed; }
    int entityId() { return id; }

    /** Resolves the skin (premium name or raw texture) off-thread, then builds the NPC on the main thread. */
    void start(String skinName, String texture, String signature) {
        Bukkit.getScheduler().runTaskAsynchronously(pl, () -> {
            ProfileProperty tex = null;
            try {
                if (texture != null && !texture.isBlank()) {
                    tex = signature == null || signature.isBlank() ? new ProfileProperty("textures", texture)
                            : new ProfileProperty("textures", texture, signature);
                } else if (skinName != null && !skinName.isBlank()) {
                    PlayerProfile pp = Bukkit.createProfile(skinName.trim());
                    pp.complete(true);
                    for (ProfileProperty p : pp.getProperties()) if (p.getName().equals("textures")) tex = p;
                    if (tex == null) pl.getLogger().warning("No skin found for premium name '" + skinName + "'.");
                }
            } catch (Exception e) {
                pl.getLogger().warning("Skin lookup failed: " + e.getMessage());
            }
            final ProfileProperty fin = tex;
            Bukkit.getScheduler().runTask(pl, () -> {
                if (removed) return;
                try { build(fin); }
                catch (Throwable t) {
                    pl.getLogger().warning("Could not create packet NPC: " + t);
                    t.printStackTrace();
                    pl.ride().npcFailed();
                }
            });
        });
    }

    // ---- build -----------------------------------------------------------------

    private void build(ProfileProperty skin) throws Exception {
        uuid = UUID.randomUUID();
        PlayerProfile pp = Bukkit.createProfile(uuid, NAME);
        if (skin != null) pp.setProperty(skin);
        Object gameProfile = invokeAny(pp, "buildGameProfile");

        Object server = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
        Object level = loc.getWorld().getClass().getMethod("getHandle").invoke(loc.getWorld());
        Object info = Class.forName("net.minecraft.server.level.ClientInformation").getMethod("createDefault").invoke(null);
        Class<?> cSp = Class.forName("net.minecraft.server.level.ServerPlayer");
        for (Constructor<?> c : ctors(cSp))
            if (c.getParameterCount() == 4) { handle = c.newInstance(server, level, gameProfile, info); break; }
        if (handle == null) throw new IllegalStateException("ServerPlayer constructor not found");

        m(handle, "setPos", double.class, double.class, double.class).invoke(handle, loc.getX(), loc.getY(), loc.getZ());
        m(handle, "setYRot", float.class).invoke(handle, loc.getYaw());
        m(handle, "setXRot", float.class).invoke(handle, 0f);
        m(handle, "setYHeadRot", float.class).invoke(handle, loc.getYaw());
        id = (Integer) handle.getClass().getMethod("getId").invoke(handle);

        // show every skin layer (hat, jacket, sleeves, pants, cape). The field moved from Player to Avatar in 1.21.9,
        // so search the whole class hierarchy; if it is missing the NPC still works with default layers.
        try {
            Field acc = null;
            for (Class<?> k = handle.getClass(); k != null && acc == null; k = k.getSuperclass())
                for (Field f : k.getDeclaredFields())
                    if (f.getName().equals("DATA_PLAYER_MODE_CUSTOMISATION")) { acc = f; break; }
            if (acc != null) {
                acc.setAccessible(true);
                Object ed = handle.getClass().getMethod("getEntityData").invoke(handle);
                for (Method me : ed.getClass().getMethods())
                    if (me.getName().equals("set") && me.getParameterCount() == 2) { me.invoke(ed, acc.get(null), (byte) 0x7F); break; }
            } else pl.getLogger().warning("Skin-layer field not found; using default skin layers.");
        } catch (Throwable t) {
            pl.getLogger().warning("Could not set skin layers: " + t);
        }

        // hide the name tag through a scoreboard team (works for fake players by name)
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = sb.getTeam("xmas_santa");
        if (t == null) t = sb.registerNewTeam("xmas_santa");
        t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        t.addEntry(NAME);

        cPacket = Class.forName("net.minecraft.network.protocol.Packet");
        ready = true;
        pl.getLogger().info("Santa packet NPC ready (entity id " + id + ").");
    }

    // ---- per-tick: visibility + turning ------------------------------------------

    void tick() {
        if (!isReady()) return;
        double v2 = viewDistance * viewDistance, l2 = lookRadius * lookRadius;
        List<Player> players = loc.getWorld().getPlayers();
        if (players.isEmpty() && viewers.isEmpty()) return;
        Set<UUID> keep = new HashSet<>();
        double eyeX = loc.getX(), eyeY = loc.getY() + 1.62, eyeZ = loc.getZ();
        for (Player p : players) {
            p.getLocation(tmp);
            double d = tmp.distanceSquared(loc);
            if (d > v2) continue;
            keep.add(p.getUniqueId());
            try {
                if (viewers.add(p.getUniqueId())) { show(p); lastRot.remove(p.getUniqueId()); }
                float yaw = loc.getYaw(), pitch = 0f;
                if (d <= l2 && p.getGameMode() != GameMode.SPECTATOR) {
                    double vx = tmp.getX() - eyeX, vy = tmp.getY() + p.getEyeHeight() - eyeY, vz = tmp.getZ() - eyeZ;
                    yaw = (float) Math.toDegrees(Math.atan2(-vx, vz));
                    pitch = (float) -Math.toDegrees(Math.atan2(vy, Math.hypot(vx, vz)));
                }
                float[] last = lastRot.get(p.getUniqueId());
                if (last == null || Math.abs(last[0] - yaw) > 1f || Math.abs(last[1] - pitch) > 1f) {
                    lastRot.put(p.getUniqueId(), new float[]{yaw, pitch});
                    turn(p, yaw, pitch);
                }
            } catch (Throwable t) {
                pl.getLogger().warning("Packet NPC update failed: " + t);
                t.printStackTrace();
                remove();
                pl.ride().npcFailed();
                return;
            }
        }
        for (Iterator<UUID> it = viewers.iterator(); it.hasNext(); ) {
            UUID u = it.next();
            if (keep.contains(u)) continue;
            it.remove();
            lastRot.remove(u);
            Player p = Bukkit.getPlayer(u);
            if (p != null) { try { hide(p); } catch (Throwable ignored) { } }
        }
    }

    private void show(Player p) throws Exception {
        Class<?> cInfo = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket");
        Class<?> cAct = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Action");
        EnumSet<?> acts = enumSet(cAct, "ADD_PLAYER");
        Object info = null;
        for (Constructor<?> c : ctors(cInfo))
            if (c.getParameterCount() == 2 && c.getParameterTypes()[0] == EnumSet.class
                    && java.util.Collection.class.isAssignableFrom(c.getParameterTypes()[1])) {
                info = c.newInstance(acts, List.of(handle)); break;
            }
        send(p, info);

        Class<?> cAdd = Class.forName("net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
        Object type = Class.forName("net.minecraft.world.entity.EntityType").getField("PLAYER").get(null);
        Object zero = Class.forName("net.minecraft.world.phys.Vec3").getField("ZERO").get(null);
        Object add = null;
        for (Constructor<?> c : ctors(cAdd))
            if (c.getParameterCount() == 11) {
                add = c.newInstance(id, uuid, loc.getX(), loc.getY(), loc.getZ(), 0f, loc.getYaw(), type, 0, zero, (double) loc.getYaw());
                break;
            }
        send(p, add);
        pl.getLogger().info("Santa packet NPC shown to " + p.getName() + " (id " + id + ")");

        Object ed = handle.getClass().getMethod("getEntityData").invoke(handle);
        Object list = ed.getClass().getMethod("packAll").invoke(ed);
        Class<?> cData = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
        for (Constructor<?> c : ctors(cData))
            if (c.getParameterCount() == 2) { send(p, c.newInstance(id, list)); break; }
    }

    private void turn(Player p, float yaw, float pitch) throws Exception {
        byte by = angle(yaw), bp = angle(pitch);
        Class<?> cRot = Class.forName("net.minecraft.network.protocol.game.ClientboundMoveEntityPacket$Rot");
        for (Constructor<?> c : ctors(cRot))
            if (c.getParameterCount() == 4) { send(p, c.newInstance(id, by, bp, true)); break; }
        Class<?> cHead = Class.forName("net.minecraft.network.protocol.game.ClientboundRotateHeadPacket");
        for (Constructor<?> c : ctors(cHead))
            if (c.getParameterCount() == 2) { send(p, c.newInstance(handle, by)); break; }
    }

    private void hide(Player p) throws Exception {
        Class<?> cRem = Class.forName("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket");
        send(p, cRem.getConstructor(int[].class).newInstance((Object) new int[]{id}));
        Class<?> cInfoRem = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket");
        send(p, cInfoRem.getConstructor(List.class).newInstance(List.of(uuid)));
    }

    void remove() {
        removed = true;
        if (handle == null) return;
        for (UUID u : new ArrayList<>(viewers)) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) { try { hide(p); } catch (Throwable ignored) { } }
        }
        viewers.clear();
        try {
            Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam("xmas_santa");
            if (t != null) t.removeEntry(NAME);
        } catch (Throwable ignored) { }
    }

    // ---- reflection helpers -------------------------------------------------------

    private void send(Player p, Object packet) throws Exception {
        if (packet == null) throw new IllegalStateException("packet constructor not found");
        if (mGetHandle == null) {
            mGetHandle = p.getClass().getMethod("getHandle");
            Object sp = mGetHandle.invoke(p);
            fConnection = sp.getClass().getField("connection");
            Object conn = fConnection.get(sp);
            for (Method me : conn.getClass().getMethods())
                if (me.getName().equals("send") && me.getParameterCount() == 1 && me.getParameterTypes()[0] == cPacket) mSend = me;
            if (mSend == null) throw new IllegalStateException("send(Packet) not found");
        }
        Object sp = mGetHandle.invoke(p);
        mSend.invoke(fConnection.get(sp), packet);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static EnumSet<?> enumSet(Class<?> enumClass, String... names) {
        EnumSet set = EnumSet.noneOf((Class) enumClass);
        for (String n : names) set.add(Enum.valueOf((Class) enumClass, n));
        return set;
    }

    private static Method m(Object o, String name, Class<?>... types) throws NoSuchMethodException {
        return o.getClass().getMethod(name, types);
    }

    private static Object invokeAny(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Method me : c.getDeclaredMethods())
                if (me.getName().equals(name) && me.getParameterCount() == 0) { me.setAccessible(true); return me.invoke(o); }
        throw new NoSuchMethodException(name);
    }

    private static Constructor<?>[] ctors(Class<?> c) {
        Constructor<?>[] all = c.getDeclaredConstructors();
        for (Constructor<?> k : all) k.setAccessible(true);
        return all;
    }

    private static byte angle(float deg) { return (byte) Math.floor(deg * 256.0f / 360.0f); }
}
