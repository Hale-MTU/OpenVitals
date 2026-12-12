package tech.mmarca.openvitals.data.repository.contract

import kotlinx.coroutines.flow.StateFlow

/**
 * The daily drinking target, in liters, and whether what the user drinks counts in the
 * day's scores. The target is clamped on write; read it back for the stored value.
 */
interface HydrationGoalPreferences {

    var hydrationDailyGoalLiters: Double

    /**
     * The goal as the user chose it, or null while they never did and the default holds. Only a
     * chosen goal is shared with OpenWatch, so a default never replaces a goal set there.
     */
    val hydrationGoalChoiceLitersFlow: StateFlow<Double?>

    /** Back to the default goal, as when the goal was cleared in another app. */
    fun resetHydrationDailyGoal()

    /**
     * Whether hydration counts in Daily Readiness, Body Energy and the stress estimate. On
     * until the user turns it off, for someone who does not log what they drink (#440).
     */
    var hydrationCountsInReadiness: Boolean
}
