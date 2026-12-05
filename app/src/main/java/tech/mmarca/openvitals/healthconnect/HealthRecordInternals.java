package tech.mmarca.openvitals.healthconnect;

import android.annotation.SuppressLint;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.health.connect.client.aggregate.AggregateMetric;
import androidx.health.connect.client.records.ExerciseLap;
import androidx.health.connect.client.records.ExerciseRouteResult;
import androidx.health.connect.client.records.ExerciseSegment;
import androidx.health.connect.client.records.ExerciseSessionRecord;
import androidx.health.connect.client.records.InstantaneousRecord;
import androidx.health.connect.client.records.IntervalRecord;
import androidx.health.connect.client.records.PlannedExerciseBlock;
import androidx.health.connect.client.records.PlannedExerciseSessionRecord;
import androidx.health.connect.client.records.Record;
import androidx.health.connect.client.records.metadata.DataOrigin;
import androidx.health.connect.client.records.metadata.Device;
import androidx.health.connect.client.records.metadata.Metadata;
import androidx.health.connect.client.response.InsertRecordsResponse;
import androidx.health.connect.client.response.ReadRecordResponse;
import androidx.health.connect.client.response.ReadRecordsResponse;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Builds the parts of a record that only Health Connect fills in: the id, the writing app and the
 * last-modified time together, a route that needs consent, and a plan's completed session. It also
 * reads when a record of any type is, which the library's Kotlin API offers one type at a time, and
 * builds the responses a client answers with, which the library keeps to itself.
 *
 * The local copy of Health Connect has to hand a stored record back exactly as Health Connect
 * returned it, and the library's Kotlin API has no public way to do that. The constructors used
 * here are `internal` in Kotlin, which is public to Java. That is why this file is Java, and why it
 * is the only place that may call them: a library upgrade that changes one fails this file at
 * compile time, where a reflective call would fail at run time under R8.
 */
public final class HealthRecordInternals {

    private HealthRecordInternals() {
    }

    /**
     * True for a record that covers a span, false for a reading at one moment. The library's two
     * interfaces for this are `internal` too; every record type implements one of them.
     */
    public static boolean coversSpan(@NonNull Record record) {
        return record instanceof IntervalRecord;
    }

    /** The start of a span, or the moment of a reading. */
    @NonNull
    public static Instant startTime(@NonNull Record record) {
        if (record instanceof IntervalRecord) {
            return ((IntervalRecord) record).getStartTime();
        }
        return ((InstantaneousRecord) record).getTime();
    }

    @Nullable
    public static ZoneOffset startZoneOffset(@NonNull Record record) {
        if (record instanceof IntervalRecord) {
            return ((IntervalRecord) record).getStartZoneOffset();
        }
        return ((InstantaneousRecord) record).getZoneOffset();
    }

    /** The end of a span, or the moment of a reading. */
    @NonNull
    public static Instant endTime(@NonNull Record record) {
        if (record instanceof IntervalRecord) {
            return ((IntervalRecord) record).getEndTime();
        }
        return ((InstantaneousRecord) record).getTime();
    }

    @Nullable
    public static ZoneOffset endZoneOffset(@NonNull Record record) {
        if (record instanceof IntervalRecord) {
            return ((IntervalRecord) record).getEndZoneOffset();
        }
        return ((InstantaneousRecord) record).getZoneOffset();
    }

    @NonNull
    public static Metadata metadata(
            int recordingMethod,
            @NonNull String id,
            @NonNull DataOrigin dataOrigin,
            @NonNull Instant lastModifiedTime,
            @Nullable String clientRecordId,
            long clientRecordVersion,
            @Nullable Device device
    ) {
        return new Metadata(
                recordingMethod,
                id,
                dataOrigin,
                lastModifiedTime,
                clientRecordId,
                clientRecordVersion,
                device
        );
    }

    @NonNull
    public static ExerciseSessionRecord exerciseSession(
            @NonNull Instant startTime,
            @Nullable ZoneOffset startZoneOffset,
            @NonNull Instant endTime,
            @Nullable ZoneOffset endZoneOffset,
            @NonNull Metadata metadata,
            int exerciseType,
            @Nullable String title,
            @Nullable String notes,
            @NonNull List<ExerciseSegment> segments,
            @NonNull List<ExerciseLap> laps,
            @NonNull ExerciseRouteResult exerciseRouteResult,
            @Nullable String plannedExerciseSessionId,
            @Nullable Float rateOfPerceivedExertion
    ) {
        return new ExerciseSessionRecord(
                startTime,
                startZoneOffset,
                endTime,
                endZoneOffset,
                metadata,
                exerciseType,
                title,
                notes,
                segments,
                laps,
                exerciseRouteResult,
                plannedExerciseSessionId,
                rateOfPerceivedExertion
        );
    }

    @NonNull
    public static PlannedExerciseSessionRecord plannedExerciseSession(
            @NonNull Instant startTime,
            @Nullable ZoneOffset startZoneOffset,
            @NonNull Instant endTime,
            @Nullable ZoneOffset endZoneOffset,
            @NonNull Metadata metadata,
            boolean hasExplicitTime,
            int exerciseType,
            @Nullable String completedExerciseSessionId,
            @NonNull List<PlannedExerciseBlock> blocks,
            @Nullable String title,
            @Nullable String notes
    ) {
        return new PlannedExerciseSessionRecord(
                startTime,
                startZoneOffset,
                endTime,
                endZoneOffset,
                metadata,
                hasExplicitTime,
                exerciseType,
                completedExerciseSessionId,
                blocks,
                title,
                notes
        );
    }

    /*
     * The answers a client gives. The local copy answers as Health Connect does, and the library
     * keeps the constructors of its responses to itself.
     */

    @NonNull
    @SuppressLint("RestrictedApi")
    public static <T extends Record> ReadRecordsResponse<T> readRecordsResponse(
            @NonNull List<? extends T> records,
            @Nullable String pageToken
    ) {
        return new ReadRecordsResponse<>(records, pageToken);
    }

    @NonNull
    @SuppressLint("RestrictedApi")
    public static <T extends Record> ReadRecordResponse<T> readRecordResponse(@NonNull T record) {
        return new ReadRecordResponse<>(record);
    }

    @NonNull
    @SuppressLint("RestrictedApi")
    public static InsertRecordsResponse insertRecordsResponse(@NonNull List<String> recordIds) {
        return new InsertRecordsResponse(recordIds);
    }

    /**
     * The name Health Connect gives an aggregate metric, such as {@code Steps_count_total}. It is
     * built from strings in the library, so it stays the same under R8, which is why the copy keys
     * its kept totals by it.
     */
    @NonNull
    @SuppressLint("RestrictedApi")
    public static String metricKey(@NonNull AggregateMetric<?> metric) {
        return metric.getMetricKey();
    }
}
