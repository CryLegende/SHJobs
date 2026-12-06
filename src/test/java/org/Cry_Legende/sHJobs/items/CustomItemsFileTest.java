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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Conversion de custom_items.yml, sans serveur : un objet de test tient le rôle d'ItemStack. Comme lui, il se relit
 * de l'ancien format (type, amount) et s'écrit au format actuel (schema_version, id, count) ; un objet de type LOSSY
 * perd une donnée en s'écrivant, comme un objet que Paper ne saurait pas réécrire à l'identique.
 */
class CustomItemsFileTest {

    private static final Logger LOG = Logger.getLogger("CustomItemsFileTest");

    @SerializableAs("FakeItem")
    public record FakeItem(String type, int amount, String name, boolean glint) implements ConfigurationSerializable {

        @Override
        public Map<String, Object> serialize() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("DataVersion", 4790);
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

    private static final String LEGACY = """
        items:
          hopper:
            ==: FakeItem
            v: 3578
            type: HOPPER
          redstone_3:
            ==: FakeItem
            v: 3578
            type: REDSTONE
            amount: 3
          cle:
            ==: FakeItem
            v: 3578
            type: TRIPWIRE_HOOK
            name: Clé Ordinaire
            glint: true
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

    @Test
    void ancienFormatConvertiEtRelu() throws IOException {
        File file = file(LEGACY);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(3, loaded.converted());
        assertNull(loaded.kept());
        String written = Files.readString(file.toPath());
        assertTrue(CustomItemsFile.rawEntries(written).legacy().isEmpty(), written);
        assertTrue(written.contains("schema_version: 1") && !written.contains("v: 3578"), written);
        assertTrue(written.startsWith("# Objets repris par la boutique"), "en-tête décrivant le format");
        assertEquals(List.of("custom_items.yml"), folderContents(), "aucun fichier temporaire ni copie laissés");

        // Relu depuis le fichier écrit : mêmes objets (quantité comprise), même ordre
        CustomItemsFile.Loaded<FakeItem> again = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(0, again.converted());
        assertEquals(List.of("hopper", "redstone_3", "cle"), List.copyOf(again.items().keySet()));
        assertEquals(new FakeItem("REDSTONE", 3, null, false), again.items().get("redstone_3"));
        assertEquals(new FakeItem("TRIPWIRE_HOOK", 1, "Clé Ordinaire", true), again.items().get("cle"));
        assertEquals(loaded.items(), again.items());
        assertEquals(written, Files.readString(file.toPath()), "déjà converti : rien de réécrit");
    }

    @Test
    void unObjetQuiChangeRienEcrit() throws IOException {
        String text = LEGACY + """
              perdu:
                ==: FakeItem
                v: 3578
                type: LOSSY
                glint: true
            """;
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(0, loaded.converted());
        assertNotNull(loaded.kept());
        assertTrue(loaded.kept().contains("'perdu'"), loaded.kept());
        assertEquals(text, Files.readString(file.toPath()), "ancien fichier gardé tel quel");
        assertEquals(List.of("custom_items.yml"), folderContents());
        // Le plugin tourne sur les objets lus comme avant
        assertEquals(new FakeItem("LOSSY", 1, null, true), loaded.items().get("perdu"));
        assertEquals(4, loaded.items().size());
    }

    @Test
    void uneEntreeIllisibleRienEcrit() throws IOException {
        String text = LEGACY + "  casse: 5\n";
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(0, loaded.converted());
        assertTrue(loaded.kept().contains("'casse'"), loaded.kept());
        assertEquals(List.of("casse"), loaded.unreadable());
        assertEquals(text, Files.readString(file.toPath()));
        assertEquals(3, loaded.items().size());
    }

    @Test
    void uneEntreeRetireeParBukkitRienEcrit() throws IOException {
        // La configuration de Bukkit ne garde pas la clé d'un objet qu'elle n'a pas su relire : sans la lecture du
        // texte brut, l'entrée disparaîtrait du fichier converti
        String text = LEGACY + """
              disparue:
                ==: BrokenItem
                v: 3578
            """;
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(0, loaded.converted());
        assertEquals(List.of("disparue"), loaded.unreadable());
        assertTrue(loaded.kept().contains("'disparue'"), loaded.kept());
        assertEquals(text, Files.readString(file.toPath()));
        CustomItemsFile.Loaded<FakeItem> saved = CustomItemsFile.save(file, loaded, "oeuf", new FakeItem("DRAGON_EGG", 1, null, false), CODEC, LOG);
        assertTrue(saved.kept().contains("'disparue'"), saved.kept());
        assertEquals(text, Files.readString(file.toPath()), "enregistrement refusé : l'entrée serait perdue");
    }

    @Test
    void entreeAncienneAjouteeEnsuiteConvertieAuDemarrageSuivant() throws IOException {
        File file = file(LEGACY);
        CustomItemsFile.load(file, CODEC, true, LOG);
        String converted = Files.readString(file.toPath());
        Files.writeString(file.toPath(), converted + """
              ajout:
                ==: FakeItem
                v: 3578
                type: DRAGON_EGG
            """);

        // /shjobs reload : lue, pas convertie
        CustomItemsFile.Loaded<FakeItem> reload = CustomItemsFile.load(file, CODEC, false, LOG);
        assertEquals(new FakeItem("DRAGON_EGG", 1, null, false), reload.items().get("ajout"));
        assertEquals(List.of("ajout"), CustomItemsFile.rawEntries(Files.readString(file.toPath())).legacy());

        // Démarrage suivant : convertie, les autres inchangées
        CustomItemsFile.Loaded<FakeItem> start = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(1, start.converted());
        String written = Files.readString(file.toPath());
        assertTrue(CustomItemsFile.rawEntries(written).legacy().isEmpty());
        assertTrue(written.startsWith(converted), "entrées déjà converties réécrites à l'identique");
        assertEquals(4, start.items().size());
        assertEquals(new FakeItem("DRAGON_EGG", 1, null, false), start.items().get("ajout"));
    }

    @Test
    void enregistrementAuFormatActuel() throws IOException {
        File file = file(LEGACY);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        FakeItem egg = new FakeItem("DRAGON_EGG", 2, "Œuf", false);
        CustomItemsFile.Loaded<FakeItem> saved = CustomItemsFile.save(file, loaded, "oeuf", egg, CODEC, LOG);
        assertNull(saved.kept());
        assertEquals(egg, saved.items().get("oeuf"));
        CustomItemsFile.Loaded<FakeItem> again = CustomItemsFile.load(file, CODEC, true, LOG);
        assertEquals(0, again.converted());
        assertEquals(saved.items(), again.items());
        assertEquals(List.of("custom_items.yml"), folderContents());
    }

    @Test
    void enregistrementRefuseSiUnObjetChangerait() throws IOException {
        String text = LEGACY + """
              perdu:
                ==: FakeItem
                v: 3578
                type: LOSSY
                glint: true
            """;
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        CustomItemsFile.Loaded<FakeItem> saved = CustomItemsFile.save(file, loaded, "oeuf", new FakeItem("DRAGON_EGG", 1, null, false), CODEC, LOG);
        assertNotNull(saved.kept());
        assertTrue(saved.kept().contains("'perdu'"), saved.kept());
        assertEquals(text, Files.readString(file.toPath()));
        assertEquals(loaded.items(), saved.items());
    }

    @Test
    void yamlInvalideRienLuRienEcrit() throws IOException {
        String text = "items:\n  hopper: [\n";
        File file = file(text);
        CustomItemsFile.Loaded<FakeItem> loaded = CustomItemsFile.load(file, CODEC, true, LOG);
        assertTrue(loaded.items().isEmpty());
        assertEquals(text, Files.readString(file.toPath()));
    }
}
