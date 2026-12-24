package org.Cry_Legende.sHJobs.gui;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Menu du plugin, reconnu à son porteur. {@link MenuManager} crée l'inventaire, le donne par {@link #setInventory}, puis le
 * fait remplir.
 */
public abstract class CustomMenuHolder implements InventoryHolder {

    protected final SHJobs plugin;
    protected final int size;
    protected Inventory inventory;

    protected CustomMenuHolder(SHJobs plugin, int size) {
        this.plugin = plugin;
        this.size = size;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @NotNull
    @Override
    public Inventory getInventory() {
        if (this.inventory == null) {
            throw new IllegalStateException("Inventory not set for CustomMenuHolder. MenuManager should set it.");
        }
        return this.inventory;
    }

    /** Remplit le menu pour ce joueur, dont les données sont lues. */
    abstract void populateItems(Player player, PlayerData playerData, ConfigurationSection menuConfig);

    /** Clic sur une case du menu qui contient un objet, déjà annulé. */
    abstract void handleClick(Player player, int slot, ClickType clickType);

    /** Remet à jour le compte à rebours et les points affichés, une fois par seconde tant que le menu est ouvert. */
    public abstract void updateCountdownItem(Player player);

    /** Objet de menus.yml affiché dans cette case, null s'il n'y en a pas. Deux sur la même : le dernier du fichier, celui qui se voit. */
    static ConfigurationSection itemAt(ConfigurationSection menuConfig, int slot) {
        ConfigurationSection items = menuConfig == null ? null : menuConfig.getConfigurationSection("items");
        if (items == null) {
            return null;
        }
        ConfigurationSection shown = null;
        for (String key : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(key);
            if (item != null && slotsOf(item).contains(slot)) {
                shown = item;
            }
        }
        return shown;
    }

    /** Cases d'un objet de menus.yml : « slot » (une) ou « slots » (liste). */
    static List<Integer> slotsOf(ConfigurationSection item) {
        return item.isInt("slot") ? List.of(item.getInt("slot")) : item.getIntegerList("slots");
    }

    /**
     * Refait les objets d'informations du menu (type INFO_ITEM : compte à rebours, points). Une case dont l'objet n'a pas
     * changé n'est pas renvoyée au joueur.
     */
    void refreshInfoItems(Player player, ConfigurationSection menuConfig, Map<String, String> placeholders) {
        ConfigurationSection items = menuConfig == null ? null : menuConfig.getConfigurationSection("items");
        if (items == null) {
            return;
        }
        for (String key : items.getKeys(false)) {
            ConfigurationSection item = items.getConfigurationSection(key);
            if (item == null || !"INFO_ITEM".equalsIgnoreCase(item.getString("type"))) {
                continue;
            }
            ItemStack updated = plugin.getMenuManager().buildItemFromConfig(item, player, placeholders);
            for (int slot : slotsOf(item)) {
                if (slot >= 0 && slot < size && !updated.equals(inventory.getItem(slot))) {
                    inventory.setItem(slot, updated);
                }
            }
        }
    }

    /** Actions d'un objet du menu : celles de ce clic ({@code actions.<clic>}), sinon celles de {@code actions.click}. */
    void runActions(Player player, ConfigurationSection item, ClickType clickType) {
        List<String> actions = item.getStringList("actions." + clickType.name().toLowerCase(Locale.ROOT));
        for (String line : actions.isEmpty() ? item.getStringList("actions.click") : actions) {
            run(player, plugin.getMenuManager().applyPlaceholders(line, player, null).trim());
        }
    }

    private void run(Player player, String action) {
        int end = action.indexOf(']');
        String name = end < 0 ? action : action.substring(0, end + 1).toLowerCase(Locale.ROOT);
        String value = action.substring(end + 1).trim();
        switch (name) {
            case "" -> {
            }
            case "[close]" -> player.closeInventory();
            case "[command]" -> player.performCommand(value);
            case "[consolecommand]" -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), value);
            case "[message]" -> player.sendMessage(value);
            case "[sound]" -> SoundUtil.play(player, value);
            case "[openmenu]" -> {
                switch (value.toLowerCase(Locale.ROOT)) {
                    case "main_jobs_menu" -> plugin.getMenuManager().openJobsMenu(player);
                    case "shop_menu" -> plugin.getMenuManager().openShopMenu(player);
                    default -> plugin.getLogger().warning("menus.yml: unknown menu in the action \"" + action + "\" (main_jobs_menu or shop_menu).");
                }
            }
            default -> plugin.getLogger().warning("menus.yml: unknown action \"" + action + "\".");
        }
    }
}
