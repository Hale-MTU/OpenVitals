package tech.mmarca.openvitals.navigation

import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.reminders.ReminderKind
import tech.mmarca.openvitals.features.medications.MedicationDetailScreen
import tech.mmarca.openvitals.features.medications.MedicationEditorScreen
import tech.mmarca.openvitals.features.medications.MedicationsScreen

/** The medications area: the day's doses and the list, one medication, and the editor that adds or changes one. */
internal fun NavGraphBuilder.medicationRoutes(
    navController: NavHostController,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
) {
    composable(Screen.Medications.route) {
        MedicationsScreen(
            viewModel = hiltViewModel(),
            dateTimeFormatterProvider = dateTimeFormatterProvider,
            onAddMedication = { navController.navigate(Screen.MedicationEditor.createRoute()) { launchSingleTop = true } },
            onOpenMedication = { id -> navController.navigate(Screen.MedicationDetail.createRoute(id)) { launchSingleTop = true } },
            onExportList = { navController.navigate(Screen.SettingsReportExport.medicationListRoute) { launchSingleTop = true } },
            onOpenReminders = { navController.navigate(Screen.SettingsReminders.createRoute(ReminderKind.MEDICATIONS)) { launchSingleTop = true } },
        )
    }

    composable(
        route = Screen.MedicationDetail.route,
        arguments = listOf(navArgument(MEDICATION_ID_ARG) { type = NavType.StringType }),
    ) {
        MedicationDetailScreen(
            viewModel = hiltViewModel(),
            dateTimeFormatterProvider = dateTimeFormatterProvider,
            onEdit = { id -> navController.navigate(Screen.MedicationEditor.createRoute(id)) { launchSingleTop = true } },
            onDeleted = { navController.popBackStack() },
            onOpenRecord = { ref -> navController.navigate(Screen.MedicalRecordDetail.createRoute(ref)) { launchSingleTop = true } },
            onOpenMedicalRecords = { navController.navigate(Screen.MedicalRecords.route) { launchSingleTop = true } },
            onOpenReminders = { navController.navigate(Screen.SettingsReminders.createRoute(ReminderKind.MEDICATIONS)) { launchSingleTop = true } },
        )
    }

    composable(
        route = Screen.MedicationEditor.routePattern,
        arguments = listOf(MEDICATION_ID_ARG, MEDICATION_RECORD_SOURCE_ARG, MEDICATION_RECORD_TYPE_ARG, MEDICATION_RECORD_ID_ARG).map { name ->
            navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }
        },
    ) {
        MedicationEditorScreen(
            viewModel = hiltViewModel(),
            dateTimeFormatterProvider = dateTimeFormatterProvider,
            onDone = { navController.popBackStack() },
            onOpenMedicineNames = { navController.navigate(Screen.SettingsMedicineNames.route) { launchSingleTop = true } },
        )
    }
}
