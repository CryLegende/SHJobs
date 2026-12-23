package org.Cry_Legende.sHJobs.gui; // Placé dans le package gui car il est lié aux inventaires

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobAction; // Pour SMELT
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

public class InventoryListener implements Listener {

    private final SHJobs plugin;

    public InventoryListener(SHJobs plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        Inventory clickedInventory = event.getClickedInventory(); // L'inventaire où le clic a eu lieu
        Inventory topInventory = event.getView().getTopInventory(); // L'inventaire supérieur (le menu custom, le four, etc.)

        if (clickedInventory == null) return;

        // Gérer les clics dans les menus du plugin (JobsMenu, ShopMenu)
        // On vérifie si l'inventaire supérieur a un Holder qui est une instance de nos classes de menu
        InventoryHolder holder = topInventory.getHolder(false);

        if (holder instanceof JobsMenu || holder instanceof ShopMenu) {
            event.setCancelled(true); // Annuler l'interaction par défaut (prise d'item, etc.)

            if (clickedInventory.equals(topInventory)) { // Clic dans le menu custom lui-même
                ItemStack clickedItem = event.getCurrentItem();
                if (clickedItem == null || clickedItem.getType() == Material.AIR) {
                    return;
                }

                // Déléguer la gestion du clic au MenuManager ou directement au Holder
                if (holder instanceof JobsMenu) {
                    ((JobsMenu) holder).handleClick(player, event.getSlot(), clickedItem, event.getClick());
                } else if (holder instanceof ShopMenu) {
                    ((ShopMenu) holder).handleClick(player, event.getSlot(), clickedItem, event.getClick());
                }
            }
            // Si on veut autoriser certaines interactions avec l'inventaire du joueur pendant qu'un menu est ouvert
            // (par exemple, shift-clic pour vendre/acheter), on ne le cancel pas ici pour clickedInventory == player.getInventory().
            // Mais pour un menu de jobs/boutique simple, on annule tout.
        }

        // Gérer l'action SMELT (retrait d'item d'un four : Furnace, BlastFurnace, Smoker)
        if (event.getSlotType() == InventoryType.SlotType.RESULT && topInventory instanceof FurnaceInventory furnace) {
            ItemStack itemTaken = event.getCurrentItem(); // Item dans le slot de résultat AVANT le clic
            if (itemTaken != null && itemTaken.getType() != Material.AIR) {
                InventoryAction action = event.getAction();
                if (sortDuFour(action)) {
                    // La quantité réellement prise se lit au tick suivant, dans le slot de résultat : un clic sans effet
                    // (inventaire plein, curseur plein, clic annulé) ne doit pas faire avancer l'objectif.
                    Material smelted = itemTaken.getType();
                    int before = itemTaken.getAmount();
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        ItemStack after = furnace.getResult();
                        int remaining = after != null && after.getType() == smelted ? after.getAmount() : 0;
                        int taken = before - remaining;
                        if (taken > 0 && player.isOnline()) {
                            progressSmelt(player, smelted, taken);
                        }
                    });
                }
            }
        }
    }

    /** Clics qui peuvent sortir des objets de la case de résultat d'un four (touches 1 à 9, F et jeter comprises). */
    static boolean sortDuFour(InventoryAction action) {
        return switch (action) {
            case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME, MOVE_TO_OTHER_INVENTORY,
                 HOTBAR_SWAP, DROP_ONE_SLOT, DROP_ALL_SLOT -> true;
            default -> false;
        };
    }

    /**
     * Fait avancer les objectifs SMELT du joueur (les autres actions passent par JobProgressListener).
     */
    private void progressSmelt(Player player, Material smelted, int amount) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null || playerData.getActiveDailyJobs().isEmpty()) {
            return;
        }
        synchronized (playerData) {
            for (DailyJob dailyJob : playerData.getActiveDailyJobs().values()) {
                if (dailyJob.isCompleted()) continue;
                if (!plugin.getJobManager().isCurrentQuest(playerData, dailyJob)) continue;
                for (JobObjective objective : dailyJob.getTemplate().getObjectives()) {
                    if (objective.getAction() == JobAction.SMELT && !dailyJob.isObjectiveCompleted(objective.getId())
                        && objective.checkSmeltCondition(smelted)) {
                        if (plugin.getJobManager().applyProgress(player, playerData, dailyJob, objective, amount)) {
                            return; // la collection de jobs peut changer : on sort
                        }
                    }
                }
            }
        }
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
