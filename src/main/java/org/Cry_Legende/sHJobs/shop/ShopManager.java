package org.Cry_Legende.sHJobs.shop;

import org.Cry_Legende.sHJobs.Dons;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.gui.ShopMenu;
import org.Cry_Legende.sHJobs.items.ItemMatcher;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

public class ShopManager {

    private final SHJobs plugin;
    // Remplacés d'un coup (rechargement, rotation, changement d'une case), jamais modifiés sur place
    private volatile Map<String, ShopItem> allShopItems;
    private volatile List<String> currentDailyShopItemIds;

    /**
     * Enum pour un retour de statut clair lors de la vérification d'un achat,
     * évitant les effets de bord comme l'envoi de messages.
     */
    public enum PurchaseStatus {
        CAN_PURCHASE,
        NOT_ENOUGH_POINTS,
        LEVEL_TOO_LOW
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

    /**
     * Vérifie si un joueur peut acheter un article SANS envoyer de message.
     * Cette méthode est destinée à être utilisée pour l'affichage dans le GUI.
     *
     * @return Un enum PurchaseStatus indiquant l'état.
     */
    public PurchaseStatus getPurchaseStatus(Player player, ShopItem item) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            return PurchaseStatus.LEVEL_TOO_LOW; // Fallback sécuritaire
        }

        if (playerData.getJobPoints() < item.getCost()) {
            return PurchaseStatus.NOT_ENOUGH_POINTS;
        }

        Optional<JobType> requiredJobOpt = item.getRequiredJobType();
        if (requiredJobOpt.isPresent()) {
            JobType requiredJob = requiredJobOpt.get();
            if (playerData.getLevel(requiredJob) < item.getRequiredJobLevel()) {
                return PurchaseStatus.LEVEL_TOO_LOW;
            }
        }
        return PurchaseStatus.CAN_PURCHASE;
    }

    /**
     * Valide si un joueur peut acheter un article et lui envoie un message d'erreur approprié si ce n'est pas le cas.
     * Cette méthode est destinée à être utilisée lors de l'action de clic.
     *
     * @return true si l'achat est possible, false sinon.
     */
    public boolean canPlayerPurchase(Player player, ShopItem item) {
        PurchaseStatus status = getPurchaseStatus(player, item);

        if (status == PurchaseStatus.NOT_ENOUGH_POINTS) {
            plugin.getMessages().sendPlayerMessage(player, "shop.not_enough_points", "%cost%", String.valueOf(item.getCost()));
            refuse(player);
            return false;
        }

        if (status == PurchaseStatus.LEVEL_TOO_LOW) {
            item.getRequiredJobType().ifPresent(requiredJob ->
                plugin.getMessages().sendPlayerMessage(player, "shop.level_too_low",
                    "%required_level%", String.valueOf(item.getRequiredJobLevel()),
                    "%job_name%", requiredJob.getDisplayName())
            );
            refuse(player);
            return false;
        }

        return true;
    }

    /**
     * Gère la tentative d'achat d'un item par un joueur.
     */
    public void processPurchase(Player player, ShopItem item) {
        processPurchase(player, item, 1);
    }

    /**
     * Gère la tentative d'achat en quantité d'un item par un joueur.
     * La quantité réellement achetée est limitée par le solde disponible.
     */
    public void processPurchase(Player player, ShopItem item, int requestedQuantity) {
        if (requestedQuantity <= 0) {
            return;
        }

        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) {
            return;
        }

        // Vérifications de prérequis (niveau, etc.) indépendantes de la quantité
        PurchaseStatus status = getPurchaseStatus(player, item);
        if (status == PurchaseStatus.LEVEL_TOO_LOW) {
            item.getRequiredJobType().ifPresent(requiredJob ->
                plugin.getMessages().sendPlayerMessage(player, "shop.level_too_low",
                    "%required_level%", String.valueOf(item.getRequiredJobLevel()),
                    "%job_name%", requiredJob.getDisplayName())
            );
            refuse(player);
            return;
        }

        // Limite quotidienne d'achat de cet article (voir DailyLimits)
        int purchasesLeft = plugin.getDailyLimits().remaining(player.getUniqueId(), item, DailyLimits.Kind.BOUGHT);
        if (purchasesLeft <= 0) {
            plugin.getMessages().sendPlayerMessage(player, "shop.purchase_limit_reached",
                "%item_name%", item.getDisplayName(),
                "%limit%", String.valueOf(item.getPurchaseLimitPerDay()));
            refuse(player);
            return;
        }

        // Plafond du jour, tous articles (general.max_purchases_per_day)
        int dayLeft = dayLeft(player, DailyLimits.Kind.BOUGHT, "general.max_purchases_per_day");
        if (dayLeft <= 0) {
            plugin.getMessages().sendPlayerMessage(player, "shop.daily_purchase_cap_reached",
                "%limit%", String.valueOf(plugin.getConfigManager().getRawConfig().getInt("general.max_purchases_per_day")));
            refuse(player);
            return;
        }
        purchasesLeft = Math.min(purchasesLeft, dayLeft);

        // Limite de sécurité pour éviter des boucles de commandes trop volumineuses
        int maxRequested = Math.min(Math.min(requestedQuantity, plugin.getConfigManager().getShiftPurchaseQuantity()), purchasesLeft);
        long unitCost = item.getCost();
        long currentPoints = playerData.getJobPoints();

        int quantityToBuy = maxRequested;
        if (unitCost > 0) {
            long affordable = currentPoints / unitCost;
            quantityToBuy = (int) Math.min(maxRequested, affordable);
        }

        if (quantityToBuy <= 0) {
            plugin.getMessages().sendPlayerMessage(player, "shop.not_enough_points", "%cost%", String.valueOf(item.getCost()));
            refuse(player);
            return;
        }

        long totalCostLong = unitCost * (long) quantityToBuy;
        if (totalCostLong > Integer.MAX_VALUE) {
            quantityToBuy = (int) (Integer.MAX_VALUE / Math.max(1L, unitCost));
            if (quantityToBuy <= 0) {
                plugin.getMessages().sendPlayerMessage(player, "shop.not_enough_points", "%cost%", String.valueOf(item.getCost()));
                refuse(player);
                return;
            }
            totalCostLong = unitCost * (long) quantityToBuy;
        }
        long totalCost = totalCostLong;

        if (currentPoints < totalCost) {
            plugin.getMessages().sendPlayerMessage(player, "shop.not_enough_points", "%cost%", String.valueOf(totalCost));
            refuse(player);
            return;
        }

        playerData.removeJobPoints(totalCost);
        plugin.getDailyLimits().add(player.getUniqueId(), item.getId(), DailyLimits.Kind.BOUGHT, quantityToBuy);
        // Points pris : écrits tout de suite, un arrêt brutal ne doit pas les rendre alors que l'objet est donné
        plugin.getPlayerCache().saveSoon(player.getUniqueId());

        String playerName = player.getName();
        for (int i = 0; i < quantityToBuy; i++) {
            giveItems(player, item.getItemsOnPurchase());
            for (String command : item.getCommandsOnPurchase()) {
                String processedCommand = command.replace("%player%", playerName)
                    .replace("%item_name%", item.getDisplayName())
                    .replace("%amount%", String.valueOf(quantityToBuy));
                plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), processedCommand);
            }
        }

        plugin.getConfigManager().writeLog("shop_purchase", "boutique",
            "%player% -> achète %amount%x %item% (%price% points de métier)",
            "%player%", playerName,
            "%amount%", String.valueOf(quantityToBuy),
            "%item%", plugin.getConfigManager().plainText(item.getDisplayName()),
            "%price%", String.valueOf(totalCost));

        if (quantityToBuy == 1) {
            plugin.getMessages().sendPlayerMessage(player, "shop.purchase_successful",
                "%item_name%", item.getDisplayName(),
                "%cost%", String.valueOf(totalCost));
        } else {
            plugin.getMessages().sendPlayerMessage(player, "shop.purchase_successful_quantity",
                "%amount%", String.valueOf(quantityToBuy),
                "%item_name%", item.getDisplayName(),
                "%cost%", String.valueOf(totalCost));
        }

        plugin.getConfigManager().playSound(player, "shop_purchase_sound", "ENTITY_EXPERIENCE_ORB_PICKUP:0.35:1.2");

        // Rafraîchir le menu pour mettre à jour l'affichage
        plugin.getMenuManager().refreshShopMenu(player);
    }

    /**
     * Remet les objets achetés dans l'inventaire du joueur ; ce qui ne rentre pas lui est posé comme le reste d'un
     * /give (voir {@link Dons}).
     * <p>
     * Pas de commande /give vanilla pour cela : elle fait apparaître un objet fantôme dans le chunk, qu'un collecteur
     * de chunk pourrait ranger pour de vrai dans son coffre, en plus de l'exemplaire de l'inventaire.
     */
    private void giveItems(Player player, List<ItemStack> items) {
        Dons.donner(player, items);
    }

    /**
     * Gère la tentative de vente d'un item par un joueur.
     */
    public void processSell(Player player, ShopItem shopItemEntry) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) return;

        if (!shopItemEntry.isSellable()) {
            plugin.getMessages().sendPlayerMessage(player, "shop.not_sellable", "%item_name%", shopItemEntry.getDisplayName());
            refuse(player);
            return;
        }

        Optional<ItemStack> itemToSellOpt = plugin.getCustomItemManager().getItem(shopItemEntry.getSellItemId());
        if (itemToSellOpt.isEmpty()) {
            plugin.getLogger().severe("Configuration error: Shop entry '" + shopItemEntry.getId() + "' refers to a non-existent custom item: '" + shopItemEntry.getSellItemId() + "'.");
            plugin.getMessages().sendPlayerMessage(player, "shop.sell_config_error");
            refuse(player);
            return;
        }

        ItemStack itemToSell = itemToSellOpt.get();
        int amountToSell = itemToSell.getAmount();

        if (plugin.getDailyLimits().remaining(player.getUniqueId(), shopItemEntry, DailyLimits.Kind.SOLD) <= 0) {
            sendSellLimitReached(player, shopItemEntry);
            return;
        }
        if (dayLeft(player, DailyLimits.Kind.SOLD, "general.max_sales_per_day") <= 0) {
            sendDailySaleCapReached(player);
            return;
        }

        if (countMatching(player, itemToSell) >= amountToSell) {
            removeMatching(player, itemToSell, amountToSell);
            playerData.addJobPoints(shopItemEntry.getSellPoints());
            plugin.getDailyLimits().add(player.getUniqueId(), shopItemEntry.getId(), DailyLimits.Kind.SOLD, 1);
            plugin.getPlayerCache().saveSoon(player.getUniqueId());

            String soldItemName = itemToSell.hasItemMeta() && itemToSell.getItemMeta().hasDisplayName() ? itemToSell.getItemMeta().getDisplayName() : shopItemEntry.getDisplayName();
            plugin.getConfigManager().writeLog("shop_sale", "boutique",
                "%player% -> revend %amount%x %item% (%price% points de métier)",
                "%player%", player.getName(),
                "%amount%", String.valueOf(amountToSell),
                "%item%", itemLogName(itemToSell),
                "%price%", String.valueOf(shopItemEntry.getSellPoints()));
            plugin.getMessages().sendPlayerMessage(player, "shop.sell_successful",
                "%item_name%", soldItemName,
                "%points%", String.valueOf(shopItemEntry.getSellPoints()));

            plugin.getConfigManager().playSound(player, "shop_sale_sound", "ENTITY_EXPERIENCE_ORB_PICKUP:0.35:1.2");
        } else {
            plugin.getMessages().sendPlayerMessage(player, "shop.item_not_found_for_sell", "%item_name%", shopItemEntry.getDisplayName());
            refuse(player);
        }

        // Rafraîchir le menu pour mettre à jour le solde de points
        plugin.getMenuManager().refreshShopMenu(player);
    }

    /**
     * Vend d'un seul coup tous les exemplaires de l'article présents dans l'inventaire du joueur.
     */
    public void processSellAll(Player player, ShopItem shopItemEntry) {
        PlayerData playerData = plugin.getPlayerCache().getPlayerData(player.getUniqueId());
        if (playerData == null) return;

        if (!shopItemEntry.isSellable()) {
            plugin.getMessages().sendPlayerMessage(player, "shop.not_sellable", "%item_name%", shopItemEntry.getDisplayName());
            refuse(player);
            return;
        }

        Optional<ItemStack> itemToSellOpt = plugin.getCustomItemManager().getItem(shopItemEntry.getSellItemId());
        if (itemToSellOpt.isEmpty()) {
            plugin.getLogger().severe("Configuration error: Shop entry '" + shopItemEntry.getId() + "' refers to a non-existent custom item: '" + shopItemEntry.getSellItemId() + "'.");
            plugin.getMessages().sendPlayerMessage(player, "shop.sell_config_error");
            refuse(player);
            return;
        }

        ItemStack itemToSell = itemToSellOpt.get();
        int unitAmount = Math.max(1, itemToSell.getAmount());

        int salesLeft = plugin.getDailyLimits().remaining(player.getUniqueId(), shopItemEntry, DailyLimits.Kind.SOLD);
        if (salesLeft <= 0) {
            sendSellLimitReached(player, shopItemEntry);
            return;
        }
        int daySalesLeft = dayLeft(player, DailyLimits.Kind.SOLD, "general.max_sales_per_day");
        if (daySalesLeft <= 0) {
            sendDailySaleCapReached(player);
            return;
        }
        salesLeft = Math.min(salesLeft, daySalesLeft);

        int sales = countMatching(player, itemToSell) / unitAmount;
        if (sales <= 0) {
            plugin.getMessages().sendPlayerMessage(player, "shop.item_not_found_for_sell", "%item_name%", shopItemEntry.getDisplayName());
            refuse(player);
            return;
        }
        // Tout vendre s'arrête à la limite du jour : le reste reste dans l'inventaire
        sales = Math.min(sales, salesLeft);

        removeMatching(player, itemToSell, sales * unitAmount);
        plugin.getDailyLimits().add(player.getUniqueId(), shopItemEntry.getId(), DailyLimits.Kind.SOLD, sales);

        long totalPoints = (long) shopItemEntry.getSellPoints() * sales;
        playerData.addJobPoints(totalPoints);
        plugin.getPlayerCache().saveSoon(player.getUniqueId());

        String soldItemName = itemToSell.hasItemMeta() && itemToSell.getItemMeta().hasDisplayName() ? itemToSell.getItemMeta().getDisplayName() : shopItemEntry.getDisplayName();
        plugin.getConfigManager().writeLog("shop_sale", "boutique",
            "%player% -> revend %amount%x %item% (%price% points de métier)",
            "%player%", player.getName(),
            "%amount%", String.valueOf(sales * unitAmount),
            "%item%", itemLogName(itemToSell),
            "%price%", String.valueOf(totalPoints));
        plugin.getMessages().sendPlayerMessage(player, "shop.sell_all_successful",
            "%item_name%", soldItemName,
            "%amount%", String.valueOf(sales * unitAmount),
            "%points%", String.valueOf(totalPoints));

        plugin.getConfigManager().playSound(player, "shop_sale_sound", "ENTITY_EXPERIENCE_ORB_PICKUP:0.35:1.2");

        plugin.getMenuManager().refreshShopMenu(player);
    }

    /**
     * Achats ou reventes encore permis aujourd'hui tous articles confondus (clé general.max_*_per_day, 0 ou absente =
     * sans plafond : {@link Integer#MAX_VALUE}).
     */
    private int dayLeft(Player player, DailyLimits.Kind kind, String key) {
        int max = plugin.getConfigManager().getRawConfig().getInt(key, 0);
        if (max <= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, max - plugin.getDailyLimits().totalUsed(player.getUniqueId(), kind));
    }

    private void sendDailySaleCapReached(Player player) {
        plugin.getMessages().sendPlayerMessage(player, "shop.daily_sale_cap_reached",
            "%limit%", String.valueOf(plugin.getConfigManager().getRawConfig().getInt("general.max_sales_per_day")));
        refuse(player);
    }

    /** Achat ou revente refusé : le son de refus de la config. */
    private void refuse(Player player) {
        plugin.getConfigManager().playSound(player, "shop_refused_sound", "ENTITY_VILLAGER_NO:0.6:1.0");
    }

    private void sendSellLimitReached(Player player, ShopItem shopItemEntry) {
        plugin.getMessages().sendPlayerMessage(player, "shop.sell_limit_reached",
            "%item_name%", shopItemEntry.getDisplayName(),
            "%limit%", String.valueOf(shopItemEntry.getSellLimitPerDay()));
        refuse(player);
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
