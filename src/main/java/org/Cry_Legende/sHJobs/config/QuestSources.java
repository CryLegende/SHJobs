package org.Cry_Legende.sHJobs.config;

import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * « Où trouver » d'une quête (sources.yml) : une phrase par type d'objectif et ressource visée. Une ressource sans
 * ligne n'affiche rien. Lu au démarrage et au rechargement, remplacé d'un coup.
 */
public final class QuestSources {

    private final SHJobs plugin;
    private volatile YamlConfiguration config = new YamlConfiguration();

    /** Premier chargement : un fichier illisible n'affiche aucune phrase. */
    public QuestSources(SHJobs plugin) {
        this.plugin = plugin;
        try {
            config = read();
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe(e.getMessage() + ". No source is shown under the quests until it is fixed (/shjobs reload).");
        }
    }

    public YamlConfiguration read() throws IOException, InvalidConfigurationException {
        // Les lignes d'un fichier existant ne sont jamais complétées : une ligne retirée reste retirée
        YamlConfiguration read = FichierConfig.charger(plugin, "sources.yml", "sources");
        read.setDefaults(new YamlConfiguration());
        return read;
    }

    public void apply(YamlConfiguration read) {
        config = read;
    }

    /** Phrases à montrer pour ces objectifs, dans leur ordre, chacune une seule fois. */
    public List<String> of(List<JobObjective> objectives) {
        Set<String> lines = new LinkedHashSet<>();
        for (JobObjective objective : objectives) {
            for (String target : targets(objective)) {
                String line = config.getString("sources." + objective.getAction().name() + "." + target, "");
                if (!line.isEmpty()) {
                    lines.add(line);
                    break;
                }
            }
        }
        return new ArrayList<>(lines);
    }

    private static List<String> targets(JobObjective objective) {
        List<String> targets = new ArrayList<>();
        for (Material material : objective.getMaterials()) {
            targets.add(material.name());
        }
        if (objective.getEntityType() != null) targets.add(objective.getEntityType().name());
        if (objective.getPotionType() != null) targets.add(objective.getPotionType().name());
        if (objective.getSmithKind() != null) targets.add(objective.getSmithKind());
        return targets;
    }
}
