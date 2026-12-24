package org.Cry_Legende.sHJobs.listeners;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Données d'un joueur lues à son arrivée, écrites à son départ. */
public class PlayerConnectionListener implements Listener {

    private final SHJobs plugin;

    public PlayerConnectionListener(SHJobs plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        plugin.getPlayerCache().loadOnJoin(event.getPlayer());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.getPlayerCache().saveAndUnload(event.getPlayer().getUniqueId());
    }
}
