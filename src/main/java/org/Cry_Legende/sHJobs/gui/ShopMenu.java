package org.Cry_Legende.sHJobs.gui;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.shop.DailyLimits;
import org.Cry_Legende.sHJobs.shop.ShopItem;
import org.Cry_Legende.sHJobs.shop.ShopManager;
import org.Cry_Legende.sHJobs.utils.ItemBuilder;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public class ShopMenu extends CustomMenuHolder {

    /** Menu de menus.yml affiché : shop_menu (rotation, ou choix du métier) ou shop_job_menu (articles d'un métier). */
    private final String menuName;
    // Boutique par métier : métier de la page (null = page de choix) et article de chaque case
    private final JobType page;
    private final Map<Integer, String> slotItems = new HashMap<>();

    public ShopMenu(SHJobs plugin, String title, int size) {
        this(plugin, title, size, "shop_menu", null);
    }

    public ShopMenu(SHJobs plugin, String title, int size, String menuName, JobType page) {
        super(plugin, title, size);
        this.menuName = menuName;
        this.page = page;
    }

    /** Métier de la page affichée (boutique par métier), null pour la page de choix ou la rotation. */
    public JobType getPage() {
        return page;
    }

    /** Articles d'un métier dans la boutique par métier : par niveau demandé, puis par prix. */
    private List<ShopItem> itemsOf(JobType type) {
        List<ShopItem> items = new ArrayList<>();
        for (ShopItem item : plugin.getShopManager().getAllShopItemTemplates()) {
            if (item.getRequiredJobType().orElse(null) == type) {
                items.add(item);
            }
        }
        items.sort(Comparator.comparingInt(ShopItem::getRequiredJobLevel).thenComparingLong(ShopItem::getCost).thenComparing(ShopItem::getId));
        return items;
    }

    /** Achats et reventes du jour, tous articles, et plafonds (general.max_purchases_per_day / max_sales_per_day). */
    private void putDailyTotals(Map<String, String> placeholders, Player player) {
        DailyLimits limits = plugin.getDailyLimits();
        int maxBuy = plugin.getConfigManager().getRawConfig().getInt("general.max_purchases_per_day", 0);
        int maxSell = plugin.getConfigManager().getRawConfig().getInt("general.max_sales_per_day", 0);
        placeholders.put("%purchases_today%", String.valueOf(limits.totalUsed(player.getUniqueId(), DailyLimits.Kind.BOUGHT)));
        placeholders.put("%sales_today%", String.valueOf(limits.totalUsed(player.getUniqueId(), DailyLimits.Kind.SOLD)));
        placeholders.put("%max_purchases%", maxBuy > 0 ? String.valueOf(maxBuy) : "∞");
        placeholders.put("%max_sales%", maxSell > 0 ? String.valueOf(maxSell) : "∞");
    }

    public void populateItems(Player player, ConfigurationSection menuConfig) {
        if (inventory == null) {
            plugin.getLogger().severe("Inventory is null in ShopMenu.populateItems. This should not happen.");
            return;
        }
        inventory.clear();

        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            player.closeInventory();
            player.sendMessage(plugin.getMessages().getMessage("common.player_data_load_error_menu", true));
            return;
        }

        Map<String, String> globalPlaceholders = new HashMap<>();
        globalPlaceholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        globalPlaceholders.put("%player_points%", String.valueOf(playerData.getJobPoints()));
        putDailyTotals(globalPlaceholders, player);
        if (page != null) {
            globalPlaceholders.put("%job_type_name%", page.getDisplayName());
            globalPlaceholders.put("%job_level%", String.valueOf(playerData.getLevel(page)));
        }
        slotItems.clear();

        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection != null) {
            for (String key : itemsSection.getKeys(false)) {
                ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
                if (itemCfg == null) continue;

                String itemType = itemCfg.getString("type", "STATIC");

                List<Integer> itemSlots = new ArrayList<>();
                if (itemCfg.isInt("slot")) {
                    itemSlots.add(itemCfg.getInt("slot"));
                } else if (itemCfg.isList("slots")) {
                    itemSlots.addAll(itemCfg.getIntegerList("slots"));
                }

                if (itemSlots.isEmpty()) continue;

                for (int slot : itemSlots) {
                    if (slot < 0 || slot >= size) continue;

                    if (itemType.startsWith("JOB_SHOP_")) {
                        Optional<JobType> type = JobType.fromString(itemType.substring("JOB_SHOP_".length()));
                        if (type.isPresent()) {
                            inventory.setItem(slot, createJobPickerItem(player, playerData, type.get(), itemCfg, globalPlaceholders));
                        }
                    } else if (itemType.startsWith("SHOP_ITEM_")) {
                        try {
                            int shopItemIndex = Integer.parseInt(itemType.substring("SHOP_ITEM_".length())) - 1;
                            List<String> dailyShopItemIds = plugin.getShopManager().getCurrentDailyShopItemIds();

                            if (shopItemIndex >= 0 && shopItemIndex < dailyShopItemIds.size() && dailyShopItemIds.get(shopItemIndex) != null) {
                                String shopItemId = dailyShopItemIds.get(shopItemIndex);
                                Optional<ShopItem> shopItemOpt = plugin.getShopManager().getShopItemTemplate(shopItemId);
                                if (shopItemOpt.isPresent()) {
                                    inventory.setItem(slot, createShopDisplayItem(player, playerData, shopItemOpt.get()));
                                } else {
                                    inventory.setItem(slot, createPlaceholderShopItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_shop_unavailable", globalPlaceholders));
                                }
                            } else {
                                inventory.setItem(slot, createPlaceholderShopItem(player, itemCfg.getConfigurationSection("placeholder_config"), "menu.placeholder_shop_empty", globalPlaceholders));
                            }
                        } catch (NumberFormatException e) {
                            inventory.setItem(slot, plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders));
                        }
                    } else {
                        inventory.setItem(slot, plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders));
                    }
                }
            }
        }
        fillJobPage(player, playerData, menuConfig);
    }

    /** Page d'un métier : ses articles dans les cases shop_job_menu.article_slots, débloqués ou non. */
    private void fillJobPage(Player player, PlayerData playerData, ConfigurationSection menuConfig) {
        if (page == null) return;
        List<Integer> slots = menuConfig.getIntegerList("article_slots");
        List<ShopItem> items = itemsOf(page);
        for (int i = 0; i < items.size() && i < slots.size(); i++) {
            int slot = slots.get(i);
            if (slot < 0 || slot >= size) continue;
            inventory.setItem(slot, createShopDisplayItem(player, playerData, items.get(i)));
            slotItems.put(slot, items.get(i).getId());
        }
        if (items.size() > slots.size()) {
            plugin.getLogger().warning("shop_job_menu: " + items.size() + " articles for " + page + " but only " + slots.size()
                + " article_slots, " + (items.size() - slots.size()) + " not shown.");
        }
    }

    /** Page de choix : un métier, ses articles et combien le joueur peut déjà en acheter. */
    private ItemStack createJobPickerItem(Player player, PlayerData playerData, JobType type, ConfigurationSection itemCfg,
                                          Map<String, String> globalPlaceholders) {
        List<ShopItem> items = itemsOf(type);
        int level = playerData.getLevel(type);
        int unlocked = 0;
        int nextLevel = 0;
        for (ShopItem item : items) {
            if (item.getRequiredJobLevel() <= level) {
                unlocked++;
            } else if (nextLevel == 0 || item.getRequiredJobLevel() < nextLevel) {
                nextLevel = item.getRequiredJobLevel();
            }
        }
        Map<String, String> placeholders = new HashMap<>(globalPlaceholders);
        placeholders.put("%job_type_name%", type.getDisplayName());
        placeholders.put("%job_level%", String.valueOf(level));
        placeholders.put("%articles%", String.valueOf(items.size()));
        placeholders.put("%unlocked%", String.valueOf(unlocked));
        placeholders.put("%next_level%", nextLevel > 0 ? String.valueOf(nextLevel) : "-");
        ItemBuilder builder = new ItemBuilder(plugin.getMenuManager().buildItemFromConfig(itemCfg, player, placeholders));
        if (!itemCfg.contains("material")) {
            builder = new ItemBuilder(type.getIcon());
            builder.setName(plugin.getMenuManager().applyPlaceholders(itemCfg.getString("name", "%job_type_name%"), player, placeholders));
            List<String> lore = new ArrayList<>();
            for (String line : itemCfg.getStringList("lore")) {
                lore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
            }
            builder.setLore(lore);
        }
        List<String> tail = itemCfg.getStringList(nextLevel > 0 ? "lore_next" : "lore_all_unlocked");
        for (String line : tail) {
            builder.addLoreLine(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
        }
        return builder.build();
    }

    /**
     * Crée l'ItemStack à afficher dans la boutique.
     * Cette version corrigée utilise getPurchaseStatus pour éviter d'envoyer des messages au joueur lors de la création du menu.
     */
    private ItemStack createShopDisplayItem(Player player, PlayerData playerData, ShopItem shopItem) {

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%player_points%", String.valueOf(playerData.getJobPoints()));
        placeholders.put("%item_cost%", String.valueOf(shopItem.getCost()));
        if (shopItem.isSellable()) {
            placeholders.put("%sell_points%", String.valueOf(shopItem.getSellPoints()));
        }
        shopItem.getRequiredJobType().ifPresent(jobType -> {
            placeholders.put("%required_job_level%", String.valueOf(shopItem.getRequiredJobLevel()));
            placeholders.put("%required_job_name%", jobType.getDisplayName());
        });

        ItemBuilder itemBuilder = new ItemBuilder(shopItem.getMaterial());
        itemBuilder.setName(plugin.getMenuManager().applyPlaceholders(shopItem.getDisplayName(), player, placeholders));

        List<String> finalLore = new ArrayList<>();
        for (String line : shopItem.getLore()) {
            if (line.contains("%sell_points%") && !shopItem.isSellable()) {
                continue;
            }
            finalLore.add(plugin.getMenuManager().applyPlaceholders(line, player, placeholders));
        }
        // Limites quotidiennes : une ligne par limite, textes shop.lore_purchase_limit / shop.lore_sell_limit
        DailyLimits limits = plugin.getDailyLimits();
        if (shopItem.getPurchaseLimitPerDay() > 0) {
            finalLore.add(plugin.getMessages().getMessage("shop.lore_purchase_limit", false)
                .replace("%used%", String.valueOf(limits.used(player.getUniqueId(), shopItem.getId(), DailyLimits.Kind.BOUGHT)))
                .replace("%limit%", String.valueOf(shopItem.getPurchaseLimitPerDay())));
        }
        if (shopItem.isSellable() && shopItem.getSellLimitPerDay() > 0) {
            finalLore.add(plugin.getMessages().getMessage("shop.lore_sell_limit", false)
                .replace("%used%", String.valueOf(limits.used(player.getUniqueId(), shopItem.getId(), DailyLimits.Kind.SOLD)))
                .replace("%limit%", String.valueOf(shopItem.getSellLimitPerDay())));
        }
        itemBuilder.setLore(finalLore);

        if (shopItem.getCustomModelData() != 0) {
            itemBuilder.setCustomModelData(shopItem.getCustomModelData());
        }

        // --- CORRECTION : Utilise la méthode silencieuse getPurchaseStatus pour l'affichage ---
        ShopManager.PurchaseStatus status = plugin.getShopManager().getPurchaseStatus(player, shopItem);

        if (status != ShopManager.PurchaseStatus.CAN_PURCHASE) {
            // Ajouter un feedback visuel dans le lore si l'achat est impossible
            String errorLine = "";
            if (status == ShopManager.PurchaseStatus.NOT_ENOUGH_POINTS) {
                errorLine = plugin.getMessages().getMessage("shop.lore_status_not_enough_points", false);
            } else if (status == ShopManager.PurchaseStatus.LEVEL_TOO_LOW) {
                errorLine = plugin.getMessages().getMessage("shop.lore_status_level_required", false)
                    .replace("%required_level%", String.valueOf(shopItem.getRequiredJobLevel()))
                    .replace("%job_name%", shopItem.getRequiredJobType().map(JobType::getDisplayName).orElse(""));
            }

            // On peut ajouter une ligne vide avant le message d'erreur pour une meilleure lisibilité.
            // Vérifions d'abord si la dernière ligne du lore n'est pas déjà vide.
            List<String> currentLore = itemBuilder.build().getItemMeta().getLore();
            if (currentLore != null && !currentLore.isEmpty() && !currentLore.get(currentLore.size() - 1).trim().isEmpty()) {
                itemBuilder.addLoreLine("");
            }
            itemBuilder.addLoreLine(errorLine);
        }

        return itemBuilder.build();
    }

    @Override
    public void handleClick(Player player, int slot, ItemStack clickedItem, ClickType clickType) {
        String articleId = slotItems.get(slot);
        if (articleId != null) {
            plugin.getShopManager().getShopItemTemplate(articleId).ifPresent(item -> interact(player, item, clickType));
            return;
        }
        ConfigurationSection menuConfig = plugin.getMenuConfig().getMenuConfiguration(menuName);
        if (menuConfig == null) return;
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) return;

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg == null) continue;

            boolean slotMatch = false;
            if (itemCfg.isInt("slot") && itemCfg.getInt("slot") == slot) {
                slotMatch = true;
            } else if (itemCfg.isList("slots") && itemCfg.getIntegerList("slots").contains(slot)) {
                slotMatch = true;
            }

            if (slotMatch) {
                String itemType = itemCfg.getString("type", "STATIC");
                if (itemType.startsWith("SHOP_ITEM_")) {
                    try {
                        int shopItemIndex = Integer.parseInt(itemType.substring("SHOP_ITEM_".length())) - 1;
                        List<String> dailyShopItemIds = plugin.getShopManager().getCurrentDailyShopItemIds();
                        if (shopItemIndex >= 0 && shopItemIndex < dailyShopItemIds.size() && dailyShopItemIds.get(shopItemIndex) != null) {
                            String shopItemId = dailyShopItemIds.get(shopItemIndex);

                            plugin.getShopManager().getShopItemTemplate(shopItemId).ifPresent(itemToInteract -> interact(player, itemToInteract, clickType));
                        }
                    } catch (NumberFormatException e) { /* Ignoré */ }
                    return;
                } else if (itemType.startsWith("JOB_SHOP_")) {
                    JobType.fromString(itemType.substring("JOB_SHOP_".length())).ifPresent(type -> {
                        SoundUtil.play(player, "ITEM_BOOK_PAGE_TURN:0.8:1.0");
                        plugin.getMenuManager().openShopJobMenu(player, type);
                    });
                    return;
                } else {
                    List<String> actions = itemCfg.getStringList("actions." + clickType.name().toLowerCase());
                    if (actions.isEmpty()) {
                        actions = itemCfg.getStringList("actions.click");
                    }
                    if (!actions.isEmpty()) {
                        for (String actionString : actions) {
                            executeAction(player, actionString);
                        }
                    }
                }
                return;
            }
        }
    }

    private ItemStack createPlaceholderShopItem(Player player, ConfigurationSection placeholderSpecificConfig, String defaultNameKey, Map<String, String> globalPlaceholders) {
        Material mat = Material.GRAY_STAINED_GLASS_PANE;
        String name = plugin.getMessages().getMessage(defaultNameKey, false);
        List<String> lore = List.of(plugin.getMessages().getMessage("menu.placeholder_shop_lore", false));
        if (placeholderSpecificConfig != null) {
            mat = Material.matchMaterial(placeholderSpecificConfig.getString("material", "GRAY_STAINED_GLASS_PANE"));
            if (mat == null) mat = Material.GRAY_STAINED_GLASS_PANE;
            name = placeholderSpecificConfig.getString("name", name);
            if (placeholderSpecificConfig.contains("lore")) {
                lore = placeholderSpecificConfig.getStringList("lore");
            }
        }
        ItemBuilder builder = new ItemBuilder(mat);
        builder.setName(plugin.getMenuManager().applyPlaceholders(name, player, globalPlaceholders));
        if (!lore.isEmpty()) {
            builder.setLore(lore.stream()
                .map(l -> plugin.getMenuManager().applyPlaceholders(l, player, globalPlaceholders))
                .collect(Collectors.toList()));
        }
        return builder.build();
    }

    /** Clic sur un article : achat (gauche, Shift = plusieurs), revente (droit, Shift = tout). */
    private void interact(Player player, ShopItem item, ClickType clickType) {
        if (clickType.isShiftClick() && clickType.isLeftClick()) {
            plugin.getShopManager().processPurchase(player, item, plugin.getConfigManager().getShiftPurchaseQuantity());
        } else if (clickType.isLeftClick()) {
            plugin.getShopManager().processPurchase(player, item);
        } else if (clickType.isShiftClick() && clickType.isRightClick()) {
            plugin.getShopManager().processSellAll(player, item);
        } else if (clickType.isRightClick()) {
            plugin.getShopManager().processSell(player, item);
        }
    }

    private void executeAction(Player player, String actionString) {
        if (actionString == null || actionString.isEmpty()) return;
        String action = plugin.getMenuManager().applyPlaceholders(actionString, player, null);
        if (action.startsWith("[close]")) {
            player.closeInventory();
        } else if (action.startsWith("[command]")) {
            player.performCommand(action.substring("[command]".length()).trim());
        } else if (action.startsWith("[consolecommand]")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), action.substring("[consolecommand]".length()).trim());
        } else if (action.startsWith("[message]")) {
            player.sendMessage(plugin.getMessages().colorize(action.substring("[message]".length()).trim()));
        } else if (action.startsWith("[openmenu]")) {
            String menuToOpen = action.substring("[openmenu]".length()).trim();
            if (menuToOpen.equalsIgnoreCase("main_jobs_menu")) {
                plugin.getMenuManager().openJobsMenu(player);
            } else if (menuToOpen.equalsIgnoreCase("shop_menu")) {
                plugin.getMenuManager().openShopMenu(player);
            }
        } else if (action.startsWith("[sound]")) {
            SoundUtil.play(player, action.substring("[sound]".length()));
        }
    }

    public void updateCountdownItem(Player player) {
        ConfigurationSection menuConfig = plugin.getMenuConfig().getMenuConfiguration(menuName);
        if (menuConfig == null || inventory == null) return;
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection == null) return;

        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) return;

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        placeholders.put("%player_points%", String.valueOf(playerData.getJobPoints()));
        putDailyTotals(placeholders, player);
        if (page != null) {
            placeholders.put("%job_type_name%", page.getDisplayName());
            placeholders.put("%job_level%", String.valueOf(playerData.getLevel(page)));
        }

        for (String key : itemsSection.getKeys(false)) {
            ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
            if (itemCfg != null && "INFO_ITEM".equalsIgnoreCase(itemCfg.getString("type")) && itemCfg.isInt("slot")) {
                int slot = itemCfg.getInt("slot");
                if (slot >= 0 && slot < inventory.getSize()) {
                    inventory.setItem(slot, plugin.getMenuManager().buildItemFromConfig(itemCfg, player, placeholders));
                    break;
                }
            }
        }
    }
}
