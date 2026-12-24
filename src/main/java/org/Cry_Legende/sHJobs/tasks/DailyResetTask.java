package org.Cry_Legende.sHJobs.tasks;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.LocalDate;
import java.util.logging.Level;

/** Tire la rotation du jour (quêtes et boutique) quand le jour de rotation change. */
public class DailyResetTask extends BukkitRunnable {

    private final SHJobs plugin;

    public DailyResetTask(SHJobs plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        // Toutes les 10 s, et rien tant que le jour n'a pas changé : un minuteur de 24 h en ticks dérive, et tirait une
        // seconde trop tôt une rotation datée de la veille, que le démarrage du matin refaisait
        LocalDate day = plugin.currentResetDay();
        if (!day.isAfter(plugin.getLastResetDate())) {
            return;
        }
        try {
            plugin.rotate(day);
            plugin.getLogger().info("Daily reset done for " + day + ".");
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "An error occurred during the daily reset task!", e);
        }
    }
}
