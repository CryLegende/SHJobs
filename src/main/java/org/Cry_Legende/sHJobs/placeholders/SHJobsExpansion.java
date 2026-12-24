package org.Cry_Legende.sHJobs.placeholders;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.config.Messages;
import org.Cry_Legende.sHJobs.data.LevelTable;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.FeaturedJob;
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.LeaderboardEntry;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class SHJobsExpansion extends PlaceholderExpansion {

    private final SHJobs plugin;

    public SHJobsExpansion(SHJobs plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "shjobs";
    }

    @Override
    public @NotNull String getAuthor() {
        return plugin.getPluginMeta().getAuthors().toString();
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer offlinePlayer, @NotNull String params) {
        // Handle non-player specific placeholders first
        if (params.equalsIgnoreCase("time_until_reset")) {
            return TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime());
        }

        // --- Leaderboard Placeholders ---
        // Format: %shjobs_leaderboard_<job_type>_<rank>_<data>%. Ne dépend pas du joueur qui regarde (hologrammes,
        // menus vus avant que ses données soient chargées)
        if (params.startsWith("leaderboard_")) {
            String[] parts = params.split("_");
            if (parts.length == 4) { // e.g., [leaderboard, mineur, 1, name]
                Optional<JobType> jobTypeOpt = JobType.fromString(parts[1]);
                try {
                    int rank = Integer.parseInt(parts[2]);
                    String dataType = parts[3];

                    if (jobTypeOpt.isPresent() && rank > 0 && rank <= 10) {
                        List<LeaderboardEntry> leaderboard = plugin.getLeaderboardManager().getLeaderboard(jobTypeOpt.get());
                        if (leaderboard.size() >= rank) {
                            LeaderboardEntry entry = leaderboard.get(rank - 1);
                            switch (dataType.toLowerCase()) {
                                case "name":
                                    return entry.getPlayerName();
                                case "level":
                                    return String.valueOf(entry.getLevel());
                                case "exp":
                                    return String.valueOf(entry.getTotalExperience());
                            }
                        } else {
                            return plugin.getMessages().getRawMessage("papi.leaderboard_empty"); // No player at this rank
                        }
                    }
                } catch (NumberFormatException e) {
                    return plugin.getMessages().getRawMessage("papi.invalid_rank");
                }
            }
        }

        if (offlinePlayer == null) {
            return null; // All other placeholders require a player
        }

        // %shjobs_player_level_<job_type>% : aussi pour un joueur hors ligne ou pas encore chargé (table des niveaux de
        // tous les joueurs ; jamais enregistré = 1). « Chargement » seulement pendant la lecture du démarrage.
        if (params.startsWith("player_level_")) {
            Optional<JobType> jobTypeOpt = JobType.fromString(params.substring("player_level_".length()));
            if (jobTypeOpt.isPresent()) {
                int level = plugin.getPlayerCache().levelOf(offlinePlayer.getUniqueId(), jobTypeOpt.get());
                return level == LevelTable.UNKNOWN ? plugin.getMessages().getMessage("papi.job_not_loaded", false) : String.valueOf(level);
            }
        }

        // Métier de la semaine : le même pour tous (Jake, menus, hologrammes)
        if (params.startsWith("featured_")) {
            FeaturedJob featured = plugin.getJobManager().getFeaturedJob();
            JobType type = featured.at(Instant.now());
            if (params.equalsIgnoreCase("featured_job")) {
                return type == null ? "" : Messages.plain(type.getDisplayName());
            }
            if (params.equalsIgnoreCase("featured_job_id")) {
                return type == null ? "" : type.name().toLowerCase(Locale.ROOT);
            }
            if (params.equalsIgnoreCase("featured_multiplier")) {
                return type == null ? "1" : new DecimalFormat("0.##",
                    DecimalFormatSymbols.getInstance(Locale.FRANCE)).format(featured.multiplier());
            }
        }

        PlayerData playerData = plugin.getPlayerCache().getLoadedData(offlinePlayer.getUniqueId());
        if (playerData == null) {
            return plugin.getMessages().getMessage("papi.job_not_loaded", false);
        }

        // --- Player Rank Placeholder ---
        // Format: %shjobs_player_rank_<job_type>%
        if (params.startsWith("player_rank_")) {
            String jobTypeStr = params.substring("player_rank_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                int rank = plugin.getLeaderboardManager().getPlayerRank(offlinePlayer.getUniqueId(), jobTypeOpt.get());

                if (rank == -1) {
                    return plugin.getMessages().getRawMessage("papi.rank_calculating"); // Intermediate state
                }
                if (rank == 0) {
                    return plugin.getMessages().getRawMessage("papi.rank_unranked"); // Player has no data for this job
                }
                return String.valueOf(rank); // Display the rank
            }
        }

        // --- Player Stats Placeholders ---

        // %shjobs_player_points%
        if (params.equalsIgnoreCase("player_points")) {
            return String.valueOf(playerData.getJobPoints());
        }

        // %shjobs_player_exp_<job_type>%
        if (params.startsWith("player_exp_") && !params.contains("_progress_") && !params.contains("_bar_") && !params.contains("_percentage_")) {
            String jobTypeStr = params.substring("player_exp_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                return String.valueOf(playerData.getExperience(jobTypeOpt.get()));
            }
        }

        // %shjobs_player_exp_required_<job_type>%
        if (params.startsWith("player_exp_required_")) {
            String jobTypeStr = params.substring("player_exp_required_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                JobType jt = jobTypeOpt.get();
                if (playerData.getLevel(jt) >= jt.getMaxLevel()) {
                    return plugin.getMessages().getMessage("jobs.exp_max_level_short", false);
                }
                return String.valueOf(playerData.getExpToNextLevel(jt));
            }
        }

        // %shjobs_player_exp_progress_<job_type>%
        if (params.startsWith("player_exp_progress_")) {
            String jobTypeStr = params.substring("player_exp_progress_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                JobType jt = jobTypeOpt.get();
                if (playerData.getLevel(jt) >= jt.getMaxLevel()) {
                    return plugin.getMessages().getMessage("jobs.exp_max_level_short", false);
                }
                long currentExpInLevel = playerData.getCurrentLevelProgressExp(jt);
                long expForNextStep = jt.getExpForLevel(playerData.getLevel(jt) + 1);
                return currentExpInLevel + "/" + expForNextStep;
            }
        }

        // %shjobs_player_exp_bar_<job_type>%
        if (params.startsWith("player_exp_bar_")) {
            String jobTypeStr = params.substring("player_exp_bar_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                JobType jt = jobTypeOpt.get();
                if (playerData.getLevel(jt) >= jt.getMaxLevel()) {
                    return plugin.getMessages().generateProgressBar(1, 1, 20); // Full bar
                }
                long currentExpInLevel = playerData.getCurrentLevelProgressExp(jt);
                long expForNextStep = jt.getExpForLevel(playerData.getLevel(jt) + 1);
                return plugin.getMessages().generateProgressBar(currentExpInLevel, expForNextStep, 20);
            }
        }

        // %shjobs_player_exp_percentage_<job_type>%
        if (params.startsWith("player_exp_percentage_")) {
            String jobTypeStr = params.substring("player_exp_percentage_".length());
            Optional<JobType> jobTypeOpt = JobType.fromString(jobTypeStr);
            if (jobTypeOpt.isPresent()) {
                JobType jt = jobTypeOpt.get();
                if (playerData.getLevel(jt) >= jt.getMaxLevel()) {
                    return "100";
                }
                long currentExpInLevel = playerData.getCurrentLevelProgressExp(jt);
                long expForNextStep = jt.getExpForLevel(playerData.getLevel(jt) + 1);
                double percentage = (expForNextStep > 0) ? ((double) currentExpInLevel / expForNextStep) * 100 : 0;
                return String.format("%.1f", percentage);
            }
        }

        // --- Daily Job Placeholders ---
        // %shjobs_player_daily_done% / %shjobs_player_daily_total% : quêtes du jour finies / données, tous métiers
        if (params.equals("player_daily_done") || params.equals("player_daily_total")) {
            int[] tally = plugin.getJobManager().dailyTally(playerData);
            return String.valueOf(params.endsWith("done") ? tally[0] : tally[1]);
        }
        // Format: %shjobs_player_job_daily_<slot>_...% ; en tirage par joueur, la case est le métier et
        // %shjobs_player_job_daily_<slot>_<n>_...% donne sa n-ième quête (1 = la première)
        if (params.startsWith("player_job_daily_")) {
            String[] parts = params.split("_");
            if (parts.length >= 5) { // e.g., player_job_daily_1_name
                try {
                    int slot = Integer.parseInt(parts[3]);
                    if (slot < 1 || slot > 6) return plugin.getMessages().getRawMessage("papi.invalid_slot");

                    boolean perPlayer = plugin.getJobManager().isPerPlayerDraw();
                    List<String> dailyJobIds = plugin.getJobManager().getCurrentDailyJobTemplateIds();
                    if (!perPlayer && (slot - 1 >= dailyJobIds.size() || dailyJobIds.get(slot - 1) == null)) {
                        return plugin.getMessages().getMessage("papi.job_not_available", false);
                    }

                    // La quête du joueur dans cette case : celle de la rotation ou sa quête de remplacement ; en tirage
                    // par joueur, la n-ième quête du métier, ou la plus avancée de ses quêtes pas finies
                    Optional<DailyJob> dailyJobOpt;
                    if (parts.length >= 6 && parts[4].chars().allMatch(Character::isDigit) && !parts[4].isEmpty()) {
                        int n = Integer.parseInt(parts[4]);
                        List<DailyJob> quests = plugin.getJobManager().questsForSlot(playerData, slot - 1);
                        if (n < 1 || n > quests.size()) {
                            return plugin.getMessages().getMessage("papi.job_not_available", false);
                        }
                        dailyJobOpt = Optional.of(quests.get(n - 1));
                        parts = new String[]{parts[0], parts[1], parts[2], parts[3], parts[5]};
                    } else {
                        dailyJobOpt = plugin.getJobManager().dailyJobForSlot(playerData, slot - 1);
                    }
                    Optional<JobTemplate> templateOpt = dailyJobOpt
                        .flatMap(job -> plugin.getJobManager().getJobTemplate(job.getTemplate().getId()));

                    if (templateOpt.isPresent() && dailyJobOpt.isPresent()) {
                        JobTemplate template = templateOpt.get();
                        DailyJob dailyJob = dailyJobOpt.get();
                        String dataType = parts[4];

                        if (dataType.equalsIgnoreCase("name")) {
                            return template.getDisplayName();
                        }
                        if (dataType.equalsIgnoreCase("progress")) {
                            JobObjective firstObjective = template.getObjectives().get(0);
                            return dailyJob.isCompleted() ? plugin.getMessages().getRawMessage("papi.daily_completed") :
                                dailyJob.getProgress(firstObjective.getId()) + "/" + dailyJob.getRequired(firstObjective);
                        }
                    } else {
                        return plugin.getMessages().getMessage("papi.job_not_loaded", false);
                    }
                } catch (NumberFormatException e) {
                    return plugin.getMessages().getRawMessage("papi.invalid_slot_number");
                }
            }
        }

        return null; // Unrecognized placeholder
    }
}
