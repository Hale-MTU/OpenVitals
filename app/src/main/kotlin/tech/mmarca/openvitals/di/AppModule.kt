package tech.mmarca.openvitals.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.presentation.CurrentLocaleStrings
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.data.local.OpenVitalsDatabase
import tech.mmarca.openvitals.data.local.beverage.BeverageDao
import tech.mmarca.openvitals.data.local.bodyenergy.BodyEnergyTimelineDao
import tech.mmarca.openvitals.data.local.cycle.CycleJournalDao
import tech.mmarca.openvitals.data.local.cycle.PillIntakeDao
import tech.mmarca.openvitals.data.local.medical.VisitReminderDao
import tech.mmarca.openvitals.data.local.sleep.SleepNoteDao
import tech.mmarca.openvitals.data.local.medication.MedicationDao
import tech.mmarca.openvitals.data.local.food.FoodDao
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentDao
import tech.mmarca.openvitals.data.local.rundynamics.RunDynamicsDao
import tech.mmarca.openvitals.data.local.syncorigin.SyncedRecordOriginDao
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.domain.preferences.SystemUnitSystemProvider
import tech.mmarca.openvitals.features.manualentry.phonesensor.AndroidPhoneOximetrySensor
import tech.mmarca.openvitals.features.manualentry.phonesensor.PhoneVitalsSensor

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDispatcherProvider(): DispatcherProvider = DefaultDispatcherProvider

    @Provides
    @Singleton
    fun providePhoneVitalsSensor(@ApplicationContext context: Context): PhoneVitalsSensor =
        AndroidPhoneOximetrySensor(context)

    @Provides
    @Singleton
    fun provideOpenVitalsDatabase(@ApplicationContext context: Context): OpenVitalsDatabase =
        Room.databaseBuilder(
            context,
            OpenVitalsDatabase::class.java,
            "openvitals.db",
        ).addMigrations(*OpenVitalsDatabase.ALL_MIGRATIONS).build()

    @Provides
    @Singleton
    fun provideBodyEnergyTimelineDao(database: OpenVitalsDatabase): BodyEnergyTimelineDao =
        database.bodyEnergyTimelineDao()

    @Provides
    @Singleton
    fun provideBeverageDao(database: OpenVitalsDatabase): BeverageDao =
        database.beverageDao()

    @Provides
    @Singleton
    fun provideFoodDao(database: OpenVitalsDatabase): FoodDao =
        database.foodDao()

    @Provides
    @Singleton
    fun provideCycleJournalDao(database: OpenVitalsDatabase): CycleJournalDao =
        database.cycleJournalDao()

    @Provides
    @Singleton
    fun providePillIntakeDao(database: OpenVitalsDatabase): PillIntakeDao =
        database.pillIntakeDao()

    @Provides
    @Singleton
    fun provideMedicationDao(database: OpenVitalsDatabase): MedicationDao =
        database.medicationDao()

    @Provides
    @Singleton
    fun provideVisitReminderDao(database: OpenVitalsDatabase): VisitReminderDao =
        database.visitReminderDao()

    @Provides
    @Singleton
    fun provideRunDynamicsDao(database: OpenVitalsDatabase): RunDynamicsDao =
        database.runDynamicsDao()

    @Provides
    @Singleton
    fun provideSleepNoteDao(database: OpenVitalsDatabase): SleepNoteDao =
        database.sleepNoteDao()

    @Provides
    @Singleton
    fun provideMedicalDocumentDao(database: OpenVitalsDatabase): MedicalDocumentDao =
        database.medicalDocumentDao()


    @Provides
    @Singleton
    fun provideSyncedRecordOriginDao(database: OpenVitalsDatabase): SyncedRecordOriginDao =
        database.syncedRecordOriginDao()

    @Provides
    @Singleton
    fun provideSystemUnitSystemProvider(): SystemUnitSystemProvider =
        SystemUnitSystemProvider.Default

    @Provides
    @Singleton
    fun provideUnitFormatter(
        @ApplicationContext context: Context,
        preferencesRepository: PreferencesRepository,
    ): UnitFormatter {
        val strings = CurrentLocaleStrings(context)
        return UnitFormatter(
            unitSystemProvider = { preferencesRepository.unitSystem },
            unitOverrideProvider = { preferencesRepository.unitOverride(it) },
            heartRateUnitProvider = { strings.get(R.string.unit_bpm) },
        )
    }

    @Provides
    @Singleton
    fun provideDateTimeFormatterProvider(): DateTimeFormatterProvider =
        DateTimeFormatterProvider()
}
