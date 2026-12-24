package org.Cry_Legende.sHJobs.tasks;

import org.Cry_Legende.sHJobs.gui.CustomMenuHolder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

/** Compte à rebours des menus ouverts du plugin. */
public class RealTimeUpdateTask extends BukkitRunnable {

    @Override
    public void run() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            // getHolder(false) ne copie pas l'état d'un coffre ouvert
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof CustomMenuHolder menu) {
                menu.updateCountdownItem(player);
            }
        }
    }
}
