package org.Cry_Legende.sHJobs.jobs;

import org.Cry_Legende.sHJobs.SHJobs;
import org.bukkit.Material;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public enum JobType {
    BUCHERON,
    MINEUR,
    AGRICULTEUR,
    CHASSEUR,
    ARTISAN,
    PECHEUR;

    public String getDisplayName() {
        return SHJobs.getInstance().getConfigManager().getJobDisplayName(this);
    }

    public Material getIcon() {
        return SHJobs.getInstance().getConfigManager().getJobIcon(this);
    }

    public static Optional<JobType> fromString(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        JobType found = BY_NAME.get(text);
        return Optional.ofNullable(found != null ? found : BY_NAME.get(text.toUpperCase(Locale.ROOT)));
    }

    // Appelé par chaque placeholder (nom en minuscules) et chaque ligne lue en base (en capitales) : les deux écritures
    private static final Map<String, JobType> BY_NAME = new HashMap<>();

    static {
        for (JobType value : values()) {
            BY_NAME.put(value.name(), value);
            BY_NAME.put(value.name().toLowerCase(Locale.ROOT), value);
        }
    }

    public long getExpForLevel(int targetLevel) {
        return SHJobs.getInstance().getConfigManager().getExpForLevel(this, targetLevel);
    }

    public int getMaxLevel() {
        return SHJobs.getInstance().getConfigManager().getMaxLevel(this);
    }
}
