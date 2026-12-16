package tech.mmarca.openvitals.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVitalsDatabaseMigrationTest {
    @Test
    fun `legacy version one migrates to beverage schema version three`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_1_3.migrate(db)

        assertEquals(1, OpenVitalsDatabase.MIGRATION_1_3.startVersion)
        assertEquals(3, OpenVitalsDatabase.MIGRATION_1_3.endVersion)
        verify { db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `beverages`") }) }
    }

    @Test
    fun `legacy version two migrates to beverage schema version three`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_2_3.migrate(db)

        assertEquals(2, OpenVitalsDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, OpenVitalsDatabase.MIGRATION_2_3.endVersion)
        verify { db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `beverages`") }) }
    }

    @Test
    fun `version four migrates to the body energy chain tables`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_4_5.migrate(db)

        assertEquals(4, OpenVitalsDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, OpenVitalsDatabase.MIGRATION_4_5.endVersion)
        verify { db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `body_energy_days`") }) }
        verify { db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `body_energy_buckets`") }) }
        // The chain reuses `vitals_sync_cursors`, so the migration must not create a table that exists at v4.
        verify(exactly = 0) {
            db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `vitals_sync_cursors`") })
        }
    }

    @Test
    fun `version five migrates to the garmin wellness table`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_5_6.migrate(db)

        assertEquals(5, OpenVitalsDatabase.MIGRATION_5_6.startVersion)
        assertEquals(6, OpenVitalsDatabase.MIGRATION_5_6.endVersion)
        // Column-identical to the Flutter drift table so preserved rows import 1:1.
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `garmin_wellness_samples`") &&
                        it.contains("`metric` TEXT NOT NULL") &&
                        it.contains("`time_millis` INTEGER NOT NULL") &&
                        it.contains("`value` INTEGER NOT NULL") &&
                        it.contains("PRIMARY KEY(`metric`, `time_millis`)")
                },
            )
        }
    }

    @Test
    fun `version thirteen adds the pill intakes table`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_13_14.migrate(db)

        assertEquals(13, OpenVitalsDatabase.MIGRATION_13_14.startVersion)
        assertEquals(14, OpenVitalsDatabase.MIGRATION_13_14.endVersion)
        verify {
            db.execSQL(
                match { it.contains("CREATE TABLE IF NOT EXISTS `pill_intakes`") && it.contains("PRIMARY KEY(`date`)") },
            )
        }
    }

    @Test
    fun `version twenty-three adds the visit reminders, one a visit, whose lead may be empty for a removed one`() {
        val statements = mutableListOf<String>()
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        every { db.execSQL(any()) } answers { statements += firstArg<String>() }

        OpenVitalsDatabase.MIGRATION_23_24.migrate(db)

        val table = statements.single()
        assertEquals(23, OpenVitalsDatabase.MIGRATION_23_24.startVersion)
        assertEquals(24, OpenVitalsDatabase.MIGRATION_23_24.endVersion)
        assertTrue(table.contains("CREATE TABLE IF NOT EXISTS `visit_reminders`"))
        assertTrue(table.contains("PRIMARY KEY(`visit_id`)"))
        assertTrue(table.contains("`lead_count` INTEGER,"))
        assertTrue(table.contains("`updated_at_millis` INTEGER NOT NULL,"))
    }

    @Test
    fun `version eighteen adds the medication tables, each keyed so a dose or a time cannot be there twice`() {
        val statements = mutableListOf<String>()
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        every { db.execSQL(any()) } answers { statements += firstArg<String>() }

        OpenVitalsDatabase.MIGRATION_18_19.migrate(db)

        fun table(name: String) = statements.single { it.contains("CREATE TABLE IF NOT EXISTS `$name`") }
        assertEquals(18, OpenVitalsDatabase.MIGRATION_18_19.startVersion)
        assertEquals(19, OpenVitalsDatabase.MIGRATION_18_19.endVersion)
        assertEquals(6, statements.size)
        assertTrue(table("medications").contains("PRIMARY KEY(`id`)"))
        assertTrue(table("medications").contains("`deleted_at_millis` INTEGER,"))
        assertTrue(table("medication_schedules").contains("PRIMARY KEY(`medication_id`, `effective_from`)"))
        assertTrue(table("medication_schedule_times").contains("PRIMARY KEY(`medication_id`, `effective_from`, `time`)"))
        assertTrue(table("medication_doses").contains("PRIMARY KEY(`medication_id`, `slot`)"))
        assertTrue(table("medication_reminder_slots").contains("PRIMARY KEY(`medication_id`, `slot`)"))
        assertTrue(statements.contains("CREATE INDEX IF NOT EXISTS `index_medication_doses_date` ON `medication_doses` (`date`)"))
        // Creation only: nothing that exists is altered, dropped or copied.
        assertTrue(statements.none { it.startsWith("ALTER") || it.startsWith("DROP") || it.startsWith("INSERT") })
    }

    @Test
    fun `version fourteen adds the medical document tables and their indices`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_14_15.migrate(db)

        assertEquals(14, OpenVitalsDatabase.MIGRATION_14_15.startVersion)
        assertEquals(15, OpenVitalsDatabase.MIGRATION_14_15.endVersion)
        verify {
            db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `medical_documents`") && it.contains("PRIMARY KEY(`id`)") })
            db.execSQL(match { it.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_medical_documents_sha256`") })
            db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `medical_document_records`") })
            // Room checks indices when it opens the database, so the migration must make them too.
            db.execSQL(match { it.contains("CREATE INDEX IF NOT EXISTS `index_medical_document_records_data_source_id_resource_type_resource_id`") })
        }
    }

    @Test
    fun `version nine adds the garmin sleep minutes table`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_9_10.migrate(db)

        assertEquals(9, OpenVitalsDatabase.MIGRATION_9_10.startVersion)
        assertEquals(10, OpenVitalsDatabase.MIGRATION_9_10.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `garmin_sleep_minutes`") &&
                        it.contains("`time_millis` INTEGER NOT NULL") &&
                        it.contains("`kind` TEXT NOT NULL") &&
                        it.contains("`features` BLOB") &&
                        it.contains("PRIMARY KEY(`time_millis`)")
                },
            )
        }
    }

    @Test
    fun `version ten adds the heart rate days table`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_10_11.migrate(db)

        assertEquals(10, OpenVitalsDatabase.MIGRATION_10_11.startVersion)
        assertEquals(11, OpenVitalsDatabase.MIGRATION_10_11.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `heart_rate_days`") &&
                        it.contains("`signature` TEXT NOT NULL") &&
                        it.contains("`average_bpm` REAL NOT NULL") &&
                        it.contains("PRIMARY KEY(`epoch_day`)")
                },
            )
        }
    }

    @Test
    fun `version eleven adds the food tables`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_11_12.migrate(db)

        assertEquals(11, OpenVitalsDatabase.MIGRATION_11_12.startVersion)
        assertEquals(12, OpenVitalsDatabase.MIGRATION_11_12.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `foods`") &&
                        it.contains("`amount_grams` REAL NOT NULL") &&
                        it.contains("`is_deleted` INTEGER NOT NULL") &&
                        it.contains("PRIMARY KEY(`id`)")
                },
            )
        }
        // One row per nutrient, so a food can carry any of them without a column each.
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `food_nutrients`") &&
                        it.contains("`value` REAL NOT NULL") &&
                        it.contains("PRIMARY KEY(`food_id`, `nutrient`)")
                },
            )
        }
    }

    @Test
    fun `version twelve adds the cycle journal tables`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_12_13.migrate(db)

        assertEquals(12, OpenVitalsDatabase.MIGRATION_12_13.startVersion)
        assertEquals(13, OpenVitalsDatabase.MIGRATION_12_13.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `cycle_journal_entries`") &&
                        it.contains("`symptoms` TEXT NOT NULL") &&
                        it.contains("`updated_at_millis` INTEGER NOT NULL") &&
                        it.contains("PRIMARY KEY(`date`)")
                },
            )
        }
        // One row per excluded cycle, keyed by the start the app resolved from the date the user picked.
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `cycle_exclusions`") &&
                        it.contains("PRIMARY KEY(`start_date`)")
                },
            )
        }
    }

    @Test
    fun `version eight restores the garmin wellness table`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_8_9.migrate(db)

        assertEquals(8, OpenVitalsDatabase.MIGRATION_8_9.startVersion)
        assertEquals(9, OpenVitalsDatabase.MIGRATION_8_9.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `garmin_wellness_samples`") &&
                        it.contains("PRIMARY KEY(`metric`, `time_millis`)")
                },
            )
        }
    }

    @Test
    fun `version seventeen drops the device tables that moved to OpenWatch`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_17_18.migrate(db)

        assertEquals(17, OpenVitalsDatabase.MIGRATION_17_18.startVersion)
        assertEquals(18, OpenVitalsDatabase.MIGRATION_17_18.endVersion)
        verify { db.execSQL("DROP TABLE IF EXISTS `garmin_wellness_samples`") }
        verify { db.execSQL("DROP TABLE IF EXISTS `garmin_sleep_minutes`") }
        verify { db.execSQL("DROP TABLE IF EXISTS `scale_weigh_ins`") }
        // Nothing else: Health Connect holds what the devices wrote, and the dashboard tables stay.
        verify(exactly = 3) { db.execSQL(any()) }
    }

    @Test
    fun `migration 19 to 20 gives drinks and foods an edit time, at 0 for every row already there`() {
        // A relaxed cursor finds no column, so both are added.
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_19_20.migrate(db)

        verify { db.execSQL("ALTER TABLE `beverages` ADD COLUMN `updated_at_millis` INTEGER NOT NULL DEFAULT 0") }
        verify { db.execSQL("ALTER TABLE `foods` ADD COLUMN `updated_at_millis` INTEGER NOT NULL DEFAULT 0") }
        verify(exactly = 2) { db.execSQL(any()) }
    }

    @Test
    fun `migration 20 to 21 drops the vitals daily cache and keeps the Body Energy cursor`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_20_21.migrate(db)

        verify { db.execSQL("DROP TABLE IF EXISTS `vitals_daily_aggregates`") }
        verify { db.execSQL("DELETE FROM `vitals_sync_cursors` WHERE `metric` != 'bodyEnergyChain.v1'") }
        verify(exactly = 2) { db.execSQL(any()) }
    }

    @Test
    fun `migration 21 to 22 drops the heart rate day cache`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_21_22.migrate(db)

        verify { db.execSQL("DROP TABLE IF EXISTS `heart_rate_days`") }
        verify(exactly = 1) { db.execSQL(any()) }
    }

    @Test
    fun `migration 24 to 25 adds the run dynamics table and copies nothing`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_24_25.migrate(db)

        assertEquals(24, OpenVitalsDatabase.MIGRATION_24_25.startVersion)
        assertEquals(25, OpenVitalsDatabase.MIGRATION_24_25.endVersion)
        verify {
            db.execSQL(
                match {
                    it.contains("CREATE TABLE IF NOT EXISTS `run_dynamics_minutes`") &&
                        it.contains("PRIMARY KEY(`device_id`, `minute_millis`)")
                },
            )
        }
        verify { db.execSQL(match { it.contains("index_run_dynamics_minutes_workout_start_millis") }) }
        verify(exactly = 2) { db.execSQL(any()) }
    }

    @Test
    fun `migration 25 to 26 adds an empty repeat to the visit reminders`() {
        // A relaxed cursor finds no column, so it is added.
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_25_26.migrate(db)

        assertEquals(25, OpenVitalsDatabase.MIGRATION_25_26.startVersion)
        assertEquals(26, OpenVitalsDatabase.MIGRATION_25_26.endVersion)
        verify { db.execSQL("ALTER TABLE `visit_reminders` ADD COLUMN `repeat_months` INTEGER") }
        verify(exactly = 1) { db.execSQL(any()) }
    }

    @Test
    fun `migration 26 to 27 adds the sleep notes table and copies nothing`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_26_27.migrate(db)

        assertEquals(26, OpenVitalsDatabase.MIGRATION_26_27.startVersion)
        assertEquals(27, OpenVitalsDatabase.MIGRATION_26_27.endVersion)
        verify { db.execSQL(match { it.contains("CREATE TABLE IF NOT EXISTS `sleep_notes`") }) }
        verify(exactly = 1) { db.execSQL(any()) }
    }

    @Test
    fun `migration 27 to 28 gives medications an empty set of nutrients`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_27_28.migrate(db)

        assertEquals(27, OpenVitalsDatabase.MIGRATION_27_28.startVersion)
        assertEquals(28, OpenVitalsDatabase.MIGRATION_27_28.endVersion)
        verify { db.execSQL("ALTER TABLE `medications` ADD COLUMN `nutrients` TEXT NOT NULL DEFAULT '{}'") }
        verify(exactly = 1) { db.execSQL(any()) }
    }

    @Test
    fun `migration 28 to 29 adds the supply columns to medications and counts nothing`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)

        OpenVitalsDatabase.MIGRATION_28_29.migrate(db)

        assertEquals(28, OpenVitalsDatabase.MIGRATION_28_29.startVersion)
        assertEquals(29, OpenVitalsDatabase.MIGRATION_28_29.endVersion)
        verify { db.execSQL("ALTER TABLE `medications` ADD COLUMN `supply_count` REAL") }
        verify { db.execSQL("ALTER TABLE `medications` ADD COLUMN `supply_counted_at_millis` INTEGER") }
        verify { db.execSQL("ALTER TABLE `medications` ADD COLUMN `supply_remind_at` REAL") }
        verify(exactly = 3) { db.execSQL(any()) }
    }
}
