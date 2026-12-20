package org.Cry_Legende.sHJobs.data;

import org.Cry_Legende.sHJobs.jobs.JobType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lecture des niveaux de tous les joueurs pour la table des niveaux, sur une vraie base SQLite. */
class AllLevelsReadTest {

    @TempDir
    Path folder;

    @Test
    void niveauxDeTousLesJoueurs() throws Exception {
        File db = folder.resolve("shjobs_data.db").toFile();
        SqlStorage storage = SqlStorage.sqlite(null, db);
        storage.init();
        UUID complet = UUID.randomUUID();
        UUID partiel = UUID.randomUUID();
        UUID sansMetier = UUID.randomUUID();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath());
             Statement st = c.createStatement()) {
            st.execute("INSERT INTO shjobs_player_data (uuid, job_points) VALUES ('" + complet + "', 0), ('" + partiel + "', 0), ('"
                + sansMetier + "', 0), ('pas-un-uuid', 0)");
            int level = 10;
            for (JobType type : JobType.values()) {
                st.execute("INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES ('" + complet + "', '"
                    + type.name() + "', 0, " + level++ + ")");
            }
            st.execute("INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES ('" + partiel + "', 'MINEUR', 0, 33)");
            // métier qui n'existe plus, ligne illisible : ignorés
            st.execute("INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES ('" + partiel + "', 'FORGERON', 0, 70)");
            st.execute("INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES ('pas-un-uuid', 'MINEUR', 0, 70)");
        }

        Map<UUID, int[]> all = storage.loadAllLevels().get(10, TimeUnit.SECONDS);
        storage.close();

        assertEquals(2, all.size());
        int expected = 10;
        for (JobType type : JobType.values()) {
            assertEquals(expected++, all.get(complet)[type.ordinal()]);
        }
        int[] partial = all.get(partiel);
        assertEquals(33, partial[JobType.MINEUR.ordinal()]);
        assertEquals(1, partial[JobType.PECHEUR.ordinal()], "un métier sans ligne vaut 1");
        assertFalse(all.containsKey(sansMetier));

        // dans la table : le joueur sans ligne de métier et le joueur jamais venu ont le niveau de départ
        LevelTable table = new LevelTable();
        assertTrue(table.fill(table.begin(), all));
        assertEquals(15, table.level(complet, JobType.PECHEUR));
        assertEquals(33, table.level(partiel, JobType.MINEUR));
        assertEquals(1, table.level(sansMetier, JobType.MINEUR));
        assertEquals(1, table.level(UUID.randomUUID(), JobType.MINEUR));
    }
}
