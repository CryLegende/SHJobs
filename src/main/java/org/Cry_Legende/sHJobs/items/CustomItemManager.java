package org.Cry_Legende.sHJobs.items;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Objets de référence de la boutique (custom_items.yml, voir {@link CustomItemsFile}) : revente ({@code sell_item_id}),
 * {@code /shjobs customitem save|list|give}. Le contenu est remplacé d'un coup à chaque lecture ou enregistrement,
 * jamais modifié sur place : les fils qui le lisent voient l'ancien ou le nouveau, entier.
 */
public class CustomItemManager {

    private static final String FILE_NAME = "custom_items.yml";

    /** Objets du jeu, lus par la configuration de Bukkit ; identiques s'ils sont similaires et de même quantité. */
    static final CustomItemsFile.Codec<ItemStack> ITEMS = new CustomItemsFile.Codec<>() {
        @Override
        public ItemStack read(ConfigurationSection items, String id) {
            return items.getItemStack(id);
        }

        @Override
        public boolean same(ItemStack a, ItemStack b) {
            return a != null && b != null && a.isSimilar(b) && a.getAmount() == b.getAmount();
        }
    };

    private final SHJobs plugin;
    private final File itemsFile;
    private volatile CustomItemsFile.Loaded<ItemStack> content = CustomItemsFile.Loaded.empty();

    /** Premier chargement : avec un fichier illisible, la boutique ne reprend rien. */
    public CustomItemManager(SHJobs plugin) {
        this.plugin = plugin;
        this.itemsFile = new File(plugin.getDataFolder(), FILE_NAME);
        if (!itemsFile.exists()) {
            plugin.saveResource(FILE_NAME, false);
        }
        try {
            reload();
        } catch (IOException e) {
            plugin.getLogger().severe(e.getMessage() + ". Nothing can be sold back until " + FILE_NAME + " is fixed (/shjobs reload).");
        }
    }

    /** Relit le fichier ; illisible, les objets déjà lus restent. */
    public void reload() throws IOException {
        CustomItemsFile.Loaded<ItemStack> loaded = CustomItemsFile.load(itemsFile, ITEMS, plugin.getLogger());
        this.content = loaded;
        plugin.getLogger().info("Loaded " + loaded.items().size() + " custom items from registry.");
    }

    /** Ids des objets enregistrés, triés. */
    public List<String> getItemIds() {
        return content.items().keySet().stream().sorted().toList();
    }

    /** Copie d'un objet enregistré, vide s'il n'existe pas. */
    public Optional<ItemStack> getItem(String id) {
        return Optional.ofNullable(content.items().get(id)).map(ItemStack::clone);
    }

    /**
     * Enregistre un objet sous cet id. Le fichier est relu d'abord : ce qui y a été écrit à la main depuis le dernier
     * chargement est gardé.
     *
     * @return faux, avec la raison dans la console, si rien n'a été écrit
     */
    public boolean saveItem(String id, ItemStack item) {
        try {
            this.content = CustomItemsFile.save(itemsFile, CustomItemsFile.load(itemsFile, ITEMS, plugin.getLogger()), id, item.clone(), ITEMS);
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Custom item '" + id + "' not saved to " + FILE_NAME + ": " + e.getMessage() + ".");
            return false;
        }
    }
}
