package org.Cry_Legende.sHJobs.data;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.config.ConfigManager;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobTemplate;
import org.Cry_Legende.sHJobs.jobs.JobType;
import org.Cry_Legende.sHJobs.jobs.LeaderboardEntry;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Base des joueurs : SQLite ({@code database/shjobs_data.db}) ou MySQL ({@code database.mysql}). Mêmes tables et mêmes
 * lignes pour les deux ; seules la connexion et l'écriture « insérer ou mettre à jour » changent.
 * <p>
 * Toutes les opérations passent par un seul fil, dans l'ordre où elles sont demandées : la lecture d'un joueur qui
 * revient tout de suite passe toujours après l'écriture de son départ. Rien ne bloque le fil principal ni les fils de
 * région.
 */
public final class SqlStorage implements StorageManager {

    /** Une opération sur la base, exécutée sur son fil. */
    @FunctionalInterface
    private interface SqlTask<T> {
        T run(Connection connection) throws SQLException;
    }

    /** Colonne daily_job_json : {"objectiveProgress":{...},"completed":false[,"scale":1.5][,"day":"2026-12-05"]}. */
    static final class DailyJobRow {
        Map<String, Integer> objectiveProgress;
        boolean completed;
        // Multiplicateur de palier (absent des lignes écrites avant la 1.3 : null = 1)
        Double scale;
        // Jour de la rotation de la quête, AAAA-MM-JJ (absent des lignes écrites avant la 1.7.1 : null)
        String day;
        // Tirage par joueur (2.2) : place dans le métier, quête tirée d'origine, changement fait par le joueur
        Integer order;
        String drawn;
        Boolean changed;
    }

    private static final Gson GSON = new Gson();

    private final SHJobs plugin;
    private final boolean sqliteDialect;
    private final File sqliteFile;
    private final DataSource dataSource;
    private final boolean ownsPool;
    private Connection sqlite;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SHJobs-Base");
        thread.setDaemon(true);
        return thread;
    });

    private SqlStorage(SHJobs plugin, boolean sqliteDialect, File sqliteFile, DataSource dataSource, boolean ownsPool) {
        this.plugin = plugin;
        this.sqliteDialect = sqliteDialect;
        this.sqliteFile = sqliteFile;
        this.dataSource = dataSource;
        this.ownsPool = ownsPool;
    }

    /** Fichier SQLite du serveur. */
    public static SqlStorage sqlite(SHJobs plugin, File file) {
        return new SqlStorage(plugin, true, file, null, false);
    }

    /** Base MySQL de database.mysql, avec son propre pool de connexions. */
    public static SqlStorage mysql(SHJobs plugin) {
        ConfigManager cfg = plugin.getConfigManager();
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("SHJobs");
        hikari.setJdbcUrl("jdbc:mysql://" + cfg.getMysqlHost() + ":" + cfg.getMysqlPort() + "/" + cfg.getMysqlDatabase() + "?useSSL=" + cfg.mysqlUseSSL());
        hikari.setUsername(cfg.getMysqlUsername());
        hikari.setPassword(cfg.getMysqlPassword());
        hikari.addDataSourceProperty("cachePrepStmts", "true");
        hikari.addDataSourceProperty("prepStmtCacheSize", "250");
        hikari.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
        hikari.addDataSourceProperty("useServerPrepStmts", "true");
        hikari.addDataSourceProperty("rewriteBatchedStatements", "true");
        hikari.addDataSourceProperty("cacheResultSetMetadata", "true");
        hikari.addDataSourceProperty("maintainTimeStats", "false");
        // Un seul fil s'en sert : deux connexions suffisent (la seconde pour une reconnexion)
        hikari.setMaximumPoolSize(2);
        hikari.setMinimumIdle(1);
        hikari.setMaxLifetime(1_800_000);
        return new SqlStorage(plugin, false, null, new HikariDataSource(hikari), true);
    }

    // ------------------------------------------------------------------ ouverture et fermeture

    @Override
    public void init() throws SQLException {
        if (sqliteDialect) {
            File folder = sqliteFile.getParentFile();
            if (folder != null && !folder.isDirectory() && !folder.mkdirs()) {
                throw new SQLException("Could not create database directory " + folder);
            }
            sqlite = DriverManager.getConnection("jdbc:sqlite:" + sqliteFile.getAbsolutePath());
        }
        Connection c = connection();
        try (Statement st = c.createStatement()) {
            for (String[] table : tables()) {
                st.execute(table[1]);
            }
        } finally {
            release(c);
        }
        // Index du classement (rang et top 10 sans parcourir toute la table) : sa création parcourt la table une fois,
        // elle se fait sur le fil de la base
        submit(conn -> {
            createRankIndex(conn);
            return null;
        }).exceptionally(error -> {
            plugin.getLogger().log(Level.FINE, "Leaderboard index not created", error);
            return null;
        });
    }

    private String[][] tables() {
        if (sqliteDialect) {
            return new String[][]{
                {"shjobs_player_data", "CREATE TABLE IF NOT EXISTS shjobs_player_data (uuid VARCHAR(36) PRIMARY KEY NOT NULL,"
                    + "job_points BIGINT NOT NULL DEFAULT 0);"},
                {"shjobs_player_jobs", "CREATE TABLE IF NOT EXISTS shjobs_player_jobs (player_uuid VARCHAR(36) NOT NULL,"
                    + "job_type VARCHAR(32) NOT NULL,experience BIGINT NOT NULL DEFAULT 0,level INT NOT NULL DEFAULT 1,"
                    + "PRIMARY KEY (player_uuid, job_type),FOREIGN KEY (player_uuid) REFERENCES shjobs_player_data(uuid) ON DELETE CASCADE);"},
                {"shjobs_player_daily_jobs", "CREATE TABLE IF NOT EXISTS shjobs_player_daily_jobs (player_uuid VARCHAR(36) NOT NULL,"
                    + "job_template_id VARCHAR(255) NOT NULL,daily_job_json TEXT NOT NULL,PRIMARY KEY (player_uuid, job_template_id),"
                    + "FOREIGN KEY (player_uuid) REFERENCES shjobs_player_data(uuid) ON DELETE CASCADE);"}
            };
        }
        return new String[][]{
            {"shjobs_player_data", "CREATE TABLE IF NOT EXISTS `shjobs_player_data` (`uuid` VARCHAR(36) NOT NULL,"
                + "`job_points` BIGINT NOT NULL DEFAULT 0,PRIMARY KEY (`uuid`)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;"},
            {"shjobs_player_jobs", "CREATE TABLE IF NOT EXISTS `shjobs_player_jobs` (`player_uuid` VARCHAR(36) NOT NULL,"
                + "`job_type` VARCHAR(32) NOT NULL,`experience` BIGINT NOT NULL DEFAULT 0,`level` INT NOT NULL DEFAULT 1,"
                + "PRIMARY KEY (`player_uuid`, `job_type`),CONSTRAINT `fk_player_jobs_uuid` FOREIGN KEY (`player_uuid`) "
                + "REFERENCES `shjobs_player_data`(`uuid`) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;"},
            {"shjobs_player_daily_jobs", "CREATE TABLE IF NOT EXISTS `shjobs_player_daily_jobs` (`player_uuid` VARCHAR(36) NOT NULL,"
                + "`job_template_id` VARCHAR(255) NOT NULL,`daily_job_json` TEXT NOT NULL,PRIMARY KEY (`player_uuid`, `job_template_id`),"
                + "CONSTRAINT `fk_player_daily_jobs_uuid` FOREIGN KEY (`player_uuid`) REFERENCES `shjobs_player_data`(`uuid`) "
                + "ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;"}
        };
    }

    private void createRankIndex(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            if (sqliteDialect) {
                st.execute("CREATE INDEX IF NOT EXISTS shjobs_rank ON shjobs_player_jobs (job_type, level, experience)");
                return;
            }
            try (ResultSet rs = st.executeQuery("SHOW INDEX FROM `shjobs_player_jobs` WHERE Key_name = 'shjobs_rank'")) {
                if (rs.next()) {
                    return;
                }
            }
            st.execute("CREATE INDEX `shjobs_rank` ON `shjobs_player_jobs` (`job_type`, `level`, `experience`)");
        }
    }

    @Override
    public void close() throws SQLException {
        executor.shutdown();
        try {
            // laisse finir les écritures en cours avant de fermer la base
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Database operations still running after 10 s, closing anyway.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (sqlite != null && !sqlite.isClosed()) {
            sqlite.close();
        }
        if (ownsPool && dataSource instanceof HikariDataSource pool && !pool.isClosed()) {
            pool.close();
        }
    }

    // SQLite : une seule connexion, gardée ouverte (seul le fil de la base s'en sert) ; sinon une connexion du pool
    private Connection connection() throws SQLException {
        return sqliteDialect ? sqlite : dataSource.getConnection();
    }

    private void release(Connection c) throws SQLException {
        if (!sqliteDialect) {
            c.close();
        }
    }

    /** Exécute une opération sur le fil de la base, après celles déjà demandées. */
    private <T> CompletableFuture<T> submit(SqlTask<T> task) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Connection c = connection();
                try {
                    return task.run(c);
                } finally {
                    release(c);
                }
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor);
    }

    // ------------------------------------------------------------------ joueurs

    @Override
    public CompletableFuture<PlayerData> loadPlayerData(UUID playerUUID) {
        return submit(c -> read(c, playerUUID));
    }

    @Override
    public CompletableFuture<Void> savePlayerData(PlayerData playerData) {
        return savePlayersData(List.of(playerData));
    }

    @Override
    public CompletableFuture<Void> savePlayersData(Collection<PlayerData> players) {
        if (players.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<PlayerData> batch = List.copyOf(players);
        return submit(c -> {
            write(c, batch);
            return null;
        });
    }

    @Override
    public CompletableFuture<OfflineChange> modifyOffline(UUID playerUUID, BooleanSupplier inMemory, boolean create, Predicate<PlayerData> change) {
        return submit(c -> {
            if (inMemory.getAsBoolean()) {
                return new OfflineChange(OfflineResult.IN_MEMORY, null);
            }
            PlayerData data = read(c, playerUUID);
            if (data == null) {
                if (!create) {
                    return new OfflineChange(OfflineResult.NO_DATA, null);
                }
                data = new PlayerData(playerUUID);
            }
            if (!change.test(data)) {
                return new OfflineChange(OfflineResult.UNCHANGED, data);
            }
            write(c, List.of(data.copyForSave()));
            return new OfflineChange(OfflineResult.SAVED, data);
        });
    }

    /** Lit un joueur (fil de la base) ; null s'il n'a jamais été enregistré. */
    private PlayerData read(Connection c, UUID playerUUID) throws SQLException {
        String id = playerUUID.toString();
        PlayerData data;
        try (PreparedStatement ps = c.prepareStatement("SELECT job_points FROM shjobs_player_data WHERE uuid = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                data = new PlayerData(playerUUID);
                data.setJobPoints(rs.getLong(1));
            }
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT job_type, experience, level FROM shjobs_player_jobs WHERE player_uuid = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    JobType type = JobType.fromString(rs.getString(1)).orElse(null);
                    if (type != null) {
                        data.setRawExperience(type, rs.getLong(2));
                        data.setRawLevel(type, rs.getInt(3));
                    }
                }
            }
        }
        Map<String, DailyJob> jobs = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT job_template_id, daily_job_json FROM shjobs_player_daily_jobs WHERE player_uuid = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String templateId = rs.getString(1);
                    JobTemplate template = plugin.getJobManager().getJobTemplate(templateId).orElse(null);
                    if (template == null) {
                        plugin.getLogger().warning("Could not find JobTemplate with ID '" + templateId + "' for player " + playerUUID + " while loading daily jobs. Skipping.");
                        continue;
                    }
                    DailyJob job = decode(template, rs.getString(2));
                    if (job == null) {
                        plugin.getLogger().warning("Failed to deserialize daily job JSON for player " + playerUUID + ", template " + templateId + ".");
                        continue;
                    }
                    jobs.put(template.getId(), job);
                }
            }
        }
        data.setActiveDailyJobs(jobs);
        data.markSaved();
        return data;
    }

    /** Écrit des joueurs en une transaction (fil de la base). Les quêtes du jour d'un joueur remplacent les anciennes. */
    private void write(Connection c, List<PlayerData> players) throws SQLException {
        boolean autoCommit = c.getAutoCommit();
        c.setAutoCommit(false);
        try (PreparedStatement points = c.prepareStatement(sqliteDialect
                 ? "INSERT INTO shjobs_player_data (uuid, job_points) VALUES (?, ?) ON CONFLICT(uuid) DO UPDATE SET job_points = excluded.job_points"
                 : "INSERT INTO `shjobs_player_data` (`uuid`, `job_points`) VALUES (?, ?) ON DUPLICATE KEY UPDATE `job_points` = VALUES(`job_points`)");
             PreparedStatement jobs = c.prepareStatement(sqliteDialect
                 ? "INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES (?, ?, ?, ?) "
                 + "ON CONFLICT(player_uuid, job_type) DO UPDATE SET experience = excluded.experience, level = excluded.level"
                 : "INSERT INTO `shjobs_player_jobs` (`player_uuid`, `job_type`, `experience`, `level`) VALUES (?, ?, ?, ?) "
                 + "ON DUPLICATE KEY UPDATE `experience` = VALUES(`experience`), `level` = VALUES(`level`)");
             PreparedStatement clear = c.prepareStatement("DELETE FROM shjobs_player_daily_jobs WHERE player_uuid = ?");
             PreparedStatement daily = c.prepareStatement("INSERT INTO shjobs_player_daily_jobs (player_uuid, job_template_id, daily_job_json) VALUES (?, ?, ?)")) {
            int dailyRows = 0;
            for (PlayerData data : players) {
                String id = data.getPlayerUUID().toString();
                points.setString(1, id);
                points.setLong(2, data.getJobPoints());
                points.addBatch();
                for (JobType type : JobType.values()) {
                    jobs.setString(1, id);
                    jobs.setString(2, type.name());
                    jobs.setLong(3, data.getExperience(type));
                    jobs.setInt(4, data.getLevel(type));
                    jobs.addBatch();
                }
                clear.setString(1, id);
                clear.addBatch();
                for (DailyJob job : data.getActiveDailyJobs().values()) {
                    daily.setString(1, id);
                    daily.setString(2, job.getTemplate().getId());
                    daily.setString(3, encode(job));
                    daily.addBatch();
                    dailyRows++;
                }
            }
            points.executeBatch();
            jobs.executeBatch();
            clear.executeBatch();
            if (dailyRows > 0) {
                daily.executeBatch();
            }
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(autoCommit);
        }
    }

    static String encode(DailyJob job) {
        DailyJobRow row = new DailyJobRow();
        row.objectiveProgress = job.getObjectiveProgress();
        row.completed = job.isCompleted();
        row.scale = job.getScale() == 1.0 ? null : job.getScale();
        row.day = job.getDay() != null ? job.getDay().toString() : null;
        row.order = job.getOrder() == 0 ? null : job.getOrder();
        row.drawn = job.getDrawnId().equals(job.getTemplate().getId()) ? null : job.getDrawnId();
        row.changed = job.isChanged() ? Boolean.TRUE : null;
        return GSON.toJson(row);
    }

    /** Quête relue depuis sa ligne ; null si la ligne est illisible. */
    static DailyJob decode(JobTemplate template, String json) {
        DailyJobRow row;
        try {
            row = GSON.fromJson(json, DailyJobRow.class);
        } catch (JsonParseException e) {
            return null;
        }
        if (row == null) {
            return null;
        }
        return new DailyJob(template, row.objectiveProgress, row.completed, row.scale, parseDay(row.day))
            .placed(row.order == null ? 0 : row.order, row.drawn, Boolean.TRUE.equals(row.changed));
    }

    /** Jour lu dans une ligne : null s'il est absent ou illisible (la quête est alors jugée sur son identifiant). */
    static LocalDate parseDay(String day) {
        if (day == null || day.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(day);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ quêtes sans jour

    /**
     * Lignes de quête sans jour : Gson n'écrit pas un champ null, une ligne datée contient toujours {@code "day":"…"}.
     * Un objectif nommé {@code day} garderait la ligne (jamais l'inverse).
     */
    static final String UNDATED_DAILY_JOBS = "daily_job_json NOT LIKE '%\"day\":%'";

    @Override
    public CompletableFuture<Purge> purgeUndatedDailyJobs() {
        return submit(c -> {
            long before = sqliteFile != null ? sqliteFile.length() : -1;
            int deleted;
            try (Statement st = c.createStatement()) {
                deleted = st.executeUpdate("DELETE FROM shjobs_player_daily_jobs WHERE " + UNDATED_DAILY_JOBS);
                if (deleted > 0 && sqliteDialect) {
                    st.execute("VACUUM");
                }
            }
            return new Purge(deleted, before, sqliteFile != null ? sqliteFile.length() : -1);
        });
    }

    // ------------------------------------------------------------------ table des niveaux

    @Override
    public CompletableFuture<Map<UUID, int[]>> loadAllLevels() {
        return submit(c -> {
            JobType[] types = JobType.values();
            Map<UUID, int[]> all = new HashMap<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT player_uuid, job_type, level FROM shjobs_player_jobs")) {
                while (rs.next()) {
                    JobType type = JobType.fromString(rs.getString(2)).orElse(null);
                    UUID uuid = parseUuid(rs.getString(1));
                    if (type == null || uuid == null) {
                        continue;
                    }
                    int[] levels = all.computeIfAbsent(uuid, id -> {
                        int[] fresh = new int[types.length];
                        Arrays.fill(fresh, 1);
                        return fresh;
                    });
                    levels[type.ordinal()] = Math.max(1, rs.getInt(3));
                }
            }
            return all;
        });
    }

    /** UUID lu en base ; null s'il est illisible. */
    private static UUID parseUuid(String text) {
        if (text == null) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ classements

    @Override
    public CompletableFuture<List<LeaderboardEntry>> getTopPlayersForJob(JobType jobType, int limit) {
        return submit(c -> {
            List<LeaderboardEntry> entries = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT player_uuid, level, experience FROM shjobs_player_jobs "
                + "WHERE job_type = ? ORDER BY level DESC, experience DESC LIMIT ?")) {
                ps.setString(1, jobType.name());
                ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    int rank = 1;
                    while (rs.next()) {
                        try {
                            entries.add(new LeaderboardEntry(UUID.fromString(rs.getString(1)), rs.getInt(2), rs.getLong(3), rank++));
                        } catch (IllegalArgumentException e) {
                            plugin.getLogger().warning("Invalid UUID in shjobs_player_jobs: " + rs.getString(1));
                        }
                    }
                }
            }
            return entries;
        });
    }

    /** 1 + le nombre de joueurs devant : deux comptes qui suivent l'index (job_type, level, experience). */
    @Override
    public CompletableFuture<Integer> getPlayerRankForJob(JobType jobType, int playerLevel, long playerExperience) {
        return submit(c -> {
            int ahead = 0;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM shjobs_player_jobs WHERE job_type = ? AND level > ?")) {
                ps.setString(1, jobType.name());
                ps.setInt(2, playerLevel);
                try (ResultSet rs = ps.executeQuery()) {
                    ahead += rs.next() ? rs.getInt(1) : 0;
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM shjobs_player_jobs WHERE job_type = ? AND level = ? AND experience > ?")) {
                ps.setString(1, jobType.name());
                ps.setInt(2, playerLevel);
                ps.setLong(3, playerExperience);
                try (ResultSet rs = ps.executeQuery()) {
                    ahead += rs.next() ? rs.getInt(1) : 0;
                }
            }
            return ahead + 1;
        });
    }
}
