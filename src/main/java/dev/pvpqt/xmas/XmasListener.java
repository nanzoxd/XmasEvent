package dev.pvpqt.xmas;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

final class XmasListener implements Listener {
    private final XmasPlugin pl;

    XmasListener(XmasPlugin pl) { this.pl = pl; }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        if (!pl.ride().isSanta(e.getRightClicked())) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) pl.ride().click(e.getPlayer());
    }

    @EventHandler
    public void onHit(EntityDamageByEntityEvent e) {
        if (!pl.ride().isSanta(e.getEntity())) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) pl.ride().click(p);
    }

    @EventHandler
    public void onManipulate(PlayerArmorStandManipulateEvent e) {
        if (pl.ride().isSanta(e.getRightClicked())) e.setCancelled(true);
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && pl.ride().isSeat(e.getDismounted()) && !pl.ride().systemDismount)
            pl.ride().eject(p);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (pl.ride().isRider(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { pl.ride().onQuit(e.getPlayer()); }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) { pl.ride().onJoin(e.getPlayer()); }

    @EventHandler
    public void onTool(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (it == null || !pl.lights().isTool(it)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!p.hasPermission("xmas.admin")) return;
        Action a = e.getAction();
        if (a == Action.LEFT_CLICK_BLOCK || a == Action.LEFT_CLICK_AIR) { pl.lights().toolEnd(p); return; }
        if (a != Action.RIGHT_CLICK_BLOCK && a != Action.RIGHT_CLICK_AIR) return;
        if (p.isSneaking()) { pl.lights().toolUndo(p); return; }
        if (a != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Location loc = e.getInteractionPoint() != null ? e.getInteractionPoint().clone()
                : e.getClickedBlock().getLocation().add(0.5, 0.5, 0.5);
        loc.add(e.getBlockFace().getDirection().multiply(0.05));
        pl.lights().toolPlace(p, loc, pl.lights().toolColors(it));
    }
}
