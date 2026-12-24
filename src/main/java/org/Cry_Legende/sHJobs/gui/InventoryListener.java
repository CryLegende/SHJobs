package org.Cry_Legende.sHJobs.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/** Clics dans les menus du plugin ({@link JobsMenu}, {@link ShopMenu}) : aucun objet n'y entre ni n'en sort. */
public class InventoryListener implements Listener {

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (event.getClickedInventory() == null || !(event.getWhoClicked() instanceof Player player)
            || !(top.getHolder(false) instanceof CustomMenuHolder menu)) {
            return;
        }
        event.setCancelled(true);
        // Un double clic arrive après deux clics simples déjà traités : il achèterait une troisième fois
        if (event.getClick() == ClickType.DOUBLE_CLICK || !event.getClickedInventory().equals(top)
            || event.getCurrentItem() == null || event.getCurrentItem().getType().isAir()) {
            return;
        }
        menu.handleClick(player, event.getSlot(), event.getClick());
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        // Un glisser-déposer sur le menu y laisserait des objets, perdus à la fermeture
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder(false) instanceof CustomMenuHolder && event.getRawSlots().stream().anyMatch(slot -> slot < top.getSize())) {
            event.setCancelled(true);
        }
    }
}
