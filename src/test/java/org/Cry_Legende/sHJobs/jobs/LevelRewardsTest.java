package org.Cry_Legende.sHJobs.jobs;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Récompenses de palier (level_rewards) : lecture de la section et paliers franchis par une montée de niveau. */
class LevelRewardsTest {

    private static final String CONFIG = """
        level_rewards:
          agriculteur:
            10:
              message:
                - "&aNiveau %level%"
                - "&7Cliquez ici"
              click_command: "jake apparence"
              hover_text: "&7Survol"
              commands:
                - "give %player% minecraft:wheat 1"
            25:
              message: "&aUne seule ligne"
            50:
              commands:
                - "/say %player% %job% %level%"
          MINEUR:
            5:
              message:
                - "&7Mineur 5"
        """;

    private static LevelRewards parse(String yaml, List<String> warnings) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return LevelRewards.parse(config.getConfigurationSection("level_rewards"), warnings::add);
    }

    private static List<Integer> levels(List<LevelRewards.Reward> rewards) {
        return rewards.stream().map(LevelRewards.Reward::level).toList();
    }

    @Test
    void lectureDeLaSection() throws Exception {
        List<String> warnings = new ArrayList<>();
        LevelRewards rewards = parse(CONFIG, warnings);
        assertTrue(warnings.isEmpty(), warnings::toString);
        assertEquals(4, rewards.count());
        assertEquals(50, rewards.highestLevel(JobType.AGRICULTEUR));
        assertEquals(5, rewards.highestLevel(JobType.MINEUR));
        assertEquals(0, rewards.highestLevel(JobType.PECHEUR));

        LevelRewards.Reward ten = rewards.crossed(JobType.AGRICULTEUR, 9, 10).get(0);
        assertEquals(List.of("&aNiveau %level%", "&7Cliquez ici"), ten.message());
        assertEquals("/jake apparence", ten.clickCommand(), "le / est ajouté à la commande de clic");
        assertEquals("&7Survol", ten.hoverText());
        assertEquals(List.of("give %player% minecraft:wheat 1"), ten.commands());

        LevelRewards.Reward twentyFive = rewards.crossed(JobType.AGRICULTEUR, 24, 25).get(0);
        assertEquals(List.of("&aUne seule ligne"), twentyFive.message(), "un message d'une ligne écrit sans liste");
        assertEquals("", twentyFive.clickCommand());
        assertEquals("", twentyFive.hoverText());
        assertTrue(twentyFive.commands().isEmpty());
    }

    @Test
    void unPalierFranchi() throws Exception {
        LevelRewards rewards = parse(CONFIG, new ArrayList<>());
        assertEquals(List.of(10), levels(rewards.crossed(JobType.AGRICULTEUR, 9, 10)));
        assertEquals(List.of(10), levels(rewards.crossed(JobType.AGRICULTEUR, 8, 12)));
        assertEquals(List.of(5), levels(rewards.crossed(JobType.MINEUR, 4, 5)));
    }

    @Test
    void plusieursPaliersDUnCoupDansLOrdre() throws Exception {
        LevelRewards rewards = parse(CONFIG, new ArrayList<>());
        assertEquals(List.of(10, 25, 50), levels(rewards.crossed(JobType.AGRICULTEUR, 1, 100)));
        assertEquals(List.of(25, 50), levels(rewards.crossed(JobType.AGRICULTEUR, 10, 50)));
    }

    @Test
    void pasRetroactif() throws Exception {
        LevelRewards rewards = parse(CONFIG, new ArrayList<>());
        // déjà au palier ou au-dessus : rien ; niveau qui ne monte pas ou qui baisse : rien
        assertTrue(rewards.crossed(JobType.AGRICULTEUR, 10, 11).isEmpty());
        assertTrue(rewards.crossed(JobType.AGRICULTEUR, 10, 10).isEmpty());
        assertTrue(rewards.crossed(JobType.AGRICULTEUR, 30, 12).isEmpty());
        assertTrue(rewards.crossed(JobType.AGRICULTEUR, 11, 24).isEmpty());
        // autre métier, métier sans palier
        assertTrue(rewards.crossed(JobType.BUCHERON, 1, 100).isEmpty());
        assertTrue(rewards.crossed(JobType.MINEUR, 5, 100).isEmpty());
    }

    @Test
    void entreesMalEcritesIgnorees() throws Exception {
        List<String> warnings = new ArrayList<>();
        LevelRewards rewards = parse("""
            level_rewards:
              forgeron:
                10:
                  message: "&7?"
              pecheur:
                1:
                  message: "&7niveau de départ"
                dix:
                  message: "&7?"
                12: "&7pas une section"
                15:
                  click_command: "/jobs"
                20:
                  message: "&7ok"
            """, warnings);
        assertEquals(1, rewards.count());
        assertEquals(List.of(20), levels(rewards.crossed(JobType.PECHEUR, 1, 100)));
        assertEquals(5, warnings.size(), warnings::toString);
    }

    @Test
    void sectionAbsenteOuVide() throws Exception {
        assertEquals(0, LevelRewards.parse(null, w -> { }).count());
        assertEquals(0, parse("level_rewards:\n", new ArrayList<>()).count());
        assertTrue(LevelRewards.EMPTY.crossed(JobType.MINEUR, 1, 100).isEmpty());
    }
}
