package tech.mmarca.openvitals.features.manualentry.body

import androidx.lifecycle.SavedStateHandle
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.navigation.BODY_ENTRY_ID_ARG
import tech.mmarca.openvitals.navigation.BODY_MEASUREMENT_TYPE_ARG
import tech.mmarca.openvitals.domain.model.BodyMeasurementEntry
import tech.mmarca.openvitals.domain.model.BodyMeasurementType
import tech.mmarca.openvitals.domain.model.BodyMeasurementWriteRequest
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.data.repository.contract.BodyRepository
import tech.mmarca.openvitals.util.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class BodyMeasurementEntryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test fun `a single type checks its write permission`() = runTest {
        val vm = viewModel(bodyRepo(), type = BodyMeasurementType.BODY_FAT)

        vm.start()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(listOf(BodyMeasurementType.BODY_FAT), state.types)
        assertFalse(state.isCheckingPermission)
        assertEquals(setOf(BodyMeasurementType.BODY_FAT), state.grantedTypes)
        assertFalse(state.needsWritePermission)
        // The save command starts at rest.
        assertFalse(state.isSavingEntry)
        assertFalse(state.saveCompleted)
        assertNull(state.entryError)
        assertNull(state.writeError)
    }

    @Test fun `a command at rest is idle`() = runTest {
        val vm = viewModel(bodyRepo())

        // Straight out of the constructor, before anything has been dispatched.
        assertFalse(vm.uiState.value.isSavingEntry)
        assertFalse(vm.uiState.value.saveCompleted)
        assertNull(vm.uiState.value.entryError)
        assertNull(vm.uiState.value.writeError)

        // ...and still at rest once the permission probe settled.
        vm.start()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isSavingEntry)
        assertFalse(vm.uiState.value.saveCompleted)
        assertNull(vm.uiState.value.entryError)
        assertNull(vm.uiState.value.writeError)
    }

    @Test fun `opened without a type the form is a weigh-in`() = runTest {
        val vm = viewModel(bodyRepo())

        vm.start()
        advanceUntilIdle()

        assertEquals(BodyCompositionTypes, vm.uiState.value.types)
        assertTrue(vm.uiState.value.isComposition)
        assertTrue(vm.uiState.value.offersPercent(BodyMeasurementType.BODY_WATER_MASS))
        assertTrue(vm.uiState.value.offersPercent(BodyMeasurementType.LEAN_MASS))
        assertTrue(vm.uiState.value.offersPercent(BodyMeasurementType.BONE_MASS))
        assertFalse(vm.uiState.value.offersPercent(BodyMeasurementType.WEIGHT))
        // Body water opens as a percentage as before; lean and bone mass still open as a mass.
        assertEquals(BodyMassInput.PERCENT, vm.uiState.value.massInputFor(BodyMeasurementType.BODY_WATER_MASS))
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.BONE_MASS))
    }

    @Test fun `a failed save carries the failure to the form, not an exception`() = runTest {
        val repo = bodyRepo()
        coEvery { repo.writeBodyMeasurementEntries(any()) } throws RuntimeException("the provider hung up")
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "72.5")
        vm.save()
        advanceUntilIdle()

        assertEquals(BodyMeasurementEntryError.WRITE_FAILED, vm.uiState.value.entryError)
        assertEquals(ScreenError.Message("the provider hung up"), vm.uiState.value.writeError)
        assertFalse(vm.uiState.value.isSavingEntry)
        assertFalse(vm.uiState.value.saveCompleted)
    }

    @Test fun `editing a field clears the failure the last attempt left behind`() = runTest {
        val repo = bodyRepo()
        coEvery { repo.writeBodyMeasurementEntries(any()) } throws RuntimeException("boom")
        val vm = startedViewModel(repo)
        vm.updateInput(BodyMeasurementType.WEIGHT, "72.5")
        vm.save()
        advanceUntilIdle()
        assertEquals(ScreenError.Message("boom"), vm.uiState.value.writeError)

        vm.updateInput(BodyMeasurementType.WEIGHT, "73")

        assertNull(vm.uiState.value.entryError)
        assertNull(vm.uiState.value.writeError)
    }

    @Test fun `a weigh-in writes every filled value in one call, at one time`() = runTest {
        val repo = bodyRepo()
        val written = slot<List<BodyMeasurementWriteRequest>>()
        coEvery { repo.writeBodyMeasurementEntries(capture(written)) } answers { written.captured.map { "id" } }
        val vm = startedViewModel(repo)
        val selectedTime = Instant.parse("2026-05-20T07:30:00Z")

        vm.updateEntryTime(selectedTime)
        vm.updateInput(BodyMeasurementType.BMR, "1712")
        vm.updateInput(BodyMeasurementType.WEIGHT, "80,4")
        vm.updateInput(BodyMeasurementType.BODY_FAT, "21.5")
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "60.1")
        vm.updateInput(BodyMeasurementType.BONE_MASS, "3.2")
        vm.save()
        advanceUntilIdle()

        // Form order, the blank body water skipped.
        assertEquals(
            listOf(
                BodyMeasurementType.WEIGHT,
                BodyMeasurementType.BODY_FAT,
                BodyMeasurementType.LEAN_MASS,
                BodyMeasurementType.BONE_MASS,
                BodyMeasurementType.BMR,
            ),
            written.captured.map { it.type },
        )
        assertEquals(listOf(80.4, 21.5, 60.1, 3.2, 1712.0), written.captured.map { it.value })
        assertTrue(written.captured.all { it.time == selectedTime })
        assertTrue(vm.uiState.value.saveCompleted)
        assertTrue(vm.uiState.value.inputs.isEmpty())

        vm.onSaveCompletedHandled()
        assertFalse(vm.uiState.value.saveCompleted)
    }

    @Test fun `body water as a percentage is saved as that share of the weight on the form`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                requests.single { it.type == BodyMeasurementType.BODY_WATER_MASS }.value == 44.0
            })
        }
    }

    @Test fun `body water as a percentage needs the weight beside it`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.save()

        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.WEIGHT), vm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `body water typed as a mass is read in the weight unit`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)
        val imperial = BodyEntryUnits(mass = UnitSystem.IMPERIAL)

        vm.setMassInputMode(BodyMeasurementType.BODY_WATER_MASS, BodyMassInput.MASS)
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "100")
        vm.save(imperial)
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                val request = requests.single()
                request.type == BodyMeasurementType.BODY_WATER_MASS && abs(request.value - 45.359) < 0.001
            })
        }
    }

    @Test fun `each percent-capable mass switches between percentage and mass on its own`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        // Body water keeps its percentage default; lean mass switched to a percentage;
        // bone mass left alone, still a mass in kg.
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "75")
        vm.updateInput(BodyMeasurementType.BONE_MASS, "3.2")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.BODY_WATER_MASS }.value - 44.0) < 0.001 &&
                    abs(requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value - 60.0) < 0.001 &&
                    abs(requests.single { it.type == BodyMeasurementType.BONE_MASS }.value - 3.2) < 0.001
            })
        }
    }

    @Test fun `lean mass as a percentage needs the weight beside it`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "75")
        vm.save()

        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.WEIGHT), vm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `a percentage over a hundred marks its field and writes nothing`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.setMassInputMode(BodyMeasurementType.BONE_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.BONE_MASS, "101")
        vm.save()

        assertEquals(BodyMeasurementEntryError.INVALID_VALUE, vm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.BONE_MASS), vm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `a mass above the weight on the form is flagged on save for each percent-capable mass`() = runTest {
        // The switch refuses this mass as a share over 100%; Save flags the same fields the
        // same way (INVALID_VALUE on the field, nothing written) instead of writing it.
        PercentCapableMassTypes.forEach { type ->
            val repo = bodyRepo()
            val vm = startedViewModel(repo)
            if (type == BodyMeasurementType.BODY_WATER_MASS) {
                vm.setMassInputMode(type, BodyMassInput.MASS)
            }
            vm.updateInput(BodyMeasurementType.WEIGHT, "80")
            vm.updateInput(type, "90")
            vm.save()

            assertEquals("$type error", BodyMeasurementEntryError.INVALID_VALUE, vm.uiState.value.entryError)
            assertEquals("$type flag", setOf(type), vm.uiState.value.invalidTypes)
            coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
        }
    }

    @Test fun `a mass at or below the weight on the form still saves for each percent-capable mass`() = runTest {
        // 80 kg at 80 kg is exactly 100% and allowed, as is anything below it.
        listOf("80", "60").forEach { mass ->
            PercentCapableMassTypes.forEach { type ->
                val repo = bodyRepo()
                val vm = startedViewModel(repo)
                if (type == BodyMeasurementType.BODY_WATER_MASS) {
                    vm.setMassInputMode(type, BodyMassInput.MASS)
                }
                vm.updateInput(BodyMeasurementType.WEIGHT, "80")
                vm.updateInput(type, mass)
                vm.save()
                advanceUntilIdle()

                coVerify {
                    repo.writeBodyMeasurementEntries(match { requests ->
                        abs(requests.single { it.type == type }.value - mass.toDouble()) < 0.001 &&
                            abs(requests.single { it.type == BodyMeasurementType.WEIGHT }.value - 80.0) < 0.001
                    })
                }
                assertTrue("$type/$mass saved", vm.uiState.value.saveCompleted)
            }
        }
    }

    @Test fun `a percentage typed into a field still set to kg is flagged when above the weight`() = runTest {
        // Lean mass opens as a mass, so typing the share (112) instead of switching first
        // is read as 112 kg — above the 80 kg beside it, and flagged like an over-100% mass.
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "112")
        vm.save()

        assertEquals(BodyMeasurementEntryError.INVALID_VALUE, vm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.LEAN_MASS), vm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `a mass with no weight on the form still saves`() = runTest {
        // No weight beside it means nothing to compare against, so no new flagging.
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.LEAN_MASS, "90")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value == 90.0
            })
        }
        assertTrue(vm.uiState.value.saveCompleted)
    }

    @Test fun `an imperial mass is compared with the weight in the same unit`() = runTest {
        val imperial = BodyEntryUnits(mass = UnitSystem.IMPERIAL)

        // 132.28 lb is below 176.37 lb (60 kg at 80 kg) even though it is above 80 as a number.
        val belowRepo = bodyRepo()
        val belowVm = startedViewModel(belowRepo)
        belowVm.start(imperial)
        belowVm.updateInput(BodyMeasurementType.WEIGHT, "176.37")
        belowVm.updateInput(BodyMeasurementType.LEAN_MASS, "132.28")
        belowVm.save(imperial)
        advanceUntilIdle()
        coVerify {
            belowRepo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value - 60.0) < 0.01
            })
        }

        // 198.42 lb is 90 kg, above the same 80 kg weight, and is flagged.
        val aboveRepo = bodyRepo()
        val aboveVm = startedViewModel(aboveRepo)
        aboveVm.start(imperial)
        aboveVm.updateInput(BodyMeasurementType.WEIGHT, "176.37")
        aboveVm.updateInput(BodyMeasurementType.LEAN_MASS, "198.42")
        aboveVm.save(imperial)

        assertEquals(BodyMeasurementEntryError.INVALID_VALUE, aboveVm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.LEAN_MASS), aboveVm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { aboveRepo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `switching a typed percentage to mass converts it against the weight on the form`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.setMassInputMode(BodyMeasurementType.BODY_WATER_MASS, BodyMassInput.MASS)

        assertEquals("44", vm.uiState.value.inputs[BodyMeasurementType.BODY_WATER_MASS])

        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.BODY_WATER_MASS }.value - 44.0) < 0.001
            })
        }
    }

    @Test fun `switching a typed mass to a percentage converts it against the weight on the form`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "60")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)

        assertEquals("75", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])

        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value - 60.0) < 0.001
            })
        }
        // The next weigh-in on this form opens in the default readings again.
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        assertEquals(BodyMassInput.PERCENT, vm.uiState.value.massInputFor(BodyMeasurementType.BODY_WATER_MASS))
    }

    @Test fun `switching a reading with no weight beside it holds the switch and explains`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.LEAN_MASS, "60")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)

        // Neither the mode nor the typed number is lost; the banner says what is missing.
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        assertEquals("60", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertTrue(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)

        // Typing the weight lets the same tap convert.
        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        assertEquals(BodyMassInput.PERCENT, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        assertEquals("75", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])
        assertNull(vm.uiState.value.entryError)
    }

    @Test fun `clearing the last percent value clears the flagged weight`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "75")
        vm.save()
        assertEquals(setOf(BodyMeasurementType.WEIGHT), vm.uiState.value.invalidTypes)
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)

        vm.updateInput(BodyMeasurementType.LEAN_MASS, "")

        assertFalse(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)
        assertNull(vm.uiState.value.entryError)
    }

    @Test fun `a hundred percent is accepted and zero is not`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.setMassInputMode(BodyMeasurementType.BONE_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.BONE_MASS, "100")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.BONE_MASS }.value - 80.0) < 0.001
            })
        }

        val zeroRepo = bodyRepo()
        val zeroVm = startedViewModel(zeroRepo)
        zeroVm.updateInput(BodyMeasurementType.WEIGHT, "80")
        zeroVm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        zeroVm.updateInput(BodyMeasurementType.LEAN_MASS, "0")
        zeroVm.save()

        assertEquals(BodyMeasurementEntryError.INVALID_VALUE, zeroVm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.LEAN_MASS), zeroVm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { zeroRepo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `lean mass alone is a mass with no percentage to switch to`() = runTest {
        val repo = bodyRepo()
        val vm = viewModel(repo, type = BodyMeasurementType.LEAN_MASS)

        vm.start()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.offersPercent(BodyMeasurementType.LEAN_MASS))
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))

        vm.updateInput(BodyMeasurementType.LEAN_MASS, "60")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                requests.single().type == BodyMeasurementType.LEAN_MASS &&
                    abs(requests.single().value - 60.0) < 0.001
            })
        }
    }

    @Test fun `switching with unusable text holds the switch and flags the field`() = runTest {
        // Unparseable text, pasted NaN, a zero percent, and a percent over a hundred hold their
        // switch — mode and text stay put, the field is flagged — rather than being
        // reinterpreted or erased.
        val cases = listOf(
            Triple(BodyMeasurementType.LEAN_MASS, "lots", BodyMassInput.PERCENT),
            Triple(BodyMeasurementType.BODY_WATER_MASS, "NaN", BodyMassInput.MASS),
            Triple(BodyMeasurementType.BODY_WATER_MASS, "0", BodyMassInput.MASS),
            Triple(BodyMeasurementType.BONE_MASS, "101", BodyMassInput.MASS),
        )
        cases.forEach { (type, text, target) ->
            val vm = startedViewModel(bodyRepo())
            vm.updateInput(BodyMeasurementType.WEIGHT, "80")
            val heldMode = if (type == BodyMeasurementType.LEAN_MASS) BodyMassInput.MASS else BodyMassInput.PERCENT
            if (type != BodyMeasurementType.LEAN_MASS) {
                vm.setMassInputMode(type, BodyMassInput.PERCENT)
            }
            vm.updateInput(type, text)
            vm.setMassInputMode(type, target)
            assertEquals("$type/$text mode", heldMode, vm.uiState.value.massInputFor(type))
            assertEquals("$type/$text text", text, vm.uiState.value.inputs[type])
            assertEquals("$type/$text error", BodyMeasurementEntryError.INVALID_VALUE, vm.uiState.value.entryError)
            assertTrue("$type/$text flag", type in vm.uiState.value.invalidTypes)
        }
    }

    @Test fun `switching a comma decimal mass to percent converts it`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "59,5")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)

        assertEquals("74.38", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])
    }

    @Test fun `switching a typed imperial mass to percent and back converts in pounds and saves in kilograms`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)
        val imperial = BodyEntryUnits(mass = UnitSystem.IMPERIAL)

        vm.start(imperial)
        vm.updateInput(BodyMeasurementType.WEIGHT, "176.37")
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "132.28")
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        assertEquals("75", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])

        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.setMassInputMode(BodyMeasurementType.BODY_WATER_MASS, BodyMassInput.MASS)
        assertEquals("97", vm.uiState.value.inputs[BodyMeasurementType.BODY_WATER_MASS])

        vm.save(imperial)
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value - 60.0) < 0.01 &&
                    abs(requests.single { it.type == BodyMeasurementType.BODY_WATER_MASS }.value - 44.0) < 0.01
            })
        }
    }

    @Test fun `a percentage typed before the weight still saves against that weight`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "75")
        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.writeBodyMeasurementEntries(match { requests ->
                abs(requests.single { it.type == BodyMeasurementType.LEAN_MASS }.value - 60.0) < 0.001
            })
        }
    }

    @Test fun `the needs-weight explanation tracks percent edits and permission refreshes`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.PERCENT)
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "75")
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "55")
        vm.save()
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertTrue(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)

        // Switching a filled percent field with no weight beside it holds: lean stays a
        // percentage with its text, and the explanation stays with the flagged weight.
        vm.setMassInputMode(BodyMeasurementType.LEAN_MASS, BodyMassInput.MASS)
        assertEquals(BodyMassInput.PERCENT, vm.uiState.value.massInputFor(BodyMeasurementType.LEAN_MASS))
        assertEquals("75", vm.uiState.value.inputs[BodyMeasurementType.LEAN_MASS])
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertTrue(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)

        // A permission re-check (e.g. returning to the form) keeps banner and flag together.
        vm.refreshPermission()
        advanceUntilIdle()
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertTrue(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)

        // Clearing one percent value while the other remains keeps both…
        vm.updateInput(BodyMeasurementType.BODY_WATER_MASS, "")
        assertEquals(BodyMeasurementEntryError.PERCENT_NEEDS_WEIGHT, vm.uiState.value.entryError)
        assertTrue(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)

        // …and clearing the last one drops both.
        vm.updateInput(BodyMeasurementType.LEAN_MASS, "")
        assertNull(vm.uiState.value.entryError)
        assertFalse(BodyMeasurementType.WEIGHT in vm.uiState.value.invalidTypes)
    }

    @Test fun `an empty weigh-in saves nothing`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "  ")

        assertFalse(vm.uiState.value.canSave)
        vm.save()
        assertEquals(BodyMeasurementEntryError.NOTHING_TO_SAVE, vm.uiState.value.entryError)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `a value out of range marks its field and writes nothing`() = runTest {
        val repo = bodyRepo()
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        vm.updateInput(BodyMeasurementType.BODY_FAT, "120")
        vm.updateInput(BodyMeasurementType.BMR, "lots")
        vm.save()

        assertEquals(BodyMeasurementEntryError.INVALID_VALUE, vm.uiState.value.entryError)
        assertEquals(setOf(BodyMeasurementType.BODY_FAT, BodyMeasurementType.BMR), vm.uiState.value.invalidTypes)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }

        vm.updateInput(BodyMeasurementType.BODY_FAT, "20")
        assertEquals(setOf(BodyMeasurementType.BMR), vm.uiState.value.invalidTypes)
    }

    @Test fun `a value whose write permission is missing asks for it and is not written`() = runTest {
        val repo = bodyRepo(granted = BodyCompositionTypes.toSet() - BodyMeasurementType.LEAN_MASS)
        val vm = startedViewModel(repo)

        vm.updateInput(BodyMeasurementType.WEIGHT, "80")
        assertFalse(vm.uiState.value.needsWritePermission)
        assertTrue(vm.uiState.value.canSave)

        vm.updateInput(BodyMeasurementType.LEAN_MASS, "60")
        assertTrue(vm.uiState.value.needsWritePermission)
        assertFalse(vm.uiState.value.canSave)

        vm.save()
        assertEquals(BodyMeasurementEntryError.MISSING_WRITE_PERMISSION, vm.uiState.value.entryError)
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
    }

    @Test fun `editing a weight loads the stored value and updates that record`() = runTest {
        val repo = bodyRepo(
            editEntry = BodyMeasurementEntry(
                id = "weight-id",
                type = BodyMeasurementType.WEIGHT,
                time = Instant.parse("2026-05-19T07:30:00Z"),
                value = 81.0,
                source = "OpenVitals",
                isOwnEntry = true,
            ),
        )
        val vm = viewModel(repo, type = BodyMeasurementType.WEIGHT, editId = "weight-id")
        val selectedTime = Instant.parse("2026-05-20T07:30:00Z")

        vm.start()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isEditMode)
        assertEquals("81", vm.uiState.value.inputs[BodyMeasurementType.WEIGHT])
        assertEquals(Instant.parse("2026-05-19T07:30:00Z"), vm.uiState.value.entryTime)

        vm.updateEntryTime(selectedTime)
        vm.updateInput(BodyMeasurementType.WEIGHT, "82.4")
        vm.save()
        advanceUntilIdle()

        coVerify {
            repo.updateBodyMeasurementEntry(
                "weight-id",
                BodyMeasurementWriteRequest(BodyMeasurementType.WEIGHT, selectedTime, 82.4),
            )
        }
        coVerify(exactly = 0) { repo.writeBodyMeasurementEntries(any()) }
        assertTrue(vm.uiState.value.saveCompleted)
        assertEquals("82.4", vm.uiState.value.inputs[BodyMeasurementType.WEIGHT])
    }

    @Test fun `editing body water shows the stored mass, since no weight is on the form`() = runTest {
        val repo = bodyRepo(
            editEntry = BodyMeasurementEntry(
                id = "water-id",
                type = BodyMeasurementType.BODY_WATER_MASS,
                time = Instant.parse("2026-05-19T07:30:00Z"),
                value = 44.0,
                source = "OpenVitals",
                isOwnEntry = true,
            ),
        )
        val vm = viewModel(repo, type = BodyMeasurementType.BODY_WATER_MASS, editId = "water-id")

        vm.start()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.offersPercent(BodyMeasurementType.BODY_WATER_MASS))
        assertEquals(BodyMassInput.MASS, vm.uiState.value.massInputFor(BodyMeasurementType.BODY_WATER_MASS))
        assertEquals("44", vm.uiState.value.inputs[BodyMeasurementType.BODY_WATER_MASS])
    }

    @Test fun `another app's record is not opened for editing`() = runTest {
        val repo = bodyRepo(
            editEntry = BodyMeasurementEntry(
                id = "lean-id",
                type = BodyMeasurementType.LEAN_MASS,
                time = Instant.parse("2026-05-19T07:30:00Z"),
                value = 60.0,
                source = "Scale app",
                isOwnEntry = false,
            ),
        )
        val vm = viewModel(repo, type = BodyMeasurementType.LEAN_MASS, editId = "lean-id")

        vm.start()
        advanceUntilIdle()

        assertEquals(BodyMeasurementEntryError.WRITE_FAILED, vm.uiState.value.entryError)
        assertTrue(vm.uiState.value.inputs.isEmpty())
    }

    private fun viewModel(
        repo: BodyRepository,
        type: BodyMeasurementType? = null,
        editId: String? = null,
    ): BodyMeasurementEntryViewModel =
        BodyMeasurementEntryViewModel(
            repository = repo,
            savedStateHandle = SavedStateHandle(
                buildMap {
                    type?.let { put(BODY_MEASUREMENT_TYPE_ARG, it.name) }
                    editId?.let { put(BODY_ENTRY_ID_ARG, it) }
                },
            ),
        )

    private fun TestScope.startedViewModel(repo: BodyRepository): BodyMeasurementEntryViewModel =
        viewModel(repo).also {
            it.start()
            advanceUntilIdle()
        }

    private fun bodyRepo(
        granted: Set<BodyMeasurementType> = BodyMeasurementType.entries.toSet(),
        editEntry: BodyMeasurementEntry? = null,
    ): BodyRepository =
        mockk<BodyRepository>().also { repo ->
            every { repo.bodyWritePermissions(any()) } answers { setOf("write_${firstArg<BodyMeasurementType>()}") }
            coEvery { repo.hasBodyWritePermission(any()) } answers { firstArg<BodyMeasurementType>() in granted }
            coEvery { repo.writeBodyMeasurementEntries(any()) } answers { firstArg<List<Any>>().map { "record-id" } }
            coEvery { repo.loadBodyMeasurementEntry(any(), any()) } returns editEntry
            coEvery { repo.updateBodyMeasurementEntry(any(), any()) } returns Unit
        }
}
