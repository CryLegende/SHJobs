package org.Cry_Legende.sHJobs.tasks;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.LocalDate; // Import LocalDate
import java.util.logging.Level;

public class DailyResetTask extends BukkitRunnable {

    private final SHJobs plugin;

    public DailyResetTask(SHJobs plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        if (plugin.getNetwork() != null) {
            // Avec SHNetwork, la rotation est une seule ligne en base : le serveur meneur la prend, les autres l'appliquent
            plugin.getNetwork().rollScheduled();
            return;
        }
        // Serveur seul : la tâche passe toutes les 10 s et ne tire que quand le jour de rotation change. Un minuteur
        // de 24 h en ticks partait une seconde trop tôt (23:59:59), notait la veille comme date du tirage, et le
        // démarrage de 06:00 retirait alors une deuxième série de quêtes dans la même journée.
        LocalDate day = plugin.currentResetDay();
        if (!day.isAfter(plugin.getLastResetDate())) {
            return;
        }
        plugin.getLogger().info("Performing daily reset for SHJobs...");
        try {
            // 1. Sélectionner de nouveaux jobs journaliers
            // selectNewDailyJobs appelle PlayerCache.assignNewDailyJobsToAll qui clear les purchases
            plugin.getJobManager().selectNewDailyJobs(day);

            // 2. Sélectionner de nouveaux items pour la boutique des métiers
            plugin.getShopManager().selectNewDailyShopItems();
            plugin.getLogger().info("Daily shop items have been reset.");

            // 3. Mettre à jour la date du dernier reset et sauvegarder l'état du serveur
            plugin.setLastResetDate(day); // Important pour la persistance du "jour"
            plugin.saveServerState();

            plugin.getLogger().info("Daily reset completed successfully.");

        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "An error occurred during the daily reset task!", e);
        }
    }
}