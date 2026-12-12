package tech.mmarca.openvitals.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import tech.mmarca.openvitals.data.repository.ActivityRepositoryImpl
import tech.mmarca.openvitals.data.repository.CoMapsNavigationRepositoryImpl
import tech.mmarca.openvitals.data.repository.BodyEnergyRepositoryImpl
import tech.mmarca.openvitals.data.repository.BodyRepositoryImpl
import tech.mmarca.openvitals.data.repository.CaffeineRepositoryImpl
import tech.mmarca.openvitals.data.repository.CycleJournalRepositoryImpl
import tech.mmarca.openvitals.data.repository.AssetMedicineCatalog
import tech.mmarca.openvitals.data.repository.MedicationRepositoryImpl
import tech.mmarca.openvitals.data.repository.PillIntakeRepositoryImpl
import tech.mmarca.openvitals.data.repository.RunDynamicsRepositoryImpl
import tech.mmarca.openvitals.data.repository.CycleRepositoryImpl
import tech.mmarca.openvitals.data.repository.FoodRepositoryImpl
import tech.mmarca.openvitals.data.repository.HealthRepositoryImpl
import tech.mmarca.openvitals.data.repository.HeartRepositoryImpl
import tech.mmarca.openvitals.data.repository.HydrationRepositoryImpl
import tech.mmarca.openvitals.data.repository.MedicalDocumentsRepositoryImpl
import tech.mmarca.openvitals.data.repository.VisitReminderRepositoryImpl
import tech.mmarca.openvitals.data.repository.SleepNoteRepositoryImpl
import tech.mmarca.openvitals.data.repository.MedicalRecordsRepositoryImpl
import tech.mmarca.openvitals.data.repository.MindfulnessRepositoryImpl
import tech.mmarca.openvitals.data.repository.NutritionRepositoryImpl
import tech.mmarca.openvitals.data.repository.SleepRepositoryImpl
import tech.mmarca.openvitals.data.repository.VitalsRepositoryImpl
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.CoMapsNavigationRepository
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyRepository
import tech.mmarca.openvitals.data.repository.contract.BodyRepository
import tech.mmarca.openvitals.data.repository.contract.CaffeineRepository
import tech.mmarca.openvitals.data.repository.contract.CycleJournalRepository
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.features.medications.HealthConnectMedicationDoseNutrition
import tech.mmarca.openvitals.features.medications.HealthConnectMedicationRecordMirror
import tech.mmarca.openvitals.features.medications.MedicationDoseNutrition
import tech.mmarca.openvitals.features.medications.MedicationRecordMirror
import tech.mmarca.openvitals.domain.medication.MedicineCatalog
import tech.mmarca.openvitals.data.repository.contract.PillIntakeRepository
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository
import tech.mmarca.openvitals.data.repository.contract.CycleRepository
import tech.mmarca.openvitals.data.repository.contract.FoodRepository
import tech.mmarca.openvitals.data.repository.contract.HealthRepository
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.data.repository.contract.HydrationRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalDocumentsRepository
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.MindfulnessRepository
import tech.mmarca.openvitals.data.repository.contract.NutritionRepository
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindSleepRepository(impl: SleepRepositoryImpl): SleepRepository

    @Binds
    @Singleton
    abstract fun bindActivityRepository(impl: ActivityRepositoryImpl): ActivityRepository

    @Binds
    abstract fun bindCoMapsNavigationRepository(
        impl: CoMapsNavigationRepositoryImpl,
    ): CoMapsNavigationRepository

    @Binds
    @Singleton
    abstract fun bindHealthRepository(impl: HealthRepositoryImpl): HealthRepository

    @Binds
    @Singleton
    abstract fun bindHeartRepository(impl: HeartRepositoryImpl): HeartRepository

    @Binds
    @Singleton
    abstract fun bindHydrationRepository(impl: HydrationRepositoryImpl): HydrationRepository

    @Binds
    @Singleton
    abstract fun bindBodyRepository(impl: BodyRepositoryImpl): BodyRepository

    @Binds
    @Singleton
    abstract fun bindBodyEnergyRepository(impl: BodyEnergyRepositoryImpl): BodyEnergyRepository

    @Binds
    @Singleton
    abstract fun bindNutritionRepository(impl: NutritionRepositoryImpl): NutritionRepository

    @Binds
    @Singleton
    abstract fun bindFoodRepository(impl: FoodRepositoryImpl): FoodRepository

    @Binds
    @Singleton
    abstract fun bindCaffeineRepository(impl: CaffeineRepositoryImpl): CaffeineRepository

    @Binds
    @Singleton
    abstract fun bindMindfulnessRepository(impl: MindfulnessRepositoryImpl): MindfulnessRepository

    @Binds
    @Singleton
    abstract fun bindMedicalRecordsRepository(impl: MedicalRecordsRepositoryImpl): MedicalRecordsRepository

    @Binds
    @Singleton
    abstract fun bindMedicalDocumentsRepository(impl: MedicalDocumentsRepositoryImpl): MedicalDocumentsRepository

    @Binds
    @Singleton
    abstract fun bindVisitReminderRepository(impl: VisitReminderRepositoryImpl): VisitReminderRepository

    @Binds
    @Singleton
    abstract fun bindSleepNoteRepository(impl: SleepNoteRepositoryImpl): SleepNoteRepository

    @Binds
    @Singleton
    abstract fun bindCycleRepository(impl: CycleRepositoryImpl): CycleRepository

    @Binds
    @Singleton
    abstract fun bindCycleJournalRepository(impl: CycleJournalRepositoryImpl): CycleJournalRepository

    @Binds
    @Singleton
    abstract fun bindPillIntakeRepository(impl: PillIntakeRepositoryImpl): PillIntakeRepository

    @Binds
    @Singleton
    abstract fun bindMedicationRepository(impl: MedicationRepositoryImpl): MedicationRepository

    @Binds
    @Singleton
    abstract fun bindMedicationRecordMirror(impl: HealthConnectMedicationRecordMirror): MedicationRecordMirror

    @Binds
    @Singleton
    abstract fun bindMedicationDoseNutrition(impl: HealthConnectMedicationDoseNutrition): MedicationDoseNutrition

    @Binds
    @Singleton
    abstract fun bindMedicineCatalog(impl: AssetMedicineCatalog): MedicineCatalog

    @Binds
    abstract fun bindMedicineRegisters(impl: tech.mmarca.openvitals.data.repository.MedicineRegisterStore): tech.mmarca.openvitals.data.repository.MedicineRegisters

    @Binds
    @Singleton
    abstract fun bindRunDynamicsRepository(impl: RunDynamicsRepositoryImpl): RunDynamicsRepository

    @Binds
    @Singleton
    abstract fun bindVitalsRepository(impl: VitalsRepositoryImpl): VitalsRepository
}
