package org.Cry_Legende.sHJobs.items;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.List;
import java.util.Optional;

/**
 * Objets de référence de la boutique (custom_items.yml, voir {@link CustomItemsFile}) : revente ({@code sell_item_id}),
 * {@code /shjobs customitem save|list|give}. Le contenu est remplacé d'un coup à chaque lecture ou enregistrement,
 * jamais modifié sur place : les fils qui le lisent voient l'ancien ou le nouveau, entier.
 */
public class CustomItemManager {

    private static final String FILE_NAME = "custom_items.yml";

    /** Objets du jeu : lus par la configuration de Bukkit (ancien et nouveau format), identiques s'ils sont similaires et de même quantité. */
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
    private volatile CustomItemsFile.Loaded<ItemStack> content;

    /** Lit le fichier au démarrage du plugin et fait passer ses entrées à l'ancien format au format actuel. */
    public CustomItemManager(SHJobs plugin) {
        this.plugin = plugin;
        this.itemsFile = new File(plugin.getDataFolder(), FILE_NAME);
        if (!itemsFile.exists()) {
            plugin.saveResource(FILE_NAME, false);
        }
        load(true);
    }

    /** Relit le fichier (/shjobs reload) : les deux formats sont lus, rien n'est converti avant le prochain démarrage. */
    public void loadItems() {
        load(false);
    }

    private void load(boolean convert) {
        CustomItemsFile.Loaded<ItemStack> loaded = CustomItemsFile.load(itemsFile, ITEMS, convert, plugin.getLogger());
        this.content = loaded;
        if (loaded.converted() > 0) {
            plugin.getLogger().info(FILE_NAME + ": " + loaded.converted() + " item(s) converted to Paper's item format, each one read back identical.");
        }
        if (loaded.kept() != null) {
            plugin.getLogger().warning(FILE_NAME + " left in the legacy item format, nothing written: " + loaded.kept() + ". The items are used as read.");
        }
        plugin.getLogger().info("Loaded " + loaded.items().size() + " custom items from registry.");
    }

    /** Ids des objets enregistrés, triés. */
    public List<String> getItemIds() {
        return content.items().keySet().stream().sorted().toList();
    }

    /**
     * Récupère une copie de l'item custom.
     *
     * @param id L'ID de l'item à récupérer.
     * @return Un Optional contenant une copie de l'ItemStack, ou un Optional vide si non trouvé.
     */
    public Optional<ItemStack> getItem(String id) {
        return Optional.ofNullable(content.items().get(id)).map(ItemStack::clone);
    }

    /**
     * Enregistre un ItemStack dans custom_items.yml (format actuel de Paper). Rien n'est écrit si un objet du fichier
     * ne se relit pas identique.
     *
     * @param id   L'ID à assigner à l'item.
     * @param item L'ItemStack à sauvegarder.
     * @return true si la sauvegarde a réussi, false sinon.
     */
    public boolean saveItem(String id, ItemStack item) {
        if (id == null || id.isBlank() || item == null || item.getType().isAir()) {
            return false;
        }
        CustomItemsFile.Loaded<ItemStack> saved = CustomItemsFile.save(itemsFile, content, id, item.clone(), ITEMS, plugin.getLogger());
        if (saved.kept() != null) {
            plugin.getLogger().warning("Custom item '" + id + "' not saved to " + FILE_NAME + ": " + saved.kept() + ".");
            return false;
        }
        this.content = saved;
        return true;
    }
}
