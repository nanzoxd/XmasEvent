package dev.pvpqt.xmas;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;

final class SnowfallCommand implements TabExecutor {
    private final XmasPlugin pl;

    SnowfallCommand(XmasPlugin pl) { this.pl = pl; }

    private void r(CommandSender s, String m) { s.sendMessage(pl.mm(m)); }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("xmas.admin")) { pl.send(s, "no-permission"); return true; }
        SnowfallManager sn = pl.snow();
        if (a.length == 0) { r(s, "<gold>/snowfall <white>spawn | start | stop | radius <n> | density <n> | speed <n> | height <n> | info"); return true; }
        switch (a[0].toLowerCase()) {
            case "spawn" -> {
                if (!(s instanceof Player p)) { r(s, "<red>Players only."); return true; }
                sn.center = p.getLocation().clone();
                sn.save();
                r(s, "<green>Snowfall centre set to your location.");
            }
            case "start" -> r(s, sn.start() ? "<green>Snowfall started." : "<red>Set a centre first with /snowfall spawn.");
            case "stop" -> { sn.stop(); r(s, "<yellow>Snowfall stopped."); }
            case "radius" -> num(s, a, 5, 300, v -> sn.radius = (int) v, "radius");
            case "density" -> num(s, a, 1, 100, v -> sn.density = (int) v, "density");
            case "speed" -> num(s, a, 0.1, 5, v -> sn.speed = v, "speed");
            case "height" -> num(s, a, 5, 200, v -> sn.height = (int) v, "height");
            case "info" -> r(s, "<gold>Snowfall: <white>" + (sn.active ? "running" : "stopped")
                    + "\n<gold>Centre: <white>" + (sn.center == null ? "not set" : sn.center.getWorld().getName() + " "
                    + sn.center.getBlockX() + " " + sn.center.getBlockY() + " " + sn.center.getBlockZ())
                    + "\n<gold>Radius: <white>" + sn.radius + "  <gold>Density: <white>" + sn.density
                    + "  <gold>Speed: <white>" + sn.speed + "  <gold>Height: <white>" + sn.height);
            default -> r(s, "<red>Unknown subcommand.");
        }
        return true;
    }

    private void num(CommandSender s, String[] a, double min, double max, java.util.function.DoubleConsumer set, String name) {
        if (a.length < 2) { r(s, "<red>Usage: /snowfall " + name + " <value> <gray>(" + min + " - " + max + ")"); return; }
        try {
            double v = Double.parseDouble(a[1]);
            if (v < min || v > max) { r(s, "<red>" + name + " must be between " + min + " and " + max + "."); return; }
            set.accept(v);
            pl.snow().save();
            r(s, "<green>Snowfall " + name + " set to " + a[1] + ".");
        } catch (NumberFormatException e) { r(s, "<red>Not a number: " + a[1]); }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1) return List.of("spawn", "start", "stop", "radius", "density", "speed", "height", "info").stream()
                .filter(x -> x.startsWith(a[0].toLowerCase())).toList();
        if (a.length == 2 && a[0].equalsIgnoreCase("radius")) return List.of("30", "50", "60", "100");
        return List.of();
    }
}
