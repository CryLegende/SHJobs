package org.Cry_Legende.sHJobs.tasks;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.gui.JobsMenu;
import org.Cry_Legende.sHJobs.gui.MenuManager;
import org.Cry_Legende.sHJobs.gui.ShopMenu;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.scheduler.BukkitRunnable;

public class RealTimeUpdateTask extends BukkitRunnable {

    private final SHJobs plugin;
    private final MenuManager menuManager; // Accès plus direct si nécessaire

    public RealTimeUpdateTask(SHJobs plugin) {
        this.plugin = plugin;
        this.menuManager = plugin.getMenuManager();
    }

    @Override
    public void run() {
        // Compte à rebours des menus ouverts du plugin ; getHolder(false) ne copie pas l'état d'un coffre ouvert
        for (Player player : Bukkit.getOnlinePlayers()) {
            InventoryHolder holder = player.getOpenInventory().getTopInventory().getHolder(false);
            if (holder instanceof JobsMenu jobsMenu) {
                jobsMenu.updateCountdownItem(player);
            } else if (holder instanceof ShopMenu shopMenu) {
                shopMenu.updateCountdownItem(player);
            }
        }
    }
}
