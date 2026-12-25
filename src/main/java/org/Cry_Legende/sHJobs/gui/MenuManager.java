package org.Cry_Legende.sHJobs.gui;

import me.clip.placeholderapi.PlaceholderAPI;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.socle.Voile;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.utils.ItemBuilder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Ouvre les menus de menus.yml et en construit les objets. */
public class MenuManager {

    private static final int MAX_SIZE = 54;

    private final SHJobs plugin;

    public MenuManager(SHJobs plugin) {
        this.plugin = plugin;
    }

    /** Menu des métiers (/jobs). */
    public void openJobsMenu(Player player) {
        open(player, "main_jobs_menu", "", size -> new JobsMenu(plugin, size));
    }

    /** Boutique : choix du métier, ou rotation des 6 articles du jour selon les objets de shop_menu. */
    public void openShopMenu(Player player) {
        open(player, "shop_menu", "", size -> new ShopMenu(plugin, size, "shop_menu", null));
    }

    /** Page des articles d'un métier (shop_job_menu). */
    public void openShopJobMenu(Player player, JobType type) {
        open(player, "shop_job_menu", plugin.getConfigManager().plainText(type.getDisplayName()),
            size -> new ShopMenu(plugin, size, "shop_job_menu", type));
    }

    /** Un joueur dont les données de métier ne sont pas lues est prévenu, et rien ne s'ouvre. */
    private void open(Player player, String menuName, String jobName, IntFunction<CustomMenuHolder> create) {
        ConfigurationSection menuData = plugin.getMenuConfig().getMenuConfiguration(menuName);
        if (menuData == null) {
            plugin.getLogger().severe("menus.yml: menu '" + menuName + "' not found.");
            plugin.getMessages().sendPlayerMessage(player, "menu.config_not_found", "%menu%", menuName);
            return;
        }
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(player.getUniqueId());
        if (playerData == null) {
            player.closeInventory();
            plugin.getMessages().sendPlayerMessage(player, "common.player_data_load_error_menu");
            return;
        }
        int size = menuData.getInt("size", MAX_SIZE);
        if (size % 9 != 0 || size > MAX_SIZE || size < 9) {
            plugin.getLogger().warning("menus.yml: invalid size " + size + " for '" + menuName + "' (a multiple of 9, from 9 to 54), 54 used.");
            size = MAX_SIZE;
        }
        String title = plugin.getMessages().colorize(menuData.getString("title", "").replace("%job_type_name%", jobName));
        CustomMenuHolder menu = create.apply(size);
        menu.setInventory(Bukkit.createInventory(menu, size, LegacyComponentSerializer.legacySection().deserialize(title)));
        try {
            menu.populateItems(player, playerData, menuData);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Menu '" + menuName + "' could not be filled for " + player.getName(), e);
            player.closeInventory();
            plugin.getMessages().sendPlayerMessage(player, "menu.population_error", "%menu%", menuName);
            return;
        }
        Voile.montrer(player);
        player.openInventory(menu.getInventory());
    }

    /** Boutique ouverte rouverte à jour, sur la même page (après un achat, une revente, une remise à zéro). */
    public void refreshShopMenu(Player player) {
        if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof ShopMenu shop) {
            if (shop.getPage() != null) {
                openShopJobMenu(player, shop.getPage());
            } else {
                openShopMenu(player);
            }
        }
    }

    /** Menu des métiers ouvert rempli à nouveau (quête remplacée par le staff). */
    public void refreshJobsMenu(Player player) {
        if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof JobsMenu) {
            openJobsMenu(player);
        }
    }

    public ItemStack buildItemFromConfig(ConfigurationSection itemSection, @Nullable Player player, @Nullable Map<String, String> globalPlaceholders) {
        Material material = NomsJeu.materiau(itemSection.getString("material", "STONE"), plugin.getLogger(),
            "menus.yml " + itemSection.getCurrentPath() + ".material");
        if (material == null) {
            material = Material.BARRIER;
        }

        ItemBuilder builder = new ItemBuilder(material);

        String displayName = itemSection.getString("name");
        if (displayName != null) {
            builder.setName(applyPlaceholders(displayName, player, globalPlaceholders));
        }

        List<String> lore = itemSection.getStringList("lore");
        if (!lore.isEmpty()) {
            List<String> processedLore = lore.stream()
                .map(line -> applyPlaceholders(line, player, globalPlaceholders))
                .collect(Collectors.toList());
            builder.setLore(processedLore);
        }

        if (itemSection.contains("custom_model_data")) {
            builder.setCustomModelData(itemSection.getInt("custom_model_data"));
        }

        if (itemSection.getBoolean("glowing", false)) {
            builder.setGlowing(true);
        }

        applySkull(builder, material, itemSection, player);
        return builder.build();
    }

    /** Tête de joueur : skull_texture (texture en base64), ou skull_owner_name (pseudo, %player_name% pour le joueur). */
    static void applySkull(ItemBuilder builder, Material material, ConfigurationSection itemSection, @Nullable Player player) {
        if (material != Material.PLAYER_HEAD) {
            return;
        }
        String owner = itemSection.getString("skull_owner_name");
        if (itemSection.contains("skull_texture")) {
            builder.setSkullTexture(itemSection.getString("skull_texture"));
        } else if (player != null && "%player_name%".equals(owner)) {
            builder.setSkullOwner(player.getUniqueId());
        } else if (owner != null) {
            builder.setSkullOwner(owner);
        }
    }

    public String applyPlaceholders(String text, @Nullable Player player, @Nullable Map<String, String> additionalPlaceholders) {
        String result = text;
        if (result == null) return ""; // Éviter NPE si text est null

        if (additionalPlaceholders != null) {
            for (Map.Entry<String, String> entry : additionalPlaceholders.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    result = result.replace(entry.getKey(), entry.getValue());
                }
            }
        }

        if (player != null && result.indexOf('%') >= 0 && plugin.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                result = PlaceholderAPI.setPlaceholders(player, result);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "[MenuManager] Error applying PAPI placeholders for text: " + text, e);
                // Continuer sans les placeholders PAPI si une erreur survient
            }
        }

        result = result.replace("%plugin_prefix%", plugin.getMessages().getPrefix());

        return plugin.getMessages().colorize(result);
    }
}
