package org.Cry_Legende.sHJobs.gui;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.shop.DailyLimits;
import org.Cry_Legende.sHJobs.shop.ShopItem;
import org.Cry_Legende.sHJobs.shop.ShopManager;
import org.Cry_Legende.sHJobs.utils.ItemBuilder;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Boutique des métiers. shop_menu de menus.yml montre le choix du métier (objets JOB_SHOP_*) ou la rotation du jour (objets
 * SHOP_ITEM_1 à 6), shop_job_menu les articles d'un métier.
 */
public class ShopMenu extends CustomMenuHolder {

    private static final String SHOP_ITEM = "SHOP_ITEM_";
    private static final String JOB_SHOP = "JOB_SHOP_";

    private final String menuName;
    // Boutique par métier : métier de la page (null = page de choix ou rotation)
    private final JobType page;
    // Article montré dans chaque case : c'est lui que le clic achète, même si la rotation a changé depuis
    private final Map<Integer, String> slotItems = new HashMap<>();

    public ShopMenu(SHJobs plugin, int size, String menuName, JobType page) {
        super(plugin, size);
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

    /** Variables de tout le menu : temps avant la remise à zéro, points, achats et reventes du jour et leurs plafonds. */
    private Map<String, String> infoPlaceholders(Player player, PlayerData playerData) {
        DailyLimits limits = plugin.getDailyLimits();
        int maxBuy = plugin.getConfigManager().getRawConfig().getInt("general.max_purchases_per_day", 0);
        int maxSell = plugin.getConfigManager().getRawConfig().getInt("general.max_sales_per_day", 0);
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%time_until_reset%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
        placeholders.put("%player_points%", String.valueOf(playerData.getJobPoints()));
        placeholders.put("%purchases_today%", String.valueOf(limits.totalUsed(player.getUniqueId(), DailyLimits.Kind.BOUGHT)));
        placeholders.put("%sales_today%", String.valueOf(limits.totalUsed(player.getUniqueId(), DailyLimits.Kind.SOLD)));
        placeholders.put("%max_purchases%", maxBuy > 0 ? String.valueOf(maxBuy) : "∞");
        placeholders.put("%max_sales%", maxSell > 0 ? String.valueOf(maxSell) : "∞");
        if (page != null) {
            placeholders.put("%job_type_name%", page.getDisplayName());
            placeholders.put("%job_level%", String.valueOf(playerData.getLevel(page)));
        }
        return placeholders;
    }

    @Override
    void populateItems(Player player, PlayerData playerData, ConfigurationSection menuConfig) {
        slotItems.clear();
        Map<String, String> globalPlaceholders = infoPlaceholders(player, playerData);
        ConfigurationSection itemsSection = menuConfig.getConfigurationSection("items");
        if (itemsSection != null) {
            for (String key : itemsSection.getKeys(false)) {
                ConfigurationSection itemCfg = itemsSection.getConfigurationSection(key);
                if (itemCfg == null) continue;
                for (int slot : slotsOf(itemCfg)) {
                    if (slot >= 0 && slot < size) {
                        ItemStack shown = createItem(player, playerData, slot, itemCfg, globalPlaceholders);
                        if (shown != null) {
                            inventory.setItem(slot, shown);
                        }
                    }
                }
            }
        }
        fillJobPage(player, playerData, menuConfig);
    }

    private static String typeOf(ConfigurationSection itemCfg) {
        return itemCfg.getString("type", "STATIC").toUpperCase(Locale.ROOT);
    }

    private ItemStack createItem(Player player, PlayerData playerData, int slot, ConfigurationSection itemCfg, Map<String, String> globalPlaceholders) {
        String type = typeOf(itemCfg);
        if (type.startsWith(JOB_SHOP)) {
            return JobType.fromString(type.substring(JOB_SHOP.length()))
                .map(jobType -> createJobPickerItem(player, playerData, jobType, itemCfg, globalPlaceholders)).orElse(null);
        }
        if (!type.startsWith(SHOP_ITEM)) {
            return plugin.getMenuManager().buildItemFromConfig(itemCfg, player, globalPlaceholders);
        }
        List<String> daily = plugin.getShopManager().getCurrentDailyShopItemIds();
        int index = "123456".indexOf(type.substring(SHOP_ITEM.length()));
        String articleId = index >= 0 && index < daily.size() ? daily.get(index) : null;
        Optional<ShopItem> article = plugin.getShopManager().getShopItemTemplate(articleId);
        if (article.isEmpty()) {
            return createPlaceholderShopItem(player, itemCfg.getConfigurationSection("placeholder_config"),
                articleId == null ? "menu.placeholder_shop_empty" : "menu.placeholder_shop_unavailable", globalPlaceholders);
        }
        slotItems.put(slot, articleId);
        return createShopDisplayItem(player, playerData, article.get());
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

    /** Un article : son nom et sa description de config.yml, ses limites du jour, et ce qui empêche de l'acheter. */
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
        // Achat impossible : la raison, séparée du reste par une ligne vide
        String refusal = switch (plugin.getShopManager().getPurchaseStatus(player, playerData, shopItem)) {
            case CAN_PURCHASE -> null;
            case NOT_ENOUGH_POINTS -> plugin.getMessages().getMessage("shop.lore_status_not_enough_points", false);
            case ARTICLE_LIMIT_REACHED -> plugin.getMessages().getMessage("shop.lore_status_article_limit", false);
            case DAY_LIMIT_REACHED -> plugin.getMessages().getMessage("shop.lore_status_day_limit", false)
                .replace("%limit%", String.valueOf(plugin.getConfigManager().getRawConfig().getInt("general.max_purchases_per_day")));
            case LEVEL_TOO_LOW -> plugin.getMessages().getMessage("shop.lore_status_level_required", false)
                .replace("%required_level%", String.valueOf(shopItem.getRequiredJobLevel()))
                .replace("%job_name%", shopItem.getRequiredJobType().map(JobType::getDisplayName).orElse(""));
        };
        if (refusal != null) {
            if (!finalLore.isEmpty() && !finalLore.getLast().trim().isEmpty()) {
                finalLore.add("");
            }
            finalLore.add(refusal);
        }
        itemBuilder.setLore(finalLore);

        if (shopItem.getCustomModelData() != 0) {
            itemBuilder.setCustomModelData(shopItem.getCustomModelData());
        }
        // Rien à acheter ni à revendre aujourd'hui : l'article se voile, la raison reste écrite
        ConfigurationSection page = plugin.getMenuConfig().getMenuConfiguration("shop_job_menu");
        if (page != null && page.getBoolean("closed_veil", true) && plugin.getShopManager().isClosed(player, playerData, shopItem)) {
            return Voile.poser(player, itemBuilder.build(), null);
        }
        return itemBuilder.build();
    }

    @Override
    void handleClick(Player player, int slot, ClickType clickType) {
        String articleId = slotItems.get(slot);
        if (articleId != null) {
            // Rotation changée depuis l'ouverture (minuit, /shjobs shopitem) : l'article montré n'est plus en vente
            if (page == null && !plugin.getShopManager().getCurrentDailyShopItemIds().contains(articleId)) {
                plugin.getMenuManager().refreshShopMenu(player);
                return;
            }
            plugin.getShopManager().getShopItemTemplate(articleId).ifPresent(item -> interact(player, item, clickType));
            return;
        }
        ConfigurationSection item = itemAt(plugin.getMenuConfig().getMenuConfiguration(menuName), slot);
        if (item == null) {
            return;
        }
        String type = typeOf(item);
        if (type.startsWith(JOB_SHOP)) {
            JobType.fromString(type.substring(JOB_SHOP.length())).ifPresent(jobType -> {
                plugin.getConfigManager().playSound(player, "shop_page_sound");
                plugin.getMenuManager().openShopJobMenu(player, jobType);
            });
        } else if (!type.startsWith(SHOP_ITEM)) {
            runActions(player, item, clickType);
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
        ShopManager shop = plugin.getShopManager();
        if (clickType.isLeftClick()) {
            shop.processPurchase(player, item, clickType.isShiftClick() ? plugin.getConfigManager().getShiftPurchaseQuantity() : 1);
        } else if (clickType.isRightClick()) {
            shop.processSell(player, item, clickType.isShiftClick());
        }
    }

    @Override
    public void updateCountdownItem(Player player) {
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(player.getUniqueId());
        if (playerData != null) {
            refreshInfoItems(player, plugin.getMenuConfig().getMenuConfiguration(menuName), infoPlaceholders(player, playerData));
        }
    }
}
