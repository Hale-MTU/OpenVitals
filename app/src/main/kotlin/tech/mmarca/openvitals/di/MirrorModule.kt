package tech.mmarca.openvitals.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import kotlinx.coroutines.Dispatchers
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorAggregateDao
import tech.mmarca.openvitals.data.mirror.db.MirrorMedicalDao
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import javax.inject.Singleton

/** The local copy of Health Connect. Building it opens nothing: the file is opened by the first query. */
@Module
@InstallIn(SingletonComponent::class)
object MirrorModule {

    @Provides
    @Singleton
    fun provideHealthMirrorDatabase(@ApplicationContext context: Context): HealthMirrorDatabase =
        Room.databaseBuilder(
            context,
            HealthMirrorDatabase::class.java,
            HealthMirrorDatabase.FILE_NAME,
        )
            // Not Room's default four-thread executor: a dashboard starts some twenty reads at once,
            // and on that executor a read of nothing waited 60 ms on average behind the others.
            .setQueryCoroutineContext(Dispatchers.IO)
            .addMigrations(*HealthMirrorDatabase.ALL_MIGRATIONS)
            .build()

    @Provides
    @Singleton
    fun provideMirrorRecordDao(database: HealthMirrorDatabase): MirrorRecordDao = database.recordDao()

    @Provides
    @Singleton
    fun provideMirrorAggregateDao(database: HealthMirrorDatabase): MirrorAggregateDao = database.aggregateDao()

    @Provides
    @Singleton
    fun provideMirrorMedicalDao(database: HealthMirrorDatabase): MirrorMedicalDao = database.medicalDao()

    @Provides
    @Singleton
    fun provideMirrorStateDao(database: HealthMirrorDatabase): MirrorStateDao = database.stateDao()
}
