package org.Cry_Legende.sHJobs.shop;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.network.SharedDb;
import org.Cry_Legende.sHJobs.network.SharedLimits;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Limites quotidiennes d'achat et de revente de la boutique des métiers, par joueur et par article.
 * <p>
 * Limites lues sur chaque article ({@code purchase_limit_per_day}, {@code sell_limit_per_day}), sinon dans
 * {@code general.default_purchase_limit_per_day} / {@code general.default_sell_limit_per_day} ; 0 = illimité.
 * Une revente compte une « unité » de l'article (ex. redstone_stack = 3 redstone). Les compteurs repartent à zéro
 * avec la rotation quotidienne de la boutique (date {@code last_reset_date}) et sont gardés dans
 * {@code daily_limits.yml} : se reconnecter ou redémarrer le serveur ne les remet pas à zéro.
 * <p>
 * Avec SHNetwork, les compteurs sont en base (table {@code shjobs_daily_limits}) : ceux d'un joueur sont lus à sa
 * connexion et chaque ajout est un incrément atomique, donc changer de serveur ne remet rien à zéro.
 */
public final class DailyLimits {

    public enum Kind {
        BOUGHT("bought"), SOLD("sold");

        final String key;

        Kind(String key) {
            this.key = key;
        }
    }

    private static final long SAVE_DELAY_TICKS = 100L;

    private final SHJobs plugin;
    private final File file;
    private final Map<UUID, Map<String, int[]>> counts = new HashMap<>();
    private String day;
    private boolean saveScheduled;

    // Mode réseau : base partagée et dernière écriture en cours de chaque joueur
    private SharedLimits shared;
    private SharedDb sharedDb;
    private final Map<UUID, CompletableFuture<Void>> writes = new ConcurrentHashMap<>();

    public DailyLimits(SHJobs plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "daily_limits.yml");
        load();
    }

    /** Passe en mode réseau : les compteurs vivent en base, plus dans daily_limits.yml. */
    public void useSharedStore(SharedDb sharedDb) {
        this.sharedDb = sharedDb;
        this.shared = new SharedLimits(sharedDb);
        this.counts.clear();
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        day = yaml.getString("day");
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) {
            return;
        }
        for (String uuidKey : players.getKeys(false)) {
            ConfigurationSection items = players.getConfigurationSection(uuidKey);
            if (items == null) {
                continue;
            }
            try {
                UUID uuid = UUID.fromString(uuidKey);
                Map<String, int[]> perItem = new HashMap<>();
                for (String itemId : items.getKeys(false)) {
                    perItem.put(itemId, new int[]{items.getInt(itemId + ".bought"), items.getInt(itemId + ".sold")});
                }
                counts.put(uuid, perItem);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("daily_limits.yml : UUID invalide ignoré (" + uuidKey + ").");
            }
        }
    }

    /** Nouveau jour de boutique : les compteurs de la veille sont oubliés. */
    private void roll() {
        String today = plugin.getLastResetDate().toString();
        if (!today.equals(day)) {
            counts.clear();
            day = today;
            scheduleSave();
        }
    }

    private static int limit(ShopItem item, Kind kind) {
        return kind == Kind.BOUGHT ? item.getPurchaseLimitPerDay() : item.getSellLimitPerDay();
    }

    public int used(UUID player, String itemId, Kind kind) {
        roll();
        int[] c = counts.getOrDefault(player, Map.of()).get(itemId);
        return c == null ? 0 : c[kind.ordinal()];
    }

    /** Unités encore autorisées aujourd'hui ({@link Integer#MAX_VALUE} si l'article n'a pas de limite). */
    public int remaining(UUID player, ShopItem item, Kind kind) {
        int limit = limit(item, kind);
        if (limit <= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, limit - used(player, item.getId(), kind));
    }

    public void add(UUID player, String itemId, Kind kind, int amount) {
        if (amount <= 0) {
            return;
        }
        roll();
        counts.computeIfAbsent(player, k -> new HashMap<>()).computeIfAbsent(itemId, k -> new int[2])[kind.ordinal()] += amount;
        if (shared != null) {
            write(player, itemId, kind, amount);
            return;
        }
        scheduleSave();
    }

    /**
     * Remet à zéro les compteurs d'achat et de revente du jour d'un joueur, pour un article ({@code itemId}) ou pour
     * tous ({@code itemId} nul). Le futur rend le nombre d'articles remis à zéro ; en mode réseau il se termine une
     * fois la base à jour, après les écritures déjà en cours du joueur.
     */
    public CompletableFuture<Integer> reset(UUID player, String itemId) {
        roll();
        int cleared = 0;
        Map<String, int[]> perItem = counts.get(player);
        if (perItem != null) {
            if (itemId == null) {
                cleared = perItem.size();
                counts.remove(player);
            } else if (perItem.remove(itemId) != null) {
                cleared = 1;
                if (perItem.isEmpty()) {
                    counts.remove(player);
                }
            }
        }
        if (shared == null) {
            if (cleared > 0) {
                scheduleSave();
            }
            return CompletableFuture.completedFuture(cleared);
        }
        String resetDay = day;
        CompletableFuture<Integer> deleted = new CompletableFuture<>();
        CompletableFuture<Void> next = writes.compute(player, (id, previous) -> {
            CompletableFuture<Void> start = previous == null ? CompletableFuture.completedFuture(null) : previous.handle((r, t) -> null);
            CompletableFuture<Integer> rows = start.thenCompose(ignored -> sharedDb.async(() -> shared.reset(resetDay, player, itemId)));
            rows.whenComplete((n, t) -> {
                if (t != null) {
                    deleted.completeExceptionally(t);
                } else {
                    deleted.complete(n);
                }
            });
            return rows.handle((r, t) -> (Void) null);
        });
        next.whenComplete((r, t) -> writes.remove(player, next));
        return deleted;
    }

    /** Mode réseau : incrément en base, les écritures d'un même joueur partent l'une après l'autre. */
    private void write(UUID player, String itemId, Kind kind, int amount) {
        String writeDay = day;
        boolean sold = kind == Kind.SOLD;
        CompletableFuture<Void> next = writes.compute(player, (id, previous) -> {
            CompletableFuture<Void> start = previous == null ? CompletableFuture.completedFuture(null) : previous.handle((r, t) -> null);
            return start.thenCompose(ignored -> sharedDb.async(() -> {
                shared.add(writeDay, player, itemId, sold, amount);
                return (Void) null;
            }));
        });
        next.whenComplete((r, t) -> {
            if (t != null) {
                plugin.getLogger().log(Level.SEVERE, "Limite de la boutique non enregistrée pour " + player + " (" + itemId + ").", t);
            }
            writes.remove(player, next);
        });
    }

    /**
     * Mode réseau : lit en base les compteurs du joueur pour le jour de la boutique. Le futur se termine sur le fil
     * principal, une fois les compteurs en mémoire.
     */
    public CompletableFuture<Void> loadPlayer(UUID player) {
        String queryDay = plugin.getLastResetDate().toString();
        return sharedDb.async(() -> shared.load(queryDay, player)).thenAcceptAsync(perItem -> {
            roll();
            if (queryDay.equals(day)) {
                counts.put(player, perItem);
            }
        }, runnable -> plugin.getServer().getScheduler().runTask(plugin, runnable));
    }

    /** Mode réseau : futur terminé quand toutes les écritures en cours du joueur sont faites. */
    public CompletableFuture<Void> flush(UUID player) {
        CompletableFuture<Void> pending = writes.get(player);
        return pending == null ? CompletableFuture.completedFuture(null) : pending.handle((r, t) -> null);
    }

    /** Mode réseau : oublie les compteurs d'un joueur parti (ils sont en base). Fil principal. */
    public void forget(UUID player) {
        if (shared != null) {
            counts.remove(player);
        }
    }

    /** Mode réseau : attend les écritures en cours de tous les joueurs, au plus {@code timeoutMs} (arrêt du plugin). */
    public void flushAll(long timeoutMs) {
        try {
            CompletableFuture.allOf(writes.values().toArray(new CompletableFuture[0])).handle((r, t) -> null).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            plugin.getLogger().warning("Écritures des limites de la boutique encore en cours à l'arrêt : " + e);
        }
    }

    private void scheduleSave() {
        if (shared != null || saveScheduled || !plugin.isEnabled()) {
            return;
        }
        saveScheduled = true;
        plugin.getServer().getScheduler().runTaskLater(plugin, this::save, SAVE_DELAY_TICKS);
    }

    /** Compteurs pris sur le fil principal, fichier écrit par le fil des fichiers du plugin. */
    private void save() {
        saveScheduled = false;
        String text = fileText();
        if (text != null) {
            plugin.fileWriter().execute(() -> write(text));
        }
    }

    /** Écrit le fichier tout de suite (arrêt du plugin). */
    public void saveNow() {
        saveScheduled = false;
        String text = fileText();
        if (text != null) {
            write(text);
        }
    }

    /** Contenu de daily_limits.yml, null en mode réseau (les compteurs sont en base). Fil principal. */
    private String fileText() {
        if (shared != null) {
            return null;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("day", day);
        for (Map.Entry<UUID, Map<String, int[]>> player : counts.entrySet()) {
            for (Map.Entry<String, int[]> item : player.getValue().entrySet()) {
                String path = "players." + player.getKey() + "." + item.getKey();
                yaml.set(path + "." + Kind.BOUGHT.key, item.getValue()[0]);
                yaml.set(path + "." + Kind.SOLD.key, item.getValue()[1]);
            }
        }
        return yaml.saveToString();
    }

    private void write(String text) {
        try {
            java.nio.file.Files.writeString(file.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Impossible d'enregistrer daily_limits.yml", e);
        }
    }
}
