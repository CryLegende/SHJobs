package org.Cry_Legende.sHJobs.listeners;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.data.PlayerData;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobAction;
import org.Cry_Legende.sHJobs.jobs.JobObjective;
import org.Cry_Legende.sHJobs.jobs.PlacedBlocks;
import org.Cry_Legende.sHJobs.utils.StackKills;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.SmithingTrimRecipe;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Une méthode par type d'objectif : ce que le joueur vient de faire fait avancer ses quêtes en cours. */
public class JobProgressListener implements Listener {

    private final SHJobs plugin;

    public JobProgressListener(SHJobs plugin) {
        this.plugin = plugin;
    }

    /** Ajoute {@code amount} aux objectifs de cette action que {@code matches} accepte, dans les quêtes en cours du joueur. */
    private void progress(Player player, JobAction action, Predicate<JobObjective> matches, int amount) {
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(player.getUniqueId());
        if (playerData == null || amount <= 0) {
            return;
        }
        // Verrou du joueur : ses actions arrivent sur plusieurs fils de région, la fin d'une quête paie sous ce verrou
        // et l'écriture en base copie un état cohérent
        synchronized (playerData) {
            for (DailyJob dailyJob : playerData.getActiveDailyJobs().values()) {
                if (dailyJob.isCompleted()) continue;
                for (JobObjective objective : dailyJob.getTemplate().getObjectives()) {
                    if (objective.getAction() != action || !matches.test(objective) || objectiveDone(dailyJob, objective)) continue;
                    // Regardé en dernier : la place d'une quête dans son métier demande de parcourir toutes les autres
                    if (!plugin.getJobManager().isCurrentQuest(playerData, dailyJob)) break; // quête suivante, pas encore ouverte
                    // Une action termine au plus une quête : la liste des quêtes peut changer, on s'arrête là
                    if (plugin.getJobManager().applyProgress(player, playerData, dailyJob, objective, amount)) return;
                }
            }
        }
    }

    private static boolean objectiveDone(DailyJob dailyJob, JobObjective objective) {
        return dailyJob.getProgress(objective.getId()) >= dailyJob.getRequired(objective);
    }

    private boolean hasPendingObjective(Player player, JobAction action) {
        PlayerData playerData = plugin.getPlayerCache().getLoadedData(player.getUniqueId());
        if (playerData == null) {
            return false;
        }
        for (DailyJob dailyJob : playerData.getActiveDailyJobs().values()) {
            if (dailyJob.isCompleted()) continue;
            for (JobObjective objective : dailyJob.getTemplate().getObjectives()) {
                if (objective.getAction() == action && !objectiveDone(dailyJob, objective)
                    && plugin.getJobManager().isCurrentQuest(playerData, dailyJob)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ blocs

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Material material = block.getType();
        // Bloc posé par un joueur (general.placed_blocks_count: false) : la marque part avec lui, la casse ne compte pas
        PlacedBlocks placed = plugin.getJobManager().getPlacedBlocks();
        if (placed.isTracked(material) && placed.consume(block)) {
            return;
        }
        // L'âge n'est lu que si l'objectif l'exige (getBlockData copie l'état du bloc à chaque casse)
        progress(event.getPlayer(), JobAction.BREAK,
            objective -> objective.checkBreakCondition(material, objective.getRequiredAge() == -1 ? -1 : ageOf(block)), 1);
    }

    private static int ageOf(Block block) {
        return block.getBlockData() instanceof Ageable ageable ? ageable.getAge() : -1;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Material material = event.getBlockPlaced().getType();
        progress(event.getPlayer(), JobAction.PLACE, objective -> objective.checkPlaceCondition(material), 1);
    }

    /** STRIP : le jeu change la bûche pour le joueur qui l'écorce, quel que soit le bois et la main qui tient la hache. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStrip(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Material stripped = event.getTo();
        if (isStripped(event.getBlock().getType().name(), stripped.name())) {
            progress(player, JobAction.STRIP, objective -> objective.checkStripCondition(stripped), 1);
        }
    }

    /** Le jeu nomme toujours un bois écorcé d'après le bois d'origine : OAK_LOG devient STRIPPED_OAK_LOG. */
    static boolean isStripped(String before, String after) {
        return after.length() == before.length() + 9 && after.startsWith("STRIPPED_") && after.endsWith(before);
    }

    /** Cueillette au clic droit (baies sucrées, baies lumineuses) : chaque objet cueilli compte. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHarvest(PlayerHarvestBlockEvent event) {
        for (ItemStack harvested : event.getItemsHarvested()) {
            if (!isEmpty(harvested)) {
                Material material = harvested.getType();
                progress(event.getPlayer(), JobAction.HARVEST, objective -> objective.checkHarvestCondition(material), harvested.getAmount());
            }
        }
    }

    // ------------------------------------------------------------------ créatures et pêche

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH && event.getCaught() instanceof Item caught) {
            Material material = caught.getItemStack().getType();
            progress(event.getPlayer(), JobAction.FISH, objective -> objective.checkFishCondition(material), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null || !hasPendingObjective(killer, JobAction.KILL)) {
            return;
        }
        EntityType type = event.getEntityType();
        boolean byProjectile = event.getEntity().getLastDamageCause() instanceof EntityDamageByEntityEvent damage
            && damage.getDamager() instanceof Projectile;
        // Une pile WildStacker tuée d'un coup (Boucher, gros dégâts) compte chacune de ses créatures mortes
        progress(killer, JobAction.KILL, objective -> objective.checkKillCondition(type, byProjectile), StackKills.deaths(event.getEntity()));
    }

    // ------------------------------------------------------------------ fabrication, forge et four

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraftItem(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !CaseResultat.sort(event.getAction(), isEmpty(event.getCursor()))) {
            return;
        }
        ItemStack result = event.getRecipe().getResult();
        if (isEmpty(result)) {
            return;
        }
        int made = result.getAmount();
        if (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            // Maj + clic : autant de fabrications que la grille et l'inventaire le permettent
            int room = CaseResultat.place(player.getInventory().getStorageContents(), result);
            made *= Math.min(craftsIn(event.getInventory().getMatrix()), room / result.getAmount());
        }
        progress(player, JobAction.CRAFT, objective -> objective.checkCraftCondition(result), made);
    }

    /** Fabrications possibles avec cette grille : la plus petite de ses piles. */
    private static int craftsIn(ItemStack[] matrix) {
        int crafts = 0;
        for (ItemStack ingredient : matrix) {
            if (!isEmpty(ingredient)) {
                crafts = crafts == 0 ? ingredient.getAmount() : Math.min(crafts, ingredient.getAmount());
            }
        }
        return crafts;
    }

    /** Table de forgeron : une garniture (TRIM) ou une amélioration en netherite (UPGRADE) récupérée. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSmith(SmithItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !takesResult(event, player)) {
            return;
        }
        Recipe recipe = event.getInventory().getRecipe();
        String kind = recipe instanceof SmithingTrimRecipe ? "TRIM" : recipe instanceof SmithingTransformRecipe ? "UPGRADE" : null;
        if (kind != null) {
            progress(player, JobAction.SMITH, objective -> objective.checkSmithCondition(kind), 1);
        }
    }

    /** Vrai si ce clic sort l'objet de la case de résultat ; Maj + clic sans place dans l'inventaire ne fait rien. */
    private static boolean takesResult(InventoryClickEvent event, Player player) {
        ItemStack result = event.getCurrentItem();
        return !isEmpty(result) && CaseResultat.sort(event.getAction(), isEmpty(event.getCursor()))
            && (event.getAction() != InventoryAction.MOVE_TO_OTHER_INVENTORY
            || CaseResultat.place(player.getInventory().getStorageContents(), result) > 0);
    }

    private final SortiesFour<FurnaceInventory, Player> smelted = new SortiesFour<>();

    /** SMELT : objet pris dans la case de résultat d'un four, d'un haut fourneau ou d'un fumoir. */
    private void onFurnaceClick(InventoryClickEvent event, FurnaceInventory furnace) {
        if (event.getSlotType() != InventoryType.SlotType.RESULT || !(event.getWhoClicked() instanceof Player player)
            || !takesResult(event, player)) {
            return;
        }
        ItemStack content = event.getCurrentItem();
        SortiesFour.Prise<Player> previous = smelted.clic(furnace, player, content.getType(), content.getAmount());
        if (previous != null) {
            countSmelted(previous);
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            ItemStack left = furnace.getResult();
            countSmelted(isEmpty(left) ? smelted.fin(furnace, null, 0) : smelted.fin(furnace, left.getType(), left.getAmount()));
        });
    }

    private void countSmelted(SortiesFour.Prise<Player> taken) {
        if (taken != null) {
            progress(taken.joueur(), JobAction.SMELT, objective -> objective.checkSmeltCondition(taken.objet()), taken.nombre());
        }
    }

    // ------------------------------------------------------------------ alambic
    // Les potions comptent à la fin de l'infusion, pour le dernier joueur à avoir cliqué dans l'alambic

    /** Position d'un alambic, sans référence au monde. */
    private record StandPos(UUID world, int x, int y, int z) {
        static StandPos of(Location location) {
            return new StandPos(location.getWorld().getUID(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
        }
    }

    // Seuls les joueurs qui ont un objectif BREW en cours sont retenus. Lu et écrit par les fils des mondes.
    private final Map<StandPos, UUID> brewers = new ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top instanceof FurnaceInventory furnace) {
            onFurnaceClick(event, furnace);
        } else {
            rememberBrewer(event.getWhoClicked(), top);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        rememberBrewer(event.getWhoClicked(), event.getView().getTopInventory());
    }

    private void rememberBrewer(HumanEntity clicker, Inventory top) {
        if (!(top instanceof BrewerInventory) || !(clicker instanceof Player player) || !hasPendingObjective(player, JobAction.BREW)) {
            return;
        }
        Location location = top.getLocation();
        if (location != null && location.getWorld() != null) {
            brewers.put(StandPos.of(location), player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        if (brewers.isEmpty()) {
            return;
        }
        UUID brewer = brewers.get(StandPos.of(event.getBlock().getLocation()));
        if (brewer == null) {
            return;
        }
        // Au moment de l'événement, l'alambic contient encore les potions de départ
        BrewerInventory before = event.getContents();
        List<ItemStack> results = event.getResults();
        Map<PotionType, Integer> brewed = new HashMap<>();
        for (int slot = 0; slot < 3 && slot < results.size(); slot++) {
            PotionType type = potionTypeOf(results.get(slot));
            // Même type avant et après : la bouteille n'a pas réagi, ou elle est seulement devenue jetable ou persistante
            if (type != null && type != potionTypeOf(before.getItem(slot))) {
                brewed.merge(type, results.get(slot).getAmount(), Integer::sum);
            }
        }
        if (brewed.isEmpty()) {
            return;
        }
        // L'infusion se termine sur le fil du monde de l'alambic, le joueur peut être ailleurs : fil principal
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Player player = plugin.getServer().getPlayer(brewer);
            if (player != null) {
                brewed.forEach((type, amount) -> progress(player, JobAction.BREW, objective -> objective.checkBrewCondition(type), amount));
            }
        });
    }

    private static PotionType potionTypeOf(ItemStack item) {
        return item != null && item.getItemMeta() instanceof PotionMeta meta ? meta.getBasePotionType() : null;
    }

    // ------------------------------------------------------------------ marche

    /** WALK : blocs franchis à l'horizontale (sauter sur place ne compte pas). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        // Appelé à chaque mouvement de chaque joueur : rien à suivre tant qu'aucune quête n'a cet objectif
        if (!plugin.getJobManager().hasWalkObjectives()) {
            return;
        }
        int blocks = crossed(event.getFrom().getBlockX(), event.getFrom().getBlockZ(), event.getTo().getBlockX(), event.getTo().getBlockZ());
        progress(event.getPlayer(), JobAction.WALK, objective -> true, blocks);
    }

    static int crossed(int fromX, int fromZ, int toX, int toZ) {
        return Math.max(Math.abs(toX - fromX), Math.abs(toZ - fromZ));
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir();
    }
}
