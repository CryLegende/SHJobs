package org.Cry_Legende.sHJobs;

import org.Cry_Legende.socle.FusionYaml;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La section level_rewards arrive seule dans le config.yml d'un serveur qui ne l'a pas encore (avec sa documentation
 * et son exemple), et ne touche jamais aux récompenses déjà écrites.
 */
class LevelRewardsConfigMergeTest {

    private static final String START = "# --- Récompenses de palier ---";
    // En début de ligne : l'exemple en commentaire contient aussi « level_rewards: »
    private static final String KEY = "\nlevel_rewards:\n";

    private static String jarConfig() throws Exception {
        try (InputStream in = LevelRewardsConfigMergeTest.class.getResourceAsStream("/config.yml")) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    /** config.yml du jar sans la section level_rewards (serveur d'une version précédente). */
    private static String withoutSection(String jar) {
        int start = jar.indexOf(START);
        int end = jar.indexOf(KEY, start) + KEY.length();
        assertTrue(start > 0 && end > start);
        // la ligne vide d'avant le bloc part avec lui
        return jar.substring(0, start - 1) + jar.substring(end);
    }

    @Test
    void sectionAjouteeAvecSaDocumentation() throws Exception {
        String jar = jarConfig();
        String server = withoutSection(jar);
        FusionYaml.Resultat result = FusionYaml.completer(server, jar, List.of("job_templates", "shop_items", "experience.jobs",
            "experience.default_exp_per_level"));
        assertNull(result.erreur);
        assertEquals(List.of("level_rewards"), result.ajouts);
        assertTrue(result.texte.contains(START));
        assertTrue(result.texte.contains("#         click_command: \"/jobs\""));
        // à sa place : après job_types, avant les quêtes
        int section = result.texte.indexOf(KEY);
        assertTrue(section > result.texte.indexOf("job_types:") && section < result.texte.indexOf("job_templates:"));
        assertEquals(jar, result.texte, "le fichier complété est celui du jar");
    }

    @Test
    void recompensesDuServeurIntactes() throws Exception {
        String jar = jarConfig();
        String server = jar.replace(KEY, KEY + "  mineur:\n    10:\n      message:\n        - \"&7ok\"\n");
        FusionYaml.Resultat result = FusionYaml.completer(server, jar, List.of("job_templates", "shop_items", "experience.jobs",
            "experience.default_exp_per_level"));
        assertNull(result.erreur);
        assertTrue(result.ajouts.isEmpty(), result.ajouts::toString);
        assertEquals(server, result.texte);
    }
}
