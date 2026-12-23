package org.Cry_Legende.sHJobs.jobs;

import org.bukkit.configuration.ConfigurationSection;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Métier de la semaine ({@code general.featured_job}) : il change seul tous les sept jours, à la même heure, dans
 * l'ordre de la liste, pareil pour tous les joueurs. Ses quêtes rapportent plus de JobsPoints. Immuable.
 */
public final class FeaturedJob {

    /** Aucun métier de la semaine. */
    public static final FeaturedJob OFF = new FeaturedJob(List.of(), 1.0, ZoneId.of("Europe/Paris"), LocalDateTime.MIN);

    private final List<JobType> order;
    private final double multiplier;
    private final ZoneId zone;
    private final LocalDateTime firstChange;

    FeaturedJob(List<JobType> order, double multiplier, ZoneId zone, LocalDateTime firstChange) {
        this.order = distinctNeighbours(order);
        this.multiplier = multiplier;
        this.zone = zone;
        this.firstChange = firstChange;
    }

    /** Deux fois de suite le même métier n'a pas de sens, y compris entre la fin et le début de la liste. */
    private static List<JobType> distinctNeighbours(List<JobType> order) {
        List<JobType> kept = new ArrayList<>();
        for (JobType type : order) {
            if (kept.isEmpty() || kept.get(kept.size() - 1) != type) kept.add(type);
        }
        while (kept.size() > 1 && kept.get(0) == kept.get(kept.size() - 1)) {
            kept.remove(kept.size() - 1);
        }
        return List.copyOf(kept);
    }

    public static FeaturedJob fromConfig(ConfigurationSection section, Consumer<String> warn) {
        if (section == null || !section.getBoolean("enabled", false)) {
            return OFF;
        }
        double multiplier = section.getDouble("points_multiplier", 1.5);
        if (!(multiplier > 1.0)) {
            return OFF;
        }
        List<JobType> order = new ArrayList<>();
        for (String name : section.getStringList("order")) {
            JobType.fromString(name.trim()).ifPresentOrElse(order::add,
                () -> warn.accept("general.featured_job.order: unknown job " + name));
        }
        if (order.isEmpty()) {
            order.addAll(List.of(JobType.values()));
        }
        try {
            ZoneId zone = ZoneId.of(section.getString("timezone", "Europe/Paris"));
            LocalDateTime first = LocalDateTime.parse(section.getString("first_change", "2026-12-21 06:00").trim(),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            return new FeaturedJob(order, multiplier, zone, first);
        } catch (DateTimeException e) {
            warn.accept("general.featured_job: timezone or first_change unreadable (" + e.getMessage() + "), disabled.");
            return OFF;
        }
    }

    /** Métier mis en avant à cet instant, null si la fonction est coupée. */
    public JobType at(Instant now) {
        if (order.isEmpty()) {
            return null;
        }
        // Heures murales comparées entre elles : le changement d'heure ne décale pas le lundi 06:00
        long seconds = ChronoUnit.SECONDS.between(firstChange, LocalDateTime.ofInstant(now, zone));
        return order.get((int) Math.floorMod(Math.floorDiv(seconds, 7L * 24 * 3600), (long) order.size()));
    }

    public double multiplier() {
        return multiplier;
    }

    /** JobsPoints d'une quête de ce métier à cet instant. */
    public int points(JobType type, int base, Instant now) {
        return type == at(now) ? (int) Math.round(base * multiplier) : base;
    }
}
