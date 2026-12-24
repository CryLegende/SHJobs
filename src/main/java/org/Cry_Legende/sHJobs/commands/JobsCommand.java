package org.Cry_Legende.sHJobs.commands;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/** /jobs : menu des métiers ; /jobs shop : boutique. */
public class JobsCommand implements CommandExecutor {

    private final SHJobs plugin;

    public JobsCommand(SHJobs plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.getMessages().sendMessage(sender, "common.player_only");
            return true;
        }
        boolean shop = args.length > 0 && args[0].equalsIgnoreCase("shop");
        if (args.length > 0 && !shop) {
            plugin.getMessages().sendPlayerMessage(player, "common.unknown_command_arg", "%command%",
                player.hasPermission("shjobs.shop") ? "/" + label + " [shop]" : "/" + label);
        } else if (!player.hasPermission(shop ? "shjobs.shop" : "shjobs.use")) {
            plugin.getMessages().sendPlayerMessage(player, "common.no_permission");
        } else {
            whenLoaded(player, shop ? plugin.getMenuManager()::openShopMenu : plugin.getMenuManager()::openJobsMenu);
        }
        return true;
    }

    /** Ouvre tout de suite, ou dès que les données du joueur sont lues (/jobs tapé juste après la connexion, ou lecture ratée). */
    private void whenLoaded(Player player, Consumer<Player> open) {
        if (plugin.getPlayerCache().getLoadedData(player.getUniqueId()) != null) {
            open.accept(player);
            return;
        }
        plugin.getMessages().sendPlayerMessage(player, "menu.loading_data");
        plugin.getPlayerCache().loadPlayerData(player.getUniqueId()).thenAccept(data -> {
            if (Bukkit.getPlayer(player.getUniqueId()) == player) {
                open.accept(player); // toujours rien : le menu dit que les données n'ont pas pu être lues
            }
        });
    }
}
