package tech.mmarca.openvitals.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

// The statements OpenVitalsDatabase's migrations run to create its tables, a function per table.

internal fun createBeverageNutrientsTable(db: SupportSQLiteDatabase) {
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

internal fun createVitalsCacheTables(db: SupportSQLiteDatabase) {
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

internal fun createBodyEnergyChainTables(db: SupportSQLiteDatabase) {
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

internal fun createSyncedRecordOriginsTable(db: SupportSQLiteDatabase) {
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

internal fun createGarminWellnessTable(db: SupportSQLiteDatabase) {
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

internal fun createGarminSleepMinutesTable(db: SupportSQLiteDatabase) {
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

internal fun createHeartRateDaysTable(db: SupportSQLiteDatabase) {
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

internal fun createFoodTables(db: SupportSQLiteDatabase) {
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

internal fun createMedicalDocumentTables(db: SupportSQLiteDatabase) {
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

internal fun createScaleWeighInsTable(db: SupportSQLiteDatabase) {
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

internal fun createMedicationTables(db: SupportSQLiteDatabase) {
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
            `nutrients` TEXT NOT NULL DEFAULT '{}',
            `supply_count` REAL,
            `supply_counted_at_millis` INTEGER,
            `supply_remind_at` REAL,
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

internal fun createVisitRemindersTable(db: SupportSQLiteDatabase) {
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

internal fun createPillIntakesTable(db: SupportSQLiteDatabase) {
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

internal fun createCycleJournalTables(db: SupportSQLiteDatabase) {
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

/** The table with its nutrient columns, as [OpenVitalsDatabase.MIGRATION_22_23] expects to find it. */
internal fun createBeveragesTable(db: SupportSQLiteDatabase) {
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

internal fun createSleepNotesTable(db: SupportSQLiteDatabase) {
    db.execSQL(
        """
        CREATE TABLE IF NOT EXISTS `sleep_notes` (
            `anchor_millis` INTEGER NOT NULL,
            `text` TEXT NOT NULL,
            `updated_at_millis` INTEGER NOT NULL,
            PRIMARY KEY(`anchor_millis`)
        )
        """.trimIndent()
    )
}
