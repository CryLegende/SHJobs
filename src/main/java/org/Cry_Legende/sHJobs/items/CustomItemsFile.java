package org.Cry_Legende.sHJobs.items;

import org.Cry_Legende.sHJobs.FusionYaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Fichier custom_items.yml : les objets de référence de la boutique, dans l'un des deux formats que Paper relit.
 * <ul>
 * <li>Format actuel : celui que Paper écrit lui-même pour un objet en YAML ({@code ItemStack#serialize},
 * {@code schema_version: 1}) : DataVersion, id, count et chaque composant en SNBT. Paper le relit par son DataFixer
 * depuis la DataVersion notée (même chemin que {@code ItemStack#deserializeBytes}) : l'objet passe seul les versions
 * suivantes du jeu, et le fichier reste lisible et modifiable à la main.</li>
 * <li>Ancien format : YAML de Bukkit d'avant 1.20.5 ({@code v: 3578} et {@code meta:}), relu par l'ancien chemin
 * de Bukkit, sans DataFixer.</li>
 * </ul>
 * Au démarrage, les entrées à l'ancien format passent au format actuel, tout ou rien : chaque objet, lu exactement
 * comme avant, doit se relire identique (isSimilar et même quantité) depuis le texte qui va être écrit. Au moindre
 * écart, rien n'est écrit et le plugin tourne sur l'ancien fichier. Le fichier est remplacé d'un coup (fichier
 * temporaire du même dossier puis renommage), sans copie laissée à côté.
 */
final class CustomItemsFile {

    /** Ce que le fichier fait d'un objet : ItemStack en jeu, un objet de test dans les tests. */
    interface Codec<T extends ConfigurationSerializable> {

        /** L'objet de l'entrée tel que la configuration de Bukkit l'a relu ; null s'il est illisible. */
        T read(ConfigurationSection items, String id);

        /** Même objet : mêmes données et même quantité. */
        boolean same(T a, T b);
    }

    /** Clé que Paper écrit dans un objet au format actuel ; son absence désigne l'ancien format (comme dans Paper). */
    static final String CURRENT_FORMAT_KEY = "schema_version";

    static final List<String> HEADER = List.of(
        "Objets repris par la boutique des métiers (sell_item_id de config.yml).",
        "Enregistrez-en un avec /shjobs customitem save <id> en tenant l'objet en main.",
        "Format de Paper (schema_version: 1) : id, count et chaque composant en SNBT, avec la DataVersion du jeu qui",
        "l'a écrit ; Paper met l'objet à jour seul aux versions suivantes. Une entrée ajoutée à l'ancien format de",
        "Bukkit (v: et meta:) est lue telle quelle et passe à ce format au démarrage suivant.");

    /**
     * Contenu du fichier.
     *
     * @param yaml       configuration lue (base des enregistrements suivants)
     * @param items      objets lisibles, dans l'ordre du fichier
     * @param unreadable entrées illisibles
     * @param converted  nombre d'entrées passées au format actuel par ce chargement
     * @param kept       pourquoi des entrées à l'ancien format n'ont pas été converties, null sinon
     */
    record Loaded<T>(YamlConfiguration yaml, Map<String, T> items, List<String> unreadable, int converted, String kept) {
    }

    private CustomItemsFile() {
    }

    /**
     * Lit le fichier ; avec {@code convert}, fait passer ses entrées à l'ancien format au format actuel.
     */
    static <T extends ConfigurationSerializable> Loaded<T> load(File file, Codec<T> codec, boolean convert, Logger log) {
        String text;
        try {
            text = file.exists() ? Files.readString(file.toPath(), StandardCharsets.UTF_8) : "";
        } catch (IOException e) {
            log.log(Level.SEVERE, "Cannot read " + file.getName(), e);
            return new Loaded<>(new YamlConfiguration(), Map.of(), List.of(), 0, null);
        }
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        Loaded<T> loaded = parse(text, codec, log);
        if (loaded == null) {
            log.severe("Cannot load " + file.getName() + ": invalid YAML, no custom item loaded.");
            return new Loaded<>(new YamlConfiguration(), Map.of(), List.of(), 0, null);
        }
        if (!convert) {
            return loaded;
        }
        List<String> legacy = rawEntries(text).legacy();
        if (legacy.isEmpty()) {
            return loaded;
        }
        if (!loaded.unreadable().isEmpty()) {
            return keep(loaded, "entry '" + loaded.unreadable().getFirst() + "' is unreadable");
        }
        loaded.yaml().options().setHeader(HEADER);
        // Bukkit réécrit chaque objet par son serialize() : Paper l'écrit dans son format actuel, à la même place
        String converted = loaded.yaml().saveToString();
        String mismatch = verify(converted, loaded.items(), codec, log);
        if (mismatch != null) {
            return keep(loaded, mismatch);
        }
        try {
            writeAtomically(file, converted);
        } catch (IOException e) {
            return keep(loaded, "the file could not be written (" + e + ")");
        }
        Loaded<T> reread = parse(converted, codec, log);
        return new Loaded<>(reread.yaml(), reread.items(), List.of(), legacy.size(), null);
    }

    /**
     * Enregistre un objet (format actuel) et réécrit le fichier, seulement si chaque objet du fichier se relit
     * identique depuis le texte écrit.
     *
     * @param current contenu du fichier avant l'enregistrement
     * @return le contenu écrit, ou {@code current} avec la raison dans {@link Loaded#kept()} si rien n'a été écrit
     */
    static <T extends ConfigurationSerializable> Loaded<T> save(File file, Loaded<T> current, String id, T item, Codec<T> codec, Logger log) {
        if (!current.unreadable().isEmpty()) {
            return keep(current, "entry '" + current.unreadable().getFirst() + "' is unreadable and would be lost");
        }
        Map<String, T> expected = new LinkedHashMap<>(current.items());
        expected.put(id, item);
        // Copie de la configuration : elle ne change en mémoire qu'une fois le fichier écrit
        YamlConfiguration next = new YamlConfiguration();
        try {
            next.loadFromString(current.yaml().saveToString());
        } catch (InvalidConfigurationException e) {
            return keep(current, "the current file could not be read back (" + e.getMessage() + ")");
        }
        next.set("items." + id, item);
        String text = next.saveToString();
        String mismatch = verify(text, expected, codec, log);
        if (mismatch != null) {
            return keep(current, mismatch);
        }
        try {
            writeAtomically(file, text);
        } catch (IOException e) {
            return keep(current, "the file could not be written (" + e + ")");
        }
        Loaded<T> written = parse(text, codec, log);
        return new Loaded<>(written.yaml(), written.items(), List.of(), 0, null);
    }

    /**
     * Les objets d'un texte YAML ; null si le texte n'est pas du YAML valide. Une entrée du texte que la configuration
     * de Bukkit n'a pas su relire en objet est illisible, y compris celle qu'elle a fait disparaître (désérialisation
     * qui rend null : Bukkit retire alors la clé sans rien dire).
     */
    private static <T extends ConfigurationSerializable> Loaded<T> parse(String text, Codec<T> codec, Logger log) {
        YamlConfiguration yaml = new YamlConfiguration();
        RawEntries raw;
        try {
            yaml.loadFromString(text);
            raw = rawEntries(text);
        } catch (InvalidConfigurationException | YAMLException e) {
            log.log(Level.FINE, "custom_items.yml", e);
            return null;
        }
        Map<String, T> items = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("items");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                T item = codec.read(section, id);
                if (item != null) {
                    items.put(id, item);
                }
            }
        }
        List<String> unreadable = new ArrayList<>();
        for (String id : raw.all()) {
            if (!items.containsKey(id)) {
                unreadable.add(id);
                log.warning("Failed to load custom item '" + id + "' from custom_items.yml. It might be corrupted or from an older Minecraft version.");
            }
        }
        return new Loaded<>(yaml, Collections.unmodifiableMap(items), List.copyOf(unreadable), 0, null);
    }

    /**
     * Relit le texte qui va être écrit : mêmes entrées, toutes au format actuel, chaque objet identique à l'attendu.
     *
     * @return le premier écart, ou null si tout est identique
     */
    private static <T extends ConfigurationSerializable> String verify(String text, Map<String, T> expected, Codec<T> codec, Logger log) {
        Loaded<T> back = parse(text, codec, log);
        if (back == null) {
            return "the converted text is not valid YAML";
        }
        RawEntries raw = rawEntries(text);
        if (!raw.legacy().isEmpty()) {
            return "entry '" + raw.legacy().getFirst() + "' is still written in the legacy format";
        }
        if (!back.unreadable().isEmpty()) {
            return "entry '" + back.unreadable().getFirst() + "' cannot be read back";
        }
        if (!back.items().keySet().equals(expected.keySet())) {
            return "entries differ after a read-back (" + expected.keySet() + " -> " + back.items().keySet() + ")";
        }
        for (Map.Entry<String, T> entry : expected.entrySet()) {
            if (!codec.same(entry.getValue(), back.items().get(entry.getKey()))) {
                return "item '" + entry.getKey() + "' reads back different";
            }
        }
        return null;
    }

    /**
     * Entrées de {@code items} dans le texte brut.
     *
     * @param all    toutes les entrées, dans l'ordre du texte
     * @param legacy celles écrites à l'ancien format (objet sans {@value #CURRENT_FORMAT_KEY})
     */
    record RawEntries(List<String> all, List<String> legacy) {
    }

    /**
     * Entrées de {@code items} lues sur le texte brut : la configuration de Bukkit a déjà changé chaque entrée en
     * objet, ne dit plus d'où il vient et retire sans rien dire celles qu'elle n'a pas su relire.
     *
     * @throws YAMLException si le texte n'est pas du YAML valide
     */
    static RawEntries rawEntries(String text) {
        Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(FusionYaml.lecteur(text));
        if (!(root instanceof Map<?, ?> map) || !(map.get("items") instanceof Map<?, ?> items)) {
            return new RawEntries(List.of(), List.of());
        }
        List<String> all = new ArrayList<>();
        List<String> legacy = new ArrayList<>();
        for (Map.Entry<?, ?> entry : items.entrySet()) {
            String id = String.valueOf(entry.getKey());
            all.add(id);
            if (entry.getValue() instanceof Map<?, ?> fields && !fields.containsKey(CURRENT_FORMAT_KEY)) {
                legacy.add(id);
            }
        }
        return new RawEntries(List.copyOf(all), List.copyOf(legacy));
    }

    /** Remplace le fichier d'un coup : texte écrit et forcé sur le disque dans un fichier voisin, puis renommé. */
    static void writeAtomically(File file, String text) throws IOException {
        Path target = file.toPath();
        Path temp = target.resolveSibling(file.getName() + ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static <T> Loaded<T> keep(Loaded<T> loaded, String reason) {
        return new Loaded<>(loaded.yaml(), loaded.items(), loaded.unreadable(), 0, reason);
    }
}
