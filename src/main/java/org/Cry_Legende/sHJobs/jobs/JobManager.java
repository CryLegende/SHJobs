package org.Cry_Legende.sHJobs.jobs;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.config.ConfigManager;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.utils.SoundUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandException;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.stream.Collectors;

public class JobManager {

    private final SHJobs plugin;
    // Remplacée d'un coup au rechargement, jamais modifiée sur place : lue par les fils de région et PlaceholderAPI
    private volatile Map<String, JobTemplate> jobTemplates;
    // Quêtes qui peuvent sortir au tirage, par métier, triées par identifiant : la rotation de minuit en tire
    // general.quests_per_job par métier pour chaque joueur connecté
    private volatile Map<JobType, List<JobTemplate>> drawableByJob = Map.of();
    // Remplacée en entier à la rotation et aux changements d'une case, jamais modifiée sur place (liste non modifiable,
    // cases vides = null) : lue par les fils de région (progression) et par PlaceholderAPI
    private volatile List<String> currentDailyJobTemplateIds;
    // Jour de la rotation en cours, noté dans chaque quête donnée : une quête d'un autre jour est à refaire
    private volatile LocalDate rotationDay;
    // Vrai si un modèle contient un objectif WALK (évite de suivre chaque déplacement pour rien)
    private volatile boolean walkObjectives;
    private final PlacedBlocks placedBlocks;
    // general.one_job_per_type : une quête par métier, dans l'ordre des métiers
    private volatile boolean oneJobPerType = true;
    // general.level_tiers, triés par niveau croissant : {niveau, multiplicateur}
    private volatile List<double[]> levelTiers = List.of();
    // general.level_tiers_ignored_jobs : métiers dont les quêtes ne suivent jamais les paliers
    private volatile Set<JobType> tierIgnoredJobs = Set.of();
    // general.per_player_draw : chaque joueur tire ses propres quêtes, general.quests_per_job par métier, et peut en
    // changer general.quest_changes_per_job par métier et par jour tant qu'elles ne sont pas commencées
    private volatile boolean perPlayerDraw = false;
    private volatile int questsPerJob = 1;
    private volatile int questChangesPerJob = 0;
    // general.sequential_quests : les quêtes d'un métier se font l'une après l'autre (seule la quête en cours avance,
    // les suivantes restent cachées) ; general.quest_change_warning_percent : au-delà, changer la quête en cours
    // demande une confirmation
    private volatile boolean sequentialQuests = true;
    private volatile int changeWarningPercent = 30;
    // level_rewards : récompenses de palier, remplacées d'un coup au rechargement
    private volatile LevelRewards levelRewards = LevelRewards.EMPTY;
    // Métier de la semaine, remplacé d'un coup au rechargement
    private volatile FeaturedJob featuredJob = FeaturedJob.OFF;

    public JobManager(SHJobs plugin) {
        this.plugin = plugin;
        this.jobTemplates = Map.of();
        this.currentDailyJobTemplateIds = frozen(Collections.nCopies(6, null));
        this.placedBlocks = new PlacedBlocks(plugin);
    }

    /** Copie non modifiable d'une liste d'identifiants (les cases vides restent null). */
    private static List<String> frozen(List<String> ids) {
        return Collections.unmodifiableList(new ArrayList<>(ids));
    }

    /** Métier de la semaine (general.featured_job). */
    public FeaturedJob getFeaturedJob() {
        return featuredJob;
    }

    /** Récompenses de palier entre deux niveaux. */
    public List<LevelRewards.Reward> levelRewardsCrossed(JobType type, int before, int after) {
        return levelRewards.crossed(type, before, after);
    }

    public PlacedBlocks getPlacedBlocks() {
        return placedBlocks;
    }

    /** Multiplicateur de palier d'une quête du métier pour ce niveau (1 sous le premier palier ou pour un métier ignoré). */
    public double tierMultiplier(JobType jobType, int level) {
        if (tierIgnoredJobs.contains(jobType)) {
            return 1.0;
        }
        double multiplier = 1.0;
        for (double[] tier : levelTiers) {
            if (level >= tier[0]) {
                multiplier = tier[1];
            }
        }
        return multiplier;
    }

    /** Niveau à partir duquel s'applique un multiplicateur (pour le menu), 0 si aucun palier ne le donne. */
    public int tierLevel(double multiplier) {
        for (double[] tier : levelTiers) {
            if (tier[1] == multiplier) {
                return (int) tier[0];
            }
        }
        return 0;
    }

    private void loadGeneralRules() {
        ConfigurationSection config = plugin.getConfigManager().getRawConfig();
        oneJobPerType = config.getBoolean("general.one_job_per_type");
        List<double[]> tiers = new ArrayList<>();
        for (Map<?, ?> raw : config.getMapList("general.level_tiers")) {
            Object level = raw.get("level");
            Object multiplier = raw.get("multiplier");
            if (level instanceof Number l && multiplier instanceof Number m && l.intValue() > 0 && m.doubleValue() > 0) {
                tiers.add(new double[]{l.intValue(), m.doubleValue()});
            } else {
                plugin.getLogger().warning("Invalid entry in general.level_tiers (level and multiplier expected): " + raw);
            }
        }
        tiers.sort(Comparator.comparingDouble(t -> t[0]));
        levelTiers = List.copyOf(tiers);
        Set<JobType> ignored = EnumSet.noneOf(JobType.class);
        for (String name : config.getStringList("general.level_tiers_ignored_jobs")) {
            JobType.fromString(name.trim()).ifPresentOrElse(ignored::add,
                () -> plugin.getLogger().warning("Unknown job in general.level_tiers_ignored_jobs: " + name));
        }
        tierIgnoredJobs = Set.copyOf(ignored);
        featuredJob = FeaturedJob.fromConfig(config.getConfigurationSection("general.featured_job"), plugin.getLogger()::warning);
        perPlayerDraw = config.getBoolean("general.per_player_draw");
        questsPerJob = Math.max(1, Math.min(MAX_QUESTS_PER_JOB, config.getInt("general.quests_per_job")));
        questChangesPerJob = Math.max(0, config.getInt("general.quest_changes_per_job"));
        sequentialQuests = config.getBoolean("general.sequential_quests");
        changeWarningPercent = Math.max(0, Math.min(100, config.getInt("general.quest_change_warning_percent")));
        if (perPlayerDraw && !oneJobPerType) {
            plugin.getLogger().warning("general.per_player_draw needs one_job_per_type: true; quests are drawn per job anyway.");
        }
        placedBlocks.refresh(jobTemplates.values(), !config.getBoolean("general.placed_blocks_count"));
    }

    /** Quêtes de job_templates et règles de general, relues au démarrage et à chaque /shjobs reload. */
    public void loadJobTemplates() {
        ConfigurationSection templatesSection = plugin.getConfigManager().getJobTemplatesSection();
        Map<String, JobTemplate> loaded = new LinkedHashMap<>();
        if (templatesSection == null) {
            plugin.getLogger().warning("No 'job_templates' section found in config.yml.");
        } else {
            for (String templateId : templatesSection.getKeys(false)) {
                ConfigurationSection templateConfig = templatesSection.getConfigurationSection(templateId);
                if (templateConfig == null) continue;

                Optional<JobTemplate> templateOpt = JobTemplate.fromConfig(plugin, templateId, templateConfig);
                templateOpt.ifPresent(template -> loaded.put(template.getId(), template));
            }
        }
        jobTemplates = Collections.unmodifiableMap(loaded);
        Map<JobType, List<JobTemplate>> byJob = new EnumMap<>(JobType.class);
        loaded.values().stream().filter(t -> t.getSelectionWeight() > 0).sorted(Comparator.comparing(JobTemplate::getId))
            .forEach(t -> byJob.computeIfAbsent(t.getJobType(), type -> new ArrayList<>()).add(t));
        drawableByJob = byJob;
        walkObjectives = jobTemplates.values().stream()
            .anyMatch(template -> template.getObjectives().stream().anyMatch(obj -> obj.getAction() == JobAction.WALK));
        checkRequirements();
        loadGeneralRules();
        loadLevelRewards();
        plugin.getLogger().info("Loaded " + jobTemplates.size() + " job templates (" + (perPlayerDraw
            ? questsPerJob + " per job drawn per player" + (sequentialQuests ? " one after the other" : "") + ", "
                + questChangesPerJob + " change(s) per job a day"
            : oneJobPerType ? "one per job type" : "random")
            + ", " + levelTiers.size() + " level tier(s)" + (tierIgnoredJobs.isEmpty() ? "" : " except " + tierIgnoredJobs)
            + ", " + placedBlocks.trackedCount() + " block type(s) ignored when player-placed).");
    }

    /** Récompenses de palier (level_rewards), relues au démarrage et à chaque /shjobs reload. */
    private void loadLevelRewards() {
        LevelRewards loaded = LevelRewards.parse(plugin.getConfigManager().getRawConfig().getConfigurationSection("level_rewards"),
            plugin.getLogger()::warning);
        for (JobType type : JobType.values()) {
            int highest = loaded.highestLevel(type);
            int max = plugin.getConfigManager().getMaxLevel(type);
            if (highest > max) {
                plugin.getLogger().warning("level_rewards." + type.name().toLowerCase(Locale.ROOT) + ": level " + highest
                    + " is above the max level of the job (" + max + "), it is never reached.");
            }
        }
        levelRewards = loaded;
        if (loaded.count() > 0) {
            plugin.getLogger().info("Loaded " + loaded.count() + " level reward(s) (level_rewards).");
        }
    }

    /**
     * Donne les récompenses de palier (level_rewards) des niveaux franchis de {@code levelBefore} à {@code levelAfter},
     * du plus bas au plus haut : message au joueur (clic et survol facultatifs) puis commandes console. Rien si le
     * niveau n'a pas monté. Fil principal, joueur connecté.
     */
    public void giveLevelRewards(Player player, JobType type, int levelBefore, int levelAfter) {
        List<LevelRewards.Reward> rewards = levelRewards.crossed(type, levelBefore, levelAfter);
        if (rewards.isEmpty()) {
            return;
        }
        ConfigManager config = plugin.getConfigManager();
        String playerName = player.getName();
        String jobId = type.name().toLowerCase(Locale.ROOT);
        String jobName = type.getDisplayName();
        String plainJobName = config.plainText(jobName);
        for (LevelRewards.Reward reward : rewards) {
            String level = String.valueOf(reward.level());
            String click = reward.clickCommand().replace("%player%", playerName).replace("%job%", jobId)
                .replace("%job_name%", plainJobName).replace("%level%", level);
            plugin.getMessages().sendLines(player, reward.message(), click, reward.hoverText(),
                "%player%", playerName, "%job%", jobId, "%job_name%", jobName, "%level%", level);
            for (String command : reward.commands()) {
                runConsole(command.replace("%player%", playerName).replace("%job%", jobId)
                    .replace("%job_name%", plainJobName).replace("%level%", level), "level_rewards." + jobId + "." + level);
            }
        }
    }

    /**
     * Commande de récompense lancée par la console. Une commande en erreur, ou d'un plugin arrêté, est écrite dans la
     * console sans couper les récompenses et les messages suivants.
     */
    private void runConsole(String command, String origin) {
        String line = command.trim();
        if (line.startsWith("/")) {
            line = line.substring(1);
        }
        if (line.isEmpty()) {
            return;
        }
        try {
            if (!plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), line)) {
                plugin.getLogger().severe("Reward of " + origin + " not given, unknown command: " + line);
            }
        } catch (CommandException e) {
            plugin.getLogger().log(Level.SEVERE, "Reward of " + origin + " not given, the command failed: " + line, e);
        }
    }

    /** Quêtes à condition : leur quête de remplacement doit exister, sinon la condition est ignorée (quête donnée à tous). */
    private void checkRequirements() {
        int count = 0;
        for (JobTemplate template : jobTemplates.values()) {
            if (template.getRequirement().isEmpty()) continue;
            String fallbackId = template.getRequirement().get().getFallbackId();
            JobTemplate fallback = jobTemplates.get(fallbackId);
            if (fallback == null) {
                plugin.getLogger().warning("JobTemplate '" + template.getId() + "': fallback '" + fallbackId + "' not found, the job is given to everyone.");
                continue;
            }
            if (fallback.getJobType() != template.getJobType()) {
                plugin.getLogger().warning("JobTemplate '" + template.getId() + "': fallback '" + fallbackId + "' is a " + fallback.getJobType()
                    + " job, not " + template.getJobType() + ".");
            }
            count++;
        }
        long fallbackOnly = jobTemplates.values().stream().filter(t -> t.getSelectionWeight() == 0).count();
        if (count > 0 || fallbackOnly > 0) {
            plugin.getLogger().info(count + " job template(s) with a requirement (players who don't meet it get the fallback job), "
                + fallbackOnly + " fallback-only (selection_weight 0).");
        }
    }

    public boolean hasWalkObjectives() {
        return walkObjectives;
    }

    public Optional<JobTemplate> getJobTemplate(String templateId) {
        return Optional.ofNullable(jobTemplates.get(templateId));
    }

    public Collection<JobTemplate> getAllJobTemplates() {
        return jobTemplates.values();
    }

    /**
     * Sélectionne 6 nouveaux jobs journaliers de manière aléatoire pondérée, pour la rotation du jour {@code day}.
     * Cette méthode notifie ensuite le PlayerCache pour mettre à jour les jobs des joueurs.
     */
    public void selectNewDailyJobs(LocalDate day) {
        List<String> newJobIds = pickDailyJobIds();
        this.rotationDay = day;
        this.currentDailyJobTemplateIds = frozen(newJobIds);
        if (jobTemplates.isEmpty()) {
            return;
        }

        plugin.getLogger().info("New daily jobs selected: " +
            this.currentDailyJobTemplateIds.stream()
                .map(id -> id != null ? id : "EMPTY")
                .collect(Collectors.joining(", "))
        );
        plugin.getPlayerCache().assignNewDailyJobsToAll();
    }

    /**
     * Tire 6 jobs journaliers de manière aléatoire pondérée, sans rien appliquer.
     */
    public List<String> pickDailyJobIds() {
        List<String> newJobIds = new ArrayList<>(Collections.nCopies(6, null));
        if (jobTemplates.isEmpty()) {
            plugin.getLogger().warning("No job templates loaded. Cannot select daily jobs.");
            return newJobIds;
        }

        if (oneJobPerType) {
            return pickOnePerType();
        }

        List<JobTemplate> availableTemplates = drawable();
        Set<String> selectedInThisBatch = new HashSet<>();

        for (int i = 0; i < 6; i++) {
            if (availableTemplates.isEmpty()) {
                if (jobTemplates.isEmpty()) break;
                availableTemplates = drawable();
            }

            JobTemplate selected = selectWeightedRandom(availableTemplates);
            if (selected != null) {
                newJobIds.set(i, selected.getId());
                selectedInThisBatch.add(selected.getId());

                if (jobTemplates.size() >= 6) {
                    availableTemplates.remove(selected);
                } else if (jobTemplates.size() > selectedInThisBatch.size()) {
                    availableTemplates.remove(selected);
                }
            } else {
                plugin.getLogger().warning("Failed to select a daily job for slot " + (i + 1) + ". The slot will be empty.");
            }
        }
        return newJobIds;
    }

    /**
     * Une quête par métier, case i = i-ème métier (ordre de JobType, celui du menu). Un métier sans quête prend une
     * quête d'un autre métier, jamais deux fois la même.
     */
    private List<String> pickOnePerType() {
        List<String> ids = new ArrayList<>(Collections.nCopies(6, null));
        Set<String> used = new HashSet<>();
        JobType[] types = JobType.values();
        for (int i = 0; i < 6 && i < types.length; i++) {
            JobType type = types[i];
            JobTemplate selected = selectWeightedRandom(templatesOf(type, used));
            if (selected == null) {
                List<JobTemplate> rest = drawable().stream().filter(t -> !used.contains(t.getId())).collect(Collectors.toList());
                selected = selectWeightedRandom(rest);
                plugin.getLogger().warning("No job template for " + type + ": slot " + (i + 1) + " takes " + (selected != null ? selected.getId() : "nothing") + ".");
            }
            if (selected != null) {
                ids.set(i, selected.getId());
                used.add(selected.getId());
            }
        }
        return ids;
    }

    /** Quêtes qui peuvent sortir au tirage : selection_weight 0 = quête de remplacement seulement (version débutant…). */
    private List<JobTemplate> drawable() {
        return jobTemplates.values().stream().filter(t -> t.getSelectionWeight() > 0).collect(Collectors.toList());
    }

    /** Quêtes d'un métier qui peuvent sortir au tirage, sauf {@code excluded}. */
    private List<JobTemplate> templatesOf(JobType type, Set<String> excluded) {
        List<JobTemplate> templates = new ArrayList<>(drawableByJob.getOrDefault(type, List.of()));
        templates.removeIf(template -> excluded.contains(template.getId()));
        return templates;
    }

    private JobTemplate selectWeightedRandom(List<JobTemplate> templates) {
        if (templates == null || templates.isEmpty()) {
            return null;
        }
        double totalWeight = templates.stream().mapToDouble(JobTemplate::getSelectionWeight).sum();
        if (totalWeight <= 0) {
            return templates.get(ThreadLocalRandom.current().nextInt(templates.size()));
        }
        double randomValue = ThreadLocalRandom.current().nextDouble() * totalWeight;
        double cumulativeWeight = 0.0;
        for (JobTemplate template : templates) {
            cumulativeWeight += template.getSelectionWeight();
            if (randomValue < cumulativeWeight) {
                return template;
            }
        }
        return templates.get(templates.size() - 1);
    }

    /** Les 6 quêtes de la rotation (liste non modifiable, case vide = null). */
    public List<String> getCurrentDailyJobTemplateIds() {
        return currentDailyJobTemplateIds;
    }

    /** Rotation enregistrée (fichier d'état ou base partagée) : les 6 quêtes du jour {@code day}. */
    public void setCurrentDailyJobIds(List<String> ids, LocalDate day) {
        if (ids != null && ids.size() == 6) {
            this.rotationDay = day;
            this.currentDailyJobTemplateIds = frozen(ids);
        } else if (ids != null) {
            plugin.getLogger().warning("Attempted to set current daily job IDs with an invalid list (size: " + ids.size() + "). Retaining old or default.");
            if (this.currentDailyJobTemplateIds.stream().allMatch(Objects::isNull)) {
                selectNewDailyJobs(day);
            }
        } else {
            plugin.getLogger().warning("Attempted to set current daily job IDs with a null list. Selecting new jobs.");
            selectNewDailyJobs(day);
        }
    }

    /**
     * Assigne les jobs journaliers actuels du serveur à un joueur spécifique.
     *
     * @param playerData Les données du joueur à qui assigner les jobs.
     */
    public void assignDailyJobsToPlayer(PlayerData playerData) {
        synchronized (playerData) {
            playerData.clearDailyJobs();
            if (perPlayerDraw) {
                for (JobType type : JobType.values()) {
                    fillJob(playerData, type);
                }
                return;
            }
            for (String templateId : currentDailyJobTemplateIds) {
                if (templateId == null) continue;
                getJobTemplate(templateId).ifPresent(template -> {
                    JobTemplate given = templateFor(playerData, template);
                    playerData.addOrUpdateDailyJob(newDailyJob(playerData, given));
                });
            }
        }
    }

    private DailyJob newDailyJob(PlayerData playerData, JobTemplate template) {
        double scale = tierMultiplier(template.getJobType(), playerData.getLevel(template.getJobType()));
        return new DailyJob(template, scale, rotationDay);
    }

    /** Au plus autant de quêtes par métier et par jour (general.quests_per_job). */
    public static final int MAX_QUESTS_PER_JOB = 5;

    public boolean isPerPlayerDraw() {
        return perPlayerDraw;
    }

    /** Changements de quête gratuits par métier et par jour (tirage par joueur seulement). */
    public int getQuestChangesPerJob() {
        return perPlayerDraw ? questChangesPerJob : 0;
    }

    /** Quêtes d'un métier l'une après l'autre (tirage par joueur et general.sequential_quests). */
    public boolean isSequential() {
        return perPlayerDraw && sequentialQuests;
    }

    /**
     * Vrai si cette quête peut avancer : toujours, sauf quand les quêtes d'un métier se font l'une après l'autre et
     * qu'une quête du même métier placée avant elle n'est pas finie. Appelé sous le verrou du joueur.
     */
    public boolean isCurrentQuest(PlayerData playerData, DailyJob job) {
        if (!isSequential()) {
            return true;
        }
        JobType type = job.getTemplate().getJobType();
        for (DailyJob other : playerData.getActiveDailyJobs().values()) {
            if (other == job || other.isCompleted() || other.getTemplate().getJobType() != type) continue;
            if (other.getOrder() < job.getOrder()
                || (other.getOrder() == job.getOrder() && other.getTemplate().getId().compareTo(job.getTemplate().getId()) < 0)) {
                return false;
            }
        }
        return true;
    }

    /** Quête en cours d'un métier : la première pas finie dans l'ordre, vide si toutes sont finies. */
    public Optional<DailyJob> currentQuest(PlayerData playerData, JobType type) {
        for (DailyJob job : jobQuests(playerData, type)) {
            if (!job.isCompleted()) return Optional.of(job);
        }
        return Optional.empty();
    }

    /** Quêtes du jour du joueur dans un métier, dans leur ordre (tirage par joueur). */
    public List<DailyJob> jobQuests(PlayerData playerData, JobType type) {
        List<DailyJob> quests = new ArrayList<>(questsPerJob);
        for (DailyJob job : playerData.getActiveDailyJobs().values()) {
            if (job.getTemplate().getJobType() == type) {
                quests.add(job);
            }
        }
        quests.sort(Comparator.comparingInt(DailyJob::getOrder).thenComparing(job -> job.getTemplate().getId()));
        return quests;
    }

    /**
     * Quêtes du joueur dans une case du menu et des placeholders (0-5) : en tirage par joueur, celles du métier de la
     * case (ordre de JobType) ; sinon la quête de la rotation de cette case, ou rien.
     */
    public List<DailyJob> questsForSlot(PlayerData playerData, int slotIndex) {
        if (perPlayerDraw) {
            JobType[] types = JobType.values();
            return slotIndex >= 0 && slotIndex < types.length ? jobQuests(playerData, types[slotIndex]) : List.of();
        }
        return dailyJobForSlot(playerData, slotIndex).map(List::of).orElse(List.of());
    }

    /**
     * Complète les quêtes d'un métier jusqu'à general.quests_per_job (tirage par joueur), sans toucher à celles qu'il
     * a déjà. Appelé sous le verrou du joueur.
     */
    private void fillJob(PlayerData playerData, JobType type) {
        List<DailyJob> held = jobQuests(playerData, type);
        Set<Integer> orders = new HashSet<>();
        held.forEach(job -> orders.add(job.getOrder()));
        int missing = questsPerJob - held.size();
        for (int order = 0; missing > 0 && order < MAX_QUESTS_PER_JOB * 2; order++) {
            if (orders.contains(order)) continue;
            DailyJob drawn = drawQuest(playerData, type, Set.of());
            if (drawn == null) {
                return; // plus aucune quête possible dans ce métier pour ce joueur (versions débutant épuisées…)
            }
            playerData.addOrUpdateDailyJob(drawn.placed(order, drawn.getDrawnId(), false));
            missing--;
        }
    }

    /**
     * Tire une quête du métier pour ce joueur, différente de toutes celles qu'il a déjà (quêtes tirées et quêtes
     * reçues à leur place) et de {@code excluded}, puis la remplace par la première de sa chaîne qu'il peut faire.
     * Une quête dont toute la chaîne est déjà prise est écartée et le tirage recommence. Null si plus rien ne reste.
     */
    private DailyJob drawQuest(PlayerData playerData, JobType type, Set<String> excluded) {
        Set<String> taken = new HashSet<>(excluded);
        for (DailyJob job : playerData.getActiveDailyJobs().values()) {
            taken.add(job.getTemplate().getId());
            taken.add(job.getDrawnId());
        }
        Set<String> tried = new HashSet<>(taken);
        while (true) {
            JobTemplate pick = selectWeightedRandom(templatesOf(type, tried));
            if (pick == null) {
                return null;
            }
            tried.add(pick.getId());
            JobTemplate given = resolveFor(playerData, pick, taken);
            if (given != null) {
                return newDailyJob(playerData, given).placed(0, pick.getId(), false);
            }
        }
    }

    /**
     * Quête que reçoit le joueur pour une quête tirée (tirage par joueur) : la première de la chaîne qui n'est pas
     * déjà prise et dont il remplit la condition, la dernière de la chaîne n'en demandant aucune. Null si toutes les
     * quêtes possibles de la chaîne sont déjà prises.
     */
    private JobTemplate resolveFor(PlayerData playerData, JobTemplate drawn, Set<String> taken) {
        List<JobTemplate> chain = chainOf(drawn, false);
        OfflinePlayer player = null;
        for (int i = 0; i < chain.size(); i++) {
            JobTemplate candidate = chain.get(i);
            if (taken.contains(candidate.getId())) continue;
            boolean last = i == chain.size() - 1;
            if (last || candidate.getRequirement().isEmpty()) {
                return candidate;
            }
            if (player == null) {
                player = Bukkit.getOfflinePlayer(playerData.getPlayerUUID());
            }
            if (candidate.getRequirement().get().isMetBy(player, playerData)) {
                return candidate;
            }
        }
        return null;
    }

    /** Ce que donne un changement de quête demandé par le joueur. */
    public enum ChangeResult {
        CHANGED, DISABLED, NO_QUEST, NEEDS_CONFIRMATION, NO_CHANGE_LEFT, NOTHING_ELSE
    }

    /** Résultat d'un changement : la quête rendue et celle reçue (null si refusé). */
    public record Change(ChangeResult result, DailyJob before, DailyJob after) {
    }

    /**
     * Change la quête en cours du métier (la première pas finie), commencée ou non, s'il reste un changement au
     * joueur dans ce métier aujourd'hui. Au-delà de general.quest_change_warning_percent de progression, le changement
     * n'est fait que confirmé ({@code confirmed}) : sinon NEEDS_CONFIRMATION. {@code expectedId} (null = aucune) : la
     * quête que le joueur a vue ; si ce n'est plus la quête en cours, rien n'est changé (NO_QUEST). La nouvelle quête
     * prend sa place, sans progression. Thread principal.
     */
    public Change changeQuest(PlayerData playerData, JobType type, String expectedId, boolean confirmed) {
        synchronized (playerData) {
            int allowed = getQuestChangesPerJob();
            if (allowed <= 0) {
                return new Change(ChangeResult.DISABLED, null, null);
            }
            List<DailyJob> quests = jobQuests(playerData, type);
            DailyJob current = null;
            for (DailyJob job : quests) {
                if (!job.isCompleted()) {
                    current = job;
                    break;
                }
            }
            if (current == null || (expectedId != null && !expectedId.equals(current.getTemplate().getId()))) {
                return new Change(ChangeResult.NO_QUEST, current, null);
            }
            if (changesUsed(quests) >= allowed) {
                return new Change(ChangeResult.NO_CHANGE_LEFT, current, null);
            }
            if (!confirmed && current.progressFraction() * 100 > changeWarningPercent) {
                return new Change(ChangeResult.NEEDS_CONFIRMATION, current, null);
            }
            // Set.of refuse deux éléments égaux : la quête non remplacée a le même identifiant de modèle et de tirage
            Set<String> excluded = new HashSet<>();
            excluded.add(current.getTemplate().getId());
            excluded.add(current.getDrawnId());
            DailyJob fresh = drawQuest(playerData, type, excluded);
            if (fresh == null) {
                return new Change(ChangeResult.NOTHING_ELSE, current, null);
            }
            playerData.removeDailyJob(current.getTemplate().getId());
            playerData.addOrUpdateDailyJob(fresh.placed(current.getOrder(), fresh.getDrawnId(), true));
            plugin.getLogger().info("Daily job of " + playerData.getPlayerUUID() + " changed by the player: "
                + current.getTemplate().getId() + " (" + Math.round(current.progressFraction() * 100) + " %) -> "
                + fresh.getTemplate().getId() + ".");
            return new Change(ChangeResult.CHANGED, current, fresh);
        }
    }

    /**
     * Remplace une seule quête pas finie du joueur (commande du staff) par une autre du même métier, tirée comme les
     * autres et différente. Les autres quêtes gardent leur progression, et le changement du jour du joueur n'est pas
     * consommé. Résultat : CHANGED, NO_QUEST ou NOTHING_ELSE. Tirage par joueur seulement, thread principal.
     */
    public Change replaceQuest(PlayerData playerData, String templateId) {
        synchronized (playerData) {
            DailyJob old = playerData.getActiveDailyJobs().get(templateId);
            if (!perPlayerDraw || old == null || old.isCompleted()) {
                return new Change(ChangeResult.NO_QUEST, old, null);
            }
            Set<String> excluded = new HashSet<>();
            excluded.add(old.getTemplate().getId());
            excluded.add(old.getDrawnId());
            DailyJob fresh = drawQuest(playerData, old.getTemplate().getJobType(), excluded);
            if (fresh == null) {
                return new Change(ChangeResult.NOTHING_ELSE, old, null);
            }
            DailyJob placed = fresh.placed(old.getOrder(), fresh.getDrawnId(), old.isChanged());
            playerData.removeDailyJob(old.getTemplate().getId());
            playerData.addOrUpdateDailyJob(placed);
            return new Change(ChangeResult.CHANGED, old, placed);
        }
    }

    /** Changements déjà faits aujourd'hui dans un métier (quêtes reçues par un changement). */
    public static int changesUsed(List<DailyJob> quests) {
        int used = 0;
        for (DailyJob job : quests) {
            if (job.isChanged()) used++;
        }
        return used;
    }

    /**
     * Quête qui représente un métier dans %shjobs_player_job_daily_<case>_*% (tirage par joueur) : la plus avancée
     * des quêtes pas finies, sinon la première (toutes finies : « Terminé »).
     */
    public Optional<DailyJob> representative(List<DailyJob> quests) {
        if (quests.isEmpty()) {
            return Optional.empty();
        }
        if (sequentialQuests) {
            // quêtes l'une après l'autre : la quête en cours (la première pas finie), sinon la première
            for (DailyJob job : quests) {
                if (!job.isCompleted()) return Optional.of(job);
            }
            return Optional.of(quests.get(0));
        }
        DailyJob best = null;
        double bestFraction = -1;
        for (DailyJob job : quests) {
            if (job.isCompleted()) continue;
            double fraction = job.progressFraction();
            if (fraction > bestFraction) {
                best = job;
                bestFraction = fraction;
            }
        }
        return Optional.of(best != null ? best : quests.get(0));
    }

    /** Au plus autant de quêtes dans une chaîne de remplacement (quête, remplacement, remplacement du remplacement…). */
    private static final int MAX_CHAIN = 5;

    /**
     * La quête que reçoit ce joueur pour une quête de la rotation : la première de sa chaîne (elle, puis ses
     * remplacements requirement.fallback successifs) dont il remplit la condition, sinon la dernière de la chaîne.
     * Ex. Roches Variées (île 1 500) → Excavation Pierre (métier niveau 5) → Excavation Pierre débutant.
     */
    public JobTemplate templateFor(PlayerData playerData, JobTemplate rotationTemplate) {
        List<JobTemplate> chain = chainOf(rotationTemplate);
        if (chain.size() <= 1) {
            return rotationTemplate;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(playerData.getPlayerUUID());
        for (int i = 0; i < chain.size() - 1; i++) {
            if (chain.get(i).getRequirement().get().isMetBy(player, playerData)) {
                return chain.get(i);
            }
        }
        return chain.get(chain.size() - 1);
    }

    /**
     * La quête de la rotation suivie de ses remplacements successifs. La chaîne s'arrête sur un remplacement
     * introuvable, déjà vu (boucle) ou faisant partie de la rotation du jour (le joueur l'a dans une autre case).
     */
    private List<JobTemplate> chainOf(JobTemplate rotationTemplate) {
        return chainOf(rotationTemplate, true);
    }

    /** {@code skipRotation} : la chaîne s'arrête aussi sur une quête de la rotation du jour (rotation commune). */
    private List<JobTemplate> chainOf(JobTemplate rotationTemplate, boolean skipRotation) {
        if (rotationTemplate == null) {
            return List.of();
        }
        List<JobTemplate> chain = new ArrayList<>(2);
        chain.add(rotationTemplate);
        Set<String> seen = new HashSet<>();
        seen.add(rotationTemplate.getId());
        JobTemplate current = rotationTemplate;
        while (chain.size() < MAX_CHAIN && current.getRequirement().isPresent()) {
            String fallbackId = current.getRequirement().get().getFallbackId();
            JobTemplate fallback = jobTemplates.get(fallbackId);
            if (fallback == null || !seen.add(fallbackId) || (skipRotation && currentDailyJobTemplateIds.contains(fallbackId))) {
                break;
            }
            chain.add(fallback);
            current = fallback;
        }
        return chain;
    }

    /**
     * Quête du jour du joueur dans une case (0-5) : la quête de la rotation, ou celle de sa chaîne de remplacement
     * qu'il a reçue à sa place. C'est par là que passent le menu, les placeholders et le bonus des 6 quêtes.
     */
    public Optional<DailyJob> dailyJobForSlot(PlayerData playerData, int slotIndex) {
        if (perPlayerDraw) {
            return representative(questsForSlot(playerData, slotIndex));
        }
        if (slotIndex < 0 || slotIndex >= currentDailyJobTemplateIds.size()) {
            return Optional.empty();
        }
        String templateId = currentDailyJobTemplateIds.get(slotIndex);
        if (templateId == null) {
            return Optional.empty();
        }
        DailyJob job = playerData.getActiveDailyJobs().get(templateId);
        if (job != null) {
            return Optional.of(job);
        }
        for (JobTemplate template : chainOf(jobTemplates.get(templateId))) {
            job = playerData.getActiveDailyJobs().get(template.getId());
            if (job != null) {
                return Optional.of(job);
            }
        }
        return Optional.empty();
    }

    /**
     * Le joueur a bien une quête par case de la rotation du jour (la quête ou une de sa chaîne de remplacement), et
     * rien d'autre, toutes données pour le jour de cette rotation. Sinon ses quêtes datent d'une autre rotation et
     * sont à refaire : une quête qui ressort le lendemain avec le même identifiant est une nouvelle quête.
     */
    public boolean isInSyncWithRotation(PlayerData playerData) {
        Map<String, DailyJob> held = playerData.getActiveDailyJobs();
        for (DailyJob job : held.values()) {
            if (!job.isOf(rotationDay)) {
                return false;
            }
        }
        if (perPlayerDraw) {
            // Quêtes du jour : le joueur les garde ; celles qui manquent sont tirées par reviewRequirements
            return !held.isEmpty() || jobTemplates.isEmpty();
        }
        Set<String> accepted = new HashSet<>();
        int slots = 0;
        for (int i = 0; i < currentDailyJobTemplateIds.size(); i++) {
            String templateId = currentDailyJobTemplateIds.get(i);
            if (templateId == null) continue;
            slots++;
            accepted.add(templateId);
            if (dailyJobForSlot(playerData, i).isEmpty()) {
                return false;
            }
            chainOf(jobTemplates.get(templateId)).forEach(template -> accepted.add(template.getId()));
        }
        return held.size() == slots && accepted.containsAll(held.keySet());
    }

    /**
     * Une quête encore jamais commencée suit les conditions du moment : le joueur reçoit la quête de sa chaîne qui
     * lui correspond maintenant (île agrandie, niveau de métier monté, lecture ratée à la connexion). Une quête
     * commencée ou finie ne change plus de la journée. Thread principal.
     */
    public void reviewRequirements(PlayerData playerData) {
        synchronized (playerData) {
            reviewRequirementsLocked(playerData);
        }
    }

    private void reviewRequirementsLocked(PlayerData playerData) {
        if (perPlayerDraw) {
            reviewPerPlayer(playerData);
            return;
        }
        for (int i = 0; i < currentDailyJobTemplateIds.size(); i++) {
            String templateId = currentDailyJobTemplateIds.get(i);
            JobTemplate rotation = templateId != null ? jobTemplates.get(templateId) : null;
            if (chainOf(rotation).size() <= 1) continue;
            Optional<DailyJob> current = dailyJobForSlot(playerData, i);
            if (current.isEmpty() || !isUntouched(current.get())) continue;
            JobTemplate wanted = templateFor(playerData, rotation);
            if (!wanted.getId().equals(current.get().getTemplate().getId())) {
                playerData.removeDailyJob(current.get().getTemplate().getId());
                playerData.addOrUpdateDailyJob(newDailyJob(playerData, wanted));
                plugin.getLogger().info("Daily job slot " + (i + 1) + " of " + playerData.getPlayerUUID() + ": "
                    + current.get().getTemplate().getId() + " -> " + wanted.getId() + ".");
            }
        }
    }

    /**
     * Tirage par joueur : une quête pas commencée suit les conditions du moment (sa quête tirée est relue), une quête
     * de trop (general.quests_per_job baissé) pas commencée est retirée, puis chaque métier est complété.
     */
    private void reviewPerPlayer(PlayerData playerData) {
        for (JobType type : JobType.values()) {
            List<DailyJob> quests = jobQuests(playerData, type);
            for (int i = quests.size() - 1; i >= questsPerJob; i--) {
                if (quests.get(i).isUntouched()) {
                    playerData.removeDailyJob(quests.get(i).getTemplate().getId());
                }
            }
            for (DailyJob current : jobQuests(playerData, type)) {
                if (!current.isUntouched()) continue;
                JobTemplate drawn = jobTemplates.get(current.getDrawnId());
                if (drawn == null || chainOf(drawn, false).size() <= 1) continue;
                Set<String> taken = new HashSet<>();
                for (DailyJob other : playerData.getActiveDailyJobs().values()) {
                    if (other != current) {
                        taken.add(other.getTemplate().getId());
                    }
                }
                JobTemplate wanted = resolveFor(playerData, drawn, taken);
                if (wanted != null && !wanted.getId().equals(current.getTemplate().getId())) {
                    playerData.removeDailyJob(current.getTemplate().getId());
                    playerData.addOrUpdateDailyJob(newDailyJob(playerData, wanted)
                        .placed(current.getOrder(), drawn.getId(), current.isChanged()));
                    plugin.getLogger().info("Daily job of " + playerData.getPlayerUUID() + ": "
                        + current.getTemplate().getId() + " -> " + wanted.getId() + ".");
                }
            }
            fillJob(playerData, type);
        }
    }

    /**
     * Niveaux rattrapés sur l'XP déjà gagnée quand un palier a baissé dans config.yml (experience.*) : le joueur prend
     * tout de suite les niveaux que son XP lui donne déjà, sans attendre sa prochaine quête. Ne baisse jamais un niveau.
     */
    public void catchUpLevels(PlayerData playerData) {
        for (JobType type : JobType.values()) {
            int before = playerData.getLevel(type);
            playerData.checkLevelUp(type);
            int after = playerData.getLevel(type);
            if (after > before) {
                plugin.getLogger().info("Job level of " + playerData.getPlayerUUID() + " caught up on its XP: " + type + " " + before + " -> " + after + ".");
            }
        }
    }

    private static boolean isUntouched(DailyJob job) {
        return job.isUntouched();
    }

    /**
     * Les quêtes du jour d'un joueur passent sur les modèles chargés (totaux modifiés dans config.yml puis rechargés),
     * avec leur progression et leur état. Une quête d'un métier sorti des paliers (general.level_tiers_ignored_jobs)
     * revient à x1 tout de suite, sans attendre la rotation suivante.
     */
    public void rebindDailyJobs(PlayerData playerData) {
        synchronized (playerData) {
            for (DailyJob job : List.copyOf(playerData.getActiveDailyJobs().values())) {
                JobTemplate fresh = jobTemplates.getOrDefault(job.getTemplate().getId(), job.getTemplate());
                double scale = tierIgnoredJobs.contains(fresh.getJobType()) ? 1.0 : job.getScale();
                if (fresh != job.getTemplate() || scale != job.getScale()) {
                    playerData.addOrUpdateDailyJob(new DailyJob(fresh, job.getObjectiveProgress(), job.isCompleted(), scale, job.getDay())
                        .placed(job.getOrder(), job.getDrawnId(), job.isChanged()));
                }
            }
        }
    }

    /**
     * Termine et paie les quêtes dont chaque objectif a déjà atteint son total : un total baissé dans config.yml ne
     * laisse pas une quête bloquée au-dessus de son nouveau total (les objectifs atteints ne comptent plus d'action).
     * Thread principal, joueur connecté.
     */
    public void settleReachedGoals(Player player, PlayerData playerData) {
        synchronized (playerData) {
            for (DailyJob job : List.copyOf(playerData.getActiveDailyJobs().values())) {
                if (job.checkOverallCompletion()) {
                    completeJob(player, playerData, job);
                }
            }
        }
    }

    /**
     * Fait avancer un objectif d'une quête du jour après une action du joueur, puis lui dit où il en est, une ligne au
     * plus : fin de quête (titre du bloc de récompenses, avec le compte des quêtes du jour, puis les lignes de gain),
     * objectif atteint d'une quête qui en a d'autres à finir, ou barre d'action au passage d'un seuil
     * (general.progress_actionbar). Rien d'autre à chaque action. Sûr depuis un fil de région.
     *
     * @return vrai si cette action a terminé la quête
     */
    public boolean applyProgress(Player player, PlayerData playerData, DailyJob dailyJob, JobObjective objective, int amount) {
        DailyJob.Step step = dailyJob.addProgress(objective.getId(), amount);
        playerData.markDirty();
        ConfigManager config = plugin.getConfigManager();
        if (step.jobCompleted()) {
            completeJob(player, playerData, dailyJob);
            return true;
        }
        if (step.objectiveCompleted()) {
            // Dernier objectif : c'est la fin de quête qui parle (rien ici si un autre fil vient de la finir)
            int remaining = remainingObjectives(dailyJob);
            if (remaining > 0) {
                plugin.getMessages().sendPlayerMessage(player,
                    remaining == 1 ? "jobs.objective_completed_one_left" : "jobs.objective_completed",
                    "%job_type%", config.plainText(dailyJob.getTemplate().getJobType().getDisplayName()),
                    "%job_name%", config.plainText(dailyJob.getTemplate().getDisplayName()),
                    "%objective_name%", config.plainText(objective.getObjectiveDisplayName()),
                    "%remaining%", String.valueOf(remaining));
            }
            return false;
        }
        if (config.isProgressBarEnabled()) {
            int threshold = ProgressMilestones.crossed(step.before(), step.after(), step.required(),
                config.getProgressBarThresholds(), config.getProgressBarMinAmount());
            if (threshold > 0) {
                plugin.getMessages().sendActionBar(player, "jobs.progress_actionbar",
                    "%job_type%", config.plainText(dailyJob.getTemplate().getJobType().getDisplayName()),
                    "%job_name%", config.plainText(dailyJob.getTemplate().getDisplayName()),
                    "%objective_name%", config.plainText(objective.getObjectiveDisplayName()),
                    "%progress%", String.valueOf(step.after()),
                    "%total%", String.valueOf(step.required()),
                    "%percent%", String.valueOf(threshold));
            }
        }
        return false;
    }

    /** Objectifs de la quête pas encore à leur total. */
    private static int remainingObjectives(DailyJob dailyJob) {
        int remaining = 0;
        for (JobObjective objective : dailyJob.getTemplate().getObjectives()) {
            if (!dailyJob.isObjectiveCompleted(objective.getId())) {
                remaining++;
            }
        }
        return remaining;
    }

    /**
     * Ce qu'a rapporté une quête finie, décidé sous le verrou du joueur au moment où elle se termine.
     *
     * @param done   quêtes du jour terminées, celle-ci comprise
     * @param total  quêtes du jour du joueur
     * @param bonus  points du bonus des quêtes du jour, 0 si cette quête ne l'a pas déclenché
     * @param slots  cases de la rotation (pour le message du bonus)
     */
    private record Reward(DailyJob job, long exp, int levelBefore, int levelAfter, int points, int done, int total, int bonus, int slots) {
    }

    /**
     * Fin d'une quête : l'XP, les points et le bonus des quêtes du jour sont payés tout de suite dans les données du
     * joueur (sûr depuis un fil de région), puis le fil principal annonce la fin, joue le son et lance les commandes.
     * Le bonus est décidé sous le verrou du joueur : deux quêtes finies en même temps ne le paient qu'une fois, et un
     * joueur qui se déconnecte juste après ne perd rien.
     */
    private void completeJob(Player player, PlayerData playerData, DailyJob dailyJob) {
        Reward reward = payRewards(playerData, dailyJob);
        String playerName = player.getName();
        plugin.getServer().getScheduler().runTask(plugin, () -> announce(playerName, playerData, reward));
    }

    private Reward payRewards(PlayerData playerData, DailyJob dailyJob) {
        synchronized (playerData) {
            JobTemplate template = dailyJob.getTemplate();
            JobType type = template.getJobType();
            int levelBefore = playerData.getLevel(type);
            long exp = dailyJob.getRewardExp();
            if (exp > 0) {
                playerData.addExperience(type, exp);
            }
            int levelAfter = playerData.getLevel(type);
            if (levelAfter != levelBefore) {
                plugin.getPlayerCache().recordLevels(playerData);
            }
            int points = featuredJob.points(type, template.getRewardJobPoints(), java.time.Instant.now());
            if (points > 0) {
                playerData.addJobPoints(points);
            }
            int[] tally = dailyTally(playerData);
            int bonus = 0;
            int slots = 0;
            int bonusPoints = plugin.getConfigManager().getRawConfig().getInt("general.all_daily_jobs_bonus_points");
            if (bonusPoints > 0) {
                slots = perPlayerDraw ? playerData.getActiveDailyJobs().size()
                    : (int) currentDailyJobTemplateIds.stream().filter(Objects::nonNull).count();
                if (slots > 0 && allDailyJobsCompleted(playerData)) {
                    playerData.addJobPoints(bonusPoints);
                    bonus = bonusPoints;
                }
            }
            return new Reward(dailyJob, exp, levelBefore, levelAfter, points, tally[0], tally[1], bonus, slots);
        }
    }

    /** Vrai si le joueur a fini la quête de chaque case de la rotation (la sienne ou son remplacement). */
    private boolean allDailyJobsCompleted(PlayerData playerData) {
        if (perPlayerDraw) {
            Collection<DailyJob> held = playerData.getActiveDailyJobs().values();
            return !held.isEmpty() && held.stream().allMatch(DailyJob::isCompleted);
        }
        List<String> slots = currentDailyJobTemplateIds;
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i) == null) continue;
            Optional<DailyJob> job = dailyJobForSlot(playerData, i);
            if (job.isEmpty() || !job.get().isCompleted()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Annonce d'une quête finie, sur le fil principal : titre du bloc (jobs.job_completed, avec le compte des quêtes du
     * jour), lignes de gain (rewards.*), commandes et message de la quête, son, puis le bonus des quêtes du jour.
     * Les gains sont déjà dans les données du joueur ; s'il s'est déconnecté entre-temps, seules les lignes de
     * SHLogs et son rang sont mis à jour. S'il est déjà revenu, tout va à sa nouvelle connexion.
     */
    private void announce(String playerName, PlayerData playerData, Reward reward) {
        JobTemplate template = reward.job().getTemplate();
        JobType type = template.getJobType();
        ConfigManager config = plugin.getConfigManager();
        logLevelUps(playerName, type, reward.levelBefore(), reward.levelAfter());
        plugin.getLeaderboardManager().updatePlayerRank(playerData.getPlayerUUID(), type);
        Player player = plugin.getServer().getPlayer(playerData.getPlayerUUID());
        if (player == null) {
            if (!template.getRewardCommands().isEmpty()) {
                plugin.getLogger().info("Commands of job " + template.getId() + " not run: " + playerName + " left before the reward.");
            }
            List<LevelRewards.Reward> missed = levelRewards.crossed(type, reward.levelBefore(), reward.levelAfter());
            if (!missed.isEmpty()) {
                plugin.getLogger().info("Level rewards of " + playerName + " not given (" + type + " level "
                    + missed.stream().map(r -> String.valueOf(r.level())).collect(Collectors.joining(", "))
                    + "): left before the reward.");
            }
            return;
        }
        plugin.getMessages().sendPlayerMessage(player, "jobs.job_completed",
            "%job_type%", config.plainText(type.getDisplayName()),
            "%job_name%", config.plainText(template.getDisplayName()),
            "%done%", String.valueOf(Math.max(1, reward.done())),
            "%total%", String.valueOf(Math.max(Math.max(1, reward.done()), reward.total())));

        boolean leveledUp = reward.levelAfter() > reward.levelBefore();
        boolean milestone = leveledUp && reachedMilestone(type, reward.levelBefore(), reward.levelAfter());
        if (reward.exp() > 0) {
            plugin.getMessages().sendPlayerMessage(player, "rewards.exp_gained",
                "%job_type%", type.getDisplayName(),
                "%amount%", String.valueOf(reward.exp()));
            if (leveledUp) {
                plugin.getMessages().sendPlayerMessage(player, "rewards.level_up",
                    "%job_type%", type.getDisplayName(),
                    "%level%", String.valueOf(reward.levelAfter()));
            }
        }
        if (reward.points() > 0) {
            plugin.getMessages().sendPlayerMessage(player, "rewards.points_gained",
                "%amount%", String.valueOf(reward.points()));
        }

        for (String command : template.getRewardCommands()) {
            runConsole(command.replace("%player%", playerName).replace("%job_name%", template.getDisplayName()),
                "job_templates." + template.getId());
        }
        if (template.getRewardMessageOnComplete() != null && !template.getRewardMessageOnComplete().isEmpty()) {
            String message = template.getRewardMessageOnComplete()
                .replace("%player%", playerName)
                .replace("%job_name%", template.getDisplayName());
            player.sendMessage(plugin.getMessages().colorize(message));
        }
        // Un niveau gagné remplace le son de fin de quête : un seul son par récompense.
        // Un niveau qui est un palier important (level_tiers, niveau maximum) a son propre son.
        String levelUpName = milestone ? config.getLevelUpMilestoneSound() : config.getLevelUpSound();
        SoundUtil.Spec levelUpSound = leveledUp ? SoundUtil.parse(levelUpName) : null;
        if (leveledUp && (levelUpName == null || levelUpName.isBlank() || levelUpName.trim().equalsIgnoreCase("none"))) {
            // son de niveau vidé dans la config : aucun son, la fin de quête ne parle pas à sa place
        } else if (levelUpSound != null) {
            player.playSound(player.getLocation(), levelUpSound.sound(), levelUpSound.volume(), levelUpSound.pitch());
        } else {
            template.getRewardSoundOnComplete().ifPresent(sound ->
                player.playSound(player.getLocation(), sound, template.getRewardSoundVolume(), template.getRewardSoundPitch()));
        }
        // Récompenses des paliers franchis, après le message de niveau et les gains de la quête
        if (leveledUp) {
            giveLevelRewards(player, type, reward.levelBefore(), reward.levelAfter());
        }

        if (isSequential()) {
            // quête suivante du métier, ouverte maintenant
            List<DailyJob> quests;
            synchronized (playerData) {
                quests = jobQuests(playerData, type);
            }
            for (int i = 0; i < quests.size(); i++) {
                if (quests.get(i).isCompleted()) continue;
                plugin.getMessages().sendPlayerMessage(player, "jobs.next_quest_open",
                    "%job_type%", config.plainText(type.getDisplayName()),
                    "%job_name%", config.plainText(quests.get(i).getTemplate().getDisplayName()),
                    "%number%", String.valueOf(i + 1),
                    "%total%", String.valueOf(quests.size()));
                break;
            }
        }
        if (reward.bonus() > 0) {
            plugin.getMessages().sendPlayerMessage(player, "rewards.all_daily_completed",
                "%amount%", String.valueOf(reward.bonus()),
                "%count%", String.valueOf(reward.slots()));
        }
    }

    /**
     * Quêtes du jour du joueur, tous métiers : {terminées, total}. Une case compte quand le joueur y a sa quête (celle
     * de la rotation ou son remplacement), comme pour le bonus des quêtes du jour.
     */
    public int[] dailyTally(PlayerData playerData) {
        int done = 0;
        int total = 0;
        if (perPlayerDraw) {
            for (DailyJob job : playerData.getActiveDailyJobs().values()) {
                total++;
                if (job.isCompleted()) done++;
            }
            return new int[]{done, total};
        }
        List<String> slots = currentDailyJobTemplateIds;
        for (int i = 0; i < slots.size(); i++) {
            Optional<DailyJob> job = dailyJobForSlot(playerData, i);
            if (job.isEmpty()) continue;
            total++;
            if (job.get().isCompleted()) {
                done++;
            }
        }
        return new int[]{done, total};
    }

    /**
     * Change un job journalier pour un slot donné (commande admin).
     *
     * @param slotIndex     L'index du slot (0-5).
     * @param newTemplateId L'ID du nouveau job, ou null pour en choisir un aléatoire.
     * @return true si le changement a réussi.
     */
    public boolean changeDailyJob(int slotIndex, String newTemplateId) {
        if (perPlayerDraw) {
            plugin.getLogger().warning("Daily job slot change refused: quests are drawn per player (general.per_player_draw).");
            return false;
        }
        if (slotIndex < 0 || slotIndex >= 6) {
            plugin.getLogger().warning("Invalid slot index for changing daily job: " + slotIndex);
            return false;
        }

        List<String> ids = new ArrayList<>(this.currentDailyJobTemplateIds);
        if (newTemplateId != null) {
            if (!jobTemplates.containsKey(newTemplateId)) {
                plugin.getLogger().warning("Cannot change daily job: Template ID '" + newTemplateId + "' not found.");
                return false;
            }
            ids.set(slotIndex, newTemplateId);
        } else if (oneJobPerType && ids.get(slotIndex) != null && jobTemplates.containsKey(ids.get(slotIndex))) {
            // Tirage dans le même métier que la quête remplacée
            String current = ids.get(slotIndex);
            Set<String> excluded = new HashSet<>(ids.stream().filter(Objects::nonNull).toList());
            List<JobTemplate> sameType = templatesOf(jobTemplates.get(current).getJobType(), excluded);
            JobTemplate selected = selectWeightedRandom(sameType);
            ids.set(slotIndex, selected != null ? selected.getId() : current);
        } else {
            List<JobTemplate> availableForSlot = drawable();
            for (int i = 0; i < 6; i++) {
                if (i == slotIndex) continue;
                String existingId = ids.get(i);
                if (existingId != null) {
                    availableForSlot.removeIf(jt -> jt.getId().equals(existingId));
                }
            }
            if (availableForSlot.isEmpty() && !jobTemplates.isEmpty()) {
                availableForSlot = drawable();
            }
            JobTemplate selectedRandom = selectWeightedRandom(availableForSlot);
            ids.set(slotIndex, selectedRandom != null ? selectedRandom.getId() : null);
        }
        this.currentDailyJobTemplateIds = frozen(ids);

        plugin.getLogger().info("Daily job for slot " + (slotIndex + 1) + " administratively changed to: " + (ids.get(slotIndex) != null ? ids.get(slotIndex) : "EMPTY"));
        plugin.getPlayerCache().assignNewDailyJobsToAll();
        plugin.saveServerState();
        return true;
    }

    /**
     * Vrai si un des niveaux gagnés est un palier (general.level_tiers) ou le niveau maximum du métier.
     */
    private boolean reachedMilestone(JobType jobType, int levelBefore, int levelAfter) {
        int max = plugin.getConfigManager().getMaxLevel(jobType);
        if (max > levelBefore && max <= levelAfter) {
            return true;
        }
        for (double[] tier : levelTiers) {
            int level = (int) tier[0];
            if (level > levelBefore && level <= levelAfter) {
                return true;
            }
        }
        return false;
    }

    /**
     * Écrit une ligne dans SHLogs par niveau gagné grâce à l'XP d'une quête terminée.
     */
    private void logLevelUps(String playerName, JobType jobType, int levelBefore, int levelAfter) {
        for (int level = levelBefore + 1; level <= levelAfter; level++) {
            plugin.getConfigManager().writeLog("level_up",
                "%player%", playerName,
                "%level%", String.valueOf(level),
                "%job%", plugin.getConfigManager().plainText(jobType.getDisplayName()));
        }
    }
}
