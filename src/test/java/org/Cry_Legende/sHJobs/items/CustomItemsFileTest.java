package org.Cry_Legende.sHJobs.items;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.configuration.serialization.SerializableAs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lecture et enregistrement de custom_items.yml, sans serveur : un objet de test tient le rôle d'ItemStack. Comme lui, il
 * s'écrit au format actuel et se relit aussi d'un format plus ancien ; un objet de type LOSSY perd une donnée en
 * s'écrivant, comme un objet que Paper ne saurait pas réécrire à l'identique.
 */
class CustomItemsFileTest {

    private static final Logger LOG = Logger.getLogger("CustomItemsFileTest");

    @SerializableAs("FakeItem")
    public record FakeItem(String type, int amount, String name, boolean glint) implements ConfigurationSerializable {

        @Override
        public Map<String, Object> serialize() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", type);
            out.put("count", amount);
            if (name != null) {
                out.put("name", name);
            }
            if (glint && !type.equals("LOSSY")) {
                out.put("glint", true);
            }
            out.put("schema_version", 1);
            return out;
        }

        public static FakeItem deserialize(Map<String, Object> in) {
            boolean current = in.containsKey("schema_version");
            return new FakeItem((String) in.get(current ? "id" : "type"),
                ((Number) in.getOrDefault(current ? "count" : "amount", 1)).intValue(),
                (String) in.get("name"), Boolean.TRUE.equals(in.get("glint")));
        }
    }

    /** Objet que Bukkit n'arrive pas à relire : sa désérialisation échoue, Bukkit retire la clé sans rien dire. */
    @SerializableAs("BrokenItem")
    public record BrokenItem() implements ConfigurationSerializable {
        @Override
        public Map<String, Object> serialize() {
            return Map.of();
        }

        public static BrokenItem deserialize(Map<String, Object> in) {
            throw new IllegalStateException("illisible");
        }
    }

    private static final CustomItemsFile.Codec<FakeItem> CODEC = new CustomItemsFile.Codec<>() {
        @Override
        public FakeItem read(ConfigurationSection items, String id) {
            return items.getSerializable(id, FakeItem.class);
        }

        @Override
        public boolean same(FakeItem a, FakeItem b) {
            return a != null && a.equals(b);
        }
    };

    private static final FakeItem EGG = new FakeItem("DRAGON_EGG", 2, "Œuf", false);

    private static final String ITEMS = """
        # Objets repris par la boutique.
        items:
          hopper:
            ==: FakeItem
            id: HOPPER
            count: 1
            schema_version: 1
          redstone_3:
            ==: FakeItem
            type: REDSTONE
            amount: 3
          cle:
            ==: FakeItem
            id: TRIPWIRE_HOOK
            count: 1
            name: Clé Ordinaire
            glint: true
            schema_version: 1
        """;

    @TempDir
    Path folder;

    @BeforeAll
    static void register() {
        ConfigurationSerialization.registerClass(FakeItem.class);
        ConfigurationSerialization.registerClass(BrokenItem.class);
    }

    private File file(String text) throws IOException {
        Path path = folder.resolve("custom_items.yml");
        Files.writeString(path, text, StandardCharsets.UTF_8);
        return path.toFile();
    }

    private List<String> folderContents() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private void refused(String text, String why) throws IOException {
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, LOG);
        IOException refused = assertThrows(IOException.class, () -> CustomItemsFile.save(file, loaded, "oeuf", EGG, CODEC));
        assertTrue(refused.getMessage().contains(why), refused.getMessage());
        assertEquals(text, Files.readString(file.toPath()), "rien d'écrit");
        assertEquals(List.of("custom_items.yml"), folderContents());
    }

    @Test
    void lecture() throws IOException {
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file(ITEMS), CODEC, LOG);
        assertEquals(List.of("hopper", "redstone_3", "cle"), List.copyOf(loaded.items().keySet()));
        assertEquals(new FakeItem("REDSTONE", 3, null, false), loaded.items().get("redstone_3"));
        assertEquals(new FakeItem("TRIPWIRE_HOOK", 1, "Clé Ordinaire", true), loaded.items().get("cle"));
        assertTrue(loaded.unreadable().isEmpty());
    }

    @Test
    void enregistrement() throws IOException {
        File file = file(ITEMS);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, LOG);
        CustomItemsFile.Loaded<FakeItem> saved = CustomItemsFile.save(file, loaded, "oeuf", EGG, CODEC);
        assertEquals(EGG, saved.items().get("oeuf"));
        CustomItemsFile.Loaded<FakeItem> again = CustomItemsFile.load(file, CODEC, LOG);
        assertEquals(saved.items(), again.items());
        loaded.items().forEach((id, item) -> assertEquals(item, again.items().get(id)));
        assertTrue(Files.readString(file.toPath()).startsWith("# Objets repris par la boutique."), "en-tête gardé");
        assertEquals(List.of("custom_items.yml"), folderContents(), "aucun fichier temporaire laissé");
    }

    @Test
    void enregistrementRefuseSiUnAutreObjetChangerait() throws IOException {
        refused(ITEMS + """
              perdu:
                ==: FakeItem
                id: LOSSY
                count: 1
                glint: true
                schema_version: 1
            """, "'perdu'");
    }

    @Test
    void enregistrementRefuseSiUneEntreeSeraitPerdue() throws IOException {
        refused(ITEMS + "  casse: 5\n", "'casse'");
        // La configuration de Bukkit ne garde pas la clé d'un objet qu'elle n'a pas su relire : sans la lecture du
        // texte brut, l'entrée disparaîtrait du fichier écrit
        refused(ITEMS + """
              disparue:
                ==: BrokenItem
            """, "'disparue'");
    }

    @Test
    void yamlInvalide() throws IOException {
        File file = file("items:\n  hopper: \"ouvert\n");
        IOException invalid = assertThrows(IOException.class, () -> CustomItemsFile.load(file, CODEC, LOG));
        assertTrue(invalid.getMessage().contains("custom_items.yml, ligne 2"), invalid.getMessage());
    }
}
