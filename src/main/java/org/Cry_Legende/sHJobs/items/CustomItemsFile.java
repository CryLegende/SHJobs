package org.Cry_Legende.sHJobs.items;

import org.Cry_Legende.sHJobs.utils.AtomicFiles;
import org.Cry_Legende.socle.FichierYaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.serialization.ConfigurationSerializable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Fichier custom_items.yml : les objets de référence de la boutique, au format que Paper écrit lui-même pour un objet en
 * YAML ({@code ItemStack#serialize}, {@code schema_version: 1}) : DataVersion, id, count et chaque composant en SNBT. Paper
 * le relit par son DataFixer depuis la DataVersion notée (même chemin que {@code ItemStack#deserializeBytes}) : l'objet
 * passe seul les versions suivantes du jeu, et le fichier reste lisible et modifiable à la main.
 * <p>
 * Un enregistrement n'écrit rien si un seul objet du fichier ne se relit pas identique (isSimilar et même quantité) depuis
 * le texte qui va être écrit.
 */
final class CustomItemsFile {

    /** Ce que le fichier fait d'un objet : ItemStack en jeu, un objet de test dans les tests. */
    interface Codec<T extends ConfigurationSerializable> {

        /** L'objet de l'entrée tel que la configuration de Bukkit l'a relu ; null s'il est illisible. */
        T read(ConfigurationSection items, String id);

        /** Même objet : mêmes données et même quantité. */
        boolean same(T a, T b);
    }

    /**
     * Contenu du fichier.
     *
     * @param yaml       configuration lue (base des enregistrements suivants)
     * @param items      objets lisibles, dans l'ordre du fichier
     * @param unreadable entrées illisibles
     */
    record Loaded<T>(YamlConfiguration yaml, Map<String, T> items, List<String> unreadable) {
        static <T> Loaded<T> empty() {
            return new Loaded<>(new YamlConfiguration(), Map.of(), List.of());
        }
    }

    private CustomItemsFile() {
    }

    /** @throws IOException si le fichier n'est pas lisible ou pas du YAML valide (le message dit où) */
    static <T extends ConfigurationSerializable> Loaded<T> load(File file, Codec<T> codec, Logger log) throws IOException {
        Loaded<T> loaded = parse(file.getName(), file.exists() ? Files.readString(file.toPath(), StandardCharsets.UTF_8) : "", codec);
        for (String id : loaded.unreadable()) {
            log.warning(file.getName() + ": item '" + id + "' is unreadable, it is ignored.");
        }
        return loaded;
    }

    /**
     * Enregistre un objet et réécrit le fichier.
     *
     * @param current contenu du fichier avant l'enregistrement
     * @return le contenu écrit
     * @throws IOException si rien n'a été écrit : le message dit pourquoi
     */
    static <T extends ConfigurationSerializable> Loaded<T> save(File file, Loaded<T> current, String id, T item, Codec<T> codec) throws IOException {
        if (!current.unreadable().isEmpty()) {
            throw new IOException("item '" + current.unreadable().getFirst() + "' is unreadable and would be lost");
        }
        Map<String, T> expected = new LinkedHashMap<>(current.items());
        expected.put(id, item);
        // Copie de la configuration : elle ne change en mémoire qu'une fois le fichier écrit
        YamlConfiguration next = configuration(current.yaml().saveToString());
        next.set("items." + id, item);
        String text = next.saveToString();
        Loaded<T> written = parse(file.getName(), text, codec);
        if (!written.unreadable().isEmpty() || !written.items().keySet().equals(expected.keySet())) {
            throw new IOException("items differ after a read-back (" + expected.keySet() + " -> " + written.items().keySet() + ")");
        }
        for (Map.Entry<String, T> entry : expected.entrySet()) {
            if (!codec.same(entry.getValue(), written.items().get(entry.getKey()))) {
                throw new IOException("item '" + entry.getKey() + "' reads back different");
            }
        }
        AtomicFiles.write(file, text);
        return written;
    }

    /**
     * Les objets d'un texte YAML. Une entrée du texte que la configuration de Bukkit n'a pas su relire en objet est
     * illisible, y compris celle qu'elle a fait disparaître (désérialisation qui rend null : Bukkit retire alors la clé
     * sans rien dire).
     */
    private static <T extends ConfigurationSerializable> Loaded<T> parse(String name, String text, Codec<T> codec) throws IOException {
        Map<String, Object> raw = FichierYaml.section(FichierYaml.lire(name, text).get("items"));
        YamlConfiguration yaml = configuration(text);
        ConfigurationSection section = yaml.getConfigurationSection("items");
        Map<String, T> items = new LinkedHashMap<>();
        List<String> unreadable = new ArrayList<>();
        for (String id : raw.keySet()) {
            T item = section == null || !section.contains(id) ? null : codec.read(section, id);
            if (item != null) {
                items.put(id, item);
            } else {
                unreadable.add(id);
            }
        }
        return new Loaded<>(yaml, Collections.unmodifiableMap(items), List.copyOf(unreadable));
    }

    private static YamlConfiguration configuration(String text) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            throw new IOException(e.getMessage(), e);
        }
        return yaml;
    }
}
