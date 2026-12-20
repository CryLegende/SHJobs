package org.Cry_Legende.sHJobs.jobs;

import org.bukkit.configuration.ConfigurationSection;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Récompenses de palier (section {@code level_rewards} de config.yml) : par métier et par niveau, un message au joueur
 * (lignes, commande au clic et texte au survol facultatifs) et des commandes console, donnés au moment où il atteint ce
 * niveau. Plusieurs niveaux passés d'un coup donnent chaque palier franchi, dans l'ordre. Remplacée en entier au
 * rechargement, jamais modifiée sur place : lisible depuis n'importe quel fil.
 */
public final class LevelRewards {

    /**
     * Récompense d'un palier.
     *
     * @param message      lignes envoyées au joueur (codes &amp;), vide = aucun message
     * @param clickCommand commande lancée par le joueur au clic sur une ligne du message (commence par /), vide = aucune
     * @param hoverText    texte au survol des lignes du message, vide = aucun
     * @param commands     commandes lancées par la console
     */
    public record Reward(JobType job, int level, List<String> message, String clickCommand, String hoverText, List<String> commands) {
    }

    /** Aucune récompense. */
    public static final LevelRewards EMPTY = new LevelRewards(Map.of());

    private final Map<JobType, NavigableMap<Integer, Reward>> byJob;

    private LevelRewards(Map<JobType, NavigableMap<Integer, Reward>> byJob) {
        this.byJob = byJob;
    }

    /**
     * Lit la section {@code level_rewards} (null = aucune récompense). Une entrée mal écrite est ignorée et
     * signalée à {@code warn}.
     */
    public static LevelRewards parse(ConfigurationSection section, Consumer<String> warn) {
        if (section == null) {
            return EMPTY;
        }
        Map<JobType, NavigableMap<Integer, Reward>> byJob = new EnumMap<>(JobType.class);
        for (String jobKey : section.getKeys(false)) {
            Optional<JobType> type = JobType.fromString(jobKey);
            ConfigurationSection levels = section.getConfigurationSection(jobKey);
            if (type.isEmpty()) {
                warn.accept("level_rewards." + jobKey + ": unknown job (bucheron, mineur, agriculteur, chasseur, artisan, pecheur), ignored.");
                continue;
            }
            if (levels == null) {
                warn.accept("level_rewards." + jobKey + ": levels expected under the job, ignored.");
                continue;
            }
            for (String levelKey : levels.getKeys(false)) {
                String path = "level_rewards." + jobKey + "." + levelKey;
                int level;
                try {
                    level = Integer.parseInt(levelKey.trim());
                } catch (NumberFormatException e) {
                    warn.accept(path + ": the key must be a level (number), ignored.");
                    continue;
                }
                if (level < 2) {
                    warn.accept(path + ": level 2 or more expected (every player starts at level 1), ignored.");
                    continue;
                }
                ConfigurationSection entry = levels.getConfigurationSection(levelKey);
                if (entry == null) {
                    warn.accept(path + ": message, click_command, hover_text or commands expected, ignored.");
                    continue;
                }
                List<String> message = lines(entry, "message");
                List<String> commands = lines(entry, "commands");
                String click = clickCommand(entry.getString("click_command", ""));
                String hover = entry.getString("hover_text", "");
                if (message.isEmpty() && commands.isEmpty()) {
                    warn.accept(path + ": neither message nor commands, ignored.");
                    continue;
                }
                if (message.isEmpty() && (!click.isEmpty() || !hover.isEmpty())) {
                    warn.accept(path + ": click_command and hover_text need a message.");
                }
                byJob.computeIfAbsent(type.get(), t -> new TreeMap<>())
                    .put(level, new Reward(type.get(), level, message, click, hover == null ? "" : hover, commands));
            }
        }
        Map<JobType, NavigableMap<Integer, Reward>> frozen = new EnumMap<>(JobType.class);
        byJob.forEach((type, rewards) -> frozen.put(type, Collections.unmodifiableNavigableMap(rewards)));
        return new LevelRewards(Collections.unmodifiableMap(frozen));
    }

    /** Une valeur écrite en liste ou en une seule ligne ; vide si elle manque. */
    private static List<String> lines(ConfigurationSection entry, String key) {
        if (entry.isList(key)) {
            return List.copyOf(entry.getStringList(key));
        }
        String single = entry.getString(key);
        return single == null || single.isEmpty() ? List.of() : List.of(single);
    }

    /** Commande de clic, toujours avec son / (vide si aucune). */
    static String clickCommand(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String command = raw.trim();
        return command.startsWith("/") ? command : "/" + command;
    }

    /**
     * Récompenses des paliers franchis en passant du niveau {@code before} au niveau {@code after} : ceux au-dessus de
     * {@code before}, jusqu'à {@code after} compris, du plus bas au plus haut. Vide si le niveau n'a pas monté.
     */
    public List<Reward> crossed(JobType job, int before, int after) {
        if (after <= before) {
            return List.of();
        }
        NavigableMap<Integer, Reward> rewards = byJob.get(job);
        if (rewards == null) {
            return List.of();
        }
        return List.copyOf(rewards.subMap(before, false, after, true).values());
    }

    /** Nombre de paliers récompensés, tous métiers. */
    public int count() {
        int count = 0;
        for (NavigableMap<Integer, Reward> rewards : byJob.values()) {
            count += rewards.size();
        }
        return count;
    }

    /** Plus haut palier récompensé d'un métier, 0 s'il n'en a pas. */
    public int highestLevel(JobType job) {
        NavigableMap<Integer, Reward> rewards = byJob.get(job);
        return rewards == null || rewards.isEmpty() ? 0 : rewards.lastKey();
    }
}
