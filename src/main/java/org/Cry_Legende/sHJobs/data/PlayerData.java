package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.SHJobs;
import org.Cry_Legende.sHJobs.jobs.DailyJob;
import org.Cry_Legende.sHJobs.jobs.JobType;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Données de métier d'un joueur : points, XP et niveau par métier, quêtes du jour.
 * <p>
 * Sur Opale, les actions d'un joueur arrivent sur les fils de région (casse, mort d'un mob), le fil principal
 * (boutique, commandes, récompenses) les modifie aussi, et PlaceholderAPI les lit depuis d'autres fils : chaque accès
 * passe par le verrou de l'objet. La progression des quêtes prend ce même verrou (voir JobProgressListener), si bien que
 * {@link #copyForSave()} rend toujours un état cohérent (jamais les points d'avant un achat avec les quêtes d'après).
 * Toute modification note le joueur « à écrire » : la sauvegarde périodique n'écrit que ceux-là.
 */
public class PlayerData {

    private final UUID playerUUID;
    private final Map<JobType, Long> experience;
    private final Map<JobType, Integer> levels;
    private long jobPoints;
    private final Map<String, DailyJob> activeDailyJobs;
    private boolean dirty;

    public PlayerData(UUID playerUUID) {
        this.playerUUID = playerUUID;
        this.experience = new EnumMap<>(JobType.class);
        this.levels = new EnumMap<>(JobType.class);
        this.jobPoints = 0;
        this.activeDailyJobs = new ConcurrentHashMap<>();

        for (JobType type : JobType.values()) {
            this.experience.put(type, 0L);
            this.levels.put(type, 1);
        }
    }

    public UUID getPlayerUUID() {
        return playerUUID;
    }

    public synchronized long getExperience(JobType jobType) {
        return experience.getOrDefault(jobType, 0L);
    }

    public synchronized void setExperience(JobType jobType, long exp) {
        this.experience.put(jobType, Math.max(0, exp));
        recalculateLevel(jobType);
        dirty = true;
    }

    public synchronized void setRawExperience(JobType jobType, long exp) {
        this.experience.put(jobType, Math.max(0, exp));
        dirty = true;
    }

    public synchronized void addExperience(JobType jobType, long expToAdd) {
        if (expToAdd <= 0) return;
        long current = getExperience(jobType);
        long sum = current + expToAdd;
        this.experience.put(jobType, sum < current ? Long.MAX_VALUE : sum);
        dirty = true;
        checkLevelUp(jobType);
    }

    public synchronized void removeExperience(JobType jobType, long expToRemove) {
        if (expToRemove <= 0) return;
        this.experience.put(jobType, Math.max(0, getExperience(jobType) - expToRemove));
        recalculateLevel(jobType);
        dirty = true;
    }

    public synchronized int getLevel(JobType jobType) {
        return levels.getOrDefault(jobType, 1);
    }

    public synchronized void setLevel(JobType jobType, int level) {
        int newLevel = Math.max(1, Math.min(level, jobType.getMaxLevel()));
        this.levels.put(jobType, newLevel);
        this.experience.put(jobType, getTotalExpRequiredForLevel(jobType, newLevel));
        dirty = true;
    }

    public synchronized void setRawLevel(JobType jobType, int level) {
        this.levels.put(jobType, Math.max(1, Math.min(level, jobType.getMaxLevel())));
        dirty = true;
    }

    /** Niveaux de tous les métiers, indexés par {@link JobType#ordinal()} (copie). */
    public synchronized int[] levelArray() {
        JobType[] types = JobType.values();
        int[] out = new int[types.length];
        for (JobType type : types) {
            out[type.ordinal()] = levels.getOrDefault(type, 1);
        }
        return out;
    }

    /** XP totale pour être au niveau {@code targetLevel} (table cumulée de ConfigManager). */
    public long getTotalExpRequiredForLevel(JobType jobType, int targetLevel) {
        return SHJobs.getInstance().getConfigManager().getTotalExpForLevel(jobType, targetLevel);
    }

    public synchronized long getExpToNextLevel(JobType jobType) {
        int currentLevel = getLevel(jobType);
        if (currentLevel >= jobType.getMaxLevel()) {
            return Long.MAX_VALUE;
        }
        return jobType.getExpForLevel(currentLevel + 1);
    }

    /** XP gagnée dans le niveau en cours ; au niveau maximum, l'XP au-delà de ce niveau. */
    public synchronized long getCurrentLevelProgressExp(JobType jobType) {
        int currentLevel = getLevel(jobType);
        int maxLevel = jobType.getMaxLevel();
        if (currentLevel >= maxLevel) {
            return Math.max(0, getExperience(jobType) - getTotalExpRequiredForLevel(jobType, maxLevel));
        }
        return getExperience(jobType) - getTotalExpRequiredForLevel(jobType, currentLevel);
    }

    /** Le niveau monte autant que l'XP le permet, jamais ne baisse. */
    public synchronized void checkLevelUp(JobType jobType) {
        int target = SHJobs.getInstance().getConfigManager().getLevelForExp(jobType, getExperience(jobType));
        if (target > getLevel(jobType)) {
            this.levels.put(jobType, target);
            dirty = true;
        }
    }

    /** Le niveau devient celui de l'XP (il peut baisser). */
    public synchronized void recalculateLevel(JobType jobType) {
        this.levels.put(jobType, SHJobs.getInstance().getConfigManager().getLevelForExp(jobType, getExperience(jobType)));
        dirty = true;
    }

    public synchronized long getJobPoints() {
        return jobPoints;
    }

    public synchronized void setJobPoints(long points) {
        this.jobPoints = Math.max(0, points);
        dirty = true;
    }

    /** Un total trop grand pour être compté s'arrête au maximum. */
    public synchronized void addJobPoints(long pointsToAdd) {
        if (pointsToAdd <= 0) return;
        long sum = jobPoints + pointsToAdd;
        this.jobPoints = sum < jobPoints ? Long.MAX_VALUE : sum;
        dirty = true;
    }

    /** Vrai si les points ont été pris ; faux, sans rien prendre, s'il n'y en a pas assez ou si le nombre est négatif. */
    public synchronized boolean removeJobPoints(long pointsToRemove) {
        if (pointsToRemove < 0 || jobPoints < pointsToRemove) {
            return false;
        }
        this.jobPoints -= pointsToRemove;
        dirty = true;
        return true;
    }

    /**
     * Quêtes du jour (table concurrente : parcourable depuis n'importe quel fil). Pour la modifier, passer par les
     * méthodes ci-dessous, qui prennent le verrou et notent le joueur à écrire.
     */
    public Map<String, DailyJob> getActiveDailyJobs() {
        return activeDailyJobs;
    }

    public synchronized void setActiveDailyJobs(Map<String, DailyJob> jobs) {
        this.activeDailyJobs.clear();
        if (jobs != null) {
            this.activeDailyJobs.putAll(jobs);
        }
        dirty = true;
    }

    public synchronized void addOrUpdateDailyJob(DailyJob job) {
        if (job != null && job.getTemplate() != null) {
            this.activeDailyJobs.put(job.getTemplate().getId(), job);
            dirty = true;
        }
    }

    public synchronized void removeDailyJob(String templateId) {
        if (this.activeDailyJobs.remove(templateId) != null) {
            dirty = true;
        }
    }

    public synchronized void clearDailyJobs() {
        this.activeDailyJobs.clear();
        dirty = true;
    }

    /** Note le joueur à écrire (progression d'une quête, qui ne passe pas par les méthodes ci-dessus). */
    public synchronized void markDirty() {
        dirty = true;
    }

    public synchronized boolean isDirty() {
        return dirty;
    }

    /** Lu tel quel depuis la base : rien à réécrire. */
    synchronized void markSaved() {
        dirty = false;
    }

    /**
     * Copie détachée et cohérente pour la base, prise sous le verrou ; le joueur n'est plus « à écrire » jusqu'à sa
     * prochaine modification.
     */
    public synchronized PlayerData copyForSave() {
        PlayerData copy = new PlayerData(playerUUID);
        copy.experience.putAll(experience);
        copy.levels.putAll(levels);
        copy.jobPoints = jobPoints;
        for (DailyJob job : activeDailyJobs.values()) {
            copy.activeDailyJobs.put(job.getTemplate().getId(), job.copy());
        }
        dirty = false;
        return copy;
    }
}
