package org.Cry_Legende.sHJobs.jobs;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FeaturedJobTest {

    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    private static Instant paris(String local) {
        return LocalDateTime.parse(local).atZone(PARIS).toInstant();
    }

    private static final FeaturedJob JOB = new FeaturedJob(List.of(JobType.MINEUR, JobType.CHASSEUR, JobType.PECHEUR),
        1.5, PARIS, LocalDateTime.parse("2026-12-21T06:00"));

    @Test
    void changeLeLundiASixHeures() {
        assertEquals(JobType.MINEUR, JOB.at(paris("2026-12-23T12:00")));
        assertEquals(JobType.MINEUR, JOB.at(paris("2026-12-28T05:59:59")));
        assertEquals(JobType.CHASSEUR, JOB.at(paris("2026-12-28T06:00")));
        assertEquals(JobType.PECHEUR, JOB.at(paris("2027-01-04T06:00")));
        assertEquals(JobType.MINEUR, JOB.at(paris("2027-01-11T06:00")));
        // avant le premier changement : la liste se lit à rebours
        assertEquals(JobType.PECHEUR, JOB.at(paris("2026-12-21T05:59")));
        // heure d'été : toujours 06:00 à Paris
        assertNotEquals(JOB.at(paris("2027-04-05T05:59")), JOB.at(paris("2027-04-05T06:00")));
    }

    @Test
    void jamaisDeuxFoisDeSuite() {
        FeaturedJob job = new FeaturedJob(List.of(JobType.MINEUR, JobType.MINEUR, JobType.CHASSEUR, JobType.MINEUR),
            1.5, PARIS, LocalDateTime.parse("2026-12-21T06:00"));
        JobType previous = null;
        for (int week = 0; week < 8; week++) {
            JobType now = job.at(paris("2026-12-22T12:00").plusSeconds(week * 7L * 86400));
            assertNotEquals(previous, now);
            previous = now;
        }
    }

    @Test
    void pointsMultipliesPourLeSeulMetierDeLaSemaine() {
        Instant now = paris("2026-12-23T12:00");
        assertEquals(38, JOB.points(JobType.MINEUR, 25, now));
        assertEquals(25, JOB.points(JobType.CHASSEUR, 25, now));
        assertEquals(25, FeaturedJob.OFF.points(JobType.MINEUR, 25, now));
        assertNull(FeaturedJob.OFF.at(now));
    }
}
