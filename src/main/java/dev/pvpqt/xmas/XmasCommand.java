package dev.pvpqt.xmas;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

final class XmasCommand implements TabExecutor {
    private final XmasPlugin pl;

    XmasCommand(XmasPlugin pl) { this.pl = pl; }

    private void r(CommandSender s, String m) { s.sendMessage(pl.mm(m)); }

    private void help(CommandSender s) {
        r(s, "<gold><bold>XmasEvent</bold>\n"
                + "<yellow>/xmas santa <white>set | remove | name <text> | hologram <text> | skin <premium username>\n"
                + "<yellow>/xmas dock set <gray>(sleigh faces your look direction)\n"
                + "<yellow>/xmas sleigh <white>radius|height|speed <n> | turn <left|right> | seat <x y z> | stop | info\n"
                + "<yellow>/xmas cooldown <seconds>\n"
                + "<yellow>/xmas light <white>tool [colors] | undo | list | remove <id> | pos1 | pos2 | create <id> [colors]\n"
                + "<yellow>/xmas music <white>list | set <songs...> | reload\n"
                + "<yellow>/xmas title <white><click|start|end> <title|subtitle> <text> | times <in> <stay> <out>\n"
                + "<yellow>/xmas info | reload | leave\n"
                + "<yellow>/snowfall <white>spawn | start | stop | radius | density | speed | height | info");
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) {
            if (s.hasPermission("xmas.admin")) help(s); else r(s, "<gray>/xmas leave");
            return true;
        }
        String sub = a[0].toLowerCase();
        if (sub.equals("ride")) { if (s instanceof Player p) pl.ride().rideCommand(p); return true; }
        if (sub.equals("leave")) { if (s instanceof Player p) pl.ride().leaveQueue(p); return true; }
        if (!s.hasPermission("xmas.admin")) { pl.send(s, "no-permission"); return true; }
        switch (sub) {
            case "reload" -> { pl.reloadAll(); r(s, "<green>Reloaded config, lights, snowfall and ride."); }
            case "info" -> r(s, pl.ride().info());
            case "santa" -> santa(s, a);
            case "dock" -> dock(s, a);
            case "sleigh" -> sleigh(s, a);
            case "cooldown" -> setNum(s, a, 1, "ride.cooldown-seconds", 0, 3600, false);
            case "light" -> light(s, a);
            case "music" -> music(s, a);
            case "title" -> title(s, a);
            default -> help(s);
        }
        return true;
    }

    private void santa(CommandSender s, String[] a) {
        if (a.length < 2) { r(s, "<red>/xmas santa <set|remove|name|hologram|skin>"); return; }
        switch (a[1].toLowerCase()) {
            case "set" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
                pl.ride().setSanta(p.getLocation());
                r(s, "<green>Santa placed at your location.");
            }
            case "remove" -> { pl.ride().removeSanta(); r(s, "<yellow>Santa removed."); }
            case "name", "hologram", "skin" -> {
                if (a.length < 3) { r(s, "<red>Provide a value."); return; }
                String key = a[1].equalsIgnoreCase("skin") ? "santa.skin" : "santa." + a[1].toLowerCase();
                pl.getConfig().set(key, String.join(" ", Arrays.copyOfRange(a, 2, a.length)));
                pl.saveConfig();
                pl.ride().respawnSanta();
                r(s, "<green>Updated " + key + ".");
            }
            default -> r(s, "<red>Unknown option.");
        }
    }

    private void dock(CommandSender s, String[] a) {
        if (a.length < 2 || !a[1].equalsIgnoreCase("set")) { r(s, "<red>/xmas dock set"); return; }
        if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
        r(s, pl.ride().setDock(p.getLocation()) ? "<green>Sleigh dock set. The sleigh faces the way you are looking."
                : "<red>Can't move the dock while the sleigh is flying. Use /xmas sleigh stop first.");
    }

    private void sleigh(CommandSender s, String[] a) {
        if (a.length < 2) { r(s, "<red>/xmas sleigh <radius|height|speed|turn|seat|stop|info>"); return; }
        switch (a[1].toLowerCase()) {
            case "radius" -> setNum(s, a, 2, "sleigh.radius", 5, 1000, false);
            case "height" -> setNum(s, a, 2, "sleigh.height", 3, 250, false);
            case "speed" -> setNum(s, a, 2, "sleigh.speed", 1, 60, false);
            case "turn" -> {
                if (a.length < 3 || !(a[2].equalsIgnoreCase("left") || a[2].equalsIgnoreCase("right"))) { r(s, "<red>/xmas sleigh turn <left|right>"); return; }
                pl.getConfig().set("sleigh.turn", a[2].toLowerCase());
                pl.saveConfig();
                r(s, "<green>Turn direction: " + a[2].toLowerCase());
            }
            case "seat" -> {
                try {
                    List<Double> v = List.of(Double.parseDouble(a[2]), Double.parseDouble(a[3]), Double.parseDouble(a[4]));
                    pl.getConfig().set("sleigh.seat-offset", v);
                    pl.saveConfig();
                    r(s, pl.ride().respawnSleigh() ? "<green>Seat offset updated." : "<yellow>Saved; applies after the ride (/xmas reload).");
                } catch (RuntimeException e) { r(s, "<red>/xmas sleigh seat <x> <y> <z>"); }
            }
            case "stop" -> r(s, pl.ride().forceStop() ? "<yellow>Ride ended; sleigh returned to the dock." : "<gray>The sleigh isn't flying.");
            case "info" -> r(s, pl.ride().info());
            default -> r(s, "<red>Unknown option.");
        }
    }

    private void setNum(CommandSender s, String[] a, int idx, String path, double min, double max, boolean integer) {
        if (a.length <= idx) { r(s, "<red>Provide a value (" + min + " - " + max + ")."); return; }
        try {
            double v = Double.parseDouble(a[idx]);
            if (v < min || v > max) { r(s, "<red>Value must be between " + min + " and " + max + "."); return; }
            pl.getConfig().set(path, v);
            pl.saveConfig();
            r(s, "<green>" + path + " = " + a[idx] + " <gray>(applies to the next ride)");
        } catch (NumberFormatException e) { r(s, "<red>Not a number: " + a[idx]); }
    }

    private void light(CommandSender s, String[] a) {
        if (a.length < 2) { r(s, "<red>/xmas light <pos1|pos2|create|remove|list>"); return; }
        LightManager lm = pl.lights();
        switch (a[1].toLowerCase()) {
            case "pos1", "pos2" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
                lm.setPos(p, a[1].equals("pos1") ? 0 : 1);
                r(s, "<green>" + a[1] + " set <gray>(the block you're looking at, or your position).");
            }
            case "create" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
                if (a.length < 3) { r(s, "<red>/xmas light create <id> [RED,BLUE,GREEN,YELLOW,PURPLE,ORANGE]"); return; }
                List<String> colors = a.length > 3 ? Arrays.asList(a[3].split(",")) : List.of();
                String err = lm.create(p, a[2], colors);
                r(s, err == null ? "<green>Light string '" + a[2] + "' created." : "<red>" + err);
            }
            case "remove" -> {
                if (a.length < 3) { r(s, "<red>/xmas light remove <id>"); return; }
                r(s, lm.remove(a[2]) ? "<yellow>Removed '" + a[2] + "'." : "<red>No such light string.");
            }
            case "tool" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
                List<String> colors = a.length > 2 ? Arrays.asList(a[2].split(",")) : List.of();
                p.getInventory().addItem(lm.tool(lm.cleanColors(colors)));
                r(s, "<green>Light Placer given. <gray>Right-click points in a row; left-click finishes; sneak + right-click undoes.");
            }
            case "undo" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return; }
                lm.toolUndo(p);
            }
            case "list" -> r(s, "<gold>Light strings: <white>" + (lm.ids().isEmpty() ? "none" : String.join(", ", lm.ids())));
            default -> r(s, "<red>Unknown option.");
        }
    }

    private void music(CommandSender s, String[] a) {
        if (a.length < 2) { r(s, "<red>/xmas music <list|set|reload>"); return; }
        switch (a[1].toLowerCase()) {
            case "list" -> r(s, "<gold>Songs: <white>" + String.join(", ", pl.music().songNames())
                    + " <gray>(drop .nbs files into plugins/XmasEvent/songs/)");
            case "set" -> {
                if (a.length < 3) { r(s, "<red>/xmas music set <song> [song...]"); return; }
                pl.getConfig().set("music.songs", Arrays.asList(Arrays.copyOfRange(a, 2, a.length)));
                pl.saveConfig();
                pl.music().load();
                r(s, "<green>Songs: " + String.join(", ", pl.music().songNames()));
            }
            case "reload" -> { pl.music().load(); r(s, "<green>Songs reloaded: " + String.join(", ", pl.music().songNames())); }
            default -> r(s, "<red>Unknown option.");
        }
    }

    private void title(CommandSender s, String[] a) {
        if (a.length < 3 || !List.of("click", "start", "end").contains(a[1].toLowerCase())) {
            r(s, "<red>/xmas title <click|start|end> <title|subtitle|times> ..."); return;
        }
        String base = "titles." + a[1].toLowerCase();
        switch (a[2].toLowerCase()) {
            case "title", "subtitle" -> {
                if (a.length < 4) { r(s, "<red>Provide MiniMessage text."); return; }
                pl.getConfig().set(base + "." + a[2].toLowerCase(), String.join(" ", Arrays.copyOfRange(a, 3, a.length)));
                pl.saveConfig();
                r(s, "<green>Updated " + base + "." + a[2].toLowerCase());
            }
            case "times" -> {
                try {
                    pl.getConfig().set(base + ".fade-in", Integer.parseInt(a[3]));
                    pl.getConfig().set(base + ".stay", Integer.parseInt(a[4]));
                    pl.getConfig().set(base + ".fade-out", Integer.parseInt(a[5]));
                    pl.saveConfig();
                    r(s, "<green>Updated timings (ticks).");
                } catch (RuntimeException e) { r(s, "<red>/xmas title <key> times <fadeIn> <stay> <fadeOut> <gray>(ticks)"); }
            }
            default -> r(s, "<red>Unknown option.");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("xmas.admin")) return a.length == 1 ? List.of("leave", "ride") : List.of();
        List<String> opts = List.of();
        if (a.length == 1) opts = List.of("santa", "dock", "sleigh", "cooldown", "light", "music", "title", "info", "reload", "leave", "help");
        else if (a.length == 2) opts = switch (a[0].toLowerCase()) {
            case "santa" -> List.of("set", "remove", "name", "hologram", "skin");
            case "dock" -> List.of("set");
            case "sleigh" -> List.of("radius", "height", "speed", "turn", "seat", "stop", "info");
            case "light" -> List.of("tool", "undo", "list", "remove", "pos1", "pos2", "create");
            case "music" -> List.of("list", "set", "reload");
            case "title" -> List.of("click", "start", "end");
            default -> List.of();
        };
        else if (a.length == 3 && a[0].equalsIgnoreCase("light") && a[1].equalsIgnoreCase("remove")) opts = new ArrayList<>(pl.lights().ids());
        else if (a.length == 3 && a[0].equalsIgnoreCase("sleigh") && a[1].equalsIgnoreCase("turn")) opts = List.of("left", "right");
        else if (a.length == 3 && a[0].equalsIgnoreCase("title")) opts = List.of("title", "subtitle", "times");
        String cur = a[a.length - 1].toLowerCase();
        return opts.stream().filter(x -> x.toLowerCase().startsWith(cur)).toList();
    }
}
