package tech.mmarca.openvitals.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import tech.mmarca.openvitals.data.local.beverage.BeverageDao
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity
import tech.mmarca.openvitals.data.local.beverage.BeverageNutrientEntity
import tech.mmarca.openvitals.data.local.beverage.LegacyBeverageNutrientColumns
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyBucketEntity
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyDayEntity
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyTimelineDao
import tech.mmarca.openvitals.data.local.cycle.CycleExclusionEntity
import tech.mmarca.openvitals.data.local.cycle.CycleJournalDao
import tech.mmarca.openvitals.data.local.cycle.CycleJournalEntryEntity
import tech.mmarca.openvitals.data.local.cycle.PillIntakeDao
import tech.mmarca.openvitals.data.local.cycle.PillIntakeEntity
import tech.mmarca.openvitals.data.local.food.FoodDao
import tech.mmarca.openvitals.data.local.food.FoodEntity
import tech.mmarca.openvitals.data.local.food.FoodNutrientEntity
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentDao
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentEntity
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentRecordEntity
import tech.mmarca.openvitals.data.local.medical.VisitReminderDao
import tech.mmarca.openvitals.data.local.medical.VisitReminderEntity
import tech.mmarca.openvitals.data.local.medication.MedicationDao
import tech.mmarca.openvitals.data.local.medication.MedicationDoseEntity
import tech.mmarca.openvitals.data.local.medication.MedicationEntity
import tech.mmarca.openvitals.data.local.medication.MedicationReminderSlotEntity
import tech.mmarca.openvitals.data.local.medication.MedicationScheduleEntity
import tech.mmarca.openvitals.data.local.medication.MedicationScheduleTimeEntity
import tech.mmarca.openvitals.data.local.rundynamics.RunDynamicsDao
import tech.mmarca.openvitals.data.local.rundynamics.RunDynamicsMinuteEntity
import tech.mmarca.openvitals.data.local.syncorigin.SyncedRecordOriginDao
import tech.mmarca.openvitals.data.local.syncorigin.SyncedRecordOriginEntity
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyChainCursorKey
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyCursorEntity

@Database(
    entities = [
        BeverageEntity::class,
        BeverageNutrientEntity::class,
        BodyEnergyCursorEntity::class,
        BodyEnergyDayEntity::class,
        BodyEnergyBucketEntity::class,
        SyncedRecordOriginEntity::class,
        FoodEntity::class,
        FoodNutrientEntity::class,
        CycleJournalEntryEntity::class,
        CycleExclusionEntity::class,
        PillIntakeEntity::class,
        MedicalDocumentEntity::class,
        MedicalDocumentRecordEntity::class,
        MedicationEntity::class,
        MedicationScheduleEntity::class,
        MedicationScheduleTimeEntity::class,
        MedicationDoseEntity::class,
        MedicationReminderSlotEntity::class,
        VisitReminderEntity::class,
        RunDynamicsMinuteEntity::class,
    ],
    version = OpenVitalsDatabase.VERSION,
    exportSchema = true,
)
abstract class OpenVitalsDatabase : RoomDatabase() {
    abstract fun beverageDao(): BeverageDao


    abstract fun bodyEnergyTimelineDao(): BodyEnergyTimelineDao



    abstract fun syncedRecordOriginDao(): SyncedRecordOriginDao


    abstract fun foodDao(): FoodDao

    abstract fun cycleJournalDao(): CycleJournalDao

    abstract fun pillIntakeDao(): PillIntakeDao

    abstract fun medicalDocumentDao(): MedicalDocumentDao

    abstract fun medicationDao(): MedicationDao

    abstract fun visitReminderDao(): VisitReminderDao

    abstract fun runDynamicsDao(): RunDynamicsDao


    companion object {
        /** Raise it with a new migration in [ALL_MIGRATIONS], and commit the schema file Room then writes. */
        const val VERSION = 26

        val MIGRATION_1_3 = beverageMigration(1)
        val MIGRATION_2_3 = beverageMigration(2)
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createVitalsCacheTables(db)
            }
        }

        /** The Body Energy chain moves into Room. Creation only; the chain rebuilds itself. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createBodyEnergyChainTables(db)
            }
        }

        /** Garmin watch-only wellness samples. Creation only; the migrator imports the drift rows. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createGarminWellnessTable(db)
            }
        }

        /** Original source apps of synced records. Creation only; nothing to backfill. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createSyncedRecordOriginsTable(db)
            }
        }

        /** Historical: the wellness table was dropped. Kept for a contiguous path; 8 to 9 restores it. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `garmin_wellness_samples`")
            }
        }

        /** Restores the wellness table. Creation only; it refills on the next sync. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createGarminWellnessTable(db)
            }
        }

        /** Per-minute input for estimated sleep stages. Creation only; it fills on the next sync. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createGarminSleepMinutesTable(db)
            }
        }

        /** Raw-sample heart-rate day averages. Creation only; days fill as screens read them. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createHeartRateDaysTable(db)
            }
        }

        /** The user's food catalog and each food's nutrients. Creation only; there are no preloaded foods. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createFoodTables(db)
            }
        }

        /** The cycle journal and cycle exclusions. Creation only; nothing to backfill. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createCycleJournalTables(db)
            }
        }

        /** The days the pill was marked as taken. Creation only; nothing to backfill. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createPillIntakesTable(db)
            }
        }

        /** The files kept from medical imports, and the records each one gave. Creation only. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createMedicalDocumentTables(db)
            }
        }

        /** The weigh-ins a scale broadcast, as it measured them. Creation only; nothing to backfill. */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createScaleWeighInsTable(db)
            }
        }

        /**
         * The cervix observation and the desire scale join the cycle journal. A device on
         * 13..16 gets the columns added; one still on 12 gets them from the table's creation.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "cycle_journal_entries", "cervix_opening", "TEXT")
                addColumnIfMissing(db, "cycle_journal_entries", "cervix_firmness", "TEXT")
                addColumnIfMissing(db, "cycle_journal_entries", "cervix_position", "TEXT")
                addColumnIfMissing(db, "cycle_journal_entries", "desire", "INTEGER")
            }
        }

        /**
         * The device layer moved to OpenWatch, which keeps its own store. The watch-only
         * samples, the Garmin sleep minutes and the scale's pending weigh-ins have no reader
         * left here; Health Connect holds everything the devices wrote.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `garmin_wellness_samples`")
                db.execSQL("DROP TABLE IF EXISTS `garmin_sleep_minutes`")
                db.execSQL("DROP TABLE IF EXISTS `scale_weigh_ins`")
            }
        }

        /**
         * The medications the user tracks, each version of their schedules with its times of day,
         * what was said of each dose, and what this phone did about each reminder. Creation only:
         * nothing tracked a medication before, so there is nothing to backfill.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createMedicationTables(db)
            }
        }

        /**
         * Drinks and foods carry when they were last changed, so two phones can tell which edit
         * is newer when they sync them. Rows from before stay at 0, older than any edit.
         */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "beverages", "updated_at_millis", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "foods", "updated_at_millis", "INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * The vitals daily cache goes: the local copy of Health Connect answers a daily vitals read
         * from the phone. Its cursor rows go with it; the Body Energy chain's row, kept in the same
         * table, stays.
         */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `vitals_daily_aggregates`")
                db.execSQL("DELETE FROM `vitals_sync_cursors` WHERE `metric` != '$BodyEnergyChainCursorKey'")
            }
        }

        /**
         * Drops `heart_rate_days`, the cache of each day's time-weighted heart rate. The local copy
         * of Health Connect keeps heart rate by the minute, which gives every day of a range in one
         * query; until its minutes are built, the newest days are read from samples as before.
         */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `heart_rate_days`")
            }
        }

        /**
         * A drink keeps every nutrient, one row each in `beverage_nutrients`, as a food does; the
         * eleven columns of `beverages` had no room for the other 31. Their values become rows, and
         * the columns leave the table, which SQLite can only do by building it again.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createBeverageNutrientsTable(db)
                LegacyBeverageNutrientColumns.forEach { (column, nutrient) ->
                    db.execSQL(
                        "INSERT INTO `beverage_nutrients` (`beverage_id`, `nutrient`, `value`) " +
                            "SELECT `id`, '${nutrient.name}', `$column` FROM `beverages` WHERE `$column` > 0"
                    )
                }
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `beverages_23` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `category` TEXT,
                        `volume_milliliters` REAL NOT NULL,
                        `hydration_multiplier` REAL NOT NULL,
                        `is_preloaded` INTEGER NOT NULL,
                        `is_deleted` INTEGER NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `updated_at_millis` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                val kept = "`id`, `name`, `category`, `volume_milliliters`, `hydration_multiplier`, " +
                    "`is_preloaded`, `is_deleted`, `sort_order`, `updated_at_millis`"
                db.execSQL("INSERT INTO `beverages_23` ($kept) SELECT $kept FROM `beverages`")
                db.execSQL("DROP TABLE IF EXISTS `beverages`")
                db.execSQL("ALTER TABLE `beverages_23` RENAME TO `beverages`")
            }
        }

        /**
         * The reminders to book planned visits. Creation only: no visit had a reminder before, so
         * there is nothing to backfill.
         */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                createVisitRemindersTable(db)
            }
        }

        /**
         * Only creates the table for the runs' dynamics OpenWatch hands over OpenLink: figures
         * Health Connect has no record type for. Nothing to copy; the next read fills it.
         */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `run_dynamics_minutes` (`device_id` TEXT NOT NULL, " +
                        "`minute_millis` INTEGER NOT NULL, `workout_start_millis` INTEGER NOT NULL, " +
                        "`steps` INTEGER NOT NULL, `cadence_spm` REAL NOT NULL, `step_time_cv_percent` REAL NOT NULL, " +
                        "`contact_ms` REAL, `flight_ms` REAL, `impact_g` REAL NOT NULL, `swing_deg` REAL, " +
                        "`forearm_tilt_deg` REAL, `impact_asymmetry_percent` REAL, `contact_asymmetry_percent` REAL, " +
                        "PRIMARY KEY(`device_id`, `minute_millis`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_run_dynamics_minutes_workout_start_millis` " +
                        "ON `run_dynamics_minutes` (`workout_start_millis`)",
                )
            }
        }

        /**
         * How often a visit repeats, beside its reminder. A column added and left empty: no
         * visit repeated before, so there is nothing to copy. A database that creates the table
         * on the way up, in 23 → 24, already has it.
         */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "visit_reminders", "repeat_months", "INTEGER")
            }
        }

        /**
         * Every migration, in one place. The database builder takes this list, so a migration
         * cannot be written and then left out of it.
         */
        val ALL_MIGRATIONS: Array<Migration>
            get() = arrayOf(
                MIGRATION_1_3,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
                MIGRATION_21_22,
                MIGRATION_22_23,
                MIGRATION_23_24,
                MIGRATION_24_25,
                MIGRATION_25_26,
            )

        /** `ALTER TABLE ADD COLUMN`, skipped when an earlier creation already carries the column. */
        private fun addColumnIfMissing(db: SupportSQLiteDatabase, table: String, column: String, type: String) {
            val present = db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                var found = false
                while (!found && cursor.moveToNext()) {
                    found = nameIndex >= 0 && cursor.getString(nameIndex) == column
                }
                found
            }
            if (!present) db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $type")
        }

        private fun beverageMigration(startVersion: Int): Migration =
            object : Migration(startVersion, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    createBeveragesTable(db)
                }
            }

        private fun createBeverageNutrientsTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `beverage_nutrients` (
                    `beverage_id` TEXT NOT NULL,
                    `nutrient` TEXT NOT NULL,
                    `value` REAL NOT NULL,
                    PRIMARY KEY(`beverage_id`, `nutrient`)
                )
                """.trimIndent()
            )
        }

        private fun createVitalsCacheTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `vitals_daily_aggregates` (
                    `metric` TEXT NOT NULL,
                    `epoch_day` INTEGER NOT NULL,
                    `value_sum` REAL NOT NULL,
                    `secondary_sum` REAL,
                    `sample_count` INTEGER NOT NULL,
                    PRIMARY KEY(`metric`, `epoch_day`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `vitals_sync_cursors` (
                    `metric` TEXT NOT NULL,
                    `changes_token` TEXT,
                    `last_full_sync_millis` INTEGER,
                    PRIMARY KEY(`metric`)
                )
                """.trimIndent()
            )
        }

        private fun createBodyEnergyChainTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `body_energy_days` (
                    `epoch_day` INTEGER NOT NULL,
                    `signature` TEXT NOT NULL,
                    `start_score` INTEGER NOT NULL,
                    `end_score` INTEGER NOT NULL,
                    `charged` INTEGER NOT NULL,
                    `drained` INTEGER NOT NULL,
                    `confidence` TEXT NOT NULL,
                    `confidence_reason` TEXT NOT NULL,
                    `generated_at_millis` INTEGER NOT NULL,
                    `algorithm_version` INTEGER NOT NULL,
                    `bucket_minutes` INTEGER NOT NULL,
                    `heart_rate_sample_count` INTEGER NOT NULL,
                    `hrv_sample_count` INTEGER NOT NULL,
                    `sleep_session_count` INTEGER NOT NULL,
                    `workout_count` INTEGER NOT NULL,
                    `respiratory_sample_count` INTEGER NOT NULL,
                    `has_resting_heart_rate` INTEGER NOT NULL,
                    `has_baseline_resting_heart_rate` INTEGER NOT NULL,
                    `has_observed_max_heart_rate` INTEGER NOT NULL,
                    `has_hrv_baseline` INTEGER NOT NULL,
                    `has_respiratory_baseline` INTEGER NOT NULL,
                    `previous_end_score` INTEGER,
                    `carry_over_floor_applied` INTEGER NOT NULL,
                    `seed_source` TEXT NOT NULL,
                    `calibration_mode` TEXT NOT NULL,
                    PRIMARY KEY(`epoch_day`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `body_energy_buckets` (
                    `epoch_day` INTEGER NOT NULL,
                    `time_millis` INTEGER NOT NULL,
                    `score` INTEGER NOT NULL,
                    `delta` REAL NOT NULL,
                    `state` TEXT NOT NULL,
                    `confidence` TEXT NOT NULL,
                    `charge` REAL NOT NULL,
                    `intensity_drain` REAL NOT NULL,
                    `activity_energy_drain` REAL NOT NULL,
                    `basal_drain` REAL NOT NULL,
                    `stress_drain` REAL NOT NULL,
                    `recovery_debt_drain` REAL NOT NULL,
                    `primary_influence` TEXT NOT NULL,
                    PRIMARY KEY(`epoch_day`, `time_millis`)
                )
                """.trimIndent()
            )
        }

        private fun createSyncedRecordOriginsTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `synced_record_origins` (
                    `client_record_id` TEXT NOT NULL,
                    `origin_package` TEXT NOT NULL,
                    PRIMARY KEY(`client_record_id`)
                )
                """.trimIndent()
            )
        }

        private fun createGarminWellnessTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `garmin_wellness_samples` (
                    `metric` TEXT NOT NULL,
                    `time_millis` INTEGER NOT NULL,
                    `value` INTEGER NOT NULL,
                    PRIMARY KEY(`metric`, `time_millis`)
                )
                """.trimIndent()
            )
        }

        private fun createGarminSleepMinutesTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `garmin_sleep_minutes` (
                    `time_millis` INTEGER NOT NULL,
                    `kind` TEXT NOT NULL,
                    `heart_rate` REAL,
                    `movement` REAL,
                    `activity` REAL,
                    `offset_seconds` INTEGER NOT NULL,
                    `features` BLOB,
                    PRIMARY KEY(`time_millis`)
                )
                """.trimIndent()
            )
        }

        private fun createHeartRateDaysTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `heart_rate_days` (
                    `epoch_day` INTEGER NOT NULL,
                    `signature` TEXT NOT NULL,
                    `average_bpm` REAL NOT NULL,
                    PRIMARY KEY(`epoch_day`)
                )
                """.trimIndent()
            )
        }

        private fun createFoodTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `foods` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `category` TEXT,
                    `amount_grams` REAL NOT NULL,
                    `is_deleted` INTEGER NOT NULL,
                    `sort_order` INTEGER NOT NULL,
                    `updated_at_millis` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `food_nutrients` (
                    `food_id` TEXT NOT NULL,
                    `nutrient` TEXT NOT NULL,
                    `value` REAL NOT NULL,
                    PRIMARY KEY(`food_id`, `nutrient`)
                )
                """.trimIndent()
            )
        }

        private fun createMedicalDocumentTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medical_documents` (
                    `id` TEXT NOT NULL,
                    `file_name` TEXT NOT NULL,
                    `mime_type` TEXT NOT NULL,
                    `size_bytes` INTEGER NOT NULL,
                    `sha256` TEXT NOT NULL,
                    `imported_at_millis` INTEGER NOT NULL,
                    `source_name` TEXT,
                    `stored_name` TEXT NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_medical_documents_sha256` ON `medical_documents` (`sha256`)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medical_document_records` (
                    `document_id` TEXT NOT NULL,
                    `data_source_id` TEXT NOT NULL,
                    `resource_type` TEXT NOT NULL,
                    `resource_id` TEXT NOT NULL,
                    PRIMARY KEY(`document_id`, `data_source_id`, `resource_type`, `resource_id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_medical_document_records_data_source_id_resource_type_resource_id` " +
                    "ON `medical_document_records` (`data_source_id`, `resource_type`, `resource_id`)"
            )
        }

        private fun createScaleWeighInsTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `scale_weigh_ins` (
                    `scale_timestamp` INTEGER NOT NULL,
                    `profile` INTEGER NOT NULL,
                    `time_millis` INTEGER NOT NULL,
                    `weight_kg` REAL,
                    `heart_rate_bpm` INTEGER,
                    `impedance_low_ohm` REAL,
                    `impedance_high_ohm` REAL,
                    `updated_millis` INTEGER NOT NULL,
                    `written_millis` INTEGER,
                    PRIMARY KEY(`scale_timestamp`, `profile`)
                )
                """.trimIndent()
            )
        }

        private fun createMedicationTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medications` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `nickname` TEXT,
                    `form` TEXT NOT NULL,
                    `strength_value` REAL,
                    `strength_unit` TEXT,
                    `active_ingredient` TEXT,
                    `codings` TEXT NOT NULL,
                    `note` TEXT NOT NULL,
                    `color` TEXT,
                    `start_date` TEXT NOT NULL,
                    `end_date` TEXT,
                    `archived_at_millis` INTEGER,
                    `origin_source_uri` TEXT,
                    `origin_resource_type` TEXT,
                    `origin_resource_id` TEXT,
                    `created_at_millis` INTEGER NOT NULL,
                    `updated_at_millis` INTEGER NOT NULL,
                    `deleted_at_millis` INTEGER,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medication_schedules` (
                    `medication_id` TEXT NOT NULL,
                    `effective_from` TEXT NOT NULL,
                    `effective_to` TEXT,
                    `kind` TEXT NOT NULL,
                    `days_of_week` INTEGER NOT NULL,
                    `interval_days` INTEGER,
                    `cycle_on_days` INTEGER,
                    `cycle_off_days` INTEGER,
                    `anchor_date` TEXT,
                    `default_quantity` REAL,
                    PRIMARY KEY(`medication_id`, `effective_from`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medication_schedule_times` (
                    `medication_id` TEXT NOT NULL,
                    `effective_from` TEXT NOT NULL,
                    `time` TEXT NOT NULL,
                    `quantity` REAL NOT NULL,
                    PRIMARY KEY(`medication_id`, `effective_from`, `time`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medication_doses` (
                    `medication_id` TEXT NOT NULL,
                    `slot` TEXT NOT NULL,
                    `date` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `quantity` REAL,
                    `taken_at_millis` INTEGER,
                    `zone_offset_seconds` INTEGER,
                    `updated_at_millis` INTEGER NOT NULL,
                    PRIMARY KEY(`medication_id`, `slot`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_medication_doses_date` ON `medication_doses` (`date`)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `medication_reminder_slots` (
                    `medication_id` TEXT NOT NULL,
                    `slot` TEXT NOT NULL,
                    `due_at_millis` INTEGER NOT NULL,
                    `notified_at_millis` INTEGER,
                    `follow_up_at_millis` INTEGER,
                    `snoozed_until_millis` INTEGER,
                    PRIMARY KEY(`medication_id`, `slot`)
                )
                """.trimIndent()
            )
        }

        private fun createVisitRemindersTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `visit_reminders` (
                    `visit_id` TEXT NOT NULL,
                    `lead_count` INTEGER,
                    `lead_unit` TEXT,
                    `remind_on_epoch_day` INTEGER,
                    `updated_at_millis` INTEGER NOT NULL,
                    `notified_at_millis` INTEGER,
                    `repeat_months` INTEGER,
                    PRIMARY KEY(`visit_id`)
                )
                """.trimIndent()
            )
        }

        private fun createPillIntakesTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `pill_intakes` (
                    `date` TEXT NOT NULL,
                    `taken_at_millis` INTEGER NOT NULL,
                    PRIMARY KEY(`date`)
                )
                """.trimIndent()
            )
        }

        private fun createCycleJournalTables(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `cycle_journal_entries` (
                    `date` TEXT NOT NULL,
                    `bleeding_none` INTEGER NOT NULL,
                    `pain` INTEGER,
                    `mood` INTEGER,
                    `energy` INTEGER,
                    `symptoms` TEXT NOT NULL,
                    `notes` TEXT NOT NULL,
                    `hcg_test` TEXT,
                    `bbt_disturbances` TEXT NOT NULL,
                    `cervical_sensation` TEXT,
                    `cervix_opening` TEXT,
                    `cervix_firmness` TEXT,
                    `cervix_position` TEXT,
                    `desire` INTEGER,
                    `updated_at_millis` INTEGER NOT NULL,
                    PRIMARY KEY(`date`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `cycle_exclusions` (
                    `start_date` TEXT NOT NULL,
                    `reason` TEXT,
                    PRIMARY KEY(`start_date`)
                )
                """.trimIndent()
            )
        }

        /** The table with its nutrient columns, as [MIGRATION_22_23] expects to find it. */
        private fun createBeveragesTable(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `beverages` (
                    `id` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `category` TEXT,
                    `volume_milliliters` REAL NOT NULL,
                    `hydration_multiplier` REAL NOT NULL,
                    `is_preloaded` INTEGER NOT NULL,
                    `is_deleted` INTEGER NOT NULL,
                    `sort_order` INTEGER NOT NULL,
                    `energy_kcal` REAL,
                    `protein_grams` REAL,
                    `total_carbohydrate_grams` REAL,
                    `total_fat_grams` REAL,
                    `dietary_fiber_grams` REAL,
                    `sugar_grams` REAL,
                    `saturated_fat_grams` REAL,
                    `sodium_grams` REAL,
                    `potassium_grams` REAL,
                    `calcium_grams` REAL,
                    `caffeine_grams` REAL,
                    `updated_at_millis` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
        }
    }
}
