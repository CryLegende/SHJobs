package org.Cry_Legende.sHJobs.shop;

import org.Cry_Legende.socle.Dons;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.items.ItemMatcher;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.bukkit.command.CommandException;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.stream.Collectors;

public class ShopManager {

    private final SHJobs plugin;
    // Remplacés d'un coup (rechargement, rotation, changement d'une case), jamais modifiés sur place
    private volatile Map<String, ShopItem> allShopItems;
    private volatile List<String> currentDailyShopItemIds;

    /** Ce que le menu dit d'un article. */
    public enum PurchaseStatus {
        CAN_PURCHASE,
        NOT_ENOUGH_POINTS,
        LEVEL_TOO_LOW,
        ARTICLE_LIMIT_REACHED,
        DAY_LIMIT_REACHED
    }

    public ShopManager(SHJobs plugin) {
        this.plugin = plugin;
        this.allShopItems = Map.of();
        this.currentDailyShopItemIds = frozen(Collections.nCopies(6, null));
    }

    /** Copie non modifiable d'une liste d'identifiants (les cases vides restent null). */
    private static List<String> frozen(List<String> ids) {
        return Collections.unmodifiableList(new ArrayList<>(ids));
    }

    public void loadShopItems() {
        ConfigurationSection itemsSection = plugin.getConfigManager().getShopItemsSection();
        Map<String, ShopItem> loaded = new LinkedHashMap<>();
        if (itemsSection == null) {
            plugin.getLogger().warning("No 'shop_items' section found in config.yml.");
        } else {
            for (String itemId : itemsSection.getKeys(false)) {
                ConfigurationSection itemConfig = itemsSection.getConfigurationSection(itemId);
                if (itemConfig == null) continue;
                Optional<ShopItem> itemOpt = ShopItem.fromConfig(plugin, itemId, itemConfig);
                itemOpt.ifPresent(item -> loaded.put(item.getId(), item));
            }
        }
        allShopItems = Collections.unmodifiableMap(loaded);
        plugin.getLogger().info("Loaded " + allShopItems.size() + " shop item templates.");
    }

    /** Ce qui empêche ce joueur d'acheter l'article, pour l'affichage du menu ; les limites du jour ont leurs propres lignes. */
    /** Ce qui empêche d'acheter cet article, du plus durable au plus passager : le niveau, les limites du jour, puis les points. */
    public PurchaseStatus getPurchaseStatus(Player player, PlayerData playerData, ShopItem item) {
        if (item.getRequiredJobType().filter(job -> playerData.getLevel(job) < item.getRequiredJobLevel()).isPresent()) {
            return PurchaseStatus.LEVEL_TOO_LOW;
        }
        if (plugin.getDailyLimits().remaining(player.getUniqueId(), item, DailyLimits.Kind.BOUGHT) <= 0) {
            return PurchaseStatus.ARTICLE_LIMIT_REACHED;
        }
        if (dayLeft(player, DailyLimits.Kind.BOUGHT, "general.max_purchases_per_day") <= 0) {
            return PurchaseStatus.DAY_LIMIT_REACHED;
        }
        return playerData.getJobPoints() < item.getCost() ? PurchaseStatus.NOT_ENOUGH_POINTS : PurchaseStatus.CAN_PURCHASE;
    }

    /**
     * Aucun clic ne donnerait rien sur cet article : achat fermé par le niveau ou les limites du jour, et rien à revendre. Des
     * points qui manquent ne le ferment pas, le joueur les économise.
     */
    public boolean isClosed(Player player, PlayerData playerData, ShopItem item) {
        PurchaseStatus status = getPurchaseStatus(player, playerData, item);
        if (status == PurchaseStatus.CAN_PURCHASE || status == PurchaseStatus.NOT_ENOUGH_POINTS) {
            return false;
        }
        if (!item.isSellable() || plugin.getDailyLimits().remaining(player.getUniqueId(), item, DailyLimits.Kind.SOLD) <= 0
            || dayLeft(player, DailyLimits.Kind.SOLD, "general.max_sales_per_day") <= 0) {
            return true;
        }
        ItemStack reference = plugin.getCustomItemManager().getItem(item.getSellItemId()).orElse(null);
        return reference == null || countMatching(player, reference) < Math.max(1, reference.getAmount());
    }

    /** Achat de {@code requested} exemplaires, ramenés à ce que permettent les limites du jour et les points du joueur. */
    public void processPurchase(Player player, ShopItem item, int requested) {
        UUID id = player.getUniqueId();
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(id);
        if (playerData == null) {
            refuse(player, "common.player_data_load_error_menu");
            return;
        }
        if (getPurchaseStatus(player, playerData, item) == PurchaseStatus.LEVEL_TOO_LOW) {
            refuse(player, "shop.level_too_low",
                "%required_level%", String.valueOf(item.getRequiredJobLevel()),
                "%job_name%", item.getRequiredJobType().map(JobType::getDisplayName).orElse(""));
            return;
        }
        // Limite quotidienne d'achat de cet article (voir DailyLimits)
        int articleLeft = plugin.getDailyLimits().remaining(id, item, DailyLimits.Kind.BOUGHT);
        if (articleLeft <= 0) {
            refuse(player, "shop.purchase_limit_reached",
                "%item_name%", item.getDisplayName(),
                "%limit%", String.valueOf(item.getPurchaseLimitPerDay()));
            return;
        }
        // Plafond du jour, tous articles (general.max_purchases_per_day)
        int dayLeft = dayLeft(player, DailyLimits.Kind.BOUGHT, "general.max_purchases_per_day");
        if (dayLeft <= 0) {
            refuse(player, "shop.daily_purchase_cap_reached",
                "%limit%", String.valueOf(plugin.getConfigManager().getRawConfig().getInt("general.max_purchases_per_day")));
            return;
        }
        int quantity = affordable(playerData.getJobPoints(), item.getCost(), Math.min(requested, Math.min(articleLeft, dayLeft)));
        if (quantity <= 0) {
            refuse(player, "shop.not_enough_points", "%cost%", String.valueOf(item.getCost()));
            return;
        }
        String unknown = unknownCommand(item);
        if (unknown != null) {
            // Rien ne serait remis : refusé avant de prendre les points
            plugin.getLogger().severe("Shop item " + item.getId() + " not sold to " + player.getName() + ": no plugin has the command \"" + unknown + "\".");
            refuse(player, "shop.purchase_unavailable", "%item_name%", item.getDisplayName());
            return;
        }

        long unitCost = item.getCost();
        if (!playerData.removeJobPoints(unitCost * quantity)) {
            refuse(player, "shop.not_enough_points", "%cost%", String.valueOf(unitCost * quantity));
            return;
        }
        plugin.getDailyLimits().add(id, item.getId(), DailyLimits.Kind.BOUGHT, quantity);
        // Points pris : écrits tout de suite, un arrêt brutal ne doit pas les rendre alors que l'objet est donné
        plugin.getPlayerCache().saveSoon(id);

        int delivered = 0;
        while (delivered < quantity && deliver(player, item)) {
            delivered++;
        }
        if (delivered < quantity) {
            // Le compte du jour reste : rendu lui aussi, un article en panne se prendrait en boucle
            playerData.addJobPoints(unitCost * (quantity - delivered));
            plugin.getPlayerCache().saveSoon(id);
            refuse(player, "shop.purchase_failed", "%item_name%", item.getDisplayName());
        }
        if (delivered > 0) {
            String cost = String.valueOf(unitCost * delivered);
            plugin.getConfigManager().writeLog("shop_purchase",
                "%player%", player.getName(),
                "%amount%", String.valueOf(delivered),
                "%item%", plugin.getConfigManager().plainText(item.getDisplayName()),
                "%price%", cost);
            plugin.getMessages().sendPlayerMessage(player, delivered == 1 ? "shop.purchase_successful" : "shop.purchase_successful_quantity",
                "%amount%", String.valueOf(delivered),
                "%item_name%", item.getDisplayName(),
                "%cost%", cost);
            plugin.getConfigManager().playSound(player, "shop_purchase_sound");
        }
        plugin.getMenuManager().refreshShopMenu(player);
    }

    /** Exemplaires que ces points paient, au plus {@code wanted}. */
    static int affordable(long points, long unitCost, int wanted) {
        return unitCost <= 0 ? wanted : (int) Math.min(wanted, points / unitCost);
    }

    /** Première commande de l'article qu'aucun plugin ne connaît (plugin arrêté ou retiré), null s'il n'y en a pas. */
    private String unknownCommand(ShopItem item) {
        for (String command : item.getCommandsOnPurchase()) {
            String label = command.strip().split(" ", 2)[0];
            if (plugin.getServer().getCommandMap().getCommand(label) == null) {
                return label;
            }
        }
        return null;
    }

    /** Remet un exemplaire : commandes d'abord (elles peuvent échouer), puis objets. Faux si une commande a échoué. */
    private boolean deliver(Player player, ShopItem item) {
        for (String command : item.getCommandsOnPurchase()) {
            String line = command.replace("%player%", player.getName())
                .replace("%item_name%", item.getDisplayName())
                .replace("%amount%", "1"); // lancée une fois par exemplaire
            try {
                if (!plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), line)) {
                    plugin.getLogger().severe("Shop item " + item.getId() + ": unknown command, " + player.getName() + " gets the points back: " + line);
                    return false;
                }
            } catch (CommandException e) {
                plugin.getLogger().log(Level.SEVERE, "Shop item " + item.getId() + ": command failed, " + player.getName() + " gets the points back: " + line, e);
                return false;
            }
        }
        // Pas de commande /give pour les objets : elle fait apparaître un objet fantôme dans le chunk, qu'un collecteur de
        // chunk pourrait ranger pour de vrai dans son coffre, en plus de l'exemplaire de l'inventaire
        Dons.donner(player, item.getItemsOnPurchase());
        return true;
    }

    /** Revente d'une unité de l'article, ou de toutes celles de l'inventaire ({@code all}), dans les limites du jour. */
    public void processSell(Player player, ShopItem article, boolean all) {
        UUID id = player.getUniqueId();
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(id);
        if (playerData == null) {
            refuse(player, "common.player_data_load_error_menu");
            return;
        }
        if (!article.isSellable()) {
            refuse(player, "shop.not_sellable", "%item_name%", article.getDisplayName());
            return;
        }
        ItemStack reference = plugin.getCustomItemManager().getItem(article.getSellItemId()).orElse(null);
        if (reference == null) {
            plugin.getLogger().severe("Shop item " + article.getId() + ": sell_item_id \"" + article.getSellItemId() + "\" is not in custom_items.yml.");
            refuse(player, "shop.sell_config_error");
            return;
        }
        int articleLeft = plugin.getDailyLimits().remaining(id, article, DailyLimits.Kind.SOLD);
        if (articleLeft <= 0) {
            refuse(player, "shop.sell_limit_reached",
                "%item_name%", article.getDisplayName(),
                "%limit%", String.valueOf(article.getSellLimitPerDay()));
            return;
        }
        int dayLeft = dayLeft(player, DailyLimits.Kind.SOLD, "general.max_sales_per_day");
        if (dayLeft <= 0) {
            refuse(player, "shop.daily_sale_cap_reached",
                "%limit%", String.valueOf(plugin.getConfigManager().getRawConfig().getInt("general.max_sales_per_day")));
            return;
        }
        // Tout vendre s'arrête à la limite du jour : le reste reste dans l'inventaire
        int unit = Math.max(1, reference.getAmount());
        int sales = Math.min(countMatching(player, reference) / unit, all ? Math.min(articleLeft, dayLeft) : 1);
        if (sales <= 0) {
            refuse(player, "shop.item_not_found_for_sell", "%item_name%", article.getDisplayName());
            return;
        }

        removeMatching(player, reference, sales * unit);
        plugin.getDailyLimits().add(id, article.getId(), DailyLimits.Kind.SOLD, sales);
        long points = (long) article.getSellPoints() * sales;
        playerData.addJobPoints(points);
        plugin.getPlayerCache().saveSoon(id);

        plugin.getConfigManager().writeLog("shop_sale",
            "%player%", player.getName(),
            "%amount%", String.valueOf(sales * unit),
            "%item%", itemLogName(reference),
            "%price%", String.valueOf(points));
        plugin.getMessages().sendPlayerMessage(player, all ? "shop.sell_all_successful" : "shop.sell_successful",
            "%item_name%", reference.hasItemMeta() && reference.getItemMeta().hasDisplayName()
                ? reference.getItemMeta().getDisplayName() : article.getDisplayName(),
            "%amount%", String.valueOf(sales * unit),
            "%points%", String.valueOf(points));
        plugin.getConfigManager().playSound(player, "shop_sale_sound");
        plugin.getMenuManager().refreshShopMenu(player);
    }

    /**
     * Achats ou reventes encore permis aujourd'hui tous articles confondus (clé general.max_*_per_day, 0 ou absente =
     * sans plafond : {@link Integer#MAX_VALUE}).
     */
    private int dayLeft(Player player, DailyLimits.Kind kind, String key) {
        int max = plugin.getConfigManager().getRawConfig().getInt(key);
        if (max <= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, max - plugin.getDailyLimits().totalUsed(player.getUniqueId(), kind));
    }

    /** Achat ou revente refusé : la raison, et le son de refus de la config. */
    private void refuse(Player player, String message, String... replacements) {
        plugin.getMessages().sendPlayerMessage(player, message, replacements);
        plugin.getConfigManager().playSound(player, "shop_refused_sound");
    }

    /**
     * Nom de l'objet pour une ligne de log : son nom personnalisé, sinon son type écrit lisiblement (Diamond Sword).
     */
    private String itemLogName(ItemStack stack) {
        if (stack.hasItemMeta() && stack.getItemMeta().hasDisplayName()) {
            return plugin.getConfigManager().plainText(stack.getItemMeta().getDisplayName());
        }
        StringBuilder name = new StringBuilder();
        for (String word : stack.getType().getKey().getKey().split("_")) {
            if (name.length() > 0) name.append(' ');
            name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return name.toString();
    }

    /**
     * Nombre d'exemplaires de l'article dans l'inventaire du joueur (hors armure et seconde main).
     */
    private int countMatching(Player player, ItemStack reference) {
        int owned = 0;
        for (ItemStack content : player.getInventory().getStorageContents()) {
            if (ItemMatcher.matches(reference, content)) {
                owned += content.getAmount();
            }
        }
        return owned;
    }

    /**
     * Retire {@code amount} exemplaires de l'article, pile par pile ; l'appelant a vérifié le stock.
     */
    private void removeMatching(Player player, ItemStack reference, int amount) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();
        int left = amount;
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack content = contents[i];
            if (!ItemMatcher.matches(reference, content)) {
                continue;
            }
            int taken = Math.min(left, content.getAmount());
            left -= taken;
            if (taken == content.getAmount()) {
                contents[i] = null;
            } else {
                content.setAmount(content.getAmount() - taken);
            }
        }
        inventory.setStorageContents(contents);
    }

    public Optional<ShopItem> getShopItemTemplate(String itemId) {
        return Optional.ofNullable(allShopItems.get(itemId));
    }

    public Collection<ShopItem> getAllShopItemTemplates() {
        return allShopItems.values();
    }

    public void selectNewDailyShopItems() {
        List<String> newShopItemIds = pickDailyShopItemIds();
        this.currentDailyShopItemIds = frozen(newShopItemIds);
        if (allShopItems.isEmpty()) {
            return;
        }
        plugin.getLogger().info("New daily shop items selected: " +
            this.currentDailyShopItemIds.stream()
                .map(id -> id != null ? id : "EMPTY")
                .collect(Collectors.joining(", "))
        );
    }

    /**
     * Tire 6 articles du jour de manière aléatoire pondérée, sans rien appliquer.
     */
    public List<String> pickDailyShopItemIds() {
        List<String> newShopItemIds = new ArrayList<>(Collections.nCopies(6, null));
        if (allShopItems.isEmpty()) {
            plugin.getLogger().warning("No shop items loaded. Cannot select daily shop items.");
            return newShopItemIds;
        }
        List<ShopItem> availableItems = new ArrayList<>(allShopItems.values());
        Set<String> selectedInThisBatch = new HashSet<>();
        for (int i = 0; i < 6; i++) {
            if (availableItems.isEmpty()) {
                if (allShopItems.isEmpty()) break;
                availableItems = new ArrayList<>(allShopItems.values());
            }
            ShopItem selected = selectWeightedRandom(availableItems);
            if (selected != null) {
                newShopItemIds.set(i, selected.getId());
                selectedInThisBatch.add(selected.getId());
                if (allShopItems.size() >= 6) {
                    availableItems.remove(selected);
                } else if (allShopItems.size() > selectedInThisBatch.size()) {
                    availableItems.remove(selected);
                }
            }
        }
        return newShopItemIds;
    }

    private ShopItem selectWeightedRandom(List<ShopItem> items) {
        if (items == null || items.isEmpty()) return null;
        double totalWeight = items.stream().mapToDouble(ShopItem::getSelectionWeight).sum();
        if (totalWeight <= 0) return items.get(ThreadLocalRandom.current().nextInt(items.size()));
        double randomValue = ThreadLocalRandom.current().nextDouble() * totalWeight;
        double cumulativeWeight = 0.0;
        for (ShopItem item : items) {
            cumulativeWeight += item.getSelectionWeight();
            if (randomValue < cumulativeWeight) return item;
        }
        return items.get(items.size() - 1);
    }

    /** Les 6 articles du jour (liste non modifiable, case vide = null). */
    public List<String> getCurrentDailyShopItemIds() {
        return currentDailyShopItemIds;
    }

    public void setCurrentDailyShopItemIds(List<String> ids) {
        if (ids != null && ids.size() == 6) {
            this.currentDailyShopItemIds = frozen(ids);
        } else if (ids != null) {
            plugin.getLogger().warning("Attempted to set current daily shop item IDs with an invalid list (size: " + ids.size() + "). Retaining old or default.");
            if (this.currentDailyShopItemIds.stream().allMatch(Objects::isNull)) {
                selectNewDailyShopItems();
            }
        } else {
            plugin.getLogger().warning("Attempted to set current daily shop item IDs with a null list. Selecting new shop items.");
            selectNewDailyShopItems();
        }
    }

    public boolean changeShopItem(int slotIndex, String newItemId) {
        if (slotIndex < 0 || slotIndex >= 6) return false;
        List<String> ids = new ArrayList<>(this.currentDailyShopItemIds);
        ShopItem newItem = null;
        if (newItemId != null) {
            newItem = allShopItems.get(newItemId);
            if (newItem == null) {
                plugin.getLogger().warning("Cannot change shop item: Template ID '" + newItemId + "' not found.");
                return false;
            }
            ids.set(slotIndex, newItem.getId());
        } else {
            List<ShopItem> availableForSlot = new ArrayList<>(allShopItems.values());
            for (int i = 0; i < 6; i++) {
                if (i == slotIndex) continue;
                String existingId = ids.get(i);
                if (existingId != null) {
                    availableForSlot.removeIf(si -> si.getId().equals(existingId));
                }
            }
            if (availableForSlot.isEmpty() && !allShopItems.isEmpty()) {
                availableForSlot = new ArrayList<>(allShopItems.values());
            }
            ShopItem selectedRandom = selectWeightedRandom(availableForSlot);
            ids.set(slotIndex, selectedRandom != null ? selectedRandom.getId() : null);
        }
        this.currentDailyShopItemIds = frozen(ids);
        plugin.getLogger().info("Daily shop item for slot " + slotIndex + " administratively changed to: " + (ids.get(slotIndex) != null ? ids.get(slotIndex) : "EMPTY"));
        plugin.saveServerState();
        return true;
    }
}
