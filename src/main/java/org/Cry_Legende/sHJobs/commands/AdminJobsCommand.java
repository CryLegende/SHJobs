package org.Cry_Legende.sHJobs.commands;

import org.Cry_Legende.sHJobs.Dons;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.gui.ShopMenu;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.data.StorageManager;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.shop.ShopItem;
import org.Cry_Legende.sHJobs.utils.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * /shjobs (alias shjobsadmin, sja) : administration de SHJobs. Un expéditeur qui n'a aucun droit d'administration
 * obtient exactement ce que donnait /jobs (menu, boutique), comme avant que /shjobs ne devienne la commande d'admin.
 */
public class AdminJobsCommand implements CommandExecutor {

    private static final String PERM = "shjobs.admin.";

    /** Sous-commandes d'administration dans l'ordre d'affichage de la ligne d'usage, avec les permissions qui les ouvrent. */
    private static final List<String> SUBCOMMANDS = List.of("reload", "list", "exp", "level", "points", "playerinfo",
        "job", "shopitem", "resetdaily", "replacequest", "resetlimits", "customitem");

    private final SHJobs plugin;
    private final JobsCommand jobsCommand;

    public AdminJobsCommand(SHJobs plugin, JobsCommand jobsCommand) {
        this.plugin = plugin;
        this.jobsCommand = jobsCommand;
    }

    /** Permissions dont une seule suffit pour utiliser la sous-commande. */
    static List<String> permissionsOf(String sub) {
        return switch (sub) {
            case "reload" -> List.of(PERM + "reload");
            case "list" -> List.of(PERM + "list");
            case "exp" -> List.of(PERM + "exp.give", PERM + "exp.remove", PERM + "exp.set");
            case "level" -> List.of(PERM + "level.set");
            case "points" -> List.of(PERM + "points.give", PERM + "points.remove", PERM + "points.set");
            case "playerinfo", "info" -> List.of(PERM + "playerinfo");
            case "job" -> List.of(PERM + "job.change");
            case "shopitem" -> List.of(PERM + "shop.changeitem");
            case "resetdaily" -> List.of(PERM + "resetdaily");
            case "resetlimits" -> List.of(PERM + "resetlimits");
            case "replacequest" -> List.of(PERM + "replacequest");
            case "customitem" -> List.of(PERM + "customitem");
            default -> List.of();
        };
    }

    /** Sous-commandes d'administration que l'expéditeur a le droit d'utiliser. */
    static List<String> allowedSubcommands(CommandSender sender) {
        List<String> allowed = new ArrayList<>();
        for (String sub : SUBCOMMANDS) {
            if (permissionsOf(sub).stream().anyMatch(sender::hasPermission)) {
                allowed.add(sub);
            }
        }
        return allowed;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        List<String> allowed = allowedSubcommands(sender);
        String subCommand = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);

        // Aucun droit d'administration, ou fonction joueur : le comportement de /jobs
        if (allowed.isEmpty() || subCommand.equals("shop")) {
            return jobsCommand.onCommand(sender, command, label, args);
        }

        String canonical = subCommand.equals("info") ? "playerinfo" : subCommand;
        if (!allowed.contains(canonical)) {
            plugin.getMessages().sendMessage(sender, "admin.usage", "%subs%", String.join(plugin.getMessages().getRawMessage("admin.usage_separator"), allowed));
            return true;
        }

        switch (canonical) {
            case "reload":
                handleReload(sender);
                break;

            case "list":
                handleListCommand(sender, label, args);
                break;

            case "customitem":
                handleCustomItemCommand(sender, label, args);
                break;

            case "exp":
                handleExpCommand(sender, label, args);
                break;

            case "level":
                handleLevelCommand(sender, label, args);
                break;

            case "points":
                handlePointsCommand(sender, label, args);
                break;

            case "playerinfo":
                handlePlayerInfoCommand(sender, label, args);
                break;

            case "job":
                handleJobManagementCommand(sender, label, args);
                break;

            case "shopitem":
                handleShopItemManagementCommand(sender, label, args);
                break;

            case "resetdaily":
                if (args.length > 1) {
                    handleResetDailyPlayer(sender, label, args);
                    break;
                }
                plugin.getJobManager().selectNewDailyJobs(plugin.getLastResetDate());
                plugin.getShopManager().selectNewDailyShopItems();
                plugin.getMessages().sendMessage(sender, "admin.daily_reset_forced");
                break;

            case "replacequest":
                handleReplaceQuest(sender, label, args);
                break;

            case "resetlimits":
                handleResetLimitsCommand(sender, label, args);
                break;

            default:
                plugin.getMessages().sendMessage(sender, "admin.usage", "%subs%", String.join(plugin.getMessages().getRawMessage("admin.usage_separator"), allowed));
                break;
        }
        return true;
    }

    private void handleReload(CommandSender sender) {
        SHJobs.ReloadResult result = plugin.reloadPluginLogic();
        if (result.failed()) {
            plugin.getMessages().sendMessage(sender, "admin.reload_failed", "%file%", result.file(), "%error%", result.error());
            return;
        }
        plugin.getMessages().sendMessage(sender, "admin.reloaded");
        if (result.databaseFailed()) {
            plugin.getMessages().sendMessage(sender, "admin.reload_database_failed");
        }
    }

    private static boolean isGiveRemoveSet(String action) {
        return action.equals("give") || action.equals("remove") || action.equals("set");
    }

    // --- RESETDAILY <joueur> Sub-command ---
    /**
     * /shjobs resetdaily <joueur|uuid> : les quêtes du jour de ce seul joueur refaites à neuf sur la rotation en cours
     * et ses achats du jour oubliés, comme à la rotation de minuit. Connecté : tout de suite, avec le message de la
     * rotation. Hors ligne : ses quêtes enregistrées sont retirées, il reçoit celles du jour à sa connexion.
     */
    private void handleResetDailyPlayer(CommandSender sender, String label, String[] args) {
        if (args.length != 2) {
            plugin.getMessages().sendMessage(sender, "admin.resetdaily.usage", "%label%", label);
            return;
        }
        UUID uuid = parseUuid(args[1]);
        OfflinePlayer target = uuid != null ? Bukkit.getOfflinePlayer(uuid) : joueur(args[1]);
        String targetName = target.getName() != null ? target.getName() : args[1];
        Player online = target.getPlayer();
        if (online != null) {
            renewOnline(sender, online);
            return;
        }
        UUID targetId = target.getUniqueId();
        if (plugin.getPlayerCache().isInMemory(targetId)) {
            // Déconnexion en cours d'enregistrement ou connexion en cours de lecture
            plugin.getMessages().sendMessage(sender, "admin.resetdaily.busy", "%player%", targetName);
            return;
        }
        // Sans quête enregistrée, il reçoit à sa connexion celles de la rotation en cours
        plugin.getStorageManager().modifyOffline(targetId, () -> plugin.getPlayerCache().isInMemory(targetId), false, data -> {
            data.clearDailyJobs();
            return true;
        }).whenCompleteAsync((change, error) -> {
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Quêtes du jour non renouvelées pour " + targetName, error);
                plugin.getMessages().sendMessage(sender, "admin.resetdaily.failure", "%player%", targetName);
                return;
            }
            switch (change.result()) {
                case NO_DATA -> plugin.getMessages().sendMessage(sender, "admin.resetdaily.no_data", "%player%", targetName);
                case IN_MEMORY -> plugin.getMessages().sendMessage(sender, "admin.resetdaily.busy", "%player%", targetName);
                default -> {
                    plugin.getLogger().info("Daily jobs of " + targetName + " (" + targetId + ") cleared by " + sender.getName() + ": new ones at the next join.");
                    plugin.getMessages().sendMessage(sender, "admin.resetdaily.success_offline", "%player%", targetName);
                }
            }
        }, runnable -> Bukkit.getScheduler().runTask(plugin, runnable));
    }

    // --- REPLACEQUEST Sub-command ---
    /** /shjobs replacequest <joueur> <quête> : une seule quête impossible remplacée, les autres sont gardées. */
    private void handleReplaceQuest(CommandSender sender, String label, String[] args) {
        if (args.length != 3) {
            plugin.getMessages().sendMessage(sender, "admin.replacequest.usage", "%label%", label);
            return;
        }
        OfflinePlayer target = joueur(args[1]);
        Player online = target.getPlayer();
        if (online == null) {
            plugin.getMessages().sendMessage(sender, "admin.replacequest.offline",
                "%player%", target.getName() != null ? target.getName() : args[1]);
            return;
        }
        org.Cry_Legende.sHJobs.data.PlayerCache cache = plugin.getPlayerCache();
        PlayerData data = cache.getPlayerData(online.getUniqueId());
        if (data == null || !cache.isPlayerDataFullyLoaded(online.getUniqueId())) {
            plugin.getMessages().sendMessage(sender, "admin.resetdaily.busy", "%player%", online.getName());
            return;
        }
        String id = args[2].toLowerCase(Locale.ROOT);
        org.Cry_Legende.sHJobs.jobs.JobManager.Change change = plugin.getJobManager().replaceQuest(data, id);
        if (change.result() == org.Cry_Legende.sHJobs.jobs.JobManager.ChangeResult.NO_QUEST) {
            plugin.getMessages().sendMessage(sender, "admin.replacequest.no_quest", "%player%", online.getName(), "%quest%", args[2]);
            return;
        }
        if (change.after() == null) {
            plugin.getMessages().sendMessage(sender, "admin.replacequest.nothing_else", "%player%", online.getName(), "%quest%", args[2]);
            return;
        }
        JobTemplate after = change.after().getTemplate();
        String newName = plugin.getConfigManager().plainText(after.getDisplayName());
        plugin.getLogger().info("Daily job of " + online.getName() + " (" + online.getUniqueId() + ") replaced by " + sender.getName()
            + ": " + id + " (" + Math.round(change.before().progressFraction() * 100) + " %) -> " + after.getId() + ".");
        plugin.getMessages().sendMessage(sender, "admin.replacequest.success",
            "%player%", online.getName(), "%quest%", id, "%new_quest%", after.getId());
        plugin.getMessages().sendPlayerMessage(online, "jobs.quest_replaced",
            "%job_type%", plugin.getConfigManager().plainText(after.getJobType().getDisplayName()), "%job_name%", newName);
        plugin.getMenuManager().refreshJobsMenu(online);
    }

    /** Quêtes du jour d'un joueur connecté refaites tout de suite. Thread principal. */
    private void renewOnline(CommandSender sender, Player player) {
        org.Cry_Legende.sHJobs.data.PlayerCache cache = plugin.getPlayerCache();
        org.Cry_Legende.sHJobs.data.PlayerData data = cache.getPlayerData(player.getUniqueId());
        if (data == null || !cache.isPlayerDataFullyLoaded(player.getUniqueId())) {
            plugin.getMessages().sendMessage(sender, "admin.resetdaily.busy", "%player%", player.getName());
            return;
        }
        cache.renewDailyJobs(data);
        plugin.getLogger().info("Daily jobs of " + player.getName() + " (" + player.getUniqueId() + ") renewed by " + sender.getName() + ".");
        plugin.getMessages().sendMessage(sender, "admin.resetdaily.success_online", "%player%", player.getName());
    }

    private static UUID parseUuid(String text) {
        if (text.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // --- RESETLIMITS Sub-command ---
    /**
     * /shjobs resetlimits <joueur> [id_article] : remet à zéro les limites du jour de la boutique (achats et reventes)
     * d'un joueur, pour tous les articles ou pour un seul.
     */
    private void handleResetLimitsCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2 || args.length > 3) {
            plugin.getMessages().sendMessage(sender, "admin.resetlimits.usage", "%label%", label);
            return;
        }
        String itemId = args.length > 2 ? args[2] : null;
        if (itemId != null && plugin.getShopManager().getShopItemTemplate(itemId).isEmpty()) {
            plugin.getMessages().sendMessage(sender, "common.invalid_shop_item_id", "%id%", itemId);
            return;
        }
        OfflinePlayer target = joueur(args[1]);
        String targetName = target.getName() != null ? target.getName() : args[1];
        plugin.getDailyLimits().reset(target.getUniqueId(), itemId).whenCompleteAsync((cleared, error) -> {
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Remise à zéro des limites impossible pour " + targetName, error);
                plugin.getMessages().sendMessage(sender, "admin.resetlimits.failure", "%player%", targetName);
                return;
            }
            if (cleared == 0) {
                plugin.getMessages().sendMessage(sender, "admin.resetlimits.nothing", "%player%", targetName);
                return;
            }
            if (itemId == null) {
                plugin.getMessages().sendMessage(sender, "admin.resetlimits.success_all",
                    "%player%", targetName, "%count%", String.valueOf(cleared));
            } else {
                plugin.getMessages().sendMessage(sender, "admin.resetlimits.success_item",
                    "%player%", targetName, "%item_id%", itemId);
            }
            // Boutique ouverte : les compteurs affichés sont ceux d'avant
            Player online = target.getPlayer();
            if (online != null) {
                plugin.getMenuManager().refreshShopMenu(online);
            }
        }, runnable -> Bukkit.getScheduler().runTask(plugin, runnable));
    }

    // --- LIST Sub-command ---
    private void handleListCommand(CommandSender sender, String label, String[] args) {
        String mode = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (mode) {
            case "" -> {
                plugin.getMessages().sendMessage(sender, "admin.list.header",
                    "%time%", TimeUtil.formatDuration(plugin.getConfigManager().getDailyResetTime()));
                sendRotation(sender, "admin.list.job_line", plugin.getJobManager().getCurrentDailyJobTemplateIds(),
                    id -> plugin.getJobManager().getJobTemplate(id).map(JobTemplate::getDisplayName).orElse(null));
                sendRotation(sender, "admin.list.shop_line", plugin.getShopManager().getCurrentDailyShopItemIds(),
                    id -> plugin.getShopManager().getShopItemTemplate(id).map(ShopItem::getDisplayName).orElse(null));
            }
            case "jobs" -> sendIds(sender, "admin.list.jobs_header", plugin.getJobManager().getAllJobTemplates().stream()
                .map(JobTemplate::getId).sorted().collect(Collectors.toList()));
            case "shop" -> sendIds(sender, "admin.list.shop_header", plugin.getShopManager().getAllShopItemTemplates().stream()
                .map(ShopItem::getId).sorted().collect(Collectors.toList()));
            default -> plugin.getMessages().sendMessage(sender, "admin.list.usage", "%label%", label);
        }
    }

    private void sendRotation(CommandSender sender, String lineKey, List<String> ids, Function<String, String> nameOf) {
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            String name = id == null ? null : nameOf.apply(id);
            plugin.getMessages().sendMessage(sender, lineKey,
                "%slot%", String.valueOf(i + 1),
                "%id%", id == null ? plugin.getMessages().getMessage("admin.list.empty", false) : id,
                "%name%", name == null ? "" : plugin.getConfigManager().plainText(name));
        }
    }

    /** Une en-tête avec le nombre d'ids, puis les ids par lignes de huit. */
    private void sendIds(CommandSender sender, String headerKey, List<String> ids) {
        plugin.getMessages().sendMessage(sender, headerKey, "%count%", String.valueOf(ids.size()));
        for (int i = 0; i < ids.size(); i += 8) {
            plugin.getMessages().sendMessage(sender, "admin.list.ids_line",
                "%ids%", String.join(plugin.getMessages().getRawMessage("admin.list.ids_separator"), ids.subList(i, Math.min(ids.size(), i + 8))));
        }
    }

    private void handleCustomItemCommand(CommandSender sender, String label, String[] args) {
        // Usage: /shjobs customitem <save <id>|list|give <id> [joueur]>
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "save" -> {
                if (!sender.hasPermission(PERM + "customitem.save")) {
                    plugin.getMessages().sendMessage(sender, "common.no_permission");
                } else if (!(sender instanceof Player player)) {
                    plugin.getMessages().sendMessage(sender, "common.player_only");
                } else if (args.length < 3) {
                    plugin.getMessages().sendMessage(sender, "admin.customitem.usage", "%label%", label);
                } else {
                    saveCustomItem(player, args[2]);
                }
            }
            case "list" -> {
                if (!sender.hasPermission(PERM + "customitem.list")) {
                    plugin.getMessages().sendMessage(sender, "common.no_permission");
                    return;
                }
                List<String> ids = plugin.getCustomItemManager().getItemIds();
                plugin.getMessages().sendMessage(sender, "admin.customitem.list.header", "%count%", String.valueOf(ids.size()));
                for (int i = 0; i < ids.size(); i += 8) {
                    plugin.getMessages().sendMessage(sender, "admin.list.ids_line",
                        "%ids%", String.join(plugin.getMessages().getRawMessage("admin.list.ids_separator"), ids.subList(i, Math.min(ids.size(), i + 8))));
                }
            }
            case "give" -> {
                if (!sender.hasPermission(PERM + "customitem.give")) {
                    plugin.getMessages().sendMessage(sender, "common.no_permission");
                } else {
                    giveCustomItem(sender, label, args);
                }
            }
            default -> plugin.getMessages().sendMessage(sender, "admin.customitem.usage", "%label%", label);
        }
    }

    private void saveCustomItem(Player player, String itemId) {
        ItemStack itemInHand = player.getInventory().getItemInMainHand();

        if (itemInHand == null || itemInHand.getType().isAir()) {
            plugin.getMessages().sendMessage(player, "admin.customitem.no_item_in_hand");
            return;
        }

        if (plugin.getCustomItemManager().saveItem(itemId, itemInHand)) {
            plugin.getMessages().sendMessage(player, "admin.customitem.save_success", "%id%", itemId);
        } else {
            plugin.getMessages().sendMessage(player, "admin.customitem.save_failure", "%id%", itemId);
        }
    }

    /** /shjobs customitem give <id> [joueur] : une copie de l'objet enregistré, à soi ou au joueur connecté nommé. */
    private void giveCustomItem(CommandSender sender, String label, String[] args) {
        if (args.length < 3) {
            plugin.getMessages().sendMessage(sender, "admin.customitem.usage", "%label%", label);
            return;
        }
        Player target;
        if (args.length > 3) {
            target = Bukkit.getPlayerExact(args[3]);
            if (target == null) {
                plugin.getMessages().sendMessage(sender, "admin.customitem.give.player_offline", "%player%", args[3]);
                return;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            plugin.getMessages().sendMessage(sender, "admin.customitem.give.player_required");
            return;
        }
        Optional<ItemStack> item = plugin.getCustomItemManager().getItem(args[2]);
        if (item.isEmpty()) {
            plugin.getMessages().sendMessage(sender, "admin.customitem.give.unknown", "%id%", args[2]);
            return;
        }
        Dons.donner(target, item.get());
        plugin.getMessages().sendMessage(sender, "admin.customitem.give.success", "%id%", args[2], "%player%", target.getName());
    }


    // --- EXP Sub-commands ---
    private void handleExpCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 5) {
            plugin.getMessages().sendMessage(sender, "admin.exp.usage", "%label%", label);
            return;
        }
        String action = args[1].toLowerCase();
        if (!isGiveRemoveSet(action)) {
            plugin.getMessages().sendMessage(sender, "admin.exp.usage", "%label%", label);
            return;
        }
        if (!sender.hasPermission(PERM + "exp." + action)) {
            plugin.getMessages().sendMessage(sender, "common.no_permission");
            return;
        }
        OfflinePlayer target = joueur(args[2]);
        Optional<JobType> jobTypeOpt = JobType.fromString(args[3]);
        long amount;

        if (!jobTypeOpt.isPresent()) {
            plugin.getMessages().sendMessage(sender, "common.invalid_job_type", "%type%", args[3]);
            return;
        }
        try {
            amount = Long.parseLong(args[4]);
            if (amount < 0) throw new NumberFormatException("Amount cannot be negative.");
        } catch (NumberFormatException e) {
            plugin.getMessages().sendMessage(sender, "common.invalid_amount", "%amount%", args[4]);
            return;
        }

        JobType jobType = jobTypeOpt.get();
        String targetName = nameOf(target, args[2]);
        int[] levelBefore = new int[1];
        plugin.getPlayerCache().modify(target.getUniqueId(), true, data -> {
            levelBefore[0] = data.getLevel(jobType);
            switch (action) {
                case "give" -> data.addExperience(jobType, amount);
                case "remove" -> data.removeExperience(jobType, amount);
                default -> data.setExperience(jobType, amount);
            }
            return true;
        }, change -> {
            if (change.data() == null) {
                plugin.getMessages().sendMessage(sender, "common.player_not_found_or_data_error", "%player%", targetName);
                return;
            }
            plugin.getMessages().sendMessage(sender, "admin.exp." + action + ".success",
                "%player%", targetName, "%amount%", String.valueOf(amount), "%job_type%", jobType.getDisplayName());
            Player onlineTarget = target.getPlayer();
            if (onlineTarget != null) {
                plugin.getMessages().sendPlayerMessage(onlineTarget, "player.exp_changed_by_admin",
                    "%job_type%", jobType.getDisplayName(), "%action%", action);
                giveLevelRewards(onlineTarget, change, jobType, levelBefore[0]);
            }
        });
    }

    // --- LEVEL Sub-commands ---
    private void handleLevelCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 5 || !args[1].equalsIgnoreCase("set")) {
            plugin.getMessages().sendMessage(sender, "admin.level.usage", "%label%", label);
            return;
        }
        if (!sender.hasPermission(PERM + "level.set")) {
            plugin.getMessages().sendMessage(sender, "common.no_permission");
            return;
        }

        OfflinePlayer target = joueur(args[2]);
        Optional<JobType> jobTypeOpt = JobType.fromString(args[3]);
        int level;

        if (!jobTypeOpt.isPresent()) {
            plugin.getMessages().sendMessage(sender, "common.invalid_job_type", "%type%", args[3]);
            return;
        }
        try {
            level = Integer.parseInt(args[4]);
            if (level < 1) throw new NumberFormatException("Level must be at least 1.");
        } catch (NumberFormatException e) {
            plugin.getMessages().sendMessage(sender, "common.invalid_level_format", "%level%", args[4]);
            return;
        }

        JobType jobType = jobTypeOpt.get();
        if (level > jobType.getMaxLevel()) {
            plugin.getMessages().sendMessage(sender, "admin.level.set.too_high", "%level%", String.valueOf(level), "%max_level%", String.valueOf(jobType.getMaxLevel()));
            level = jobType.getMaxLevel();
        }
        final int finalLevel = level;
        String targetName = nameOf(target, args[2]);
        int[] levelBefore = new int[1];
        plugin.getPlayerCache().modify(target.getUniqueId(), true, data -> {
            levelBefore[0] = data.getLevel(jobType);
            data.setLevel(jobType, finalLevel);
            return true;
        }, change -> {
            if (change.data() == null) {
                plugin.getMessages().sendMessage(sender, "common.player_not_found_or_data_error", "%player%", targetName);
                return;
            }
            plugin.getMessages().sendMessage(sender, "admin.level.set.success",
                "%player%", targetName, "%level%", String.valueOf(finalLevel), "%job_type%", jobType.getDisplayName());
            Player onlineTarget = target.getPlayer();
            if (onlineTarget != null) {
                plugin.getMessages().sendPlayerMessage(onlineTarget, "player.level_changed_by_admin",
                    "%job_type%", jobType.getDisplayName(), "%level%", String.valueOf(finalLevel));
                giveLevelRewards(onlineTarget, change, jobType, levelBefore[0]);
            }
        });
    }

    /**
     * Récompenses de palier (level_rewards) des niveaux qu'une commande vient de faire franchir à un joueur connecté.
     * Un joueur hors ligne n'en reçoit pas (elles ne sont pas rétroactives).
     */
    private void giveLevelRewards(Player onlineTarget, StorageManager.OfflineChange change, JobType jobType, int levelBefore) {
        if (change.result() == StorageManager.OfflineResult.SAVED && onlineTarget.isOnline()) {
            plugin.getJobManager().giveLevelRewards(onlineTarget, jobType, levelBefore, change.data().getLevel(jobType));
        }
    }

    // --- POINTS Sub-commands ---
    private void handlePointsCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 4) {
            plugin.getMessages().sendMessage(sender, "admin.points.usage", "%label%", label);
            return;
        }
        String action = args[1].toLowerCase();
        if (!isGiveRemoveSet(action)) {
            plugin.getMessages().sendMessage(sender, "admin.points.usage", "%label%", label);
            return;
        }
        if (!sender.hasPermission(PERM + "points." + action)) {
            plugin.getMessages().sendMessage(sender, "common.no_permission");
            return;
        }
        OfflinePlayer target = joueur(args[2]);
        long amount;

        try {
            amount = Long.parseLong(args[3]);
            if (amount < 0) throw new NumberFormatException("Amount cannot be negative for give/set.");
        } catch (NumberFormatException e) {
            plugin.getMessages().sendMessage(sender, "common.invalid_amount", "%amount%", args[3]);
            return;
        }

        String targetName = nameOf(target, args[2]);
        plugin.getPlayerCache().modify(target.getUniqueId(), true, data -> switch (action) {
            case "give" -> {
                data.addJobPoints(amount);
                yield true;
            }
            case "remove" -> data.removeJobPoints(amount);
            default -> {
                data.setJobPoints(amount);
                yield true;
            }
        }, change -> {
            if (change.data() == null) {
                plugin.getMessages().sendMessage(sender, "common.player_not_found_or_data_error", "%player%", targetName);
                return;
            }
            Player onlineTarget = target.getPlayer();
            if (action.equals("remove") && change.result() == StorageManager.OfflineResult.UNCHANGED) {
                plugin.getMessages().sendMessage(sender, "admin.points.remove.not_enough", "%player%", targetName);
            } else {
                plugin.getMessages().sendMessage(sender, "admin.points." + action + ".success",
                    "%player%", targetName, "%amount%", String.valueOf(amount));
                // Le joueur voit son gain, comme pour un gain de quête (récompenses de box, quêtes, parkours...)
                if (action.equals("give") && onlineTarget != null && amount > 0 && onlineTarget != sender) {
                    plugin.getMessages().sendPlayerMessage(onlineTarget, "admin.points.give.received", "%amount%", String.valueOf(amount));
                }
            }
            if (onlineTarget != null) {
                plugin.getMessages().sendPlayerMessage(onlineTarget, "player.points_changed_by_admin", "%action%", action);
            }
        });
    }

    /**
     * Joueur désigné par un pseudo tapé. Les UUID hors ligne dépendent des majuscules : joueur connecté à ce nom, sinon
     * joueur déjà venu (majuscules ignorées dans les deux cas), sinon le nom tel qu'il est tapé.
     */
    @SuppressWarnings("deprecation")
    static OfflinePlayer joueur(String nom) {
        return premier(nom, Bukkit::getPlayerExact, Bukkit::getOfflinePlayerIfCached, Bukkit::getOfflinePlayer);
    }

    /** Première source qui connaît le nom ; la dernière répond toujours. */
    static <T> T premier(String nom, Function<String, ? extends T> connecte, Function<String, ? extends T> dejaVenu,
                         Function<String, ? extends T> tape) {
        T joueur = connecte.apply(nom);
        if (joueur == null) joueur = dejaVenu.apply(nom);
        return joueur != null ? joueur : tape.apply(nom);
    }

    // --- PLAYERINFO Sub-command ---
    private void handlePlayerInfoCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            plugin.getMessages().sendMessage(sender, "admin.playerinfo.usage", "%label%", label);
            return;
        }

        OfflinePlayer target = joueur(args[1]);
        String targetName = nameOf(target, args[1]);
        PlayerData loaded = plugin.getPlayerCache().getPlayerData(target.getUniqueId());
        CompletableFuture<PlayerData> read = loaded != null ? CompletableFuture.completedFuture(loaded)
            : plugin.getStorageManager().loadPlayerData(target.getUniqueId());
        read.whenCompleteAsync((playerData, error) -> {
            if (error != null || playerData == null) {
                plugin.getMessages().sendMessage(sender, "common.player_not_found_or_data_error", "%player%", targetName);
                return;
            }
            plugin.getMessages().sendMessage(sender, "admin.playerinfo.header", "%player%", targetName);
            plugin.getMessages().sendMessage(sender, "admin.playerinfo.points", "%points%", String.valueOf(playerData.getJobPoints()));
            for (JobType jobType : JobType.values()) {
                int currentLevel = playerData.getLevel(jobType);
                String progressExp = currentLevel >= jobType.getMaxLevel() ? "MAX"
                    : playerData.getCurrentLevelProgressExp(jobType) + "/" + jobType.getExpForLevel(currentLevel + 1);
                plugin.getMessages().sendMessage(sender, "admin.playerinfo.job_entry",
                    "%job_type%", jobType.getDisplayName(),
                    "%level%", String.valueOf(currentLevel),
                    "%exp%", String.valueOf(playerData.getExperience(jobType)),
                    "%exp_progress%", progressExp);
            }
            // Quêtes du jour du joueur, métier par métier (lues en mémoire ou en base)
            for (int i = 0; i < JobType.values().length; i++) {
                for (org.Cry_Legende.sHJobs.jobs.DailyJob quest : plugin.getJobManager().questsForSlot(playerData, i)) {
                    String progress = quest.getTemplate().getObjectives().stream()
                        .map(obj -> quest.getProgress(obj.getId()) + "/" + quest.getRequired(obj))
                        .collect(Collectors.joining(" "));
                    plugin.getMessages().sendMessage(sender, quest.isCompleted() ? "admin.playerinfo.quest_done" : "admin.playerinfo.quest_entry",
                        "%job_type%", JobType.values()[i].getDisplayName(),
                        "%id%", quest.getTemplate().getId(),
                        "%name%", plugin.getConfigManager().plainText(quest.getTemplate().getDisplayName()),
                        "%progress%", progress,
                        "%changed%", quest.isChanged() ? plugin.getMessages().getMessage("admin.playerinfo.quest_changed_mark", false) : "");
                }
            }
            plugin.getMessages().sendMessage(sender, "admin.playerinfo.footer");
        }, runnable -> Bukkit.getScheduler().runTask(plugin, runnable));
    }

    /** Pseudo d'un joueur pour les messages : celui du serveur, sinon celui tapé. */
    private static String nameOf(OfflinePlayer target, String typed) {
        return target.getName() != null ? target.getName() : typed;
    }

    // --- JOB MANAGEMENT Sub-command ---
    private void handleJobManagementCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("change")) {
            plugin.getMessages().sendMessage(sender, "admin.job_change.usage", "%label%", label);
            return;
        }

        int slot;
        try {
            slot = Integer.parseInt(args[2]);
            if (slot < 1 || slot > 6) throw new NumberFormatException("Slot must be between 1 and 6.");
        } catch (NumberFormatException e) {
            plugin.getMessages().sendMessage(sender, "common.invalid_slot", "%slot%", args[2]);
            return;
        }

        String templateId = (args.length > 3) ? args[3] : null;

        if (templateId != null && plugin.getJobManager().getJobTemplate(templateId).isEmpty()) {
            plugin.getMessages().sendMessage(sender, "common.invalid_job_template_id", "%id%", templateId);
            return;
        }

        if (plugin.getJobManager().isPerPlayerDraw()) {
            plugin.getMessages().sendMessage(sender, "admin.job_change.per_player", "%label%", label);
            return;
        }
        if (plugin.getJobManager().changeDailyJob(slot - 1, templateId)) {
            plugin.getMessages().sendMessage(sender, "admin.job_change.success",
                "%slot%", String.valueOf(slot),
                "%template_id%", (templateId != null ? templateId : plugin.getMessages().getMessage("common.random", false)));
        } else {
            plugin.getMessages().sendMessage(sender, "admin.job_change.failure", "%slot%", String.valueOf(slot));
        }
    }

    // --- SHOP ITEM MANAGEMENT Sub-command ---
    private void handleShopItemManagementCommand(CommandSender sender, String label, String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("change")) {
            plugin.getMessages().sendMessage(sender, "admin.shopitem_change.usage", "%label%", label);
            return;
        }

        int slot;
        try {
            slot = Integer.parseInt(args[2]);
            if (slot < 1 || slot > 6) throw new NumberFormatException("Slot must be between 1 and 6.");
        } catch (NumberFormatException e) {
            plugin.getMessages().sendMessage(sender, "common.invalid_slot_shop", "%slot%", args[2]);
            return;
        }

        String itemId = (args.length > 3) ? args[3] : null;

        if (itemId != null && plugin.getShopManager().getShopItemTemplate(itemId).isEmpty()) {
            plugin.getMessages().sendMessage(sender, "common.invalid_shop_item_id", "%id%", itemId);
            return;
        }

        if (plugin.getShopManager().changeShopItem(slot - 1, itemId)) {
            plugin.getMessages().sendMessage(sender, "admin.shopitem_change.success",
                "%slot%", String.valueOf(slot),
                "%item_id%", (itemId != null ? itemId : plugin.getMessages().getMessage("common.random", false)));
        } else {
            plugin.getMessages().sendMessage(sender, "admin.shopitem_change.failure", "%slot%", String.valueOf(slot));
        }
    }
}
