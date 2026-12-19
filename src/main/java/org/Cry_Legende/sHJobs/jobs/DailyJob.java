package org.Cry_Legende.sHJobs.jobs;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Quête du jour d'un joueur : progression par objectif et multiplicateur de palier.
 * <p>
 * Le multiplicateur ({@code general.level_tiers}) est fixé à l'attribution de la quête, d'après le niveau du joueur
 * dans le métier : il multiplie le total de chaque objectif et l'XP de la récompense, jamais les points. Un joueur
 * qui monte de niveau dans la journée garde le palier de sa quête jusqu'à la rotation suivante.
 * <p>
 * Les actions d'un même joueur peuvent arriver sur plusieurs fils de région à la fois : un ajout est atomique par
 * objectif et la quête ne passe terminée qu'une fois, pour un seul de ces fils.
 */
public class DailyJob {

    private final JobTemplate template;
    // La clé est l'ID de l'objectif (JobObjective.getId()), la valeur est la progression actuelle.
    private final Map<String, Integer> objectiveProgress;
    private final double scale;
    private final AtomicBoolean completed; // Si tous les objectifs sont atteints
    // Jour de la rotation pour laquelle la quête a été donnée (null : quête enregistrée avant que ce jour soit noté)
    private final LocalDate day;
    // Tirage par joueur (general.per_player_draw) : place de la quête dans son métier (0 = première), quête tirée avant
    // les remplacements de requirement (null = celle-ci) et vrai si elle vient d'un changement fait par le joueur
    private volatile int order;
    private volatile String drawnId;
    private volatile boolean changed;

    /**
     * Résultat d'un ajout à un objectif : progression avant et après (bornée au total), total de l'objectif, et vrai
     * si cet ajout a terminé la quête (un seul ajout le voit).
     */
    public record Step(int before, int after, int required, boolean jobCompleted) {
        /** L'objectif vient d'atteindre son total avec cet ajout. */
        public boolean objectiveCompleted() {
            return before < required && after >= required;
        }
    }

    public DailyJob(JobTemplate template) {
        this(template, 1.0, null);
    }

    public DailyJob(JobTemplate template, double scale) {
        this(template, scale, null);
    }

    /** Nouvelle quête de la rotation du jour {@code day}, progression à zéro. */
    public DailyJob(JobTemplate template, double scale, LocalDate day) {
        this.template = Objects.requireNonNull(template, "JobTemplate cannot be null for a DailyJob");
        this.objectiveProgress = new ConcurrentHashMap<>();
        this.scale = sane(scale);
        this.completed = new AtomicBoolean(false);
        this.day = day;
        for (JobObjective objective : template.getObjectives()) {
            this.objectiveProgress.put(objective.getId(), 0);
        }
    }

    /** Chargement depuis la base : {@code scale} absent des anciennes lignes = 1. */
    public DailyJob(JobTemplate template, Map<String, Integer> objectiveProgress, boolean completed, Double scale) {
        this(template, objectiveProgress, completed, scale, null);
    }

    /** Chargement depuis la base : {@code day} absent des lignes écrites avant la 1.7.1 = null. */
    public DailyJob(JobTemplate template, Map<String, Integer> objectiveProgress, boolean completed, Double scale, LocalDate day) {
        this.template = template;
        this.objectiveProgress = new ConcurrentHashMap<>(objectiveProgress != null ? objectiveProgress : Map.of());
        this.scale = sane(scale == null ? 1.0 : scale);
        this.completed = new AtomicBoolean(completed);
        this.day = day;
    }

    private static double sane(double scale) {
        return Double.isFinite(scale) && scale > 0 ? scale : 1.0;
    }

    public JobTemplate getTemplate() {
        return template;
    }

    /** Jour de la rotation pour laquelle la quête a été donnée, null si elle a été enregistrée avant la 1.7.1. */
    public LocalDate getDay() {
        return day;
    }

    /** Multiplicateur de palier de cette quête (1 = aucun). */
    public double getScale() {
        return scale;
    }

    /** Total à atteindre pour un objectif, palier compris. */
    public int getRequired(JobObjective objective) {
        if (scale == 1.0) {
            return objective.getAmount();
        }
        return (int) Math.ceil(objective.getAmount() * scale);
    }

    /** XP de la récompense, palier compris. */
    public long getRewardExp() {
        if (scale == 1.0) {
            return template.getRewardJobExp();
        }
        return Math.round(template.getRewardJobExp() * scale);
    }

    public Map<String, Integer> getObjectiveProgress() {
        // Retourner une copie pour éviter la modification externe non contrôlée
        return new HashMap<>(objectiveProgress);
    }

    public int getProgress(String objectiveId) {
        return objectiveProgress.getOrDefault(objectiveId, 0);
    }

    public JobObjective getObjectiveById(String objectiveId) {
        return template.objective(objectiveId);
    }

    /** Copie détachée (progression et état du moment), pour l'écriture en base. */
    public DailyJob copy() {
        return new DailyJob(template, objectiveProgress, completed.get(), scale, day).placed(order, drawnId, changed);
    }

    /**
     * Place de la quête parmi celles de son métier, quête tirée d'origine et changement fait par le joueur (tirage par
     * joueur). Rend cette même quête.
     */
    public DailyJob placed(int order, String drawnId, boolean changed) {
        this.order = Math.max(0, order);
        this.drawnId = drawnId == null || drawnId.equals(template.getId()) ? null : drawnId;
        this.changed = changed;
        return this;
    }

    /** Place de la quête parmi celles de son métier (0 = la première). */
    public int getOrder() {
        return order;
    }

    /** Identifiant de la quête tirée avant ses remplacements (requirement), celui de la quête si elle n'a pas été remplacée. */
    public String getDrawnId() {
        return drawnId != null ? drawnId : template.getId();
    }

    /** Vrai si la quête a été obtenue par un changement fait par le joueur. */
    public boolean isChanged() {
        return changed;
    }

    /** Avancée de la quête de 0 à 1 (moyenne de ses objectifs, chacun borné à son total). */
    public double progressFraction() {
        List<JobObjective> objectives = template.getObjectives();
        if (objectives.isEmpty()) return completed.get() ? 1 : 0;
        double sum = 0;
        for (JobObjective objective : objectives) {
            int required = getRequired(objective);
            sum += required <= 0 ? 1 : Math.min(1.0, (double) getProgress(objective.getId()) / required);
        }
        return sum / objectives.size();
    }

    /** Vrai si aucun objectif n'a avancé et que la quête n'est pas finie. */
    public boolean isUntouched() {
        return !completed.get() && objectiveProgress.values().stream().allMatch(progress -> progress == null || progress <= 0);
    }

    /**
     * Ajoute à la progression d'un objectif, sans dépasser son total. Atomique : deux ajouts simultanés (deux fils
     * de région) se suivent, chacun voit sa propre progression d'avant et d'après.
     */
    public Step addProgress(String objectiveId, int amount) {
        JobObjective objective = template.objective(objectiveId);
        if (objective == null) {
            throw new IllegalArgumentException("Objective with ID " + objectiveId + " not found in template " + template.getId());
        }
        int required = getRequired(objective);
        if (completed.get()) {
            int progress = getProgress(objectiveId);
            return new Step(progress, progress, required, false);
        }
        int[] before = new int[1];
        int after = objectiveProgress.compute(objectiveId, (id, current) -> {
            int now = current == null ? 0 : current;
            before[0] = now;
            return Math.min(now + amount, required); // Ne pas dépasser le total requis
        });
        boolean jobCompleted = after >= required && checkOverallCompletion();
        return new Step(before[0], after, required, jobCompleted);
    }

    /** Définit la progression pour un objectif spécifique. */
    public void setProgress(String objectiveId, int progress) {
        JobObjective objective = template.objective(objectiveId);
        if (objective == null) {
            throw new IllegalArgumentException("Objective with ID " + objectiveId + " not found in template " + template.getId());
        }
        int required = getRequired(objective);
        if (progress < required) {
            completed.set(false);
        }
        int newProgress = Math.max(0, Math.min(progress, required));
        objectiveProgress.put(objectiveId, newProgress);
        checkOverallCompletion();
    }

    public boolean isObjectiveCompleted(String objectiveId) {
        JobObjective objective = template.objective(objectiveId);
        if (objective == null) return false;
        return getProgress(objectiveId) >= getRequired(objective);
    }

    public boolean isCompleted() {
        return completed.get();
    }

    /**
     * Passe la quête terminée si tous ses objectifs sont atteints.
     *
     * @return vrai seulement pour l'appel qui vient de la terminer (faux si elle l'était déjà ou ne l'est pas)
     */
    public boolean checkOverallCompletion() {
        if (completed.get()) return false;
        for (JobObjective objective : template.getObjectives()) {
            if (getProgress(objective.getId()) < getRequired(objective)) {
                return false;
            }
        }
        return completed.compareAndSet(false, true);
    }

    /** Réinitialise la progression de tous les objectifs de ce job. */
    public void resetProgress() {
        for (JobObjective objective : template.getObjectives()) {
            this.objectiveProgress.put(objective.getId(), 0);
        }
        this.completed.set(false);
    }

    public String getFormattedProgress(String objectiveId) {
        JobObjective objective = template.objective(objectiveId);
        if (objective == null) return "N/A";
        return getProgress(objectiveId) + "/" + getRequired(objective);
    }
}
