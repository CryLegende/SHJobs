package org.Cry_Legende.sHJobs.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Purge des quêtes du jour enregistrées sans jour (avant la 1.7.1), sur une vraie base SQLite. */
class UndatedDailyJobsPurgeTest {

    @TempDir
    Path folder;

    private static void row(Connection c, String uuid, String template, String json) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO shjobs_player_daily_jobs (player_uuid, job_template_id, daily_job_json) VALUES (?, ?, ?)")) {
            ps.setString(1, uuid);
            ps.setString(2, template);
            ps.setString(3, json);
            ps.executeUpdate();
        }
    }

    private static List<String> rows(Connection c) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT player_uuid || '/' || job_template_id FROM shjobs_player_daily_jobs ORDER BY 1")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @Test
    void seulesLesQuetesSansJourPartent() throws Exception {
        File db = folder.resolve("shjobs_data.db").toFile();
        SqlStorage storage = SqlStorage.sqlite(null, db);
        storage.init();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath())) {
            try (Statement st = c.createStatement()) {
                st.execute("INSERT INTO shjobs_player_data (uuid, job_points) VALUES ('a', 10), ('b', 20)");
                st.execute("INSERT INTO shjobs_player_jobs (player_uuid, job_type, experience, level) VALUES ('a', 'MINEUR', 5, 3)");
            }
            // Avant la 1.7.1 : pas de jour (Gson n'écrit pas un champ null)
            row(c, "a", "vieille_1", "{\"objectiveProgress\":{\"obj\":12},\"completed\":true}");
            row(c, "a", "vieille_2", "{\"objectiveProgress\":{\"obj\":3},\"completed\":false,\"scale\":1.5}");
            // Depuis : jour noté
            row(c, "b", "du_jour", "{\"objectiveProgress\":{\"obj\":4},\"completed\":false,\"day\":\"2026-12-06\"}");
            row(c, "b", "palier", "{\"objectiveProgress\":{},\"completed\":true,\"scale\":2.0,\"day\":\"2026-12-05\"}");
            // Objectif nommé « day » sans jour noté : gardée (la purge ne se trompe que dans ce sens)
            row(c, "b", "objectif_day", "{\"objectiveProgress\":{\"day\":1},\"completed\":false}");
        }
        // Beaucoup de lignes pour que le compactage se voie
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath())) {
            c.setAutoCommit(false);
            for (int i = 0; i < 3000; i++) {
                row(c, "p" + i, "vieille", "{\"objectiveProgress\":{\"obj_" + "x".repeat(200) + "\":" + i + "},\"completed\":false}");
            }
            c.commit();
        }

        StorageManager.Purge first = storage.purgeUndatedDailyJobs().join();
        assertEquals(3002, first.deleted());
        assertTrue(first.sizeAfter() < first.sizeBefore(), first.sizeBefore() + " -> " + first.sizeAfter());

        StorageManager.Purge second = storage.purgeUndatedDailyJobs().join();
        assertEquals(0, second.deleted(), "rien à refaire une fois passé");
        assertEquals(second.sizeBefore(), second.sizeAfter(), "pas de compactage sans suppression");
        storage.close();

        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db.getAbsolutePath())) {
            assertEquals(List.of("b/du_jour", "b/objectif_day", "b/palier"), rows(c));
            try (Statement st = c.createStatement();
                 ResultSet points = st.executeQuery("SELECT SUM(job_points) FROM shjobs_player_data")) {
                assertEquals(30, points.getInt(1), "points intacts");
            }
            try (Statement st = c.createStatement();
                 ResultSet level = st.executeQuery("SELECT level, experience FROM shjobs_player_jobs WHERE player_uuid = 'a'")) {
                assertEquals(3, level.getInt(1), "niveaux intacts");
                assertEquals(5, level.getLong(2));
            }
            try (Statement st = c.createStatement();
                 ResultSet check = st.executeQuery("PRAGMA integrity_check")) {
                assertEquals("ok", check.getString(1));
            }
        }
    }
}
