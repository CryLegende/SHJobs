package org.Cry_Legende.sHJobs.jobs;

import org.Cry_Legende.sHJobs.SHJobs; // Pour accéder au ConfigManager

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
        // Récupère le nom d'affichage depuis la config
        return SHJobs.getInstance().getConfigManager().getJobDisplayName(this);
    }

    public org.bukkit.Material getIcon() {
        // Récupère l'icône depuis la config
        return SHJobs.getInstance().getConfigManager().getJobIcon(this);
    }

    public static Optional<JobType> fromString(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        JobType found = BY_NAME.get(text);
        return Optional.ofNullable(found != null ? found : BY_NAME.get(text.toUpperCase(Locale.ROOT)));
    }

    // Noms des constantes : appelé par chaque placeholder et chaque ligne lue en base, sans flux ni allocation
    private static final Map<String, JobType> BY_NAME = new HashMap<>();

    static {
        for (JobType value : values()) {
            BY_NAME.put(value.name(), value);
        }
    }

    // Vous pouvez ajouter d'autres méthodes utilitaires ici si nécessaire,
    // par exemple, pour obtenir la formule d'XP spécifique ou le niveau max
    // directement depuis le JobType, en appelant le ConfigManager.
    public long getExpForLevel(int targetLevel) {
        return SHJobs.getInstance().getConfigManager().getExpForLevel(this, targetLevel);
    }

    public int getMaxLevel() {
        return SHJobs.getInstance().getConfigManager().getMaxLevel(this);
    }
}
