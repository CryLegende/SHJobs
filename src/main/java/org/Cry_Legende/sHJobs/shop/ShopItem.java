package org.Cry_Legende.sHJobs.shop;

import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.util.logging.Level.SEVERE;

public class ShopItem {

    // Achat
    private final String id;
    private final String displayName;
    private final List<String> lore;
    private final Material material;
    private final int customModelData;
    private final int cost;
    private final JobType requiredJobType;
    private final int requiredJobLevel;
    private final List<String> commandsOnPurchase;
    private final List<ItemStack> itemsOnPurchase;
    private final int selectionWeight;

    // Champs de revente
    private final boolean sellable;
    private final int sellPoints;
    private final String sellItemId; // L'ID de l'item dans custom_items.yml
    // Limites quotidiennes par joueur (0 = illimité), voir DailyLimits
    private final int purchaseLimitPerDay;
    private final int sellLimitPerDay;

    public int getPurchaseLimitPerDay() {
        return purchaseLimitPerDay;
    }

    public int getSellLimitPerDay() {
        return sellLimitPerDay;
    }

    private ShopItem(Builder builder) {
        // Achat
        this.id = builder.id;
        this.displayName = builder.displayName;
        this.lore = List.copyOf(builder.lore);
        this.material = builder.material;
        this.customModelData = builder.customModelData;
        this.cost = builder.cost;
        this.requiredJobType = builder.requiredJobType;
        this.requiredJobLevel = builder.requiredJobLevel;
        this.commandsOnPurchase = List.copyOf(builder.commandsOnPurchase);
        this.itemsOnPurchase = List.copyOf(builder.itemsOnPurchase);
        this.selectionWeight = builder.selectionWeight;

        // Revente
        this.sellable = builder.sellable;
        this.sellPoints = builder.sellPoints;
        this.sellItemId = builder.sellItemId;
        this.purchaseLimitPerDay = builder.purchaseLimitPerDay;
        this.sellLimitPerDay = builder.sellLimitPerDay;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public List<String> getLore() {
        return new ArrayList<>(lore);
    }

    public Material getMaterial() {
        return material;
    }

    public int getCustomModelData() {
        return customModelData;
    }

    public int getCost() {
        return cost;
    }

    public Optional<JobType> getRequiredJobType() {
        return Optional.ofNullable(requiredJobType);
    }

    public int getRequiredJobLevel() {
        return requiredJobLevel;
    }

    public List<String> getCommandsOnPurchase() {
        return new ArrayList<>(commandsOnPurchase);
    }

    /** Objets remis à l'acheteur par le plugin lui-même (copies, à donner un exemplaire par achat). */
    public List<ItemStack> getItemsOnPurchase() {
        List<ItemStack> copies = new ArrayList<>(itemsOnPurchase.size());
        for (ItemStack stack : itemsOnPurchase) {
            copies.add(stack.clone());
        }
        return copies;
    }

    public int getSelectionWeight() {
        return selectionWeight;
    }

    public boolean isSellable() {
        return sellable;
    }

    public int getSellPoints() {
        return sellPoints;
    }

    public String getSellItemId() {
        return sellItemId;
    }


    public static Optional<ShopItem> fromConfig(SHJobs plugin, String id, ConfigurationSection section) {
        try {
            String displayName = section.getString("display_name", "Unnamed Item");
            List<String> lore = section.getStringList("lore");
            String materialName = section.getString("material");
            if (materialName == null) {
                plugin.getLogger().warning("ShopItem '" + id + "' is missing 'material'. Skipping.");
                return Optional.empty();
            }
            Material material = NomsJeu.materiau(materialName, plugin.getLogger(), "config.yml shop_items." + id + ".material");
            if (material == null) {
                plugin.getLogger().warning("ShopItem '" + id + "' has invalid 'material': " + materialName + ". Skipping.");
                return Optional.empty();
            }
            int customModelData = section.getInt("custom_model_data", 0);
            int cost = section.getInt("cost", 0);
            if (cost < 0) {
                plugin.getLogger().warning("ShopItem '" + id + "' has negative cost. Setting to 0.");
                cost = 0;
            }
            JobType requiredJobType = null;
            int requiredJobLevel = 1;
            if (section.contains("required_job_type")) {
                String jobTypeStr = section.getString("required_job_type");
                Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
                if (jobTypeOpt.isPresent()) {
                    requiredJobType = jobTypeOpt.get();
                    requiredJobLevel = section.getInt("required_job_level", 1);
                    if (requiredJobLevel < 1) requiredJobLevel = 1;
                } else {
                    plugin.getLogger().warning("ShopItem '" + id + "' has invalid 'required_job_type': " + jobTypeStr + ". Requirement ignored.");
                }
            }
            List<String> commands = section.getStringList("commands_on_purchase");
            List<ItemStack> items = new ArrayList<>();
            for (String spec : section.getStringList("items_on_purchase")) {
                try {
                    items.add(parseItem(spec));
                } catch (IllegalArgumentException e) {
                    // Un achat qui prendrait les points sans rien remettre : l'article n'est pas proposé
                    plugin.getLogger().warning("ShopItem '" + id + "' has invalid 'items_on_purchase' entry \"" + spec + "\": " + e.getMessage() + ". Skipping.");
                    return Optional.empty();
                }
            }
            if (commands.isEmpty() && items.isEmpty()) {
                plugin.getLogger().warning("ShopItem '" + id + "' gives nothing: 'commands_on_purchase' or 'items_on_purchase' expected. Skipping.");
                return Optional.empty();
            }
            int selectionWeight = section.getInt("selection_weight", 1);
            if (selectionWeight <= 0) {
                plugin.getLogger().warning("ShopItem '" + id + "' has non-positive selection_weight. Setting to 1.");
                selectionWeight = 1;
            }

            // Chargement des données de revente
            boolean sellable = section.getBoolean("sellable", false);
            int sellPoints = section.getInt("sell_points", 0);
            String sellItemId = section.getString("sell_item_id", "");
            if (sellable && (sellItemId.isEmpty() || sellPoints <= 0)) {
                plugin.getLogger().warning("ShopItem '" + id + "' is marked as sellable but is missing 'sell_item_id' or has invalid 'sell_points'. Selling is disabled for this item.");
                sellable = false;
            }

            ShopItem item = new ShopItem.Builder(id, displayName, material)
                .lore(lore)
                .customModelData(customModelData)
                .cost(cost)
                .requiredJob(requiredJobType, requiredJobLevel)
                .commandsOnPurchase(commands)
                .itemsOnPurchase(items)
                .selectionWeight(selectionWeight)
                .sellInfo(sellable, sellPoints, sellItemId)
                .dailyLimits(
                    section.getInt("purchase_limit_per_day",
                        plugin.getConfigManager().getRawConfig().getInt("general.default_purchase_limit_per_day")),
                    section.getInt("sell_limit_per_day",
                        plugin.getConfigManager().getRawConfig().getInt("general.default_sell_limit_per_day")))
                .build();
            return Optional.of(item);

        } catch (Exception e) {
            plugin.getLogger().log(SEVERE, "Critical error parsing ShopItem '" + id + "'. Skipping.", e);
            return Optional.empty();
        }
    }

    /**
     * Lit une entrée de {@code items_on_purchase} : un objet au format de la commande vanilla /give, composants
     * compris (minecraft:diamond_sword[custom_name='x']), suivi d'une quantité facultative (1 par défaut).
     */
    static ItemStack parseItem(String spec) {
        String text = spec == null ? "" : spec.trim();
        int amount = 1;
        int space = text.lastIndexOf(' ');
        if (space > 0) {
            String last = text.substring(space + 1);
            if (last.chars().allMatch(Character::isDigit) && !last.isEmpty()) {
                try {
                    amount = Integer.parseInt(last);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("invalid amount");
                }
                text = text.substring(0, space).trim();
            }
        }
        if (text.isEmpty()) {
            throw new IllegalArgumentException("empty item");
        }
        ItemStack stack;
        try {
            stack = Bukkit.getItemFactory().createItemStack(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("unknown item or components");
        }
        if (stack.getType().isAir()) {
            throw new IllegalArgumentException("air is not an item");
        }
        if (amount < 1 || amount > stack.getMaxStackSize()) {
            throw new IllegalArgumentException("amount must be between 1 and " + stack.getMaxStackSize());
        }
        stack.setAmount(amount);
        return stack;
    }

    public static class Builder {
        // Achat
        private final String id;
        private final String displayName;
        private final Material material;
        private List<String> lore = new ArrayList<>();
        private int customModelData = 0;
        private int cost = 0;
        private JobType requiredJobType = null;
        private int requiredJobLevel = 1;
        private List<String> commandsOnPurchase = new ArrayList<>();
        private List<ItemStack> itemsOnPurchase = new ArrayList<>();
        private int selectionWeight = 1;
        // Revente
        private boolean sellable = false;
        private int sellPoints = 0;
        private String sellItemId = "";
        private int purchaseLimitPerDay = 0;
        private int sellLimitPerDay = 0;

        public Builder(String id, String displayName, Material material) {
            this.id = id;
            this.displayName = displayName;
            this.material = material;
        }

        public Builder lore(List<String> lore) {
            this.lore = lore != null ? new ArrayList<>(lore) : new ArrayList<>();
            return this;
        }

        public Builder customModelData(int cmd) {
            this.customModelData = cmd;
            return this;
        }

        public Builder cost(int cost) {
            this.cost = Math.max(0, cost);
            return this;
        }

        public Builder requiredJob(JobType type, int level) {
            this.requiredJobType = type;
            this.requiredJobLevel = Math.max(1, level);
            return this;
        }

        public Builder commandsOnPurchase(List<String> commands) {
            this.commandsOnPurchase = commands != null ? new ArrayList<>(commands) : new ArrayList<>();
            return this;
        }

        public Builder itemsOnPurchase(List<ItemStack> items) {
            this.itemsOnPurchase = items != null ? new ArrayList<>(items) : new ArrayList<>();
            return this;
        }

        public Builder selectionWeight(int weight) {
            this.selectionWeight = Math.max(1, weight);
            return this;
        }

        public Builder sellInfo(boolean isSellable, int points, String sellId) {
            this.sellable = isSellable;
            this.sellPoints = points;
            this.sellItemId = sellId;
            return this;
        }

        public Builder dailyLimits(int purchasePerDay, int sellPerDay) {
            this.purchaseLimitPerDay = Math.max(0, purchasePerDay);
            this.sellLimitPerDay = Math.max(0, sellPerDay);
            return this;
        }

        public ShopItem build() {
            if (id == null || id.isEmpty()) throw new IllegalStateException("ShopItem ID cannot be null or empty.");
            if (displayName == null || displayName.isEmpty())
                throw new IllegalStateException("ShopItem displayName cannot be null or empty.");
            if (material == null) throw new IllegalStateException("ShopItem Material cannot be null.");
            return new ShopItem(this);
        }
    }
}
